package app.tellev.core.wechat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 世界书扫描（找第 2 类「精心创建的角色」，V3 docs/WECHAT_NEARBY_V3_DESIGN.md §3，纯函数，JVM 可测）：
 * 只把视野内的条目（全量注入 = 全部非空条目；关键词模式 = 与聊天请求同一套判定命中的条目）
 * 发给 AI，识别角色并直接产出完整 v2 档案（与随机生成同一套结构化字段 + 朋友圈 4~6 条）。
 * 协议是「更新已有 + 新增新增」：已存在的角色按 entryId upsert，removed 里的删除。
 * [fingerprint] 是视野条目 id 集合的稳定哈希，用于进页时提示按钮闪烁（不自动发请求）。
 */
internal object WechatNearbyScan {

    /** 单个条目正文送进请求时的截断长度（识别用不到全文）。 */
    const val ENTRY_CONTENT_CHARS = 600

    /** 一次请求最多送多少条（防条目爆炸把请求撑爆；超出的条目本轮扫不到）。 */
    const val MAX_ENTRIES = 120

    /** 送进请求的一个条目。 */
    data class ScanEntry(
        val entryId: String,
        /** 条目名（comment 优先，其次第一个 key）——只是给模型的语境，识别结果以模型给的为准。 */
        val name: String = "",
        val content: String = "",
    )

    /** 已存在的世界书角色（提示词里让模型按现在的条目内容更新它们）。 */
    data class KnownCharacter(val entryId: String, val name: String)

    /** 识别出的一个角色条目：完整档案草稿（模块转成 [WxNearbyPerson]）。 */
    data class ScannedCharacter(val entryId: String, val draft: WechatNearbyGenerator.Draft) {
        val name: String get() = draft.name
    }

    /** 一次扫描的解析结果：要 upsert 的角色 + 要删的 entryId。 */
    data class ScanResult(
        val characters: List<ScannedCharacter> = emptyList(),
        val removed: List<String> = emptyList(),
    )

    /**
     * 视野条目 id 集合的稳定哈希（V3 §3.2）：排序后拼接取 hash；空集合返回空串。
     * 多本书各算各的，记在各书的 [WxWorldBookScan.fingerprint] 里。
     */
    fun fingerprint(entryIds: Collection<String>): String =
        if (entryIds.isEmpty()) "" else entryIds.sorted().joinToString("\u0001").hashCode().toString(16)

    /**
     * 扫描请求的提示词（请求 1：只初始化还没出现过的世界书新人）：输出完整 v2 档案与 moments；
     * 附「用户/主角的设定条目不是附近的人，不要选」的排除句，以及三组「已初始化跳过」名单：
     *  - [initialized]：本书已有附近档案的角色（含转正者），不要再输出；
     *  - [skipContactNames]：已是联系人且已有附近档案的人，不要再输出；
     *  - [linkableContacts]：现有联系人但还没有附近档案，若对应条目是角色可照常输出，程序会关联。
     */
    fun buildPrompt(
        bookName: String,
        entries: List<ScanEntry>,
        initialized: List<KnownCharacter> = emptyList(),
        skipContactNames: List<String> = emptyList(),
        linkableContacts: List<String> = emptyList(),
    ): String = buildString {
        appendLine("下面是一本世界书《$bookName》的全部条目。请找出其中「精心创建的角色条目」——")
        appendLine("作者用心写的、有完整人设可以当角色扮演的那类条目（有名字、性格、经历、说话方式等），")
        appendLine("而不是普通的地名 / 物品 / 设定 / 组织 / 单句备忘。")
        appendLine("【条目】每行一条：entryId ｜ 名字 ｜ 正文")
        for (entry in entries.take(MAX_ENTRIES)) {
            appendLine("${entry.entryId} ｜ ${cleanCharacterName(entry.name).ifBlank { "（无名）" }} ｜ ${entry.content.take(ENTRY_CONTENT_CHARS)}")
        }
        appendLine("【输出要求】characters 里给出每个角色条目的 entryId（必须来自上面）与它的人物本名 name。")
        appendLine("name 必须是角色在设定里的真实姓名（如「林芝夏」），不是条目名、标签或注释——")
        appendLine("不要带上「/深度」、深 4、关键词、括号注记等内容，也不要带 / ｜ 等分隔符；")
        appendLine("找不到一个明确人名就不要列这个条目。")
        appendLine("用户/主角的设定条目不是附近的人，不要选。")
        if (initialized.isNotEmpty()) {
            appendLine("【已在附近的人里、本次不要输出的角色】（下面这些从本书早期版本提取过，已经有附近档案；")
            appendLine("不要再列进 characters；已从世界书删除的条目仍可在 removed 里列出 id）")
            initialized.forEach { appendLine("- ${it.entryId}｜${it.name}") }
        }
        if (skipContactNames.isNotEmpty()) {
            appendLine("【已是联系人且已在附近档案中、本次不要输出的人物】")
            skipContactNames.forEach { appendLine("- $it") }
        }
        if (linkableContacts.isNotEmpty()) {
            appendLine("【现有联系人（尚无附近档案）】以下人物已是联系人但还没有附近档案；")
            appendLine("若世界书里有对应的角色条目，照常输出完整档案，程序会把它关联到联系人：")
            linkableContacts.forEach { appendLine("- $it") }
        }
        appendLine("【输出】只输出一个 JSON 对象：")
        appendLine("{\"characters\":[{\"entryId\",\"name\",\"gender\",\"avatarPrompt\",")
        appendLine("\"profile\":{\"signature\",\"age\",\"identity\",\"appearance\",\"figure\",\"personality\",")
        appendLine("\"speechStyle\",\"catchphrase\",\"addressing\",\"replyRhythm\",\"textHabit\",\"relations\",\"relationToMe\",\"bio\",")
        appendLine("\"hidden\":{\"jobReal\",\"economy\",\"hobbies\",\"loveStatus\",\"schedule\",\"socialClass\",")
        appendLine("\"intent\",\"intentDetail\",\"secret\"}},")
        appendLine("\"moments\":[{\"text\",\"hoursAgo\",\"imagePrompt\",\"declare\",\"location\"}]}],")
        appendLine("\"removed\":[\"entryId\"]}")
        appendLine("profile 各字段的含义与陌生人批量生成协议相同；moments 每人 4~6 条、按时间倒序。")
    }

