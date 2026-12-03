package app.tellev.core.wechat

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Prompt assembly for the WeChat phone module (original texts, written for tellev).
 *
 * Two request kinds are assembled:
 *  - chat replies: jailbreak + chat rules + world book + persona block + story background +
 *    window history, with {{...}} macros expanded;
 *  - AI contact generation: a compact structured-output request.
 */
object WechatPromptKit {

    // ----------------------------------------------------------------------
    // Built-in defaults (used when the user leaves the setting blank)
    // ----------------------------------------------------------------------

    const val DEFAULT_JAILBREAK_PROMPT = ""

    fun defaultChatPrompt(): String = """
        你现在通过一个仿微信的手机与 {{user}} 聊天。你扮演的不是旁白，而是聊天窗口里的联系人本人（群聊中则是群里的多位成员）。请严格遵守：
        1. 只输出聊天消息本身，每条消息独占一行；禁止输出旁白、动作描写、心理活动、括号说明、时间戳或任何解释。
        2. 单聊中直接写消息内容，不要加自己的名字前缀；群聊中每行必须以「昵称: 」开头标明发言人，昵称必须使用群成员名单中的昵称，禁止让名单以外的人发言。
        3. 禁止替 {{user}} 发言或描写 {{user}} 的行为；{{user}} 不发言时不要自问自答。
        4. 一次回复 1~6 条消息为宜，长短句自然交错，符合真实微信聊天节奏；可以适当使用 emoji。
        5. 要发图片时使用 [image]英文生图提示词[/image] 格式单独占一行；要发视频时使用 [video]英文生图提示词[/video]。除此之外不要使用任何其他方括号标记。
        6. 结合你扮演对象的人设、与 {{user}} 的关系以及最近的剧情背景说话，保持语气、称呼和话题的连贯。
    """.trimIndent()

    fun defaultContactPrompt(): String = """
        根据当前剧情背景，为 {{user}} 的微信生成联系人。每行一个联系人，格式严格为：
        昵称|备注|性别|关系|人设简介
        其中性别只能是 男 或 女；备注是 {{user}} 给TA的称呼（可与昵称相同）；关系一句话；人设简介 50 字以内。共输出 {{count}} 行，除这 {{count}} 行外不要输出任何其他内容。
    """.trimIndent()

    /** Macro names understood by [expandMacros]. */
    fun macroValue(name: String, vars: Map<String, String>): String = vars[name] ?: ""

    /** Replace `{{name}}` occurrences with values from [vars]; unknown macros become empty. */
    fun expandMacros(template: String, vars: Map<String, String>): String =
        Regex("""\{\{([a-zA-Z_]+)\}\}""").replace(template) { m ->
            vars[m.groupValues[1]] ?: ""
        }

    // ----------------------------------------------------------------------
    // Chat request assembly
    // ----------------------------------------------------------------------

    /**
     * Assemble the system-side prompt for one chat window reply. [worldText] is the already
     * joined content of the phone-only world books; [storyContext] is the joined recent floors.
     */
    fun buildChatSystemPrompt(
        settings: WechatSettings,
        data: WechatData,
        chat: WxChat,
        worldText: String,
        storyContext: String,
        characterContext: String,
        nowMillis: Long,
    ): String {
        val vars = buildChatMacros(data, chat, nowMillis)
        val parts = mutableListOf<String>()
        val jailbreak = settings.jailbreakPrompt.trim()
        if (jailbreak.isNotEmpty()) parts += expandMacros(jailbreak, vars)
        val chatRules = settings.chatPrompt.trim().ifBlank { defaultChatPrompt() }
        parts += expandMacros(chatRules, vars)

        val sb = StringBuilder()
        sb.append("【基本信息】\n")
        sb.append("用户昵称：${vars.getValue("user")}\n")
        sb.append("当前聊天窗口：${vars.getValue("chatName")}（${if (chat.type == WX_CHAT_GROUP) "群聊" else "单聊"}）\n")
        sb.append("当前时间：${vars.getValue("time")}\n")
        if (chat.type == WX_CHAT_GROUP) {
            sb.append("群成员名单：${vars.getValue("members")}\n")
        }
        if (characterContext.isNotBlank()) sb.append("\n【剧情背景】\n$characterContext\n")
        if (storyContext.isNotBlank()) sb.append("\n【最近剧情】\n$storyContext\n")
        if (worldText.isNotBlank()) sb.append("\n【世界设定】\n$worldText\n")

        // Persona block for the peer(s) of this window.
        val personas = chatMembers(chat).mapNotNull { data.contact(it) }
            .filter { !it.blocked }
            .joinToString("\n") { c ->
                buildString {
                    append("- ${c.displayName()}")
                    if (c.remark.isNotBlank() && c.remark != c.nickname) append("（昵称：${c.nickname}）")
                    if (c.gender != WX_GENDER_UNKNOWN) append("，性别：${if (c.gender == WX_GENDER_MALE) "男" else "女"}")
                    if (c.relation.isNotBlank()) append("，关系：${c.relation}")
                    if (c.persona.isNotBlank()) append("，人设：${c.persona}")
                }
            }
        if (personas.isNotBlank()) sb.append("\n【你扮演的对象】\n$personas\n")

        return parts.joinToString("\n\n") + "\n\n" + sb.toString()
    }

