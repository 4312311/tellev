package app.tellev.core.wechat

/**
 * Parsers for the phone module's own output formats (original design).
 *
 * Chat replies: one message per line, optional `昵称: ` prefix (group attribution), media tags
 * inline. Contact generation: `昵称|备注|性别|关系|人设简介` rows separated by pipes.
 * Everything is tolerant: malformed lines are dropped rather than crashing the send flow.
 */
object WechatReplyParser {

    data class ParsedLine(val sender: String?, val text: String)

    /** Leading speaker prefix, e.g. `小明: 你好` / `小明：你好`. */
    private val SENDER_PREFIX = Regex("""^([^:：\n]{1,24})[:：]\s*""")

    /**
     * Split a model reply into message lines. Blank lines, markdown fences and pure-decoration
     * lines are dropped; a `名字: ` prefix is preserved in [ParsedLine.sender] (single chats
     * ignore it, group chats match it against the member list).
     */
    fun parseLines(reply: String): List<ParsedLine> {
        if (reply.isBlank()) return emptyList()
        val out = mutableListOf<ParsedLine>()
        for (raw in reply.lines()) {
            var line = raw.trim()
            if (line.isEmpty()) continue
            if (line.length >= 2 && (line.startsWith("```") || line.startsWith("---"))) continue
            // Strip wrapping markdown bold/quotes the model may add.
            line = line.trim('*', '"', '“', '”', '`').trim()
            if (line.isEmpty()) continue
            var sender: String? = null
            val m = SENDER_PREFIX.find(line)
            if (m != null) {
                sender = m.groupValues[1].trim()
                line = line.substring(m.range.last + 1).trim()
            }
            if (line.isEmpty()) continue
            out += ParsedLine(sender, line)
        }
        return out
    }

    data class ParsedContact(
        val nickname: String,
        val remark: String,
        val gender: String,
        val relation: String,
        val persona: String,
    )

    /**
     * Parse the AI contact generation reply: one `昵称|备注|性别|关系|人设` row per line
     * (full-width ｜ also accepted; missing trailing fields default to empty). Rows without a
     * nickname are dropped.
     */
    fun parseContacts(reply: String): List<ParsedContact> {
        val out = mutableListOf<ParsedContact>()
        for (raw in reply.lines()) {
            val line = raw.trim().trim('*', '`').trim()
            if (line.isEmpty()) continue
            if (line.contains("【") || line.startsWith("#") || line.startsWith("```")) continue
            // Drop lines the parser cannot read (often the model's preamble sentence).
            if (!line.contains('|') && !line.contains('｜')) continue
            val fields = line.split('|', '｜').map { it.trim() }
            val nickname = fields.getOrNull(0).orEmpty()
            if (nickname.isEmpty()) continue
            out += ParsedContact(
                nickname = nickname,
                remark = fields.getOrNull(1).orEmpty().removeOptionalMarker(),
                gender = normalizeGender(fields.getOrNull(2).orEmpty()),
                relation = fields.getOrNull(3).orEmpty().removeOptionalMarker(),
                persona = fields.getOrNull(4).orEmpty().removeOptionalMarker(),
            )
        }
        return out.distinctBy { it.nickname }
    }

    private fun normalizeGender(value: String): String {
        val v = value.trim().lowercase()
        return when {
            v.startsWith("男") || v == "male" || v == "m" -> WX_GENDER_MALE
            v.startsWith("女") || v == "female" || v == "f" -> WX_GENDER_FEMALE
            else -> WX_GENDER_UNKNOWN
        }
    }
}

/** Marker suffixes like （无） / (none) become blank fields. */
private fun String.removeOptionalMarker(): String {
    val t = trim()
    if (t.isEmpty()) return ""
    val stripped = t.removeSurrounding("（", "）").removeSurrounding("(", ")").trim()
    return when (stripped.lowercase()) {
        "", "无", "没有", "暂无", "none", "null", "-", "—" -> ""
        else -> stripped
    }
}
