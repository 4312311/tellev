package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WechatPromptKitTest {

    private fun contact(id: String, nickname: String) = WxContact(
        id = id, nickname = nickname, remark = "", gender = WX_GENDER_UNKNOWN,
        relation = "", persona = "", avatarPath = "", characterId = "",
    )

    private fun data(nickname: String = "阿测", contacts: List<WxContact> = emptyList()) = WechatData(
        userInfo = WxUserInfo(nickname = nickname),
        contacts = contacts,
    )

    private fun singleChat(contactId: String, messages: List<WxMessage> = emptyList()) = WxChat(
        id = "c1", type = WX_CHAT_SINGLE, contactId = contactId, messages = messages,
    )

    @Test fun `macros expand and unknown names become empty`() {
        val out = WechatPromptKit.expandMacros("{{user}} 与 {{chatName}} 于 {{unknown}}", mapOf("user" to "阿测", "chatName" to "林雨"))
        assertEquals("阿测 与 林雨 于 ", out)
    }

    @Test fun `chat system prompt carries sections and persona`() {
        val contact = contact("p1", "林雨").copy(relation = "同学", gender = WX_GENDER_FEMALE, persona = "文静")
        val settings = WechatSettings(jailbreakPrompt = "破限内容 {{user}}")
        val prompt = WechatPromptKit.buildChatSystemPrompt(
            settings = settings,
            data = data(contacts = listOf(contact)),
            chat = singleChat("p1"),
            worldText = "世界书条目",
            storyContext = "第10楼剧情",
            characterContext = "角色卡描述",
            nowMillis = 1_760_000_000_000L,
        )
        assertTrue(prompt.contains("破限内容 阿测"))
        assertTrue(prompt.contains("【基本信息】"))
        assertTrue(prompt.contains("用户昵称：阿测"))
        assertTrue(prompt.contains("【世界设定】\n世界书条目"))
        assertTrue(prompt.contains("【最近剧情】\n第10楼剧情"))
        assertTrue(prompt.contains("【剧情背景】\n角色卡描述"))
        assertTrue(prompt.contains("【你扮演的对象】"))
        assertTrue(prompt.contains("林雨"))
        assertFalse(prompt.contains("群成员名单："))
    }

    @Test fun `group prompt lists members`() {
        val chat = WxChat(
            id = "g1", type = WX_CHAT_GROUP, groupName = "测试群",
            memberIds = listOf("p1", "p2"),
        )
        val prompt = WechatPromptKit.buildChatSystemPrompt(
            settings = WechatSettings(),
            data = data(contacts = listOf(contact("p1", "林雨"), contact("p2", "陈阳"))),
            chat = chat,
            worldText = "", storyContext = "", characterContext = "",
            nowMillis = 1L,
        )
        assertTrue(prompt.contains("群成员名单：林雨、陈阳"))
    }

    @Test fun `history prefixes group and own messages only`() {
        val messages = listOf(
            WxMessage(id = "m1", senderId = WX_ME, type = WX_MSG_TEXT, text = "我说的"),
            WxMessage(id = "m2", senderId = "p1", senderName = "", type = WX_MSG_TEXT, text = "对方说的"),
            WxMessage(id = "m3", senderId = "p1", type = WX_MSG_IMAGE, text = "", mediaStatus = WX_MEDIA_DONE),
        )
        val single = singleChat("p1", messages)
        val singleLines = WechatPromptKit.formatHistory(data(contacts = listOf(contact("p1", "林雨"))), single, 40).lines()
        // Single chat peer lines carry no prefix; my lines do.
        assertEquals("阿测: 我说的", singleLines[0])
        assertEquals("对方说的", singleLines[1])
        assertEquals("[图片]", singleLines[2])

        val group = WxChat(id = "g", type = WX_CHAT_GROUP, groupName = "群", memberIds = listOf("p1"), messages = messages)
        val groupLines = WechatPromptKit.formatHistory(data(contacts = listOf(contact("p1", "林雨"))), group, 40).lines()
        assertEquals("林雨: 对方说的", groupLines[1])
    }

    @Test fun `latest user messages stop at the last AI reply`() {
        val messages = listOf(
            WxMessage(id = "m1", senderId = WX_ME, type = WX_MSG_TEXT, text = "早"),
            WxMessage(id = "m2", senderId = "p1", type = WX_MSG_TEXT, text = "早呀", fromAi = true),
            WxMessage(id = "m3", senderId = WX_ME, type = WX_MSG_TEXT, text = "吃了吗"),
            WxMessage(id = "m4", senderId = WX_ME, type = WX_MSG_TEXT, text = "在吗"),
        )
        val latest = WechatPromptKit.latestUserMessages(singleChat("p1", messages))
        assertEquals(listOf("吃了吗", "在吗"), latest.map { it.text })
    }

    @Test fun `contact prompt carries count hint and existing names`() {
        val prompt = WechatPromptKit.buildContactSystemPrompt(
            settings = WechatSettings(),
            count = 3,
            hint = "要同事",
            storyContext = "剧情",
            characterContext = "",
            existingNames = listOf("林雨"),
            nowMillis = 1L,
        )
        assertTrue(prompt.contains("共输出 3 行"))
        assertTrue(prompt.contains("【要求】\n要同事"))
        assertTrue(prompt.contains("【已有联系人（不要重复）】\n林雨"))
        assertTrue(prompt.contains("【最近剧情】\n剧情"))
        assertFalse(prompt.contains("【剧情背景】"))
    }
}
