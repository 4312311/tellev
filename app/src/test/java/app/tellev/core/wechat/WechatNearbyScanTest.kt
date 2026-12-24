package app.tellev.core.wechat

import app.tellev.core.model.WorldBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 世界书扫描（V3 §3）：视野指纹、提示词（更新已有 + 新增新增）与解析（去重 / 排除 / removed）。 */
class WechatNearbyScanTest {

    private fun book(entryCount: Int, name: String = "云梦泽设定集"): WorldBook = WorldBook(
        id = "b1",
        name = name,
        entries = (1..entryCount).map { index ->
            app.tellev.core.model.WorldBookEntry(
                id = "e$index",
                keys = listOf("条目$index"),
                content = "第 $index 条的正文内容",
                comment = if (index == 1) "林夏" else "",
            )
        },
    )

    @Test fun `fingerprint is stable ordered and changes with the view`() {
        assertEquals(WechatNearbyScan.fingerprint(listOf("a", "b")), WechatNearbyScan.fingerprint(listOf("b", "a")))
        assertNotEquals(WechatNearbyScan.fingerprint(listOf("a", "b")), WechatNearbyScan.fingerprint(listOf("a", "c")))
        assertEquals("", WechatNearbyScan.fingerprint(emptyList()))
    }

    @Test fun `prompt lists entries with ids, names and truncated content`() {
        val book = book(2)
        val prompt = WechatNearbyScan.buildPrompt(
            bookName = book.name,
            entries = book.entries.map { entry ->
                WechatNearbyScan.ScanEntry(entry.id, entry.comment.ifBlank { entry.keys.firstOrNull().orEmpty() }, entry.content)
            },
        )
        assertTrue(prompt.contains("云梦泽设定集"))
        assertTrue(prompt.contains("e1 ｜ 林夏 ｜"))
        assertTrue(prompt.contains("e2 ｜ 条目2 ｜"))
        assertTrue(prompt.contains("第 2 条的正文内容"))
        // V3 §3.3：排除句 + 完整 v2 输出协议。
        assertTrue(prompt.contains("用户/主角的设定条目不是附近的人，不要选"))
        assertTrue(prompt.contains("\"removed\""))
        assertTrue(prompt.contains("\"moments\""))
        assertTrue(prompt.contains("\"hidden\""))
    }

    @Test fun `prompt lists initialized characters and contact lists to skip or link`() {
        val prompt = WechatNearbyScan.buildPrompt(
            bookName = "书",
            entries = listOf(WechatNearbyScan.ScanEntry("e1", "林夏", "正文")),
            initialized = listOf(WechatNearbyScan.KnownCharacter("e2", "陈默")),
            skipContactNames = listOf("林夏"),
            linkableContacts = listOf("周野"),
        )
        assertTrue(prompt.contains("【已在附近的人里、本次不要输出的角色】"))
        assertTrue(prompt.contains("- e2｜陈默"))
        assertTrue(prompt.contains("【已是联系人且已在附近档案中、本次不要输出的人物】"))
        assertTrue(prompt.contains("- 林夏"))
        assertTrue(prompt.contains("【现有联系人（尚无附近档案）】"))
        assertTrue(prompt.contains("- 周野"))
    }

    @Test fun `parse reply drops excluded entry ids`() {
        val reply = """
            {"characters":[{"entryId":"e1","name":"林夏"},{"entryId":"e2","name":"陈默"}],
             "removed":[]}
        """.trimIndent()
        val parsed = WechatNearbyScan.parseReply(
            reply,
            validEntryIds = setOf("e1", "e2"),
            excludedEntryIds = setOf("e1"),
        )
        assertEquals(listOf("e2" to "陈默"), parsed.characters.map { it.entryId to it.name })
    }

    @Test fun `prompt truncates long entries and caps the entry count`() {
        val entries = (1..(WechatNearbyScan.MAX_ENTRIES + 5)).map {
            WechatNearbyScan.ScanEntry("e$it", "", "正文".repeat(500))
        }
        val prompt = WechatNearbyScan.buildPrompt("书", entries)
        assertFalse(prompt.contains("e${WechatNearbyScan.MAX_ENTRIES + 1}"))
        // 正文截到 ENTRY_CONTENT_CHARS 个字符（= 200 个「正文」）。
        val chunk = "正文".repeat(WechatNearbyScan.ENTRY_CONTENT_CHARS / 2)
        assertTrue(prompt.contains(chunk))
        assertFalse(prompt.contains(chunk + "正文"))
    }

