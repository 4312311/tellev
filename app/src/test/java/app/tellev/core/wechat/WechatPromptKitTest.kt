package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import app.tellev.core.model.ChatMessage
import app.tellev.core.model.Persona
import app.tellev.core.model.MessageRole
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
        assertTrue(prompt.contains("[消息类型]发送人: 消息内容"))
    }

    @Test fun `blank jailbreak falls back to built-in immersion preamble`() {
        val prompt = WechatPromptKit.buildChatSystemPrompt(
            settings = WechatSettings(),
            data = data(),
            chat = singleChat("p1"),
            worldText = "", storyContext = "", characterContext = "",
            nowMillis = 1L,
        )
        // The default carries {{user}} which expands here, so assert a stable prefix.
        assertTrue(prompt.contains("【微信沉浸模式 · 前置设定】"))
        assertTrue(prompt.contains("彻底放下 AI 助手身份"))
    }

    @Test fun `dedicated single and group slots override legacy chat prompt`() {
        val both = WechatSettings(chatPrompt = "旧聊天规则")
        val single = singleChat("p1")
        val group = WxChat(id = "g", type = WX_CHAT_GROUP, groupName = "群", memberIds = listOf("p1"))

        val legacySingle = WechatPromptKit.buildChatSystemPrompt(
            settings = both, data = data(), chat = single,
            worldText = "", storyContext = "", characterContext = "", nowMillis = 1L,
        )
        val legacyGroup = WechatPromptKit.buildChatSystemPrompt(
            settings = both, data = data(), chat = group,
            worldText = "", storyContext = "", characterContext = "", nowMillis = 1L,
        )
        assertTrue(legacySingle.contains("旧聊天规则"))
        assertTrue(legacyGroup.contains("旧聊天规则"))
        assertFalse(legacySingle.contains(WechatPromptKit.initialSingleChatPrompt()))

        val split = both.copy(singleChatPrompt = "单聊专属规则", groupChatPrompt = "群聊专属规则")
        val splitSingle = WechatPromptKit.buildChatSystemPrompt(
            settings = split, data = data(), chat = single,
            worldText = "", storyContext = "", characterContext = "", nowMillis = 1L,
        )
        val splitGroup = WechatPromptKit.buildChatSystemPrompt(
            settings = split, data = data(), chat = group,
            worldText = "", storyContext = "", characterContext = "", nowMillis = 1L,
        )
        assertTrue(splitSingle.contains("单聊专属规则"))
        assertTrue(splitGroup.contains("群聊专属规则"))
        assertFalse(splitSingle.contains("群聊专属规则"))
        assertFalse(splitGroup.contains("旧聊天规则"))
    }

    @Test fun `history section carries formatted messages and skips pending turn`() {
        val messages = listOf(
            WxMessage(id = "m1", senderId = WX_ME, type = WX_MSG_TEXT, text = "早"),
            WxMessage(id = "m2", senderId = "p1", type = WX_MSG_TEXT, text = "早呀", fromAi = true),
            WxMessage(id = "m3", senderId = WX_ME, type = WX_MSG_TEXT, text = "吃了吗"),
        )
        val chat = singleChat("p1", messages)
        val pending = WechatPromptKit.latestUserMessages(chat)
        val history = WechatPromptKit.formatHistory(
            data(contacts = listOf(contact("p1", "林雨"))),
            chat.copy(messages = chat.messages.dropLast(pending.size)),
            40,
        )
        val prompt = WechatPromptKit.buildChatSystemPrompt(
            settings = WechatSettings(),
            data = data(contacts = listOf(contact("p1", "林雨"))),
            chat = chat,
            worldText = "", storyContext = "", characterContext = "",
            nowMillis = 1L,
            historyText = history,
        )
        assertTrue(prompt.contains("【聊天记录】"))
        assertTrue(prompt.contains("早呀"))
        assertFalse(prompt.contains("吃了吗"))
    }

    @Test fun `history lines use the reply format for single and group chats alike`() {
        val messages = listOf(
            WxMessage(id = "m1", senderId = WX_ME, type = WX_MSG_TEXT, text = "我说的"),
            WxMessage(id = "m2", senderId = "p1", senderName = "", type = WX_MSG_TEXT, text = "对方说的"),
            WxMessage(id = "m3", senderId = "p1", type = WX_MSG_IMAGE, text = "", mediaStatus = WX_MEDIA_DONE),
        )
        val contacts = data(contacts = listOf(contact("p1", "林雨")))
        // `[类型]昵称: 内容` on both sides; undated messages carry no time stamp.
        val expected = listOf("[文本]阿测: 我说的", "[文本]林雨: 对方说的", "[图片]林雨: [image]（已发送）[/image]")
        assertEquals(expected, WechatPromptKit.formatHistory(contacts, singleChat("p1", messages), 40).lines())

        val group = WxChat(id = "g", type = WX_CHAT_GROUP, groupName = "群", memberIds = listOf("p1"), messages = messages)
        assertEquals(expected, WechatPromptKit.formatHistory(contacts, group, 40).lines())
    }

    @Test fun `history lines carry time stamps and every payload type`() {
        val cal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 3, 12, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val at = cal.timeInMillis
        val longPrompt = "a".repeat(300)
        val messages = listOf(
            WxMessage(id = "m1", senderId = "p1", type = WX_MSG_TEXT, text = "带时间", createdAtMillis = at),
            WxMessage(id = "m2", senderId = "p1", type = WX_MSG_TEXT, text = "无时间"),
            WxMessage(id = "m3", senderId = WX_ME, type = WX_MSG_TEXT, text = "我说的", createdAtMillis = at),
            WxMessage(id = "m4", senderId = "", type = WX_MSG_SYSTEM, text = "你已添加对方", createdAtMillis = at),
            WxMessage(id = "m5", senderId = "p1", type = WX_MSG_VOICE, text = "今天累坏了", durationSec = 2),
            WxMessage(id = "m6", senderId = "p1", type = WX_MSG_REDPACKET, amount = "66.66", note = "辛苦啦"),
            WxMessage(id = "m7", senderId = "p1", type = WX_MSG_TRANSFER, amount = "500", note = "房租"),
            WxMessage(id = "m8", senderId = "p1", type = WX_MSG_TRANSFER, amount = "50", note = "欠你的", targetName = "陈阳"),
            WxMessage(id = "m9", senderId = "p1", type = WX_MSG_LOCATION, targetName = "江边小酒馆", note = "滨江路88号"),
            WxMessage(id = "m10", senderId = "p1", type = WX_MSG_QUOTE, text = "就来这家", quoteSenderId = WX_ME, quoteText = "晚上聚吗"),
            WxMessage(id = "m11", senderId = "p1", type = WX_MSG_IMAGE, text = "[image]$longPrompt[/image]"),
        )
        val lines = WechatPromptKit.formatHistory(
            data(contacts = listOf(contact("p1", "林雨"))),
            singleChat("p1", messages), 40,
        ).lines()
        assertEquals(
            listOf(
                "[12-03 12:30] [文本]林雨: 带时间",
                "[文本]林雨: 无时间",
                "[12-03 12:30] [文本]阿测: 我说的",
                "[12-03 12:30] （系统提示）你已添加对方",
                "[语音]林雨: 今天累坏了",
                "[红包]林雨: 66.66元|辛苦啦",
                "[转账]林雨: 500元|房租",
                "[转账]林雨: 陈阳|50元|欠你的",
                "[定位]林雨: 江边小酒馆|滨江路88号",
                "[引用]林雨: 阿测: 晚上聚吗|就来这家",
                // A generated picture's full prompt is not worth its tokens in every later request.
                "[图片]林雨: [image]${"a".repeat(80)}…[/image]",
            ),
            lines,
        )
    }

    @Test fun `story floors keep only the chosen side of the filter tags`() {
        val floor = "开场白\n<Analysis>思考</Analysis>\n<content class=\"x\">正文第一段</content>\n中间\n<CONTENT>正文第二段</CONTENT>\n<UpdateVariable>{\"a\":1}</UpdateVariable>"
        // Whole floor, nothing filtered.
        assertEquals(floor, WechatPromptKit.filterStoryFloor(floor, WX_STORY_FILTER_ALL, listOf("content")))
        // Inside: what the element wraps, several blocks in order, case-insensitive.
        assertEquals("正文第一段\n正文第二段", WechatPromptKit.filterStoryFloor(floor, WX_STORY_FILTER_INSIDE, listOf("content")))
        // Outside: the whole element, tags included, is cut out.
        assertEquals(
            "开场白\n<Analysis>思考</Analysis>\n中间\n<UpdateVariable>{\"a\":1}</UpdateVariable>",
            WechatPromptKit.filterStoryFloor(floor, WX_STORY_FILTER_OUTSIDE, listOf("content")),
        )
        // Several element names at once.
        assertEquals(
            "正文第一段\n正文第二段\n{\"a\":1}",
            WechatPromptKit.filterStoryFloor(floor, WX_STORY_FILTER_INSIDE, listOf("content", "UpdateVariable")),
        )
        assertEquals(
            "开场白\n<Analysis>思考</Analysis>\n中间",
            WechatPromptKit.filterStoryFloor(floor, WX_STORY_FILTER_OUTSIDE, listOf("content", "UpdateVariable")),
        )
        // "Keep only" leaves nothing of a floor without the element, the user's floors included;
        // an unclosed one runs to the end of the floor.
        assertEquals("", WechatPromptKit.filterStoryFloor("你今晚过来吗", WX_STORY_FILTER_INSIDE, listOf("content")))
        assertEquals("没写完的正文", WechatPromptKit.filterStoryFloor("<content>没写完的正文", WX_STORY_FILTER_INSIDE, listOf("content")))
        assertEquals("", WechatPromptKit.filterStoryFloor("<content>没写完的正文", WX_STORY_FILTER_OUTSIDE, listOf("content")))
        assertEquals("开场白", WechatPromptKit.filterStoryFloor("开场白\n<UpdateVariable>\n{\"a\":1}\n</UpdateVariable>", WX_STORY_FILTER_OUTSIDE, listOf("UpdateVariable")))
        // Tags are kept as typed, one per comma of either width; blanks dropped.
        assertEquals(listOf("<content>", "[content]", "content"), WechatPromptKit.parseStoryFilterTags("<content>, [content] ， content ,, "))
        assertEquals(emptyList<String>(), WechatPromptKit.parseStoryFilterTags(" ， "))

        // The bracket style is the user's: a tag matches the way it was typed, and is closed by
        // the same brackets around a slash.
        val mixed = "开头<content>正文B</content>[content]正文A[/content]"
        assertEquals("正文B", WechatPromptKit.filterStoryFloor(mixed, WX_STORY_FILTER_INSIDE, listOf("<content>")))
        assertEquals("正文A", WechatPromptKit.filterStoryFloor(mixed, WX_STORY_FILTER_INSIDE, listOf("[content]")))
        // A bare name matches the angle and the square style alike.
        assertEquals("正文B\n正文A", WechatPromptKit.filterStoryFloor(mixed, WX_STORY_FILTER_INSIDE, listOf("content")))
        assertEquals("正文B", WechatPromptKit.filterStoryFloor("【正文】正文B【/正文】", WX_STORY_FILTER_INSIDE, listOf("【正文】")))
        assertEquals("开头<content>正文B</content>[content]正文A[/content]", WechatPromptKit.filterStoryFloor("开头<content>正文B</content>[content]正文A[/content]", WX_STORY_FILTER_ALL, listOf("【正文】")))
        assertEquals("开场白", WechatPromptKit.filterStoryFloor("开场白\n[内容]正文A[/内容]", WX_STORY_FILTER_OUTSIDE, listOf("[内容]")))
        // Typed with attributes the tag is its first word; attributes in the floor are tolerated.
        val attributed = "<content class=\"x\">正文D</content>"
        assertEquals("正文D", WechatPromptKit.filterStoryFloor(attributed, WX_STORY_FILTER_INSIDE, listOf("<content class=\"x\">")))
        assertEquals("正文D", WechatPromptKit.filterStoryFloor(attributed, WX_STORY_FILTER_INSIDE, listOf("<content>")))
        // A longer name is another tag.
        assertEquals(
            "<content_note>x</content_note>",
            WechatPromptKit.filterStoryFloor("<content_note>x</content_note>", WX_STORY_FILTER_OUTSIDE, listOf("<content>")),
        )
        // The same span matched through a bare name and its bracketed form counts once.
        assertEquals(
            "正文A",
            WechatPromptKit.filterStoryFloor("[content]正文A[/content]", WX_STORY_FILTER_INSIDE, listOf("content", "[content]")),
        )
    }

    @Test fun `closed tag scan lists the written forms of a floor in order`() {
        val floor = "<Analysis>思考</Analysis>\n<content class=\"x\">正文</content>\n[img]https://x/y.png[/img]\n【正文】另一段【/正文】\n<CONTENT>大写</CONTENT>"
        assertEquals(
            listOf("<Analysis>", "<content>", "[img]", "【正文】"),
            WechatPromptKit.scanClosedStoryTags(floor),
        )
        // Unclosed tags have nothing to keep, so they are not offered.
        assertEquals(emptyList<String>(), WechatPromptKit.scanClosedStoryTags("<content>没写完"))
        assertEquals(listOf("[img]"), WechatPromptKit.scanClosedStoryTags("[img]图[/img]<content>没写完"))
        // A longer name is its own tag, and attributes collapse into the plain tag.
        assertEquals(
            listOf("<content>", "<content_note>"),
            WechatPromptKit.scanClosedStoryTags("<content>a</content><content_note>b</content_note>"),
        )
        // Angle tags dedup without case; the first written form wins.
        assertEquals(
            listOf("<Content>"),
            WechatPromptKit.scanClosedStoryTags("<Content>a</Content>...<CONTENT>b</CONTENT>...<content>c</content>"),
        )
        // Empty text carries nothing.
        assertEquals(emptyList<String>(), WechatPromptKit.scanClosedStoryTags("普通楼层没有标签"))
        // A floor wrapped in one outer tag: the outer tag lists, and so do the tags inside it —
        // nesting hides nothing (a whole real floor can sit inside <dream_plot>).
        val nested = "<dream_plot><a>1</a><q content=\"x\">2</q>中段<dream_summary>摘要</dream_summary></dream_plot>"
        assertEquals(
            listOf("<dream_plot>", "<a>", "<q>", "<dream_summary>"),
            WechatPromptKit.scanClosedStoryTags(nested),
        )
        // The same name nested in itself closes when its depth returns to zero.
        assertEquals(
            listOf("<r>"),
            WechatPromptKit.scanClosedStoryTags("<r>外<r>内</r></r>"),
        )
        // A closing tag with nothing open is ignored; the unclosed name is not listed.
        assertEquals(
            listOf("<a>"),
            WechatPromptKit.scanClosedStoryTags("</b><a>x</a><b>没闭合"),
        )
        // Angle tags pair without case: `<dream_summary>` closed by `</DREAM_SUMMARY>` counts.
        assertEquals(
            listOf("<dream_summary>"),
            WechatPromptKit.scanClosedStoryTags("<dream_summary>摘要</DREAM_SUMMARY>"),
        )
    }

    @Test fun `story lines skip system floors untagged AI floors and floors emptied by the filter`() {
        fun msg(id: String, role: MessageRole, name: String, content: String) =
            ChatMessage(id = id, role = role, name = name, content = content, createdAtMillis = 0L)
        val tag = "<CurrentDateTime>2026-12-04 21:00</CurrentDateTime>"
        val messages = listOf(
            msg("m0", MessageRole.System, "", "<content>系统设定</content>"),
            msg("m1", MessageRole.Character, "江棠", "早<content>今晚来喝酒</content>$tag"),
            msg("m2", MessageRole.User, "", "好呀"),
            msg("m3", MessageRole.Character, "陈阳", "<content>只有标签</content>$tag"),
            msg("m4", MessageRole.Character, "林雨", "  "),
            // An AI floor without a time tag is not story the phone can date: left out whole.
            msg("m5", MessageRole.Character, "无标签", "这一层没有时间标签"),
            // A user floor needs no tag of its own.
            msg("m6", MessageRole.User, "", "用户楼层不用带标签"),
        )
        // Outside on a floor that is nothing but the element leaves nothing: the floor is dropped.
        assertEquals(
            listOf("江棠: 早", "User: 好呀", "User: 用户楼层不用带标签"),
            WechatPromptKit.storyLines(messages, 10, WX_STORY_FILTER_OUTSIDE, listOf("content")),
        )
        // The last N floors that have text, oldest first, unfiltered when set to all; the
        // untagged AI floor among them is gone, the user floor after it stays.
        assertEquals(
            listOf("User: 用户楼层不用带标签"),
            WechatPromptKit.storyLines(messages, 2, WX_STORY_FILTER_ALL, listOf("content")),
        )
        // "Keep only" leaves out every floor without the element, the user's "好呀" included.
        assertEquals(
            listOf("江棠: 今晚来喝酒", "陈阳: 只有标签"),
            WechatPromptKit.storyLines(messages, 10, WX_STORY_FILTER_INSIDE, listOf("content")),
        )
        // Before: the selected floors as they are (time tags included); after: the lines sent.
        assertEquals(170 to 17, WechatPromptKit.storySizes(messages, 10, WX_STORY_FILTER_INSIDE, listOf("content")))
    }

    @Test fun `world entries activate like SillyTavern and respect the character budget`() {
        fun entry(id: String, order: Int, content: String, constant: Boolean = false, keys: List<String> = emptyList()) =
            app.tellev.core.model.WorldBookEntry(
                id = id, keys = keys, content = content, constant = constant, insertionOrder = order,
            )
        val entries = listOf(
            entry("off", 300, "停用", constant = true).copy(enabled = false),
            entry("constA", 200, "常驻A", constant = true),
            entry("constB", 100, "常驻B", constant = true),
            entry("keyedHit", 400, "命中条目", keys = listOf("雨")),
            entry("keyedMiss", 500, "未命中条目", keys = listOf("雪")),
            entry("noKeys", 600, "无关键词"),
        )
        val active = WechatPromptKit.activeWorldEntries(entries, "今天下雨了")
        // Constant entries always; keyed ones only on a hit; disabled and keyless ones never.
        assertEquals(listOf("命中条目", "常驻A", "常驻B"), active.map { it.content })
        assertEquals(listOf("常驻A", "常驻B"), WechatPromptKit.activeWorldEntries(entries, "你好").map { it.content })
        assertEquals(6, WechatPromptKit.alwaysOnChars(entries))
        // Entries the user unchecked for the phone never ride along, constant or keyword hit.
        assertEquals(
            listOf("常驻A", "常驻B"),
            WechatPromptKit.activeWorldEntries(entries, "今天下雨了", setOf("keyedHit")).map { it.content },
        )
        assertEquals(3, WechatPromptKit.alwaysOnChars(entries, setOf("constB")))

        // Budget keeps entries whole in priority order; the first one is cut when it alone is too big.
        assertEquals(listOf("命中条目", "常驻A"), WechatPromptKit.fitCharBudget(listOf("命中条目", "常驻A", "常驻B"), 8))
        assertEquals(listOf("命中"), WechatPromptKit.fitCharBudget(listOf("命中条目", "常驻A"), 2))
        // An entry too big for what is left is skipped; smaller ones behind it still fit.
        assertEquals(listOf("123456", "123"), WechatPromptKit.fitCharBudget(listOf("123456", "123456789", "123"), 9))
        assertEquals(listOf("命中条目", "常驻A"), WechatPromptKit.fitCharBudget(listOf("命中条目", "常驻A"), 0))
    }

    @Test fun `built-in chat prompts describe the typed line format with every message type`() {
        val lineShape = Regex("""^\[\d{2}:\d{2}] \[[^\]]+][^:：]+[:：] .*""")
        listOf("私聊" to WechatPromptKit.initialSingleChatPrompt(), "群聊" to WechatPromptKit.initialGroupChatPrompt()).forEach { (kind, prompt) ->
            // The block names its conversation and day; the kind is fixed per prompt, the name
            // comes from a macro.
            assertTrue(prompt.contains("""<wechat date="{{date}}" chatType="$kind" chatName="{{chatName}}">"""))
            assertTrue(prompt.contains("[时:分] [消息类型]发送人: 消息内容"))
            // All eight types are spelled out…
            val types = listOf("[文本]", "[语音]", "[图片]", "[视频]", "[红包]", "[转账]", "[定位]", "[引用]")
            types.forEach { tag -> assertTrue(prompt.contains(tag)) }
            // …and every example line follows the line shape, type tag and sender included.
            val example = prompt.substringAfterLast("<wechat ").substringBefore("</wechat>")
            val lines = example.lines().filter { it.isNotBlank() }.drop(1)
            assertTrue("expected all types in the example, got ${lines.size} lines", lines.size >= types.size)
            lines.forEach { line ->
                val ok = lineShape.matches(line.trim())
                assertTrue("not a well-formed example line: $line", ok)
            }
        }
        // The format other image world books ask for must not leak into the output.
        assertTrue(WechatPromptKit.initialSingleChatPrompt().contains("[图片]（描述）（提示词）"))
    }

    @Test fun `chat macros name the window, its type and the day`() {
        val chat = singleChat("p1")
        val vars = WechatPromptKit.buildChatMacros(
            data(contacts = listOf(contact("p1", "江棠"))), chat,
            java.util.Calendar.getInstance().apply {
                set(2026, java.util.Calendar.DECEMBER, 4, 21, 5, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis,
        )
        assertEquals("阿测", vars["user"])
        assertEquals("江棠", vars["chatName"])
        assertEquals("私聊", vars["chatType"])
        assertEquals("江棠", vars["members"])
        assertTrue(vars.getValue("date").matches(Regex("""\d{4}-\d{2}-\d{2}""")))
        assertEquals(
            "群聊",
            WechatPromptKit.buildChatMacros(
                data(), WxChat(id = "g", type = WX_CHAT_GROUP, groupName = "群"), 1L,
            )["chatType"],
        )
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

    @Test fun `contact prompt carries world text and story background with the user's name`() {
        val prompt = WechatPromptKit.buildContactSystemPrompt(
            settings = WechatSettings(),
            userName = "阿测",
            worldText = "世界书条目",
            storyContext = "剧情",
            characterContext = "角色卡描述",
            nowMillis = 1L,
        )
        // The built-in rules (seeded into the AI-contact slot) extract main characters from
        // the world books, with no fixed count and no extra requirements section.
        assertTrue(prompt.contains("【世界设定】"))
        assertTrue(prompt.contains("找出其中有名字、有戏份的主要角色"))
        assertTrue(prompt.contains("数量不限"))
        assertTrue(prompt.contains("昵称|备注|性别|关系|人设简介"))
        assertTrue(prompt.contains("阿测"))
        assertFalse(prompt.contains("{{user}}"))
        assertTrue(prompt.contains("【世界设定】\n世界书条目"))
        assertTrue(prompt.contains("【最近剧情】\n剧情"))
        assertTrue(prompt.contains("【剧情背景】\n角色卡描述"))
        assertFalse(prompt.contains("【要求】"))
        assertFalse(prompt.contains("【已有联系人"))
    }

    @Test fun `contact prompt uses the slot text when the user wrote one`() {
        val prompt = WechatPromptKit.buildContactSystemPrompt(
            settings = WechatSettings(aiContactPrompt = "只输出 {{user}} 的家人们"),
            userName = "阿测",
            worldText = "", storyContext = "", characterContext = "",
            nowMillis = 1L,
        )
        assertTrue(prompt.contains("只输出 阿测 的家人们"))
        assertFalse(prompt.contains("主要角色"))
    }

    // ----------------------------------------------------------------------
    // Story variables: what the story is told about the phone
    // ----------------------------------------------------------------------

    private fun storyPhone(answered: Boolean = false, persona: String = "成熟风韵"): WechatData {
        val base = java.util.Calendar.getInstance().run { clear(); set(2026, 11, 5, 23, 10); timeInMillis }
        val lines = mutableListOf(
            WxMessage(id = "a1", senderId = "p1", text = "在吗", createdAtMillis = base, fromAi = true),
            WxMessage(id = "a2", senderId = WX_ME, text = "借我点钱", createdAtMillis = base + 60_000L),
            WxMessage(id = "a3", senderId = WX_ME, text = "在吗在吗", createdAtMillis = base + 120_000L),
        )
        // Answered: the contact had the last word.
        if (answered) lines += WxMessage(id = "a4", senderId = "p1", text = "又想干嘛", createdAtMillis = base + 180_000L, fromAi = true)
        val contact = contact("p1", "江棠").copy(remark = "江棠阿姨", relation = "邻居", persona = persona)
        return data(nickname = "zyy", contacts = listOf(contact)).copy(
            chats = listOf(
                WxChat(id = "c1", type = WX_CHAT_SINGLE, contactId = "p1", messages = lines),
                WxChat(id = "g1", type = WX_CHAT_GROUP, groupName = "周末爬山群", memberIds = listOf("p1")),
            ),
            nowMillis = base + 240_000L,
        )
    }

    @Test fun `every story variable is replaced by the phone's facts`() {
        val d = storyPhone()
        val out = WechatPromptKit.expandStoryMacros(
            "昵称={{wxMe}}\n{{wxContacts}}\n{{wxGroups}}\n{{wxChats}}\n{{wxStatus}}", d, 200,
        )
        assertFalse("variables left: $out", out.contains("{{"))
        assertTrue(out.contains("昵称=zyy"))
        // The nickname is the one identity: the remark stays on the phone's UI, never in a prompt.
        assertTrue(out.contains("- 江棠，关系：邻居，人设：成熟风韵"))
        assertFalse(out.contains("江棠阿姨"))
        assertTrue(out.contains("- 周末爬山群：成员 江棠"))
        // The window owes the user an answer: the story is told so, in the rule's own words.
        assertTrue(out.contains("与「江棠」的私聊（最后 2 条是 zyy 发出、尚未回复的消息）"))
        assertTrue(out.contains("[文本]zyy: 借我点钱"))
        // The whole block carries its heading — and no clock line: the story dates itself.
        assertTrue(out.contains("【微信当前状态】\nzyy 在微信里的昵称：zyy"))
        assertFalse(out.contains("微信当前时间"))
    }

    @Test fun `an answered window carries no unanswered mark`() {
        val out = WechatPromptKit.storyChats(storyPhone(answered = true), 200)
        assertFalse(out.contains("尚未回复"))
        assertTrue(out.contains("[文本]江棠: 又想干嘛"))
    }

    @Test fun `rules without a variable keep the status block after them`() {
        val d = storyPhone()
        val out = WechatPromptKit.storyEntryContent("只管写正文。", d, 200)!!
        assertEquals("只管写正文。\n\n" + WechatPromptKit.storyStatusBlock(d, 200), out)
    }

    @Test fun `rules with variables get exactly what they ask for`() {
        val d = storyPhone()
        val out = WechatPromptKit.storyEntryContent("{{wxMe}} 是机主。", d, 200)!!
        assertTrue(out.startsWith("zyy 是机主。"))
        // No second copy tagged on behind the user's back.
        assertFalse(out.contains("【微信当前状态】"))
    }

    @Test fun `empty variables collapse and an empty phone gives nothing`() {
        val d = storyPhone()
        // No group with messages: dropped together with the blank lines it leaves.
        assertEquals("A\n\nB", WechatPromptKit.expandStoryMacros("A\n{{wxGroups}}\n{{wxChats}}\nB", d.copy(chats = emptyList()), 200))
        assertEquals("", WechatPromptKit.storyGroups(data()))
        assertNull(WechatPromptKit.storyEntryContent("规则", WechatData(), 200))
        assertNull(WechatPromptKit.storyEntryContent("规则", data(), 200))
    }

    @Test fun `values with dollar signs go in verbatim`() {
        val out = WechatPromptKit.expandStoryMacros("{{wxContacts}}", storyPhone(persona = "欠我 $100 不还"), 200)
        assertTrue(out.contains("人设：欠我 $100 不还"))
    }

    @Test fun `the message limit keeps the newest lines of each window`() {
        val out = WechatPromptKit.storyChats(storyPhone(), 2)
        assertFalse(out.contains("江棠: 在吗"))
        assertTrue(out.contains("[文本]zyy: 借我点钱"))
        assertTrue(out.contains("[文本]zyy: 在吗在吗"))
    }

    @Test fun `built-in story prompt uses the variables and shows a whole block`() {
        val prompt = WechatPromptKit.initialStoryWechatPrompt()
        listOf("wxMe", "wxContacts", "wxGroups", "wxChats").forEach {
            assertTrue("missing {{wx*}} variable $it", prompt.contains("{{$it}}"))
        }
        // No clock variable and no assumed "now": the story runs on its own timeline and must
        // date every reply by itself, never before the phone's latest message.
        assertFalse(prompt.contains("wxNow"))
        assertFalse(prompt.contains("微信里的当前时间"))
        assertTrue(prompt.contains("剧情自己的时间线"))
        assertTrue(prompt.contains("不能早于上面聊天记录里最晚一条消息的时间"))
        // The user's own name is the story's macro, not the phone's.
        assertTrue(prompt.contains("{{user}}"))
        // Unanswered windows are named by the words the status block marks them with.
        assertTrue(prompt.contains("尚未回复"))
        // The example is complete: a time tag, a private AND a group window (the multi-window
        // reply rule), every message type across the blocks, and the moments operations.
        assertTrue(prompt.contains("<CurrentDateTime>2026-12-05 23:20</CurrentDateTime>"))
        assertTrue(prompt.contains("""chatType="私聊""""))
        assertTrue(prompt.contains("""chatType="群聊""""))
        assertEquals(2, Regex("""<wechat date="[^"]*" chatType="(?:私聊|群聊)" chatName="[^"]*">""").findAll(prompt).count())
        val lines = prompt.substringAfter("<wechat ").substringBeforeLast("</wechat>").lines()
            .map { it.trim() }.filter { it.startsWith("[") }
        assertTrue("example has no message lines", lines.isNotEmpty())
        val lineShape = Regex("""^\[\d{2}:\d{2}] \[[^\]]+][^:：]+[:：] .*""")
        lines.forEach { assertTrue("not a well-formed example line: $it", lineShape.matches(it)) }
        listOf("[文本]", "[语音]", "[图片]", "[视频]", "[红包]", "[转账]", "[定位]", "[引用]").forEach { tag ->
            assertTrue("example lacks $tag", lines.any { it.contains(tag) })
        }
        // The nickname is the word: the rules and the example never call a contact 名字.
        assertFalse(prompt.contains("联系人名字"))
        assertTrue(prompt.contains("私聊填联系人的昵称"))
        assertTrue(prompt.contains("多个 <wechat> 块"))
        // Expanded for a real phone nothing is left unreplaced; the story's own macros survive.
        val out = WechatPromptKit.expandStoryMacros(prompt, storyPhone(), 200)
        assertFalse(out.contains("{{wx"))
        assertTrue(out.contains("{{user}}"))
        assertTrue(out.contains("[23:19] [引用]林雨: zyy: 在吗|怎么突然问这个"))
    }

    @Test fun `withUser inherits the persona name and description until a nickname is stored`() {
        val persona = Persona(id = "p", name = "小陆", description = "25 岁外卖骑手")
        // Blank stored nickname: the persona name rides in, with its description.
        val blank = WechatData().withUser(persona)
        assertEquals("小陆", blank.userInfo.nickname)
        assertEquals("25 岁外卖骑手", blank.userDescription)
        // A nickname set by hand wins; the description still follows the persona.
        val own = data(nickname = "阿测").withUser(persona)
        assertEquals("阿测", own.userInfo.nickname)
        assertEquals("25 岁外卖骑手", own.userDescription)
        // No persona: nothing is inherited and nothing is described.
        assertEquals("", WechatData().withUser(null).userInfo.nickname)
        assertEquals("", WechatData().withUser(null).userDescription)
    }

    @Test fun `a stored role description permanently overrides the persona's`() {
        val persona = Persona(id = "p", name = "小陆", description = "25 岁外卖骑手")
        val other = Persona(id = "q", name = "老白", description = "40 岁语文老师")
        // 留空 = 实时继承：换 persona 跟着换。
        assertEquals("25 岁外卖骑手", WechatData().withUser(persona).userDescription)
        assertEquals("40 岁语文老师", WechatData().withUser(other).userDescription)
        // 填了 = 永久覆盖：persona 怎么换都是写的这份；trim 掉首尾空白。
        val described = WechatData(userInfo = WxUserInfo(nickname = "小陆", description = "  沉默寡言的程序员  "))
            .withUser(persona)
        assertEquals("沉默寡言的程序员", described.userDescription)
        assertEquals("沉默寡言的程序员", described.withUser(other).userDescription)
        // 覆盖在 persona 为空时仍然生效（注入不依赖 persona 是否存在）。
        assertEquals("沉默寡言的程序员", described.withUser(null).userDescription)
    }

    @Test fun `chat and moments prompts carry the inherited user description`() {
        val described = data(nickname = "小陆").copy(userDescription = "25 岁外卖骑手，话不多")
        val chatPrompt = WechatPromptKit.buildChatSystemPrompt(
            settings = WechatSettings(),
            data = described,
            chat = singleChat("p1"),
            worldText = "",
            storyContext = "",
            characterContext = "",
            nowMillis = 1_760_000_000_000L,
        )
        assertTrue(chatPrompt.contains("用户描述：25 岁外卖骑手，话不多"))
        // The description line carries no content of its own beyond the persona text.
        assertFalse(chatPrompt.contains("用户描述：\n"))
        assertFalse(chatPrompt.contains("用户描述：\n用户昵称"))
        val momentsPrompt = WechatPromptKit.buildMomentsSystemPrompt(
            settings = WechatSettings(),
            data = described,
            worldText = "",
            storyContext = "",
            characterContext = "",
            nowMillis = 1_760_000_000_000L,
            lastRefreshMillis = 0L,
        )
        assertTrue(momentsPrompt.contains("用户描述：25 岁外卖骑手，话不多"))
        // No description: the line is left out whole.
        val undescribed = WechatPromptKit.buildChatSystemPrompt(
            settings = WechatSettings(),
            data = data(),
            chat = singleChat("p1"),
            worldText = "",
            storyContext = "",
            characterContext = "",
            nowMillis = 1_760_000_000_000L,
        )
        assertFalse(undescribed.contains("用户描述"))
    }

    @Test fun `story names resolve in carried story text and other macros stay`() {
        val entry = "{{user}} 是 {{ char }}的邻居，{{Char}} 认识 {{USER}}。时间 {{time}}，变量 {{getvar::好感度}}，{{random::a::b}}"
        val out = WechatPromptKit.expandStoryNames(entry, "阿测", "林芝夏")
        assertEquals("阿测 是 林芝夏的邻居，林芝夏 认识 阿测。时间 {{time}}，变量 {{getvar::好感度}}，{{random::a::b}}", out)
        // Both moments asks name the user; sent raw they reached the model as braces.
        for (turn in listOf(WechatPromptKit.momentsRefreshUserTurn(), WechatPromptKit.momentsInteractionsUserTurn("#3 晚风"))) {
            assertFalse(WechatPromptKit.expandStoryNames(turn, "阿测", "").contains("{{"))
        }
    }
}