    /**
     * 解析扫描回复：entryId 必须在 [validEntryIds] 里且不在 [excludedEntryIds]（已初始化的世界书角色）；
     * [excludedNames]（用户昵称 / 正文主角 / 已有联系人且已有附近档案的名字）里的名字整条丢弃；
     * 解析后先按 name 去重（保留首个 entryId，同名条目不建两个人）。
     */
    fun parseReply(
        reply: String,
        validEntryIds: Set<String> = emptySet(),
        excludedNames: Set<String> = emptySet(),
        excludedEntryIds: Set<String> = emptySet(),
    ): ScanResult {
        val stripped = reply.replace(Regex("```(?:json)?", RegexOption.IGNORE_CASE), "").trim()
        val root = runCatching { Json.parseToJsonElement(stripped) }.getOrNull() ?: return ScanResult()
        val array: JsonArray = runCatching {
            when (root) {
                is JsonObject -> root["characters"]?.jsonArray
                is JsonArray -> root
                else -> null
            }
        }.getOrNull() ?: JsonArray(emptyList())
        val excluded = excludedNames.map(::normalizeName).toSet()
        val seenIds = mutableSetOf<String>()
        val seenNames = mutableSetOf<String>()
        val characters = mutableListOf<ScannedCharacter>()
        for (element in array) {
            val obj = runCatching { element.jsonObject }.getOrNull() ?: continue
            val entryId = obj["entryId"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (entryId.isEmpty() || entryId !in validEntryIds || entryId in excludedEntryIds || entryId in seenIds) continue
            val draft = WechatNearbyGenerator.draftFromJson(obj) ?: continue
            val name = normalizeName(draft.name)
            if (name in excluded || name in seenNames) continue
            seenIds += entryId
            seenNames += name
            characters += ScannedCharacter(entryId, draft)
        }
        val removed = mutableListOf<String>()
        runCatching { (root as? JsonObject)?.get("removed")?.jsonArray }.getOrNull()?.forEach { element ->
            val id = runCatching { element.jsonPrimitive.content.trim() }.getOrNull().orEmpty()
            if (id.isNotEmpty() && id in validEntryIds && id !in removed) removed += id
        }
        return ScanResult(characters, removed)
    }

    /**
     * 世界书条目名 / 模型给出的名字 → 人物本名：去掉条目常带的「/深度」「|关键词」「（注记）」等尾巴。
     * 例如「林芝夏/深度」→「林芝夏」。只切分隔符与括号注记，保留中文名里的「·」（如「艾米莉·王」）。
     */
    fun cleanCharacterName(raw: String): String {
        var s = raw.trim().trim('"', '“', '”', ' ')
        if (s.isEmpty()) return ""
        // 整个名字被括号 / 书名号包起来时先剥壳（如「【林芝夏】」），保留后面的注记待下面切掉。
        val pairs = listOf('【' to '】', '[' to ']', '《' to '》', '「' to '」', '（' to '）', '(' to ')')
        for ((open, close) in pairs) {
            if (s.startsWith(open)) {
                val end = s.indexOf(close)
                if (end > 0) {
                    val inner = s.substring(1, end).trim()
                    if (inner.isNotEmpty()) s = inner + s.substring(end + 1)
                }
            }
        }
        val cut = s.indexOfAny(charArrayOf('/', '／', '|', '｜', '（', '(', '【', '['))
        if (cut >= 0) s = s.substring(0, cut)
        return s.trim().trim('【', '】', '[', ']', '《', '》', '「', '」', '"', '“', '”', ' ').trim()
    }

    /** 合格的角色名：非空、不含 `{{…}}` 宏占位（{{user}} / {{char}} 条目不是附近的人）。 */
    internal fun isPersonName(name: String): Boolean =
        name.isNotBlank() && !name.contains("{{") && !name.contains("}}")

    internal fun normalizeName(name: String): String = name.trim().replace(Regex("\\s+"), "")
}