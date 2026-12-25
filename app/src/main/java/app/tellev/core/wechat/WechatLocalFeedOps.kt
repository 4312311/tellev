package app.tellev.core.wechat

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * 同城动态墙（M6，设计纪要 docs/WECHAT_MAP_NEARBY_DESIGN.md §7 / §16）的纯逻辑：
 * 生成协议（动态 JSON 的提示词与解析）、用户发帖、点赞、评论与作者回复、互动建档提示。
 * 全部纯函数，JVM 可测；AI 调用走 `WechatComms.runModuleGeneration`
 * （实现在 `feature/wechat/feed/WxFeedModule.kt`，只拼参数与落盘）。
 *
 * 正文注入规则（§7）：本模块**不往 `WechatStoryBridge` 塞任何东西**——注入只由 M4 的
 * 档案条目负责；这里也绝不新增注入路径。
 */
internal object WechatLocalFeedOps {

    /** 动态墙保留的最大条数（新的在前，超出的从尾部丢）。 */
    const val MAX_POSTS = 30

    /** 单条动态的评论上限（模型 / 用户刷屏时截断，不让存档膨胀）。 */
    const val MAX_COMMENTS = 30

    /** 一次刷新生成的动态条数下限 / 上限（§7：3~6 条）。 */
    const val FEED_MIN = 3
    const val FEED_MAX = 6

    /** 作者类型（[WxFeedPost.authorKind]）：附近的人 | 联系人 | 我。 */
    const val KIND_NEARBY = "nearby"
    const val KIND_CONTACT = "contact"
    const val KIND_ME = "me"

    /** 作者回复单条的字数上限（模型偶尔写半段独白进来）。 */
    private const val REPLY_MAX_CHARS = 160

    /** 一条互动建档提示加进 recentNotes 后，小动态最多保留几条。 */
    const val MAX_RECENT_NOTES = 4

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 生成 / 回复请求的用户侧输入（systemPrompt 已带全部材料）。 */
    const val USER_TURN = "请按上面的要求生成，只输出一个 JSON 对象，不要额外说明。"
    const val COMMENT_REPLY_USER_TURN = "请按上面的要求回复，只输出一个 JSON 对象，不要额外说明。"

    // ----------------------------------------------------------------------
    // 输入材料
    // ----------------------------------------------------------------------

    /** 一次动态生成请求共用的背景材料（模块侧收集）。 */
    data class FeedInputs(
        /** 角色卡背景（共享上下文的【剧情背景】，宏已展开）。 */
        val worldBackground: String = "",
        /** 世界书设定全文（共享上下文的【世界设定】，会话设置与宏展开同聊天）。 */
        val worldBookText: String = "",
        /** 最近剧情摘要。 */
        val storySummary: String = "",
        /** 地点词典摘要（地点名供模型选）。 */
        val placeDigest: String = "",
        /** 可发帖的人的摘要（id｜名字｜人设一句话｜地点｜近况），一段多行文本。 */
        val authorsDigest: String = "",
        /** 本刷新段的同城氛围事件（一行一条）。 */
        val localEvents: String = "",
        /** 我是谁（昵称 + 描述）。 */
        val myIdentity: String = "",
        /** 我此刻在哪。 */
        val myPlaceName: String = "",
        /** 时段中文（凌晨 / 上午 / 下午 / 晚上）。 */
        val dayPart: String = "",
    )

    /** 送进生成请求的一个可发帖的人（附近的人或联系人）。 */
    data class FeedAuthor(
        val id: String,
        val name: String,
        /** [KIND_NEARBY] | [KIND_CONTACT]。 */
        val kind: String,
        /** 人设一句话（附近的人取档案 / 联系人取 persona）。 */
        val persona: String = "",
        val placeName: String = "",
        /** 近况（statusText 或心情原因），空 = 没刷过。 */
        val statusText: String = "",
    )