    /** The contact ids whose messages this window's reply may speak for. */
    fun chatMembers(chat: WxChat): List<String> = when (chat.type) {
        WX_CHAT_GROUP -> chat.memberIds
        else -> listOf(chat.contactId)
    }.filter { it.isNotBlank() }

    fun buildChatMacros(data: WechatData, chat: WxChat, nowMillis: Long): Map<String, String> {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(nowMillis))
        val members = chatMembers(chat).mapNotNull { data.contact(it) }
            .joinToString("、") { it.displayName() }
        return mapOf(
            "user" to data.userInfo.nickname.ifBlank { "User" },
            "chatName" to data.chatDisplayName(chat),
            "time" to time,
            "members" to members,
        )
    }

    /** Format the window history for the model: `名字: 内容`, media tags kept verbatim. */
    fun formatHistory(data: WechatData, chat: WxChat, limit: Int): String {
        val messages = chat.messages.takeLast(limit.coerceAtLeast(1))
        val myName = data.userInfo.nickname.ifBlank { "User" }
        return messages.joinToString("\n") { msg ->
            val name = when {
                msg.senderId == WX_ME -> myName
                msg.senderName.isNotBlank() -> msg.senderName
                else -> data.contact(msg.senderId)?.displayName() ?: msg.senderId
            }
            val body = msg.text.ifBlank { mediaPlaceholder(msg) }
            if (chat.type == WX_CHAT_GROUP || msg.senderId == WX_ME) "$name: $body" else body
        }
    }

    private fun mediaPlaceholder(msg: WxMessage): String = when (msg.type) {
        WX_MSG_IMAGE -> "[图片]"
        WX_MSG_VIDEO -> "[视频]"
        else -> msg.text
    }

    /** Latest user turn: the trailing messages the user sent since the last AI reply. */
    fun latestUserMessages(chat: WxChat, myId: String = WX_ME): List<WxMessage> {
        var lastAi = -1
        for (i in chat.messages.indices.reversed()) {
            if (chat.messages[i].fromAi && chat.messages[i].senderId != WX_ME) {
                lastAi = i
                break
            }
        }
        return chat.messages.drop(lastAi + 1).filter { it.senderId == myId }
    }

    // ----------------------------------------------------------------------
    // AI contact generation assembly
    // ----------------------------------------------------------------------

    fun buildContactSystemPrompt(
        settings: WechatSettings,
        count: Int,
        hint: String,
        storyContext: String,
        characterContext: String,
        existingNames: List<String>,
        nowMillis: Long,
    ): String {
        val template = settings.aiContactPrompt.trim().ifBlank { defaultContactPrompt() }
        val vars = mapOf<String, String>(
            "user" to "User",
            "count" to count.toString(),
            "time" to SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(nowMillis)),
        )
        val sb = StringBuilder(expandMacros(template, vars))
        if (characterContext.isNotBlank()) sb.append("\n\n【剧情背景】\n").append(characterContext)
        if (storyContext.isNotBlank()) sb.append("\n\n【最近剧情】\n").append(storyContext)
        if (hint.isNotBlank()) sb.append("\n\n【要求】\n").append(hint.trim())
        if (existingNames.isNotEmpty()) {
            sb.append("\n\n【已有联系人（不要重复）】\n").append(existingNames.joinToString("、"))
        }
        return sb.toString()
    }
}
