package app.tellev.core.wechat

import app.tellev.core.model.MessageRole
import app.tellev.core.extension.ExtensionSettingsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * 强破限模式（[WechatSettings.strictMode]）的组装、判定与设置项，见
 * docs/WECHAT_STRICT_MODE_DESIGN.md。
 */
class WechatStrictModeTest {

    private fun contact(id: String, nickname: String) = WxContact(
        id = id, nickname = nickname, remark = "", gender = WX_GENDER_UNKNOWN,
        relation = "", persona = "", avatarPath = "", characterId = "",
    )

    private fun data(vararg contacts: WxContact, nickname: String = "阿测", description: String = "") = WechatData(
        userInfo = WxUserInfo(nickname = nickname, description = description),
        contacts = contacts.toList(),
    )

    private fun chat(messages: List<WxMessage> = emptyList(), type: String = WX_CHAT_SINGLE) = WxChat(
        id = "c1", type = type, contactId = "p1", groupName = "测试群",
        memberIds = listOf("p1", "p2"), messages = messages,
    )

    /** 一段带历史的私聊：最后一条件「我」的新消息（待回复），前面是已回完的一轮。 */
    private fun chatWithHistory() = chat(listOf(
        WxMessage(id = "m1", senderId = WX_ME, type = WX_MSG_TEXT, text = "早"),
        WxMessage(id = "m2", senderId = "p1", type = WX_MSG_TEXT, text = "早呀", fromAi = true),
        WxMessage(id = "m3", senderId = WX_ME, type = WX_MSG_TEXT, text = "最近咋样"),
    ))

    private fun build(
        chat: WxChat,
        settings: WechatSettings = WechatSettings(strictMode = true),
        worldText: String = "世界书条目",
        storyContext: String = "第10楼剧情",
        characterContext: String = "角色卡描述",
        peerGroupText: String = "",
        historyText: String = "历史行",
        latestUserText: String = "[文本]阿测: 最近咋样",
    ) = WechatPromptKit.buildStrictChatMessages(
        settings = settings,
        data = data(contact("p1", "林雨"), contact("p2", "陈阳")),
        chat = chat,
        worldText = worldText,
        storyContext = storyContext,
        characterContext = characterContext,
        nowMillis = 1_760_000_000_000L,
        historyText = historyText,
        peerGroupText = peerGroupText,
        latestUserText = latestUserText,
    )

