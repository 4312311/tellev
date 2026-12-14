package app.tellev.core.wechat

import app.tellev.core.model.ChatMessage
import app.tellev.core.model.MessageRole
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 联系人攻略分析（`WechatData.relationships`）的纯函数全集：派生值、过时判断、级联清理、
 * 请求材料的拼装与结果的解析。只给用户看——本文件的输出不进任何提示词管道（聊天请求、
 * 朋友圈请求、正文注入都不读 `relationships`）。请求编排见 `WechatComms.analyzeRelationship`。
 */
// ----------------------------------------------------------------------
// 派生值（不落盘）：顶层扩展，UI 与测试直接用
// ----------------------------------------------------------------------

/** 心：信任与动情的均值。 */
val WxRelationship.heart: Int get() = (trust + affection) / 2

/** 身：亲密与独占的均值。 */
val WxRelationship.body: Int get() = (intimacy + devotion) / 2

/** 总进度：心 60% + 身 40%（用户定的加权，不要改成短板）。 */
val WxRelationship.overall: Int get() = (heart * 60 + body * 40) / 100

/** 已攻略：身心**各自** ≥ 90 —— 发生过关系只抬「身」，抬不动完成判定。 */
val WxRelationship.complete: Boolean get() = heart >= 90 && body >= 90

object WechatRelationshipOps {
    /** 单聊记录最多带多少条（[WechatPromptKit.formatHistory] 的 limit）。 */
    const val CHAT_MESSAGE_LIMIT = 300

    /** 每层正文最多截多少字。 */
    const val STORY_FLOOR_CHARS = 800

    /** 正文材料的总字数预算。 */
    const val STORY_BUDGET_CHARS = 36000

    /** 预算超限时最早必带的命中层数（「第一次见面」在最早期）。 */
    const val STORY_KEEP_FIRST = 6

    /** 无论是否提到 TA 都带上的最近楼层数（现状）。 */
    const val STORY_KEEP_LAST = 6

    /** 朋友圈足迹的动态条数上限。 */
    const val MOMENTS_LIMIT = 20

    private val MILESTONE_KINDS = setOf(
        WX_MS_MEET, WX_MS_CHAT, WX_MS_DATE, WX_MS_GIFT, WX_MS_KISS,
        WX_MS_NIGHT, WX_MS_CONFESS, WX_MS_FIGHT, WX_MS_PROMISE, WX_MS_OTHER,
    )

    // ----------------------------------------------------------------------
    // 过时与级联
    // ----------------------------------------------------------------------

    /** 是否过时：分析后单聊消息数或正文楼层数变了（任一变化都算有新进展）。 */
    fun isStale(rel: WxRelationship, messageCount: Int, storyFloorCount: Int): Boolean =
        rel.messageCount != messageCount || rel.storyFloorCount != storyFloorCount

    /** 联系人消失时把它的分析一并带走（删除联系人 / AI 联系人重生成两处都接）。 */
    fun WechatData.withoutRelationshipsOf(removedIds: Set<String>): WechatData {
        if (removedIds.isEmpty() || relationships.isEmpty()) return this
        return copy(relationships = relationships.filterKeys { it !in removedIds })
    }

    // ----------------------------------------------------------------------
    // 材料拼装
    // ----------------------------------------------------------------------

    /** 匹配正文用的称呼：昵称、备注、显示名去重；单字太容易误伤，不参与。 */
    fun contactAliases(contact: WxContact): List<String> =
        listOfNotNull(
            contact.nickname.trim().takeIf { it.length >= 2 },
            contact.remark.trim().takeIf { it.length >= 2 },
            contact.displayName().trim().takeIf { it.length >= 2 },
        ).distinct()

    /** 正文楼层数（非 system、有正文的），过时判断与存档记账共用。 */
    fun floorCount(messages: List<ChatMessage>): Int =
        messages.count { it.role != MessageRole.System && it.content.isNotBlank() }

