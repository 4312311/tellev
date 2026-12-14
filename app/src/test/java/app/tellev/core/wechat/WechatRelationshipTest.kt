package app.tellev.core.wechat

import app.tellev.core.model.ChatMessage
import app.tellev.core.model.MessageRole
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class WechatRelationshipTest {

    private fun contact(
        id: String = "p1",
        nickname: String = "林芝夏",
        remark: String = "",
    ) = WxContact(id = id, nickname = nickname, remark = remark)

    private fun floor(no: Int, name: String, content: String, role: MessageRole = MessageRole.Character) =
        ChatMessage(id = "f$no", role = role, name = name, content = content, createdAtMillis = no.toLong())

    // ----------------------------------------------------------------------
    // 派生值：心 60% + 身 40%；完成 = 身心各自 ≥ 90
    // ----------------------------------------------------------------------

    @Test fun `overall weights heart 60 and body 40`() {
        val rel = WxRelationship(trust = 90, affection = 90, intimacy = 95, devotion = 95)
        assertEquals(90, rel.heart)
        assertEquals(95, rel.body)
        assertEquals(92, rel.overall)
        assertTrue(rel.complete)
    }

    @Test fun `sleeping together alone never completes the capture`() {
        // 身满心不满：肉体先行、心不在，总进度被心拖住，不亮「已攻略」。
        val rel = WxRelationship(trust = 80, affection = 60, intimacy = 95, devotion = 95)
        assertEquals(70, rel.heart)
        assertEquals(95, rel.body)
        assertEquals(80, rel.overall)
        assertFalse(rel.complete)
    }

    @Test fun `stale tracks message and floor counts`() {
        val rel = WxRelationship(messageCount = 10, storyFloorCount = 20)
        assertFalse(WechatRelationshipOps.isStale(rel, 10, 20))
        assertTrue(WechatRelationshipOps.isStale(rel, 11, 20))
        assertTrue(WechatRelationshipOps.isStale(rel, 10, 21))
    }

    @Test fun `cascade drops only the removed contacts analyses`() {
        val data = WechatData(
            relationships = mapOf(
                "p1" to WxRelationship(contactId = "p1", summary = "a"),
                "p2" to WxRelationship(contactId = "p2", summary = "b"),
            ),
        )
        val pruned = WechatRelationshipOps.run { data.withoutRelationshipsOf(setOf("p1")) }
        assertNull(pruned.relationships["p1"])
        assertEquals("b", pruned.relationships["p2"]?.summary)
        // 空集与空档都是原样返回。
        assertEquals(data, WechatRelationshipOps.run { data.withoutRelationshipsOf(emptySet()) })
        assertEquals(WechatData(), WechatRelationshipOps.run { WechatData().withoutRelationshipsOf(setOf("p1")) })
    }

    // ----------------------------------------------------------------------
    // 输出解析
    // ----------------------------------------------------------------------

    private fun goodJson() = """
        想了一下，结论如下。
        <think>internal reasoning {"trust": 1}</think>
        ```json
        {
          "stage": "暧昧期",
          "summary": "嘴上不承认，但每天等我的消息",
          "scores": { "trust": 180, "affection": 62, "intimacy": -5, "devotion": 55 },
          "notes": { "trust": "把和前任的事只告诉了我", "affection": "会吃醋", "intimacy": "牵过手", "devotion": "拒绝过别人的约" },
          "hints": ["她提过下周五生日", "", "第三条"],
          "milestones": [
            { "kind": "kiss", "title": "初吻", "time": "2025-11-02 21:00", "detail": "天台", "quote": "闭眼", "source": "story" },
            { "kind": "meet", "title": "第一次见面", "time": "2025-10-12 20:15", "detail": "自习室借笔", "quote": "同学，借支笔", "source": "story" },
            { "kind": "unknown-kind", "title": "留下的发绳", "source": "weird" }
          ]
        }
        ```
    """

    @Test fun `parse survives fences preamble think and clamps fields`() {
        val rel = WechatRelationshipOps.parse(goodJson(), "p1")!!
        assertEquals("p1", rel.contactId)
        assertEquals("暧昧期", rel.stage)
        assertEquals("嘴上不承认，但每天等我的消息", rel.summary)
        assertEquals(100, rel.trust)
        assertEquals(62, rel.affection)
        assertEquals(0, rel.intimacy)
        assertEquals(55, rel.devotion)
        assertEquals("把和前任的事只告诉了我", rel.trustNote)
        assertEquals(listOf("她提过下周五生日", "第三条"), rel.hints)
        // 里程碑按时间升序；时间不详的排最后；未知 kind / source 归位。
        assertEquals(listOf("第一次见面", "初吻", "留下的发绳"), rel.milestones.map { it.title })
        assertEquals(WX_MS_OTHER, rel.milestones[2].kind)
        assertEquals("", rel.milestones[2].source)
        assertEquals(0L, rel.milestones[2].timeMillis)
        assertTrue(rel.milestones[0].timeMillis > 0L)
    }

    @Test fun `parse tolerates missing fields and caps milestones`() {
        val rel = WechatRelationshipOps.parse("""{"summary": "还好"}""", "p1")!!
        assertEquals("还好", rel.summary)
        assertEquals(0, rel.trust)
        assertTrue(rel.milestones.isEmpty())
        val many = (1..35).joinToString(",") {
            """{"kind":"date","title":"t$it","time":"2025-01-01 00:$it"}"""
        }
        val capped = WechatRelationshipOps.parse("""{"summary":"s","milestones":[$many]}""", "p1")!!
        assertEquals(30, capped.milestones.size)
        // 完全空的 JSON（什么都没写）不算一次分析。
        assertNull(WechatRelationshipOps.parse("{}", "p1"))
        assertNull(WechatRelationshipOps.parse("没有任何 JSON", "p1"))
    }

    @Test fun `milestone time accepts seconds date-only and rejects garbage`() {
        assertTrue(WechatRelationshipOps.parseMilestoneTime("2025-10-12 20:15") > 0L)
        assertTrue(WechatRelationshipOps.parseMilestoneTime("2025-10-12 20:15:30") > 0L)
        assertTrue(WechatRelationshipOps.parseMilestoneTime("2025-10-12") > 0L)
        assertEquals(0L, WechatRelationshipOps.parseMilestoneTime("2025/10/12"))
        assertEquals(0L, WechatRelationshipOps.parseMilestoneTime("10-12"))
        assertEquals(0L, WechatRelationshipOps.parseMilestoneTime(""))
    }

    // ----------------------------------------------------------------------
    // 材料拼装
    // ----------------------------------------------------------------------

    @Test fun `aliases use nickname remark and display name but not single chars`() {
        assertEquals(listOf("林芝夏"), WechatRelationshipOps.contactAliases(contact(nickname = "林芝夏")))
        assertEquals(listOf("林芝夏"), WechatRelationshipOps.contactAliases(contact(nickname = "夏", remark = "林芝夏")))
        assertTrue(WechatRelationshipOps.contactAliases(contact(nickname = "夏")).isEmpty())
    }

    @Test fun `story excerpts carry matched floors the recent tail and floor times`() {
        val tagged = "<CurrentDateTime>2025-10-12 20:15</CurrentDateTime>\n林芝夏在图书馆坐下"
        val messages = listOf(
            floor(1, "Char", tagged),
            floor(2, "Char", "没有提到人的楼层"),
            floor(3, "User", "我跟林芝夏打了招呼", role = MessageRole.User),
            floor(4, "Char", "<wechat date=\"2025-10-12\" chatType=\"私聊\" chatName=\"林芝夏\">[20:20] [文本]林芝夏: 在吗</wechat>之后两人一起回家"),
        )
        val excerpt = WechatRelationshipOps.storyExcerpts(messages, listOf("林芝夏"))
        assertTrue(excerpt.text.contains("[第 1 层 · 2025-10-12 20:15] Char: 林芝夏在图书馆坐下"))
        assertTrue(excerpt.text.contains("林芝夏"))
        // 微信块剥掉，不重复进材料；块外的正文保留。
        assertFalse(excerpt.text.contains("[20:20] [文本]"))
        assertTrue(excerpt.text.contains("之后两人一起回家"))
        assertEquals(2, excerpt.matchedFloors)
        assertEquals(4, excerpt.carriedFloors) // 全文不超预算：命中 + 最近 6 层（这里共 4 层）
    }

    @Test fun `story excerpts respect the budget keeping the earliest matches and the newest floors`() {
        val filler = "林芝夏" + "剧情".repeat(500) // > 800 字，命中在开头
        val messages = (1..60).map { floor(it, "Char", filler) }
        val excerpt = WechatRelationshipOps.storyExcerpts(messages, listOf("林芝夏"))
        assertTrue(excerpt.matchedFloors == 60)
        assertTrue(excerpt.carriedFloors < 60)
        assertTrue(excerpt.carriedFloors > 6)
        // 最早的命中必带（第一次见面在最早期），最新的楼层必带（现状），中段被预算挤掉。
        assertTrue(excerpt.text.contains("[第 1 层"))
        assertTrue(excerpt.text.contains("[第 60 层"))
        assertFalse(excerpt.text.contains("[第 15 层"))
        // 输出保持楼层顺序。
        val numbers = Regex("""\[第 (\d+) 层""").findAll(excerpt.text).map { it.groupValues[1].toInt() }.toList()
        assertEquals(numbers.sorted(), numbers)
    }

    @Test fun `moments text keeps only this contact's footprints`() {
        val data = WechatData(
            userInfo = WxUserInfo(nickname = "zyy"),
            contacts = listOf(contact(), contact(id = "p2", nickname = "江棠阿姨")),
            moments = listOf(
                WxMomentPost(id = "1", no = 1, contactId = "p1", text = "下班了", createdAtMillis = 1760000000000L),
                WxMomentPost(id = "2", no = 2, contactId = "p2", text = "一杯酒", createdAtMillis = 1760000000000L, likes = listOf("p1")),
                WxMomentPost(id = "3", no = 3, contactId = WX_ME, text = "今天生日", createdAtMillis = 1760000000000L, comments = listOf(
                    WxMomentComment(id = "3.1", authorId = "p1", text = "生日快乐"),
                    WxMomentComment(id = "3.2", authorId = "p2", text = "又老一岁"),
                )),
            ),
        )
        val text = WechatRelationshipOps.momentsText(data, "p1")
        assertTrue(text.contains("下班了"))
        // 别人的动态只以「赞过」的身份出现一次，不混进 TA 发的动态里。
        val beforeLikes = text.substringBefore("TA 赞过的动态")
        val afterLikes = text.substringAfter("TA 赞过的动态")
        assertFalse(beforeLikes.contains("一杯酒"))
        assertTrue(afterLikes.contains("一杯酒"))
        assertTrue(text.contains("生日快乐"))
        assertFalse(text.contains("又老一岁"))
        assertEquals("", WechatRelationshipOps.momentsText(data, "nobody"))
    }

    @Test fun `system prompt carries the rules contact profile me and materials`() {
        val prompt = WechatRelationshipOps.buildSystemPrompt(
            contact = contact(remark = "小夏").copy(relation = "同学", persona = "文静"),
            userInfo = WxUserInfo(nickname = "zyy", description = "大学生"),
            chatText = "聊天行",
            momentsText = "动态行",
            storyText = "正文行",
        )
        assertTrue(prompt.contains("攻略观察员"))
        assertTrue(prompt.contains("【TA 的资料】"))
        assertTrue(prompt.contains("备注：小夏"))
        assertTrue(prompt.contains("关系：同学"))
        assertTrue(prompt.contains("【我】"))
        assertTrue(prompt.contains("大学生"))
        assertTrue(prompt.contains("【聊天记录】\n聊天行"))
        assertTrue(prompt.contains("【正文剧情】\n正文行"))
        assertTrue(prompt.contains("身心都完全属于我"))
        val bare = WechatRelationshipOps.buildSystemPrompt(contact(), WxUserInfo(), "", "", "")
        assertFalse(bare.contains("【聊天记录】"))
        assertFalse(bare.contains("【正文剧情】"))
    }

    // ----------------------------------------------------------------------
    // 不注入：分析结果永远不进提示词管道
    // ----------------------------------------------------------------------

    @Test fun `relationship data never leaks into any prompt`() {
        val marker = "REL_MARK_xyz"
        val chat = WxChat(id = "c1", type = WX_CHAT_SINGLE, contactId = "p1", messages = listOf(
            WxMessage(id = "m1", senderId = WX_ME, type = WX_MSG_TEXT, text = "hi", createdAtMillis = 5L),
        ))
        val data = WechatData(
            userInfo = WxUserInfo(nickname = "zyy"),
            contacts = listOf(contact()),
            chats = listOf(chat),
            relationships = mapOf("p1" to WxRelationship(contactId = "p1", summary = marker, hints = listOf(marker))),
        )
        val settings = WechatSettings()
        val outputs = listOf(
            WechatPromptKit.storyStatusBlock(data, 10),
            WechatPromptKit.storyStatusBlock(data, 10, 10),
            WechatPromptKit.buildChatSystemPrompt(settings, data, chat, "", "", "", 0L),
            WechatPromptKit.buildMomentsSystemPrompt(settings, data, "", "", "", 0L, 0L),
            WechatPromptKit.formatHistory(data, chat, 10),
        )
        outputs.forEach { output -> assertFalse(marker, output.contains(marker)) }
    }

    // ----------------------------------------------------------------------
    // 老存档兼容
    // ----------------------------------------------------------------------

    @Test fun `documents written before relationships load with an empty map`() = runBlocking {
        val root = Files.createTempDirectory("tellev-rel-")
        try {
            val store = WechatStore(app.tellev.core.storage.StDirectoryLayout.fromRoot(root))
            val dir = root.resolve("wechat").toFile()
            dir.mkdirs()
            java.io.File(dir, "old.json").writeText("""{"userInfo":{"nickname":"甲"}}""")
            val data = store.read("old")
            assertEquals("甲", data.userInfo.nickname)
            assertTrue(data.relationships.isEmpty())
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