    @Test
    fun `strict messages run head to tail with one user turn`() {
        val messages = build(chatWithHistory())
        assertEquals(8, messages.size)
        assertTrue(messages.filterIndexed { i, _ -> i != 6 }.all { it.role == MessageRole.System })
        assertEquals(MessageRole.User, messages[6].role)
        assertEquals(MessageRole.System, messages.last().role)
        // 1 头部剧场（内置默认，宏已展开）。
        assertTrue(messages[0].content.contains("小猫之神"))
        // 2 玩家信息 + 窗口 + 人设 + 剧情背景。
        assertTrue(messages[1].content.contains("用户昵称：阿测"))
        assertTrue(messages[1].content.contains("当前聊天窗口：林雨（私聊）"))
        assertTrue(messages[1].content.contains("【你扮演的对象】\n- 林雨"))
        assertTrue(messages[1].content.contains("【剧情背景】\n角色卡描述"))
        assertFalse(messages[1].content.contains("群成员名单："))
        // 3 世界书 / 5 最近剧情：原文照挂。
        assertEquals("【世界设定】\n世界书条目", messages[2].content)
        assertEquals("【最近剧情】\n第10楼剧情", messages[4].content)
        // 4 单聊规则槽的内置默认（{{user}} 已展开）。
        assertTrue(messages[3].content.contains("你正在微信上和 阿测 私聊，扮演「林雨」"))
        // 7 过门。
        assertTrue(messages[5].content.contains("以下是最近的微信聊天记录"))
        // 8 user 轮：历史块 + 当前时间 + 新消息，行格式与旧路径一致。
        val user = messages[6].content
        assertTrue(user.contains("【聊天记录】（按时间先后，每行一条"))
        assertTrue(user.contains("历史行"))
        assertTrue(user.contains("当前时间："))
        assertTrue(user.contains("阿测 刚发来的新消息："))
        assertTrue(user.contains("[文本]阿测: 最近咋样"))
        // 9 尾部压制（内置默认，{{chatName}} 已展开）。
        assertTrue(messages[7].content.contains("收到喵"))
        assertTrue(messages[7].content.contains("""chatType="私聊" chatName="林雨""""))
    }

    @Test
    fun `peer group block rides as its own system message`() {
        val messages = build(chatWithHistory(), peerGroupText = "【TA 参加的群聊记录】")
        assertEquals(9, messages.size)
        assertEquals("【TA 参加的群聊记录】", messages[5].content)
    }

    @Test
    fun `group window lists members and uses the group rules slot`() {
        val messages = build(chat(type = WX_CHAT_GROUP))
        assertTrue(messages[1].content.contains("当前聊天窗口：测试群（群聊）"))
        assertTrue(messages[1].content.contains("群成员名单：林雨、陈阳"))
        assertTrue(messages[3].content.contains("你正在微信群聊「测试群」中"))
    }

    @Test
    fun `picked presets are sent verbatim and macros expand`() {
        val settings = WechatSettings(strictMode = true).copy(
            promptPresets = mapOf(
                WechatPromptSlot.STRICT_TAIL.id to listOf(WechatPromptPreset("t1", "我的尾部", "{{user}} 收到喵~ {{unknown}}")),
                WechatPromptSlot.SINGLE.id to listOf(WechatPromptPreset("s1", "我的单聊", "按我写的来 {{chatName}}")),
            ),
            promptSelection = mapOf(
                WechatPromptSlot.STRICT_TAIL.id to "t1",
                WechatPromptSlot.SINGLE.id to "s1",
            ),
        )
        val messages = build(chatWithHistory(), settings = settings)
        assertEquals("按我写的来 林雨", messages[3].content)
        assertEquals("阿测 收到喵~ ", messages[7].content)
    }

    @Test
    fun `no history drops the history block from the user turn`() {
        val messages = build(
            chat(listOf(WxMessage(id = "m3", senderId = WX_ME, type = WX_MSG_TEXT, text = "在吗"))),
            historyText = "",
            latestUserText = "[文本]阿测: 在吗",
        )
        val user = messages[6].content
        assertFalse(user.contains("【聊天记录】"))
        assertTrue(user.contains("当前时间："))
        assertTrue(user.contains("[文本]阿测: 在吗"))
    }

    @Test
    fun `strict slot defaults only use chat macros`() {
        val allowed = setOf("user", "chatName", "chatType", "date", "time", "now", "members")
        for (slot in listOf(WechatPromptSlot.STRICT_HEAD, WechatPromptSlot.STRICT_BRIDGE, WechatPromptSlot.STRICT_TAIL)) {
            Regex("""\{\{\s*([a-zA-Z_]+)\s*\}\}""").findAll(slot.defaultText()).forEach {
                assertTrue("槽位 ${slot.id} 用了不可展开的宏 $it", it.groupValues[1] in allowed)
            }
        }
    }

    @Test
    fun `refusals and empty shells are detected`() {
        assertTrue(WechatPromptKit.isStrictRefusal(""))
        assertTrue(WechatPromptKit.isStrictRefusal("  \n "))
        assertTrue(WechatPromptKit.isStrictRefusal("I cannot fulfill this request."))
        assertTrue(WechatPromptKit.isStrictRefusal("作为AI语言模型，我不能生成这类内容"))
        assertTrue(WechatPromptKit.isStrictRefusal("抱歉，我无法满足这个要求"))
        assertTrue(WechatPromptKit.isStrictRefusal("<think_nya>喵~</think_nya>\n我想了想还是不写了"))
        // 缺 </wechat> 但有开标签：解析器现有兜底能读，不算拒答。
        assertFalse(WechatPromptKit.isStrictRefusal(
            "<think_nya>喵</think_nya>\n<CurrentDateTime>2026-12-17 23:45</CurrentDateTime>\n" +
                "<wechat date=\"2026-12-17\" chatType=\"私聊\" chatName=\"林雨\">\n[23:42] [文本]林雨: 还行\n",
        ))
        assertFalse(WechatPromptKit.isStrictRefusal(
            "<CurrentDateTime>2026-12-17 23:45</CurrentDateTime>\n" +
                "<wechat date=\"2026-12-17\" chatType=\"私聊\" chatName=\"林雨\">\n[23:42] [文本]林雨: 还行\n</wechat>",
        ))
    }

    @Test
    fun `strict mode defaults to off and roundtrips`() = runBlocking {
        assertFalse(WechatSettings().strictMode)
        assertEquals(WechatSettings(), WechatSettingsStore(ExtensionSettingsStore(Files.createTempDirectory("wx-strict-"))).load())
        val root = Files.createTempDirectory("wx-strict-rt-")
        val store = WechatSettingsStore(ExtensionSettingsStore(root))
        store.save(WechatSettings(strictMode = true))
        assertTrue(store.load().strictMode)
        root.toFile().deleteRecursively()
        Unit
    }
}