    /** 可发帖 / 可召集名单里的一项（拍板 #6：AI 抄名字，app 按名字对回人）。 */
    data class RosterEntry(
        /** 附近的人 id 或联系人 id。 */
        val id: String,
        /** 显示名（联系人备注优先；名单行与解析都用它）。 */
        val name: String,
        /** [KIND_NEARBY] | [KIND_CONTACT]。 */
        val kind: String,
    )

    /**
     * 可发帖 / 可召集名单（2026-12-25 拍板 #7：= 本地的附近的人 + 联系人，不引入别的陌生人；
     * 刷新动态 / 召集 / 手动选人弹层三处共用）。规则（拍板 #8）：
     *  1. 本地附近的人（`region` 为空），跳过已转正的（`promotedContactId` 非空——联系人是同一人）；
     *  2. 跳过「未转正但名字与某联系人相同」的附近条目（昵称 / 备注都认，[WechatContactMerge.mergeNameKey]）；
     *  3. 联系人（远方雾区的不发帖不召集——`placeRegion` 非空跳过）；
     *  4. 按显示名去重，同名联系人只留档案更全的一个；
     *  5. 显示名 = `displayName()`（备注优先，UI 上动态作者也显示备注）。
     */
    fun roster(data: WechatData): List<RosterEntry> {
        val contactNameKeys = data.contacts
            .flatMap { listOf(WechatContactMerge.mergeNameKey(it.nickname), WechatContactMerge.mergeNameKey(it.displayName())) }
            .filter { it.isNotEmpty() }
            .toSet()
        val nearbyEntries = data.nearbyPeople
            .filter { it.region.isBlank() && it.promotedContactId == null }
            .filter { it.name.isNotBlank() && WechatContactMerge.mergeNameKey(it.name) !in contactNameKeys }
            .map { RosterEntry(it.id, it.name, KIND_NEARBY) }
        // 同名联系人只留档案更全的一个（昵称 / 备注任一键撞上都算同名；取巧但稳定的丰富度：
        // persona + relation + 档案关键字段总长）。先按丰富度选胜者，再按原联系人顺序输出。
        val keptIds = mutableSetOf<String>()
        val takenKeys = mutableSetOf<String>()
        for (contact in data.contacts.filter { it.placeRegion.isBlank() }.sortedByDescending { contactRichness(it) }) {
            val keys = listOf(
                WechatContactMerge.mergeNameKey(contact.nickname),
                WechatContactMerge.mergeNameKey(contact.displayName()),
            ).filter { it.isNotEmpty() }
            if (keys.any { it in takenKeys }) continue
            keptIds += contact.id
            takenKeys += keys
        }
        val contactEntries = data.contacts
            .filter { it.placeRegion.isBlank() && it.id in keptIds }
            .map { RosterEntry(it.id, it.displayName(), KIND_CONTACT) }
        // 整体再按显示名去重（附近先来先留，防两条同名）。
        val seen = mutableSetOf<String>()
        return (nearbyEntries + contactEntries).filter {
            WechatContactMerge.mergeNameKey(it.name).takeIf { key -> key.isNotEmpty() && seen.add(key) } != null
        }
    }

    /** 联系人档案丰富度（同名去重留谁用）：persona / 关系 / 档案明面字段的字符总量。 */
    private fun contactRichness(contact: WxContact): Int =
        contact.persona.length + contact.relation.length +
            with(contact.profile) { identity.length + appearance.length + bio.length + personality.length }

    /**
     * 名字 → 名单项（拍板 #6：AI 写名字照抄名单，app 按名字对回人）。精确命中（trim + 归一化
     * + 大小写折叠）优先；否则唯一包含匹配（AI 写的名字是某项的子串或反过来，且只命中一个）；
     * 都不中或命中多个返回 null（调用方丢弃——旧帖作者解析失败静默跳过，拍板 #12）。
     */
    fun resolveRosterName(roster: List<RosterEntry>, raw: String): RosterEntry? {
        val key = WechatContactMerge.mergeNameKey(raw)
        if (key.isEmpty()) return null
        roster.firstOrNull { WechatContactMerge.mergeNameKey(it.name) == key }?.let { return it }
        return roster.filter {
            val name = WechatContactMerge.mergeNameKey(it.name)
            name.isNotEmpty() && (name.contains(key) || key.contains(name))
        }.singleOrNull()
    }