    @Test fun `parse reply keeps valid unique entry ids only`() {
        val reply = """
            {"characters":[{"entryId":"e1","name":"林夏"},
                          {"entryId":"e2","name":"陈默"},
                          {"entryId":"e2","name":"重复条目"},
                          {"entryId":"gone","name":"不在书里"},
                          {"entryId":"e3","name":""},
                          {"name":"缺 entryId"}],
             "removed":["e4","gone"]}
        """.trimIndent()
        val parsed = WechatNearbyScan.parseReply(reply, setOf("e1", "e2", "e3", "e4"))
        assertEquals(listOf("e1" to "林夏", "e2" to "陈默"), parsed.characters.map { it.entryId to it.name })
        assertEquals(listOf("e4"), parsed.removed)
    }

    @Test fun `parse reply carries the full v2 draft and moments`() {
        val reply = """
            {"characters":[{"entryId":"e1","name":"林夏","gender":"女","avatarPrompt":"a girl",
              "profile":{"signature":"晚安","identity":"咖啡师","hidden":{"jobReal":"老板","intent":"sales"}},
              "moments":[{"text":"开业啦","hoursAgo":3,"imagePrompt":"store","declare":"今日小店","location":"猫咖啡"}]}],
             "removed":[]}
        """.trimIndent()
        val draft = WechatNearbyScan.parseReply(reply, setOf("e1")).characters.single().draft
        assertEquals("女", draft.gender)
        assertEquals("咖啡师", draft.profile.identity)
        assertEquals("老板", draft.profile.hidden.jobReal)
        assertEquals("sales", draft.profile.hidden.intent)
        assertEquals("今日小店", draft.moments.single().declare)
    }

    @Test fun `parse reply dedupes same names and drops the excluded list`() {
        val reply = """
            {"characters":[{"entryId":"e1","name":"林夏"},
                          {"entryId":"e2","name":"林夏"},
                          {"entryId":"e3","name":"阿澈"},
                          {"entryId":"e4","name":"陈默"}],
             "removed":[]}
        """.trimIndent()
        val parsed = WechatNearbyScan.parseReply(reply, setOf("e1", "e2", "e3", "e4"), excludedNames = setOf("阿澈"))
        // 同名只留首个 entryId；用户 / 主角名整条丢弃。
        assertEquals(listOf("e1" to "林夏", "e4" to "陈默"), parsed.characters.map { it.entryId to it.name })
    }

    @Test fun `parse reply survives fences and accepts a bare array`() {
        val parsed = WechatNearbyScan.parseReply(
            "```json\n[{\"entryId\":\"e1\",\"name\":\"林夏\"}]\n```",
            setOf("e1"),
        )
        assertEquals("林夏", parsed.characters.single().name)
        assertTrue(WechatNearbyScan.parseReply("我找不到角色。", setOf("e1")).characters.isEmpty())
        assertTrue(WechatNearbyScan.parseReply("", setOf("e1")).characters.isEmpty())
    }

    @Test fun `macro placeholder entries are not characters`() {
        val reply = """
            {"characters":[{"entryId":"e1","name":"{{user}}"},
                          {"entryId":"e2","name":"{{char}}"},
                          {"entryId":"e3","name":"林夏"},
                          {"entryId":"e4","name":"自述{ {user} }的我"}]}
        """.trimIndent()
        val parsed = WechatNearbyScan.parseReply(reply, setOf("e1", "e2", "e3", "e4"))
        // e1/e2 是宏占位整条丢弃；e4 的花括号被空格隔开、不是宏，照常保留。
        assertEquals(listOf("e3" to "林夏", "e4" to "自述{ {user} }的我"), parsed.characters.map { it.entryId to it.name })
    }

    @Test fun `entry title tags are stripped from character names`() {
        assertEquals("林芝夏", WechatNearbyScan.cleanCharacterName("林芝夏/深度"))
        assertEquals("林芝夏", WechatNearbyScan.cleanCharacterName("林芝夏/深度4"))
        assertEquals("林芝夏", WechatNearbyScan.cleanCharacterName("林芝夏｜关键词"))
        assertEquals("林芝夏", WechatNearbyScan.cleanCharacterName("【林芝夏】（附注）"))
        assertEquals("艾米莉·王", WechatNearbyScan.cleanCharacterName("艾米莉·王"))
        val parsed = WechatNearbyScan.parseReply(
            """{"characters":[{"entryId":"e1","name":"林芝夏/深度"}],"removed":[]}""",
            setOf("e1"),
        )
        assertEquals("林芝夏", parsed.characters.single().name)
    }
}