    /** 一段正文材料：拼好的文本 + 计数（页脚展示与过时判断用）。 */
    data class StoryExcerpt(
        val text: String,
        /** 材料里带上的楼层数。 */
        val carriedFloors: Int,
        /** 整个正文里提到 TA 的层数（可能多于带上的）。 */
        val matchedFloors: Int,
    )

    /**
     * 正文里提到 TA 的楼层，按 [WechatRelationshipOps.STORY_FLOOR_CHARS] 每层截断、总量
     * [WechatRelationshipOps.STORY_BUDGET_CHARS] 封顶。不走 [WechatPromptKit.storyLines]——
     * 那只取最近 N 层，而「第一次见面」通常在最早的楼层。预算超限时最早的
     * [WechatRelationshipOps.STORY_KEEP_FIRST] 层命中必带，其余从最新往回装到预算用完；
     * 无论命中与否，最近的 [WechatRelationshipOps.STORY_KEEP_LAST] 层都带（现状）。
     * 行格式 `[第 N 层 · yyyy-MM-dd HH:mm] 名字: 内容`，楼层时间取时间标签，没有就不写。
     */
    fun storyExcerpts(messages: List<ChatMessage>, aliases: List<String>): StoryExcerpt {
        data class FloorLine(val no: Int, val name: String, val time: Long, val text: String) {
            val matched: Boolean get() = aliases.any { text.contains(it) }
        }

        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val floors = buildList {
            var no = 0
            for (msg in messages) {
                if (msg.role == MessageRole.System || msg.content.isBlank()) continue
                no++
                val text = WechatReplyParser.stripWechat(msg.content).trim()
                if (text.isEmpty()) continue
                val name = msg.name.ifBlank { if (msg.role == MessageRole.User) "User" else "Character" }
                add(FloorLine(no, name, WechatReplyParser.extractCurrentTime(msg.content) ?: 0L, text.take(STORY_FLOOR_CHARS)))
            }
        }
        val matched = floors.filter { it.matched }
        val recent = floors.takeLast(STORY_KEEP_LAST).toSet()

        fun lineOf(floor: FloorLine): String {
            val time = if (floor.time > 0L) " · " + stamp.format(java.util.Date(floor.time)) else ""
            return "[第 ${floor.no} 层$time] ${floor.name}: ${floor.text}"
        }

        val total = (matched + recent).distinctBy { it.no }
        val totalChars = total.sumOf { lineOf(it).length + 1 }
        val selected = if (totalChars <= STORY_BUDGET_CHARS) {
            total
        } else {
            val picked = LinkedHashMap<Int, FloorLine>()
            var used = 0
            for (floor in matched.take(STORY_KEEP_FIRST).plus(recent).distinctBy { it.no }) {
                val cost = lineOf(floor).length + 1
                picked[floor.no] = floor
                used += cost
            }
            for (floor in matched.asReversed()) {
                if (floor.no in picked) continue
                val cost = lineOf(floor).length + 1
                if (used + cost > STORY_BUDGET_CHARS) continue
                picked[floor.no] = floor
                used += cost
            }
            picked.values.sortedBy { it.no }
        }
        return StoryExcerpt(
            text = selected.joinToString("\n") { lineOf(it) },
            carriedFloors = selected.size,
            matchedFloors = matched.size,
        )
    }