    // ----------------------------------------------------------------------
    // 生成协议
    // ----------------------------------------------------------------------

    /**
     * 动态刷新的提示词：让 AI 以附近的人与联系人的口吻发 [count] 条小动态（BBS / 微博感），
     * 贴人设、地点、时段与最近剧情；可顺带发起活动（活动协议在 [WechatActivityOps]，同一次
     * 回复里解析）。
     *
     * [tier] 是内容版本（[WX_TIERS]）：文字版不带任何媒体字段，生图版要 imagePrompt，
     * 视频版要 videoPrompt —— 与单聊 / 群聊 / 朋友圈同一套约定。
     */
    fun buildFeedPrompt(inputs: FeedInputs, count: Int, tier: String = WX_TIER_IMAGE): String = buildString {
        val normalized = normalizeTier(tier)
        appendLine("你在为微信「同城动态」按世界观生成一个小动态墙（BBS / 微博感）。发帖的人都是")
        appendLine("世界观里真实活在这座城市的人（附近的人与用户的好友），不是泛泛路人；")
        when (normalized) {
            WX_TIER_TEXT -> appendLine("这个版本不配图也不配视频：每条只写文字，不要输出媒体字段。")
            WX_TIER_IMAGE -> appendLine("每条动态可以配一张图：imagePrompt 写英文生图提示词，画面要贴发帖人与本地场景。")
            else -> appendLine("每条动态可以配一段短视频：videoPrompt 写英文视频提示词，描述 3~5 秒的一镜画面。")
        }
        appendLine("每条动态都要贴发帖人的人设、此刻地点、时段和最近剧情，像随手发的。")
        if (inputs.worldBackground.isNotBlank()) {
            appendLine("【世界观背景】")
            appendLine(inputs.worldBackground)
        }
        if (inputs.worldBookText.isNotBlank()) {
            appendLine("【世界书设定】")
            appendLine(inputs.worldBookText)
        }
        if (inputs.storySummary.isNotBlank()) {
            appendLine("【最近剧情】（动态不参与主线剧情，只反映同城日常）")
            appendLine(inputs.storySummary)
        }
        if (inputs.placeDigest.isNotBlank()) {
            appendLine("【地点词典】placeName 只能从下面的地名里选：")
            appendLine(inputs.placeDigest)
        }
        if (inputs.authorsDigest.isNotBlank()) {
            appendLine("【可发帖的人】authorId 只能从下面这些 id 里选：")
            appendLine(inputs.authorsDigest)
        }
        if (inputs.localEvents.isNotBlank()) {
            appendLine("【本时段同城事件】（动态可以呼应，别逐条复读）")
            appendLine(inputs.localEvents)
        }
        if (inputs.myIdentity.isNotBlank()) {
            appendLine("【我是谁】")
            appendLine(inputs.myIdentity)
        }
        if (inputs.myPlaceName.isNotBlank()) {
            appendLine("【用户现在在哪】${inputs.myPlaceName}")
        }
        if (inputs.dayPart.isNotBlank()) {
            appendLine("【现在是】${inputs.dayPart}")
        }
        appendLine("【要求】")
        appendLine("* 生成 $count 条动态，作者互不相同、内容互不重复。")
        // V2 §10.9：带招揽来意的人夜里会发招揽帖。
        appendLine("* 带招揽来意（sales / recruit）的人夜里会发招揽帖，帖子要像那个人会发的（明面身份为主、")
        appendLine("  露一点钩子），不要群发广告腔。")
        if (inputs.myIdentity.isNotBlank()) {
            appendLine("* 不要替用户（${inputs.myIdentity.take(12)}）发帖，用户自己会发。")
        }
        when (normalized) {
            WX_TIER_TEXT -> appendLine("* 每条字段：authorId、text（一两句话，可带语气词 / 表情文字）、placeName（从地点词典选地名；没有合适的给空串）。")
            WX_TIER_IMAGE -> appendLine("* 每条字段：authorId、text（一两句话，可带语气词 / 表情文字）、imagePrompt（英文生图提示词，配图画面；没有合适的给空串）、placeName（从地点词典选地名；没有合适的给空串）。")
            else -> appendLine("* 每条字段：authorId、text（一两句话，可带语气词 / 表情文字）、videoPrompt（英文视频提示词，3~5 秒一镜的画面；没有合适的给空串）、placeName（从地点词典选地名；没有合适的给空串）。")
        }
        appendLine("* 可以顺带让其中 0~1 人发起一个同城活动（凑局 / 招人），字段：authorId、title、description、placeName、inHours（几小时后开始，0.5~48）、maxPeople（2~10）。")
        val mediaField = when (normalized) {
            WX_TIER_TEXT -> ""
            WX_TIER_IMAGE -> ",\"imagePrompt\""
            else -> ",\"videoPrompt\""
        }
        appendLine("只输出 JSON：{\"posts\":[{\"authorId\",\"text\"$mediaField,\"placeName\"}],\"activities\":[{\"authorId\",\"title\",\"description\",\"placeName\",\"inHours\",\"maxPeople\"}]}")
    }

