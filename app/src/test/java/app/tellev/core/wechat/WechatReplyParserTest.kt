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

    @Test fun `wechat block content is extracted and outside chatter dropped`() {
        val reply = "好的，以下是回复：\n<wechat>\n[21:05] 在吗\n[21:05] 累死了\n</wechat>\n祝聊天愉快～"
        val parsed = WechatReplyParser.parseLines(reply)
        assertEquals(listOf("在吗", "累死了"), parsed.map { it.text })
        assertNull(parsed[0].sender)
    }

    @Test fun `timestamps are captured and stripped from text`() {
        val parsed = WechatReplyParser.parseLines(
            "<wechat>\n[9:05] 早\n[21:30] 晚\n[12-03 22:00] 带日期\n[2025-12-03 22:00] 带年份\n[25:00] 非法时间\n</wechat>"
        )
        assertEquals(5, parsed.size)
        assertEquals(WechatReplyParser.ParsedTime(hour = 9, minute = 5), parsed[0].time)
        assertEquals(WechatReplyParser.ParsedTime(hour = 21, minute = 30), parsed[1].time)
        assertEquals(WechatReplyParser.ParsedTime(month = 12, day = 3, hour = 22, minute = 0), parsed[2].time)
        assertEquals(WechatReplyParser.ParsedTime(2025, 12, 3, 22, 0), parsed[3].time)
        assertNull(parsed[4].time)
        assertEquals("早", parsed[0].text)
        assertEquals("带日期", parsed[2].text)
        // An impossible stamp is not a stamp: the line survives as text, brackets included.
        assertEquals("[25:00] 非法时间", parsed[4].text)
    }

    @Test fun `timestamps without brackets are tolerated`() {
        val parsed = WechatReplyParser.parseLines("12-04 21:05 林雨: 哈哈\n21:07 接着说")
        assertEquals(WechatReplyParser.ParsedTime(month = 12, day = 4, hour = 21, minute = 5), parsed[0].time)
        assertEquals("林雨", parsed[0].sender)
        assertEquals("哈哈", parsed[0].text)
        assertEquals(WechatReplyParser.ParsedTime(hour = 21, minute = 7), parsed[1].time)
        assertEquals("接着说", parsed[1].text)
    }

    @Test fun `timestamp then sender prefix both apply in group lines`() {
        val parsed = WechatReplyParser.parseLines("[12-04 21:05] 林雨: 哈哈哈")
        assertEquals("林雨", parsed[0].sender)
        assertEquals("哈哈哈", parsed[0].text)
        assertEquals(WechatReplyParser.ParsedTime(month = 12, day = 4, hour = 21, minute = 5), parsed[0].time)
    }

    @Test fun `group media lines keep sender and tag while colons inside prompts are safe`() {
        val parsed = WechatReplyParser.parseLines(
            "<wechat>\n[21:06] 林雨: [image]photo: a cat sitting on a sofa[/image]\n" +
                "[21:07] [video]night city street, cinematic: rainy[/video]\n[21:08] https://example.com/a\n</wechat>"
        )
        assertEquals("林雨", parsed[0].sender)
        assertEquals("[image]photo: a cat sitting on a sofa[/image]", parsed[0].text)
        // A media line without a name has no sender; its colons are not a speaker.
        assertNull(parsed[1].sender)
        assertEquals("[video]night city street, cinematic: rainy[/video]", parsed[1].text)
        // Links are not a `speaker: message` either.
        assertNull(parsed[2].sender)
        assertEquals("https://example.com/a", parsed[2].text)
    }

    @Test fun `chinese image notation folds into the app tag with the english prompt`() {
        val line = "江棠: [图片]（深夜卧室自拍,不露脸）（High-angle selfie in a dim bedroom (man offscreen), warm lamp light）"
        val parsed = WechatReplyParser.parseLines("<wechat>\n[21:05] $line\n</wechat>")
        assertEquals("江棠", parsed[0].sender)
        assertEquals("[image]High-angle selfie in a dim bedroom (man offscreen), warm lamp light[/image]", parsed[0].text)
        // Without a parenthesised prompt the description itself is used; other English openers
        // are folded onto the app tag as well.
        assertEquals("[image]一只猫[/image]", WechatReplyParser.normalizeMediaLine("[图片]（一只猫）"))
        assertEquals("[video]a city timelapse[/video]", WechatReplyParser.normalizeMediaLine("[视频]（城市延时）（a city timelapse）"))
        assertEquals("[image]a cat[/image]", WechatReplyParser.normalizeMediaLine("[img]a cat[/img]"))
        assertEquals("随便聊聊", WechatReplyParser.normalizeMediaLine("随便聊聊"))
    }

    @Test fun `message time resolves against the phone clock`() {
        fun at(month: Int, day: Int, hour: Int, minute: Int) = java.util.Calendar.getInstance().run {
            set(2026, month - 1, day, hour, minute, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            timeInMillis
        }
        val now = at(12, 4, 21, 5)
        fun time(h: Int, m: Int, month: Int = 0, day: Int = 0, year: Int = 0) =
            WechatReplyParser.ParsedTime(year, month, day, h, m)

        // No stamp: the phone clock, never before the pending user message.
        assertEquals(now, WechatReplyParser.resolveMessageTime(null, now, now))
        assertEquals(now, WechatReplyParser.resolveMessageTime(null, now, at(12, 4, 21, 3)))
        // Time of day lands on today.
        assertEquals(at(12, 4, 21, 7), WechatReplyParser.resolveMessageTime(time(21, 7), now, now))
        // A time of day still ahead of us belongs to yesterday (just past midnight).
        assertEquals(at(12, 3, 23, 58), WechatReplyParser.resolveMessageTime(time(23, 58), at(12, 4, 0, 10), at(12, 3, 23, 30)))
        // A month-day still ahead of us belongs to last year.
        val lastYear = java.util.Calendar.getInstance().run {
            set(2025, 11, 4, 21, 5, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            timeInMillis
        }
        assertEquals(lastYear, WechatReplyParser.resolveMessageTime(time(21, 5, 12, 4), at(1, 1, 9, 0), 0L))
        // A full date in the future is pinned to now.
        assertEquals(at(1, 1, 9, 0), WechatReplyParser.resolveMessageTime(time(9, 0, 1, 2, 2030), at(1, 1, 9, 0), at(1, 1, 9, 0)))
        // Stamps never go backwards inside one reply.
        assertEquals(at(12, 4, 21, 10), WechatReplyParser.resolveMessageTime(time(21, 0), now, at(12, 4, 21, 10)))
    }

    @Test fun `inlined think blocks are stripped before parsing`() {
        val reply = "<think>用户在测试我，我应该……</think>\n<wechat>\n[21:05] 你好啊\n</wechat>"
        val parsed = WechatReplyParser.parseLines(reply)
        assertEquals(1, parsed.size)
        assertEquals("你好啊", parsed[0].text)
    }

    @Test fun `reply without block still parses line by line`() {
        val parsed = WechatReplyParser.parseLines("在吗\n在干嘛")
        assertEquals(listOf("在吗", "在干嘛"), parsed.map { it.text })
    }

    @Test fun `typed lines read every message type and the block attributes`() {
        val reply = """
            <wechat date="2026-12-04" chatType="私聊" chatName="江棠">
            [21:05] [文本]江棠: 在吗
            [21:05] [文本]江棠: 刚下班
            [21:06] [语音]江棠: 我跟你说，今天真是累死我了[/语音]
            [21:07] [图片]江棠: [image]a tired woman on a sofa[/image]
            [21:08] [红包]江棠: 66.66元|拿去买点好吃的
            [21:09] [转账]江棠: 500元|这个月的房租
            [21:10] [定位]江棠: 江边小酒馆|滨江路88号
            [21:11] [引用]江棠: zyy: 在吗|怎么突然问这个
            </wechat>
        """.trimIndent()

        val block = WechatReplyParser.extractReplyBlock(reply)
        assertEquals(WechatReplyParser.ParsedTime(2026, 12, 4, 0, 0), block.date)
        assertEquals(WX_CHAT_SINGLE, block.chatType)
        assertEquals("江棠", block.chatName)
        assertEquals(
            WX_CHAT_GROUP,
            WechatReplyParser.extractReplyBlock("""<wechat chatType="群聊" chatName="群">x</wechat>""").chatType,
        )
        // A tag without usable attributes is not an error.
        val bare = WechatReplyParser.extractReplyBlock("<wechat>\nx\n</wechat>")
        assertNull(bare.date)
        assertNull(bare.chatType)

        val parsed = WechatReplyParser.parseLines(reply)
        assertEquals(
            listOf(WX_MSG_TEXT, WX_MSG_TEXT, WX_MSG_VOICE, WX_MSG_IMAGE, WX_MSG_REDPACKET, WX_MSG_TRANSFER, WX_MSG_LOCATION, WX_MSG_QUOTE),
            parsed.map { it.type },
        )
        assertTrue(parsed.all { it.sender == "江棠" })
        // A time of day takes the date from the block.
        assertEquals(WechatReplyParser.ParsedTime(2026, 12, 4, 21, 5), parsed[0].time)
        assertEquals("在吗", parsed[0].text)
        assertEquals("我跟你说，今天真是累死我了", parsed[2].text)
        assertEquals("[image]a tired woman on a sofa[/image]", parsed[3].text)
        assertEquals("66.66", parsed[4].amount)
        assertEquals("拿去买点好吃的", parsed[4].note)
        assertEquals("500", parsed[5].amount)
        assertEquals("这个月的房租", parsed[5].note)
        assertEquals("", parsed[5].targetName)
        assertEquals("江边小酒馆", parsed[6].targetName)
        assertEquals("滨江路88号", parsed[6].note)
        assertEquals("zyy", parsed[7].quoteSender)
        assertEquals("在吗", parsed[7].quoteText)
        assertEquals("怎么突然问这个", parsed[7].text)
    }

    @Test fun `payload variants and english type tags are tolerated`() {
        fun one(line: String) = WechatReplyParser.parseLines("<wechat>$line</wechat>").single()

        // Transfer to another group member; a red packet / transfer with no amount keeps its words.
        val toMember = one("[转账]陈阳: 林雨|50元|上次欠你的")
        assertEquals("林雨", toMember.targetName)
        assertEquals("50", toMember.amount)
        assertEquals("上次欠你的", toMember.note)
        assertEquals("一点心意", one("[红包]陈阳: 一点心意").note)
        assertEquals("", one("[红包]陈阳: 一点心意").amount)

        // Picture prompts: plain, the world books' parenthesised notation, with or without a sender.
        assertEquals("[image]a candid selfie[/image]", one("[图片]江棠: a candid selfie").text)
        assertEquals(
            "[image]English prompt (soft light)[/image]",
            one("[图片]江棠: （不露脸的自拍）（English prompt (soft light)）").text,
        )
        assertEquals("[image]a cat on a sofa[/image]", one("[图片]（一只猫）（a cat on a sofa）").text)
        assertNull(one("[图片]（一只猫）（a cat on a sofa）").sender)
        assertEquals(WX_MSG_VIDEO, one("[视频]江棠: a city timelapse").type)
        assertEquals("[video]a city timelapse[/video]", one("[视频]江棠: a city timelapse").text)

        // English spellings of the type tags.
        assertEquals(WX_MSG_TEXT, one("[text]Amy: hi").type)
        assertEquals(WX_MSG_VOICE, one("[voice]Amy: hello there").type)
        assertEquals(WX_MSG_REDPACKET, one("[红包]Amy: 8.88元").type)
        assertEquals(WX_MSG_LOCATION, one("[location]Amy: Harbor Cafe|12 Main St").type)
        assertEquals("Harbor Cafe", one("[location]Amy: Harbor Cafe|12 Main St").targetName)
        assertEquals(WX_MSG_QUOTE, one("[quote]Amy: Dan: really?|yes").type)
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

    // ----------------------------------------------------------------------
    // phoneBlockRanges
    // ----------------------------------------------------------------------

    private fun rangeOf(vararg pairs: Pair<Int, Int>): List<IntRange> =
        pairs.map { IntRange(it.first, it.second) }

    @Test fun `phone block ranges cover closed wechat and moments bodies`() {
        val text = "故事前文<wechat>块内一[image]提示[/image]尾</wechat>故事后文<moments><post author=\"阿野\">动态</post></moments>结尾"
        val wechatStart = text.indexOf("<wechat>")
        val bodyStart = wechatStart + "<wechat>".length
        val bodyEnd = text.indexOf("</wechat>") - 1
        val momentsBodyStart = text.indexOf("<moments>") + "<moments>".length
        val momentsBodyEnd = text.lastIndexOf("</post>") + "</post>".length - 1
        assertEquals(
            rangeOf(bodyStart to bodyEnd, momentsBodyStart to momentsBodyEnd),
            WechatReplyParser.phoneBlockRanges(text),
        )
    }

    @Test fun `unclosed trailing wechat block owns everything to the end`() {
        val text = "正文<wechat date=\"2026-12-07\" chatName=\"酒友群\">[21:00] 图片[image]a cat[/image]"
        val bodyStart = text.indexOf(">") + 1
        val end = text.length - 1
        assertEquals(
            rangeOf(bodyStart to end),
            WechatReplyParser.phoneBlockRanges(text),
        )
    }

    @Test fun `closed trailing block does not extend past its close tag`() {
        val text = "<wechat>内</wechat>正文[image]外面的图[/image]"
        val bodyStart = "<wechat>".length
        val bodyEnd = text.indexOf("</wechat>") - 1
        assertEquals(rangeOf(bodyStart to bodyEnd), WechatReplyParser.phoneBlockRanges(text))
    }

    @Test fun `text without phone blocks owns nothing`() {
        assertTrue(WechatReplyParser.phoneBlockRanges("普通正文[image]a[/image]").isEmpty())
    }
}