    /** TA 的朋友圈足迹：TA 发的动态、TA 的评论、TA 赞过的动态；没有就空串。 */
    fun momentsText(data: WechatData, contactId: String): String {
        val name = data.contact(contactId)?.displayName() ?: return ""
        val lines = mutableListOf<String>()
        val posts = data.moments.filter { it.contactId == contactId }.take(MOMENTS_LIMIT)
        for (post in posts) {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(java.util.Date(post.createdAtMillis))
            val media = post.images.mapNotNull { img -> img.declare.takeIf { it.isNotBlank() } }
                .joinToString("、") { "[$it]" }
            lines.add("$stamp ${post.text}${if (media.isEmpty()) "" else " $media"}")
        }
        if (posts.isNotEmpty()) lines.add(0, "TA 发的动态：")
        val comments = mutableListOf<String>()
        val likes = mutableListOf<String>()
        for (post in data.moments) {
            val author = data.momentAuthorName(post.contactId)
            for (comment in post.comments) {
                if (comment.authorId == contactId) {
                    comments.add("在「$author」的动态下评论：${comment.text}")
                }
            }
            if (post.contactId != contactId && contactId in post.likes) {
                val head = post.text.take(30).ifBlank { (post.images.firstOrNull()?.declare.orEmpty()).ifBlank { "（无文字）" } }
                likes.add("赞了「$author」的动态：$head")
            }
        }
        if (comments.isNotEmpty()) {
            lines.add("")
            lines.add("TA 的评论：")
            lines.addAll(comments.take(MOMENTS_LIMIT))
        }
        if (likes.isNotEmpty()) {
            lines.add("")
            lines.add("TA 赞过的动态：")
            lines.addAll(likes.take(MOMENTS_LIMIT))
        }
        if (lines.isEmpty()) return ""
        return "「$name」的朋友圈足迹（最近 ${MOMENTS_LIMIT} 条）：\n" + lines.joinToString("\n")
    }

    /**
     * 分析请求的 system 提示词：规则 + TA 的资料 + 我 + 三段材料（聊天记录 / 朋友圈 /
     * 正文）。材料段为空的整段不出。
     */
    fun buildSystemPrompt(
        contact: WxContact,
        userInfo: WxUserInfo,
        chatText: String,
        momentsText: String,
        storyText: String,
    ): String {
        val nick = contact.displayName().ifBlank { "TA" }
        val me = userInfo.nickname.ifBlank { "User" }
        val sb = StringBuilder(RULES_TEMPLATE.replace("{{nick}}", nick).replace("{{me}}", me))
        sb.append("\n\n【TA 的资料】\n")
        sb.append("名字：").append(contact.displayName())
        if (contact.remark.isNotBlank()) sb.append("\n备注：").append(contact.remark)
        if (contact.relation.isNotBlank()) sb.append("\n关系：").append(contact.relation)
        if (contact.persona.isNotBlank()) sb.append("\n人设：").append(contact.persona.take(600))
        sb.append("\n\n【我】\n").append(me)
        if (userInfo.description.isNotBlank()) sb.append("\n").append(userInfo.description.take(400))
        if (chatText.isNotBlank()) sb.append("\n\n【聊天记录】\n").append(chatText)
        if (momentsText.isNotBlank()) sb.append("\n\n【").append(nick).append("的朋友圈】\n").append(momentsText)
        if (storyText.isNotBlank()) sb.append("\n\n【正文剧情】\n").append(storyText)
        return sb.toString()
    }

    // ----------------------------------------------------------------------
    // 输出解析
    // ----------------------------------------------------------------------

    /** 模型的输出形状：`scores` / `notes` 是嵌套对象，落盘模型是扁平的。 */
    @Serializable
    private data class Dto(
        val stage: String = "",
        val summary: String = "",
        val scores: Scores = Scores(),
        val notes: Notes = Notes(),
        val milestones: List<Milestone> = emptyList(),
    )

    @Serializable
    private data class Scores(
        val trust: Int = 0,
        val affection: Int = 0,
        val intimacy: Int = 0,
        val devotion: Int = 0,
    )

    @Serializable
    private data class Notes(
        val trust: String = "",
        val affection: String = "",
        val intimacy: String = "",
        val devotion: String = "",
    )

    @Serializable
    private data class Milestone(
        val kind: String = "",
        val title: String = "",
        val time: String = "",
        val detail: String = "",
        val quote: String = "",
        val source: String = "",
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val milestoneTimeFormats = listOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy-MM-dd",
    ).map { pattern ->
        SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
    }