    /** 一条解析出的动态草稿（模块转成 [WxFeedPost] 落档）。 */
    data class FeedDraft(
        val authorId: String = "",
        /** [KIND_NEARBY] | [KIND_CONTACT]（按传入的作者表定）。 */
        val authorKind: String = KIND_NEARBY,
        val text: String = "",
        /** 媒体提示词（生图版 = 生图提示词，视频版 = 视频提示词）；空 = 不带媒体。 */
        val imagePrompt: String = "",
        /** [WX_MSG_IMAGE] | [WX_MSG_VIDEO]（按解析时的内容版本定）。 */
        val mediaType: String = WX_MSG_IMAGE,
        val placeName: String = "",
    )

    @Serializable
    private data class PostDto(
        val authorId: String = "",
        val text: String = "",
        val imagePrompt: String = "",
        /** 视频版按这个字段取提示词；生图版忽略。 */
        val videoPrompt: String = "",
        val placeName: String = "",
    )

    /**
     * 解析动态刷新回复。校验（§7）：authorId 不在 [authors]（id → 作者）里的整条丢弃；
     * text 为空的丢弃；同一作者同文本去重；placeName 不在 [validPlaceNames] 里则置空。
     * [tier] 决定取哪个媒体字段、落哪种媒体：文字版忽略媒体，生图版取 imagePrompt，
     * 视频版取 videoPrompt（模型把两者混杂时只认本版本要的那一个）。
     */
    fun parseFeedDrafts(
        reply: String,
        authors: Map<String, FeedAuthor>,
        validPlaceNames: Set<String> = emptySet(),
        tier: String = WX_TIER_IMAGE,
    ): List<FeedDraft> {
        val normalized = normalizeTier(tier)
        val mediaType = if (normalized == WX_TIER_VIDEO) WX_MSG_VIDEO else WX_MSG_IMAGE
        val obj = replyJsonObject(reply) ?: return emptyList()
        val array = runCatching { obj["posts"]?.jsonArray }.getOrNull() ?: return emptyList()
        val out = mutableListOf<FeedDraft>()
        val seen = mutableSetOf<String>()
        for (element in array) {
            val dto = runCatching { json.decodeFromJsonElement(PostDto.serializer(), element.jsonObject) }.getOrNull() ?: continue
            val author = authors[dto.authorId.trim()] ?: continue
            val text = dto.text.trim()
            if (text.isEmpty()) continue
            val key = "${author.id}|$text"
            if (key in seen) continue
            seen += key
            val mediaPrompt = when (normalized) {
                WX_TIER_TEXT -> ""
                WX_TIER_VIDEO -> dto.videoPrompt.trim()
                else -> dto.imagePrompt.trim()
            }
            out += FeedDraft(
                authorId = author.id,
                authorKind = author.kind,
                text = text,
                imagePrompt = mediaPrompt,
                mediaType = mediaType,
                placeName = dto.placeName.trim().takeIf { it in validPlaceNames } ?: "",
            )
        }
        return out
    }

