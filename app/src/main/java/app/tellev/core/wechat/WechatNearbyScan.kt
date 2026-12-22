package app.tellev.core.wechat

import app.tellev.core.model.WorldBook
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 世界书全量扫描（找第 2 类「精心创建的角色」，M4，纯函数，JVM 可测；设计纪要 §3）：
 * 平时只注入活动条目、这些角色进不了联系人；临时把整本书的条目（id + 正文截断）发给 AI，
 * 识别出哪些条目是角色，存一条引用（bookId + entryId）——档案显示时实时读条目内容，
 * 条目被改跟着变，永不消失。不写用户的世界书数据本身。
 */
internal object WechatNearbyScan {

    /** 单个条目正文送进请求时的截断长度（识别用不到全文）。 */
    const val ENTRY_CONTENT_CHARS = 400

    /** 一次请求最多送多少条（防条目爆炸把请求撑爆；超出的条目本轮扫不到）。 */
    const val MAX_ENTRIES = 80

    /** 送进请求的一个条目。 */
    data class ScanEntry(
        val entryId: String,
        /** 条目名（comment 优先，其次第一个 key）——只是给模型的语境，识别结果以模型给的为准。 */
        val name: String = "",
        val content: String = "",
    )

    /** 识别出的一个角色条目。 */
    data class ScannedCharacter(val entryId: String, val name: String)

    /**
     * 是否需要（自动）重扫：没扫过、或条目数与上次扫描时对不上（世界书改过）。
     * 扫过但一个角色都没找出来不算过期——条目没变就不必再花一次调用。
     */
    fun needsRescan(scan: WxWorldBookScan?, book: WorldBook): Boolean =
        scan == null || scan.entryCount != book.entries.size

    /** 扫描请求的提示词。 */
    fun buildPrompt(bookName: String, entries: List<ScanEntry>): String = buildString {
        appendLine("下面是一本世界书《$bookName》的全部条目。请找出其中「精心创建的角色条目」——")
        appendLine("作者用心写的、有完整人设可以当角色扮演的那类条目（有名字、性格、经历、说话方式等），")
        appendLine("而不是普通的地名 / 物品 / 设定 / 组织 / 单句备忘。")
        appendLine("【条目】每行一条：entryId ｜ 名字 ｜ 正文")
        for (entry in entries.take(MAX_ENTRIES)) {
            appendLine("${entry.entryId} ｜ ${entry.name.ifBlank { "（无名）" }} ｜ ${entry.content.take(ENTRY_CONTENT_CHARS)}")
        }
        appendLine("【输出要求】characters 里给出每个角色条目的 entryId（必须来自上面）与它的名字 name。")
        appendLine("只输出 JSON：{\"characters\":[{\"entryId\",\"name\"}]}")
    }

    /**
     * 解析扫描回复：entryId 不在 [validEntryIds] 里、或空名 / 重复的丢弃（重名条目各算各的，
     * 只按 entryId 去重）。兼容裸数组回复。名字带宏占位（`{{user}}` / `{{char}}` 等）的
     * 条目不是角色（是用户 / 主角占位），整条丢弃。
     */
    fun parseReply(reply: String, validEntryIds: Set<String> = emptySet()): List<ScannedCharacter> {
        val stripped = reply.replace(Regex("```(?:json)?", RegexOption.IGNORE_CASE), "").trim()
        val array: JsonArray = runCatching {
            val root = Json.parseToJsonElement(stripped)
            if (root is JsonObject) root["characters"]?.jsonArray else root.jsonArray
        }.getOrNull() ?: return emptyList()
        val seen = mutableSetOf<String>()
        val result = mutableListOf<ScannedCharacter>()
        for (element in array) {
            val obj = runCatching { element.jsonObject }.getOrNull() ?: continue
            val entryId = obj["entryId"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (entryId.isEmpty() || entryId !in validEntryIds || entryId in seen) continue
            val name = obj["name"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (!isPersonName(name)) continue
            seen += entryId
            result += ScannedCharacter(entryId, name)
        }
        return result
    }

    /** 合格的角色名：非空、不含 `{{…}}` 宏占位（{{user}} / {{char}} 条目不是附近的人）。 */
    internal fun isPersonName(name: String): Boolean =
        name.isNotBlank() && !name.contains("{{") && !name.contains("}}")
}