    /** 模型给的事件时间：`yyyy-MM-dd HH:mm`（容忍带秒 / 只有日期），解不出 = 0。 */
    internal fun parseMilestoneTime(raw: String): Long {
        val text = raw.trim()
        if (text.isEmpty()) return 0L
        for (format in milestoneTimeFormats) {
            val pos = ParsePosition(0)
            val date = format.parse(text, pos) ?: continue
            if (pos.index == text.length) return date.time
        }
        return 0L
    }

    /**
     * 解析模型的 JSON 输出为可落盘的分析。剥 think 块后取第一个 `{` 到最后一个 `}`，
     * 宽松解析；没有 JSON 或解不出返回 null。分值钳到 0-100，字段截断，里程碑按时间
     * 升序（时间不详的排最后）取前 30。联系人 id 由调用方填，不信模型。
     */
    fun parse(reply: String, contactId: String): WxRelationship? {
        val cleaned = WechatReplyParser.THINK_BLOCK.replace(reply, " ")
        val start = cleaned.indexOf('{')
        if (start < 0) return null
        val end = cleaned.lastIndexOf('}')
        if (end <= start) return null
        val dto = runCatching { json.decodeFromString(Dto.serializer(), cleaned.substring(start, end + 1)) }
            .getOrNull() ?: return null
        if (dto.scores == Scores() && dto.summary.isBlank() && dto.milestones.isEmpty()) return null
        return WxRelationship(
            contactId = contactId,
            stage = dto.stage.trim().take(16),
            summary = dto.summary.trim().take(120),
            trust = dto.scores.trust.coerceIn(0, 100),
            affection = dto.scores.affection.coerceIn(0, 100),
            intimacy = dto.scores.intimacy.coerceIn(0, 100),
            devotion = dto.scores.devotion.coerceIn(0, 100),
            trustNote = dto.notes.trust.trim().take(80),
            affectionNote = dto.notes.affection.trim().take(80),
            intimacyNote = dto.notes.intimacy.trim().take(80),
            devotionNote = dto.notes.devotion.trim().take(80),
            milestones = dto.milestones
                .map { m ->
                    WxRelationshipMilestone(
                        kind = if (m.kind.trim().lowercase(Locale.US) in MILESTONE_KINDS) m.kind.trim().lowercase(Locale.US) else WX_MS_OTHER,
                        title = m.title.trim().take(24),
                        timeMillis = parseMilestoneTime(m.time),
                        detail = m.detail.trim().take(160),
                        quote = m.quote.trim().take(80),
                        source = when (m.source.trim().lowercase(Locale.US)) {
                            WX_REL_SOURCE_WECHAT -> WX_REL_SOURCE_WECHAT
                            WX_REL_SOURCE_STORY -> WX_REL_SOURCE_STORY
                            else -> ""
                        },
                    )
                }
                .sortedWith(compareBy { if (it.timeMillis == 0L) Long.MAX_VALUE else it.timeMillis })
                .take(30),
        )
    }

    // ----------------------------------------------------------------------
    // 内置提示词（与其它内置提示词一样是中文原始字符串，不走 i18n、不进提示词槽）
    // ----------------------------------------------------------------------