    /**
     * 把一次刷新的动态落进存档（纯函数）：新的在前、旧的跟在后面，超出 [MAX_POSTS] 从尾部丢；
     * 用户自己发的帖 / 用户赞过的帖不会被这次刷新顶掉（只是往后排）。
     */
    fun applyFeedRefresh(data: WechatData, drafts: List<FeedDraft>, nowMillis: Long): WechatData {
        if (drafts.isEmpty()) return data
        val fresh = drafts.mapIndexed { index, draft ->
            WxFeedPost(
                id = newId(),
                authorId = draft.authorId,
                authorKind = draft.authorKind,
                text = draft.text,
                imagePrompt = draft.imagePrompt,
                mediaType = draft.mediaType,
                createdAtMillis = nowMillis + index,
                placeName = draft.placeName,
                fromAi = true,
            )
        }
        val merged = (fresh + data.localFeed?.posts.orEmpty()).take(MAX_POSTS)
        return data.copy(localFeed = WxLocalFeed(posts = merged))
    }

    // ----------------------------------------------------------------------
    // 用户动作（发帖 / 点赞 / 评论）
    // ----------------------------------------------------------------------

    /** 用户发帖：authorKind="me"，插到最前；空文本原样返回。 */
    fun withUserPost(data: WechatData, text: String, placeName: String, nowMillis: Long): WechatData {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return data
        val post = WxFeedPost(
            id = newId(),
            authorId = WX_ME,
            authorKind = KIND_ME,
            text = trimmed,
            createdAtMillis = nowMillis,
            placeName = placeName.takeIf { it.isNotBlank() } ?: "",
        )
        val posts = (listOf(post) + data.localFeed?.posts.orEmpty()).take(MAX_POSTS)
        return data.copy(localFeed = WxLocalFeed(posts = posts))
    }

    /** 点赞开关：「me」进出 [WxFeedPost.likes]；帖子不在档原样返回。 */
    fun withToggledLike(data: WechatData, postId: String): WechatData = data.copy(
        localFeed = data.localFeed?.let { feed ->
            feed.copy(
                posts = feed.posts.map { post ->
                    if (post.id != postId) post
                    else if (WX_ME in post.likes) post.copy(likes = post.likes - WX_ME)
                    else post.copy(likes = post.likes + WX_ME)
                },
            )
        },
    )

    /** 用户评论落档（追加到该帖评论区尾部）；帖子不在档 / 空文本原样返回。 */
    fun withUserComment(data: WechatData, postId: String, text: String, nowMillis: Long): WechatData {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return data
        return data.copy(
            localFeed = data.localFeed?.let { feed ->
                feed.copy(
                    posts = feed.posts.map { post ->
                        if (post.id != postId) post
                        else post.copy(
                            comments = (post.comments + WxFeedComment(
                                id = newId(),
                                authorId = WX_ME,
                                authorKind = KIND_ME,
                                text = trimmed,
                                createdAtMillis = nowMillis,
                            )).take(MAX_COMMENTS),
                        )
                    },
                )
            },
        )
    }

    // ----------------------------------------------------------------------
    // 作者回复评论（一次调用 1~2 条）
    // ----------------------------------------------------------------------

