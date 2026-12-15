package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WechatContactMergeTest {

    private fun manual(id: String, nickname: String) = WxContact(id = id, nickname = nickname, source = "manual")

    private fun ai(id: String, nickname: String, persona: String = "") =
        WxContact(id = id, nickname = nickname, persona = persona, source = "ai")

    @Test fun `a manual contact and its chat survive a first generation`() {
        // The emulator scenario: one hand-made contact with a long chat, then the first
        // AI generation. Nothing that was there may disappear.
        val current = WechatData(
            userInfo = WxUserInfo(nickname = "zyy"),
            contacts = listOf(manual("wxc-1", "Lin")),
            chats = listOf(WxChat(id = "c1", type = WX_CHAT_SINGLE, contactId = "wxc-1", messages = listOf(
                WxMessage(id = "m1", senderId = WX_ME, type = WX_MSG_TEXT, text = "sorry"),
            ))),
        )
        val merged = WechatContactMerge.mergeAiContacts(current, listOf(ai("wxa-林芝夏", "林芝夏"), ai("wxa-江棠", "江棠")))

        assertEquals(listOf("wxc-1", "wxa-林芝夏", "wxa-江棠"), merged.contacts.map { it.id })
        assertEquals("zyy", merged.userInfo.nickname)
        assertEquals(current.chats, merged.chats)
    }

    @Test fun `regenerating refreshes the same ai contact in place and keeps the rest`() {
        val old = ai("wxa-江棠", "江棠").copy(
            avatarPath = "user/avatars/jt.png",
            avatarPrompt = "1girl, painter",
            avatarOriginalPath = "user/avatars/avai-jt.png",
            blocked = true,
        )
        val current = WechatData(
            contacts = listOf(ai("wxa-林芝夏", "林芝夏"), old),
            chats = listOf(
                WxChat(id = "c1", type = WX_CHAT_SINGLE, contactId = "wxa-林芝夏"),
                WxChat(id = "c2", type = WX_CHAT_SINGLE, contactId = "wxa-江棠"),
                WxChat(id = "g1", type = WX_CHAT_GROUP, groupName = "群", memberIds = listOf("wxa-林芝夏", "wxa-江棠")),
            ),
        )
        val merged = WechatContactMerge.mergeAiContacts(current, listOf(ai("wxa-江棠", "江棠", persona = "邻居阿姨")))

        // Only 江棠 is generated again: same id and position, new persona, user edits kept.
        assertEquals(listOf("wxa-林芝夏", "wxa-江棠"), merged.contacts.map { it.id })
        assertEquals("邻居阿姨", merged.contacts[1].persona)
        assertEquals("user/avatars/jt.png", merged.contacts[1].avatarPath)
        // 用户改过的头像提示词和 AI 原图不属于重生成要刷新的字段，原样保留。
        assertEquals("1girl, painter", merged.contacts[1].avatarPrompt)
        assertEquals("user/avatars/avai-jt.png", merged.contacts[1].avatarOriginalPath)
        assertTrue(merged.contacts[1].blocked)
        assertEquals("ai", merged.contacts[1].source)
        // 林芝夏 这轮没被生成，但只增不删：联系人和它的单聊都原样保留。
        assertEquals(listOf("c1", "c2", "g1"), merged.chats.map { it.id })
    }

    @Test fun `a later generation adds the contacts it newly sees without dropping the old ones`() {
        // Keyword-triggered world books reveal the cast gradually: the phone starts with one
        // contact, the story moves on and the second generation only names the new character.
        val current = WechatData(
            contacts = listOf(ai("wxa-林芝夏", "林芝夏")),
            chats = listOf(WxChat(id = "c1", type = WX_CHAT_SINGLE, contactId = "wxa-林芝夏")),
        )
        val merged = WechatContactMerge.mergeAiContacts(current, listOf(ai("wxa-江棠", "江棠")))

        assertEquals(listOf("wxa-林芝夏", "wxa-江棠"), merged.contacts.map { it.id })
        assertEquals(listOf("c1"), merged.chats.map { it.id })
    }

    @Test fun `manual contacts win by name and blank names are dropped`() {
        val current = WechatData(contacts = listOf(manual("wxc-1", "林芝夏")))
        val merged = WechatContactMerge.mergeAiContacts(
            current,
            listOf(ai("wxa-林芝夏", "林芝夏"), ai("wxa- ", "  "), ai("wxa-江棠", "江棠")),
        )
        assertEquals(listOf("wxc-1", "wxa-江棠"), merged.contacts.map { it.id })
    }

    @Test fun `an empty generation changes nothing`() {
        val current = WechatData(contacts = listOf(manual("wxc-1", "Lin"), ai("wxa-江棠", "江棠")))
        val merged = WechatContactMerge.mergeAiContacts(current, emptyList())
        assertEquals(listOf("wxc-1", "wxa-江棠"), merged.contacts.map { it.id })
    }

    @Test fun `an ai contact is identified by its nickname unless that is the user's own id`() {
        assertEquals("林芝夏", WechatContactMerge.aiContactId(" 林芝夏 "))
        // `me` marks the user's own bubbles; a contact must never share it.
        assertEquals("wxa-me", WechatContactMerge.aiContactId("me"))

        val current = WechatData(
            contacts = listOf(ai("江棠", "江棠")),
            chats = listOf(WxChat(id = "c2", type = WX_CHAT_SINGLE, contactId = "江棠")),
        )
        val merged = WechatContactMerge.mergeAiContacts(
            current,
            listOf(ai(WechatContactMerge.aiContactId("江棠"), "江棠")),
        )
        assertEquals(listOf("江棠"), merged.contacts.map { it.id })
        assertEquals(listOf("c2"), merged.chats.map { it.id })
    }
}
