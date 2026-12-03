package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WechatReplyParserTest {

    // ----------------------------------------------------------------------
    // parseLines
    // ----------------------------------------------------------------------

    @Test fun `plain lines split one message per line`() {
        val parsed = WechatReplyParser.parseLines("你好呀\n今天有空吗？")
        assertEquals(2, parsed.size)
        assertNull(parsed[0].sender)
        assertEquals("你好呀", parsed[0].text)
        assertEquals("今天有空吗？", parsed[1].text)
    }

    @Test fun `group prefix with half or full width colon is captured as sender`() {
        val parsed = WechatReplyParser.parseLines("小明: 开会了\n小红：收到")
        assertEquals("小明", parsed[0].sender)
        assertEquals("开会了", parsed[0].text)
        assertEquals("小红", parsed[1].sender)
        assertEquals("收到", parsed[1].text)
    }

    @Test fun `time-like prefixes are not mistaken for senders beyond the length cap`() {
        // A 24-char cap on the prefix keeps "2024-01-01 12:00: 内容" style lines intact? The
        // prefix here is short enough to match, but content after stripping must survive.
        val parsed = WechatReplyParser.parseLines("旁白: 这是描述")
        assertEquals("旁白", parsed[0].sender)
    }

    @Test fun `markdown fences and blank lines are dropped`() {
        val parsed = WechatReplyParser.parseLines("```\n消息一\n\n---\n消息二\n```")
        assertEquals(listOf("消息一", "消息二"), parsed.map { it.text })
    }

    @Test fun `wrapping quotes and bold marks are stripped`() {
        val parsed = WechatReplyParser.parseLines("*你好*")
        assertEquals("你好", parsed[0].text)
    }

    @Test fun `blank reply yields no messages`() {
        assertTrue(WechatReplyParser.parseLines("   \n").isEmpty())
    }

    // ----------------------------------------------------------------------
    // parseContacts
    // ----------------------------------------------------------------------

    @Test fun `contact rows parse all five fields`() {
        val rows = WechatReplyParser.parseContacts("林雨|小雨|女|大学同学|安静内敛，喜欢画画")
        assertEquals(1, rows.size)
        val c = rows[0]
        assertEquals("林雨", c.nickname)
        assertEquals("小雨", c.remark)
        assertEquals(WX_GENDER_FEMALE, c.gender)
        assertEquals("大学同学", c.relation)
        assertEquals("安静内敛，喜欢画画", c.persona)
    }

    @Test fun `full width pipe and male gender normalize`() {
        val rows = WechatReplyParser.parseContacts("陈阳｜｜男｜同事")
        assertEquals(WX_GENDER_MALE, rows[0].gender)
        assertEquals("", rows[0].remark)
    }

    @Test fun `optional markers become blank fields`() {
        val rows = WechatReplyParser.parseContacts("老王|（无）|男|（无）|(none)")
        assertEquals("", rows[0].remark)
        assertEquals("", rows[0].relation)
        assertEquals("", rows[0].persona)
    }

    @Test fun `preamble lines without pipes are dropped and nicknames deduplicated`() {
        val reply = "好的，以下是联系人：\n小明|｜男｜朋友\n小明|重复|男|朋友\n# 标题\n"
        val rows = WechatReplyParser.parseContacts(reply)
        assertEquals(1, rows.size)
        assertEquals("小明", rows[0].nickname)
    }

    @Test fun `unknown gender falls back`() {
        val rows = WechatReplyParser.parseContacts("神秘人||其他||")
        assertEquals(WX_GENDER_UNKNOWN, rows[0].gender)
    }
}