    /**
     * 作者回复评论的提示词（§7：帖子 + 评论 + 作者档案）。只扮帖子作者本人，出 1~2 条
     * 短评（贴人设与心情，可以接话茬也可以呛回去），不写别人的反应。
     */
    fun buildCommentReplyPrompt(
        post: WxFeedPost,
        author: FeedAuthor,
        commentText: String,
        placeName: String,
        myName: String,
        dayPart: String,
    ): String = buildString {
        appendLine("微信「同城动态」里，用户在你的动态下留了言。你扮演这条动态的作者 ")
        append(author.name)
        appendLine(" 本人，按人设回复 1~2 条评论（可以一句接住、一句追问，也可以调侃）。")
        appendLine("【你的档案】${author.persona.ifBlank { "（世界观里的普通人，按名字贴合）" }}")
        if (author.statusText.isNotBlank()) appendLine("【你最近在干啥】${author.statusText}")
        if (placeName.isNotBlank()) appendLine("【你此刻的位置】$placeName")
        if (dayPart.isNotBlank()) appendLine("【现在是】$dayPart")
        appendLine("【你发的动态】${post.text}")
        if (post.placeName.isNotBlank() && placeName.isNotBlank()) appendLine("（配图定位：$placeName）")
        appendLine("【用户（$myName）的评论】${commentText.trim()}")
        appendLine("【输出要求】只输出 JSON：{\"comments\":[{\"text\":\"…\"}]}，1~2 条，每条不超过 $REPLY_MAX_CHARS 字，不要解释。")
    }

    /** 解析作者回复：JSON `{"comments":[{text}]}`；坏 JSON / 空数组返回空表（调用方提示解析失败）。 */
    fun parseCommentReplies(reply: String): List<String> {
        val obj = replyJsonObject(reply) ?: return emptyList()
        val array = runCatching { obj["comments"]?.jsonArray }.getOrNull() ?: return emptyList()
        val out = mutableListOf<String>()
        for (element in array) {
            val dto = runCatching { json.decodeFromJsonElement(ReplyDto.serializer(), element.jsonObject) }.getOrNull() ?: continue
            val text = dto.text.trim().take(REPLY_MAX_CHARS)
            if (text.isNotEmpty() && out.none { it == text }) out += text
            if (out.size >= 2) break
        }
        return out
    }

    @Serializable
    private data class ReplyDto(val text: String = "")

    /** 作者的回复落档（fromAi=true，作者沿用帖子的 authorId / authorKind）；最多收 2 条。 */
    fun withAuthorReplies(data: WechatData, postId: String, replies: List<String>, nowMillis: Long): WechatData {
        if (replies.isEmpty()) return data
        val post = data.localFeed?.posts?.firstOrNull { it.id == postId } ?: return data
        val fresh = replies.take(2).mapIndexed { index, text ->
            WxFeedComment(
                id = newId(),
                authorId = post.authorId,
                authorKind = post.authorKind,
                text = text,
                createdAtMillis = nowMillis + index,
                fromAi = true,
            )
        }
        return data.copy(
            localFeed = data.localFeed?.let { feed ->
                feed.copy(
                    posts = feed.posts.map {
                        if (it.id != postId) it else it.copy(comments = (it.comments + fresh).take(MAX_COMMENTS))
                    },
                )
            },
        )
    }

    /**
     * 互动建档（§7 互动影响好感 / 心情；附近的人没有好感字段）：给作者的小动态里记一条
     * 「和用户在动态下聊了几句」，后续打招呼 / 刷新的表情都用得上。只对附近的人落档
     * （联系人的近况走正文）。
     */
    fun withFeedChatNote(data: WechatData, personId: String, note: String = "和用户在动态下聊了几句"): WechatData = data.copy(
        nearbyPeople = data.nearbyPeople.map {
            if (it.id != personId) it
            else it.copy(
                recentNotes = (listOf(note) + it.recentNotes).distinct().take(MAX_RECENT_NOTES),
                interacted = true,
            )
        },
    )

    // ----------------------------------------------------------------------
    // 展示辅助（UI / 提示词共用的纯函数）
    // ----------------------------------------------------------------------