    private const val RULES_TEMPLATE = """你是「{{nick}}」的攻略观察员。材料是「{{me}}」与 TA 之间的【TA 的资料】（关系、人设）、聊天记录、朋友圈足迹和正文剧情。
你的任务：客观评估 TA 对「{{me}}」的攻略进度，并整理两人之间有纪念价值的事件。结果是给玩家看的攻略面板，不进入任何角色扮演。

【评分】四个维度各 0-100，衡量的是 TA 对「我」的单向状态（不是关系亲密度，也不是「我」对 TA 的态度）：
- trust 信任：愿意对「我」说真话、暴露弱点、把秘密交给「我」。0 戒备；40 普通朋友；70 交心；90+ 毫无保留。
- affection 动情：在意、想念、吃醋、离不开。0 无感；40 有好感；70 明显喜欢；90+ 非你不可。
- intimacy 亲密：身体上的进度与默契（牵手、拥抱、接吻、同房、主动索取）。0 无接触；40 牵手拥抱；70 接吻以上；90+ 身体完全接纳并主动。
- devotion 独占：身心是否只属于「我」——排他、占有欲、愿意为「我」拒绝别人、以「我」为重心。0 随时可以走；40 认定了「我」；70 明确排他；90+ 完全属于「我」。

【铁律】
1. 攻略的完成标准是「身心都完全属于我」。发生性关系只是亲密维度的一个节点，不代表动情和独占；肉体关系先行、心不在这儿的，affection / devotion 必须给低分。
2. 【TA 的资料】（关系、人设）写明的就是这段关系的**现状**，是权威材料：资料里已经写明关系很近（如恋人、夫妻、纠缠多年的旧情人、暗恋成痴）的，必须如实给到相应的高分——不能因为聊天记录和正文里还没有相处情节，就一律按陌生处理。资料之外（聊天、正文）没写到的进展才不猜，分数宁低不高；每个维度的 note 用一句话点出依据（引用事实，不空泛）。
3. 材料里 TA 的「内心」是 TA 没说出口的真实想法，权重高于嘴上说的。
4. 倒退也算：争吵、疏远、被发现脚踏两条船之后分数要降。

【阶段】stage：≤ 8 字概括当前关系阶段（如「初识」「暧昧期」「恋人」「貌合神离」）。summary：≤ 60 字，一句话说清现在卡在哪、TA 的真实态度。资料已写明关系时按资料定阶段；资料也没写、材料里又没有任何相处情节的，才是「初识」低分。没发生的事不要编造。

【纪念日】milestones：只记**关系节点**——改变了两人关系性质、或事后会被任何一方长久记得（会再提起、会庆祝、会回想起来的）事件。够格的只有四类：
1. 第一次类：第一次见面 / 第一次约会 / 第一次接吻 / 第一次发生关系 / 第一次表白 / 第一次吵架 / 第一次和好 / 称呼第一次变化（开始叫名字、改叫昵称）。其中「第一次见面」只要材料里能看出初遇场景就必记，title 写「第一次见面」或「初遇」。
2. 质变时刻：关系在某个具体瞬间升温或破裂——一句戳中内心的告白、一个被撞破的场面、一次下定的决心。
3. 承诺与信物：明确的约定、定情信物、改备注、见家长、同居决定。
4. 共同重大经历：一起渡过危险、生病照顾、旅行、共同保守的秘密。
资料里明确提到的关键往事（如「三年前在一起」「早已是他的人」）也算节点，可记入，time 定不出就省略、source 留空。
不够格的不要凑数：日常闲聊、单方面的小动作（递东西、招呼坐近、带礼上门、一句玩笑）、没有改变任何关系的普通场面，一概不算。每条自问「一周后双方还会主动想起或提起这件事吗」，不会就不记。宁缺毋滥：材料里没有够格的就输出空数组；一段关系通常 3~10 条，按时间先后。
每条：kind 从 meet / chat / date / gift / kiss / night / confess / fight / promise / other 里选最接近的；title ≤ 12 字；time 取材料里该事件的时间（格式 yyyy-MM-dd HH:mm，定不出就省略）；detail 一两句经过；quote 原话摘录 ≤ 40 字（没有就省略）；source 为 "wechat"（聊天记录 / 朋友圈）或 "story"（正文），来自资料写明的往事就留空。

【输出】只输出一个 JSON 对象，放在 ```json 代码块里，不要任何解释：
{
  "stage": "暧昧期",
  "summary": "嘴上不承认，但每天等我的消息",
  "scores": { "trust": 80, "affection": 62, "intimacy": 71, "devotion": 55 },
  "notes": { "trust": "把和前任的事只告诉了我", "affection": "…", "intimacy": "…", "devotion": "…" },
  "milestones": [
    { "kind": "meet", "title": "第一次见面", "time": "2025-10-12 20:15", "detail": "自习室借笔，她先开的口", "quote": "同学，借支笔", "source": "story" }
  ]
}"""
}