    /** 动态作者显示名：我 → 昵称；附近的人 / 联系人按档取名；查不到返回 null（UI 显示「已注销」）。 */
    fun authorName(data: WechatData, authorId: String, authorKind: String): String? = when {
        authorId == WX_ME || authorKind == KIND_ME -> data.userInfo.nickname.ifBlank { "User" }
        authorKind == KIND_CONTACT -> data.contact(authorId)?.displayName()
        else -> data.nearbyPeople.firstOrNull { it.id == authorId }?.name
    }

    /** 动态作者对应的附近的人（打招呼 / 互动建档用）；联系人或我返回 null。 */
    fun authorPerson(data: WechatData, authorId: String): WxNearbyPerson? =
        data.nearbyPeople.firstOrNull { it.id == authorId }

    /** 一条动态是否还能「打招呼」：作者是附近的人且未转正（转正后走私聊）。 */
    fun canGreetAuthor(data: WechatData, post: WxFeedPost): Boolean {
        if (post.authorId == WX_ME || post.authorKind != KIND_NEARBY) return false
        val person = authorPerson(data, post.authorId) ?: return false
        return person.promotedContactId == null
    }

    /**
     * 动态作者对应的私聊联系人 id（卡片上「发消息」跳转用）：联系人作者直接用作者 id
     * （联系人已被删则 null）；附近的人作者取转正后的联系人 id（未转正 / 查不到 null）。
     */
    fun chatContactIdFor(data: WechatData, post: WxFeedPost): String? = when {
        post.authorId == WX_ME || post.authorKind == KIND_ME -> null
        post.authorKind == KIND_CONTACT -> post.authorId.takeIf { data.contact(it) != null }
        else -> authorPerson(data, post.authorId)?.promotedContactId?.takeIf { it.isNotBlank() }
    }

    /** 新 id（动态 / 评论共用；`wxf-` 短码，与消息的 `wx-` / 打招呼的 `g-` 区分）。 */
    fun newId(): String = "wxf-" + UUID.randomUUID().toString().substring(0, 8)

    /** 从回复里抠出 JSON 对象：剥代码栅栏，取首个 `{` 到最后一个 `}`。坏 JSON 返回 null。 */
    internal fun replyJsonObject(reply: String): JsonObject? = WechatNearbyGenerator.replyJsonObject(reply)

    // ----------------------------------------------------------------------
    // 配图落档（AI 发图提示词 → 后台生图 → 回填 imagePath）
    // ----------------------------------------------------------------------

    /**
     * 还缺配图的动态：有 [WxFeedPost.imagePrompt]、[WxFeedPost.imagePath] 为空、
     * 且不在 [attempted]（本次会话已失败过的帖，避免每次进 tab 反复撞生图引擎）。
     */
    fun postsAwaitingImage(data: WechatData, attempted: Set<String> = emptySet()): List<WxFeedPost> =
        data.localFeed?.posts.orEmpty().filter {
            it.imagePrompt.isNotBlank() && it.imagePath.isNullOrBlank() && it.id !in attempted
        }

    /**
     * 给指定动态回填媒体路径（帖不在档 / 空路径 / 已有媒体原样返回）。[format] / [posterPath]
     * 由生成结果带上：视频是 mp4 + 首帧封面，图片沿用 png。
     */
    fun withPostImage(
        data: WechatData,
        postId: String,
        imagePath: String,
        format: String = "",
        posterPath: String = "",
    ): WechatData {
        if (imagePath.isBlank()) return data
        val feed = data.localFeed ?: return data
        if (feed.posts.none { it.id == postId && it.imagePath.isNullOrBlank() }) return data
        return data.copy(
            localFeed = feed.copy(
                posts = feed.posts.map {
                    if (it.id != postId || !it.imagePath.isNullOrBlank()) it
                    else it.copy(
                        imagePath = imagePath,
                        format = format.ifBlank { it.format },
                        posterPath = posterPath,
                    )
                },
            ),
        )
    }
}
