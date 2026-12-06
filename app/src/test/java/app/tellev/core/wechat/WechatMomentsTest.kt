package app.tellev.core.wechat

import app.tellev.core.extension.ExtensionSettingsStore
import app.tellev.core.model.ChatMessage
import app.tellev.core.model.MessageRole
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class WechatMomentsTest {

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        java.util.Calendar.getInstance().run {
            clear()
            set(year, month - 1, day, hour, minute, 0)
            timeInMillis
        }

    private fun contact(id: String, nickname: String, remark: String = "") =
        WxContact(id = id, nickname = nickname, remark = remark)

    private fun data(
        contacts: List<WxContact> = emptyList(),
        moments: List<WxMomentPost> = emptyList(),
        nickname: String = "阿测",
        nowMillis: Long = 0L,
        storyImports: List<WxStoryImport> = emptyList(),
    ) = WechatData(
        userInfo = WxUserInfo(nickname = nickname),
        contacts = contacts,
        moments = moments,
        nowMillis = nowMillis,
        storyImports = storyImports,
    )

    private fun post(
        no: Int,
        contactId: String,
        text: String = "动态",
        createdAtMillis: Long = 1L,
        awaitingInteractions: Boolean = false,
        likes: List<String> = emptyList(),
        comments: List<WxMomentComment> = emptyList(),
    ) = WxMomentPost(
        id = "p$no",
        no = no,
        contactId = contactId,
        text = text,
        createdAtMillis = createdAtMillis,
        awaitingInteractions = awaitingInteractions,
        likes = likes,
        comments = comments,
    )

    private fun comment(id: String, authorId: String, text: String, awaitingReply: Boolean = false) =
        WxMomentComment(id = id, authorId = authorId, text = text, awaitingReply = awaitingReply)

    private fun floor(id: String, content: String, role: MessageRole = MessageRole.Character) =
        ChatMessage(id = id, role = role, name = "Char", content = content, createdAtMillis = 1L)

    private fun moments(vararg lines: String) =
        "<moments>\n" + lines.joinToString("\n") + "\n</moments>"

    // ----------------------------------------------------------------------
    // Parsing
    // ----------------------------------------------------------------------

    @Test fun `moments block parses posts likes and comments`() {
        val reply = "<think>inner</think>\n<CurrentDateTime>2026-12-05 23:50:00</CurrentDateTime>\n" +
            moments(
                """<post author="林雨" time="2026-12-05 23:40" images="a rainy street|warm coffee">加班到深夜</post>""",
                """<post author="陈阳" time="23:10">周末终于来了</post>""",
                """<like post="1" by="陈阳"/>""",
                """<comment post="1" by="陈阳" time="23:45" replyTo="林雨">辛苦了</comment>""",
            ) + "\n正文照常。"
        val blocks = WechatReplyParser.extractMomentsBlocks(reply)
        assertEquals(1, blocks.size)
        val block = blocks.single()
        assertEquals(2, block.posts.size)
        assertEquals("林雨", block.posts[0].author)
        assertEquals("加班到深夜", block.posts[0].text)
        assertEquals(listOf("a rainy street", "warm coffee"), block.posts[0].imagePrompts)
        assertEquals(2026, block.posts[0].time?.year)
        assertEquals(23, block.posts[0].time?.hour)
        assertEquals(40, block.posts[0].time?.minute)
        // A bare clock keeps year == 0: same-day reading against the phone's clock.
        assertEquals(0, block.posts[1].time?.year)
        assertEquals(listOf(WechatReplyParser.ParsedMomentLike(1, "陈阳")), block.likes)
        assertEquals(1, block.comments.size)
        assertEquals(1, block.comments[0].postNo)
        assertEquals("陈阳", block.comments[0].by)
        assertEquals("林雨", block.comments[0].replyTo)
    }

    @Test fun `stripWechat removes wechat and moments blocks`() {
        val text = "前文\n<moments><post author=\"林雨\">x</post></moments>\n中文" +
            "<wechat chatType=\"私聊\" chatName=\"林雨\">[21:00] [文本]嗨</wechat>\n后文"
        val out = WechatReplyParser.stripWechat(text)
        assertFalse(out.contains("<moments>"))
        assertFalse(out.contains("<wechat"))
        assertFalse(out.contains("嗨"))
        assertTrue(out.contains("前文"))
        assertTrue(out.contains("后文"))
    }

    // ----------------------------------------------------------------------
    // applyMomentsBlocks
    // ----------------------------------------------------------------------

    @Test fun `posts are numbered dated and slotted for media`() {
        val d = data(contacts = listOf(contact("p1", "林雨")))
        val clock = at(2026, 12, 5, 23, 50)
        val out = WechatMomentsOps.applyMomentsBlocks(
            d,
            WechatReplyParser.extractMomentsBlocks(
                moments("""<post author="林雨" time="23:40" images="a rainy night">加班</post>""")
            ),
            clock = clock,
            fromAi = true,
        )
        assertEquals(1, out.addedPosts)
        assertEquals(0, out.unrouted)
        val created = out.createdPosts.single()
        assertEquals(1, created.no)
        assertEquals("p1", created.contactId)
        assertEquals(at(2026, 12, 5, 23, 40), created.createdAtMillis)
        assertEquals(1, created.images.size)
        assertEquals(listOf(created.id to created.images.single().id), out.media)
    }

    @Test fun `a reply cannot interact with the posts it writes itself`() {
        val d = data(contacts = listOf(contact("p1", "林雨")))
        val out = WechatMomentsOps.applyMomentsBlocks(
            d,
            WechatReplyParser.extractMomentsBlocks(
                moments(
                    """<post author="林雨">新动态</post>""",
                    """<like post="1" by="林雨"/>""",
                    """<comment post="1" by="林雨">自评</comment>""",
                )
            ),
            clock = at(2026, 12, 5, 23, 50),
            fromAi = true,
        )
        assertEquals(1, out.addedPosts)
        assertEquals(0, out.addedLikes)
        assertEquals(0, out.addedComments)
        assertEquals(2, out.unrouted)
        assertEquals(0, out.data.moments.single().likes.size)
        assertEquals(0, out.data.moments.single().comments.size)
    }

    @Test fun `interactions settle the user's obligations`() {
        // #1: the user's own post, nobody has touched it yet. #2: a contact's post with the
        // user's unanswered comment.
        val d = data(
            contacts = listOf(contact("p1", "林雨")),
            moments = listOf(
                post(1, WX_ME, "今天生日", awaitingInteractions = true),
                post(2, "p1", "出去玩吗", createdAtMillis = at(2026, 12, 5, 22, 0), comments = listOf(
                    comment("c1", WX_ME, "带上我", awaitingReply = true),
                )),
            ),
        )
        val clock = at(2026, 12, 5, 23, 50)
        val out = WechatMomentsOps.applyMomentsBlocks(
            d,
            WechatReplyParser.extractMomentsBlocks(
                moments(
                    """<like post="1" by="林雨"/>""",
                    """<comment post="1" by="林雨">生日快乐</comment>""",
                    """<comment post="2" by="林雨" replyTo="阿测">当然带上</comment>""",
                )
            ),
            clock = clock,
            fromAi = true,
        )
        assertEquals(0, out.addedPosts)
        assertEquals(1, out.addedLikes)
        assertEquals(2, out.addedComments)
        assertEquals(0, out.unrouted)
        val after = out.data
        // The user's post no longer owes an interaction.
        assertFalse(after.moments.first { it.no == 1 }.awaitingInteractions)
        assertEquals(listOf("p1"), after.moments.first { it.no == 1 }.likes)
        // The author answered the user's comment, so its 待回复 marker is gone.
        assertFalse(after.moments.first { it.no == 2 }.comments.first { it.id == "c1" }.awaitingReply)
        assertEquals(0, WechatMomentsOps.awaitingCount(after))
        // A comment on a post may not be dated before the post itself.
        val fresh = after.moments.first { it.no == 2 }.comments.last { it.id != "c1" }
        assertTrue(fresh.createdAtMillis >= at(2026, 12, 5, 22, 0))
    }

    @Test fun `author direct comment without replyTo settles the pending one`() {
        // 模型经常省略 replyTo：作者在自己动态下评论、用户有待回复评论时按回复处理。
        val d = data(contacts = listOf(contact("p1", "林雨")), moments = listOf(
            post(1, "p1", comments = listOf(comment("c1", WX_ME, "带上我", awaitingReply = true))),
        ))
        val out = WechatMomentsOps.applyMomentsBlocks(
            d,
            WechatReplyParser.extractMomentsBlocks(moments("""<comment post="1" by="林雨">必须的</comment>""")),
            clock = at(2026, 12, 5, 23, 50),
            fromAi = true,
        )
        val after = out.data.moments.single()
        assertEquals(0, WechatMomentsOps.awaitingCount(out.data))
        assertFalse(after.comments.first { it.id == "c1" }.awaitingReply)
        // The reply is threaded to the pending comment so the UI shows 回复 阿测.
        assertEquals("c1", after.comments.last { it.id != "c1" }.replyToId)
    }

    @Test fun `author direct comment stays plain when nothing is pending`() {
        val d = data(contacts = listOf(contact("p1", "林雨")), moments = listOf(post(1, "p1")))
        val out = WechatMomentsOps.applyMomentsBlocks(
            d,
            WechatReplyParser.extractMomentsBlocks(moments("""<comment post="1" by="林雨">自己顶一下</comment>""")),
            clock = at(2026, 12, 5, 23, 50),
            fromAi = true,
        )
        val fresh = out.data.moments.single().comments.single()
        assertEquals("", fresh.replyToId)
        assertEquals(0, WechatMomentsOps.awaitingCount(out.data))
    }

    @Test fun `replyTo the default nickname answers the user even without one`() {
        // 昵称留空的手机：模型 replyTo 写界面上显示的默认昵称（我）。
        val d = data(nickname = "", contacts = listOf(contact("p1", "林雨")), moments = listOf(
            post(1, "p1", comments = listOf(comment("c1", WX_ME, "带上我", awaitingReply = true))),
        ))
        val out = WechatMomentsOps.applyMomentsBlocks(
            d,
            WechatReplyParser.extractMomentsBlocks(
                moments("""<comment post="1" by="林雨" replyTo="我">好呀</comment>""")
            ),
            clock = at(2026, 12, 5, 23, 50),
            fromAi = true,
        )
        assertEquals(0, WechatMomentsOps.awaitingCount(out.data))
        assertFalse(out.data.moments.single().comments.first { it.id == "c1" }.awaitingReply)
        assertEquals("c1", out.data.moments.single().comments.last().replyToId)
    }

    @Test fun `unrouted lines are counted and duplicates ignored`() {
        val d = data(contacts = listOf(contact("p1", "林雨")), moments = listOf(post(1, "p1", likes = listOf("p1"))))
        val out = WechatMomentsOps.applyMomentsBlocks(
            d,
            WechatReplyParser.extractMomentsBlocks(
                moments(
                    """<post author="路人甲">不认识</post>""",
                    """<like post="9" by="林雨"/>""",
                    """<like post="1" by="路人甲"/>""",
                    """<like post="1" by="林雨"/>""",
                    """<comment post="1" by="陌生人">嗯</comment>""",
                )
            ),
            clock = at(2026, 12, 5, 23, 50),
            fromAi = true,
        )
        assertEquals(0, out.addedPosts)
        // The like by 林雨 is the same like the fixture already carries, not a new one.
        assertEquals(0, out.addedLikes)
        assertEquals(0, out.addedComments)
        assertEquals(4, out.unrouted)
        assertEquals(listOf("p1"), out.data.moments.single().likes)
    }

    @Test fun `five posts is the ceiling for one batch`() {
        val d = data(contacts = listOf(contact("p1", "林雨")))
        val lines = (1..7).map { """<post author="林雨">第$it 条</post>""" }
        val out = WechatMomentsOps.applyMomentsBlocks(
            d, WechatReplyParser.extractMomentsBlocks(moments(*lines.toTypedArray())),
            clock = at(2026, 12, 5, 23, 50), fromAi = true,
        )
        assertEquals(WechatMomentsOps.MAX_NEW_POSTS_PER_REPLY, out.addedPosts)
    }

    // ----------------------------------------------------------------------
    // The user's own writes
    // ----------------------------------------------------------------------

    @Test fun `user post awaits interactions comment under own post does not`() {
        val clock = at(2026, 12, 5, 23, 50)
        val d = WechatMomentsOps.userPost(data(), id = "mine", text = "开门", clock = clock)
        val mine = d.moments.single()
        assertEquals(1, mine.no)
        assertEquals(WX_ME, mine.contactId)
        assertTrue(mine.awaitingInteractions)
        assertEquals(1, WechatMomentsOps.awaitingCount(d))
        val d2 = WechatMomentsOps.userComment(d, "mine", "c0", "补充一句", clock)
        assertFalse(d2.momentPost("mine")!!.comments.single().awaitingReply)
        assertEquals(1, WechatMomentsOps.awaitingCount(d2))
    }

    @Test fun `user comment under a contact's post awaits the author`() {
        val d = data(contacts = listOf(contact("p1", "林雨")), moments = listOf(post(1, "p1")))
        val d2 = WechatMomentsOps.userComment(d, "p1", "c1", "带上我", at(2026, 12, 5, 23, 50))
        val c = d2.momentPost("p1")!!.comments.single()
        assertEquals(WX_ME, c.authorId)
        assertTrue(c.awaitingReply)
        assertEquals(1, WechatMomentsOps.awaitingCount(d2))
    }

    @Test fun `my like toggles both ways`() {
        val d = data(contacts = listOf(contact("p1", "林雨")), moments = listOf(post(1, "p1")))
        val liked = WechatMomentsOps.toggleMyLike(d, "p1")
        assertEquals(listOf(WX_ME), liked.momentPost("p1")!!.likes)
        assertEquals(emptyList<String>(), WechatMomentsOps.toggleMyLike(liked, "p1").momentPost("p1")!!.likes)
    }

    @Test fun `deleting a post or comment scrubs the floor records`() {
        val gone = WxMomentPost(
            id = "gone", no = 1, contactId = "p1", text = "要删的", createdAtMillis = 1L,
            comments = listOf(comment("gc", "p1", "会被删")),
        )
        val d = data(
            contacts = listOf(contact("p1", "林雨")),
            moments = listOf(gone),
            storyImports = listOf(WxStoryImport(
                storyMessageId = "f1",
                contentHash = 1,
                messageIds = listOf("m1"),
                momentPostIds = listOf("gone", "keep"),
                momentCommentIds = listOf("keep:kc", "gone:gc"),
                momentLikes = listOf("keep:p1", "gone:me"),
            )),
        )
        val afterPost = WechatMomentsOps.deletedPost(d, "gone")
        assertTrue(afterPost.moments.isEmpty())
        assertEquals(listOf("keep"), afterPost.storyImports.single().momentPostIds)

        val d2 = data(
            contacts = listOf(contact("p1", "林雨")),
            moments = listOf(post(1, "p1", comments = listOf(
                comment("gc", "p1", "被删"),
                comment("rc", WX_ME, "回复它").copy(replyToId = "gc"),
                comment("kc", "p1", "留下"),
            ))),
            storyImports = listOf(WxStoryImport("f1", 1, emptyList(), emptyList(), listOf("p1:gc", "p1:rc", "p1:kc"), emptyList())),
        )
        val afterComment = WechatMomentsOps.deletedComment(d2, "p1", "gc")
        // The reply to the deleted comment goes too; imports forget both.
        assertEquals(listOf("kc"), afterComment.momentPost("p1")!!.comments.map { it.id })
        assertEquals(listOf("p1:kc"), afterComment.storyImports.single().momentCommentIds)
    }

    // ----------------------------------------------------------------------
    // Contacts leaving
    // ----------------------------------------------------------------------

    @Test fun `removed contacts take their feed footprint along`() {
        val d = data(
            contacts = listOf(contact("p1", "林雨"), contact("p2", "陈阳")),
            moments = listOf(
                post(1, "p1", "他要走的"),
                post(2, "p2", likes = listOf("p1"), comments = listOf(
                    comment("c1", "p1", "我评论的"),
                    comment("c2", WX_ME, "回复p1").copy(replyToId = "c1"),
                    comment("c3", "p2", "没事"),
                )),
            ),
            storyImports = listOf(WxStoryImport(
                "f1", 1, emptyList(),
                momentPostIds = listOf("p1"),
                momentCommentIds = listOf("p2:c1", "p2:c2"),
                momentLikes = listOf("p2:p1"),
            )),
        )
        val out = WechatMomentsOps.cleanupRemovedContacts(d, setOf("p1"))
        assertEquals(listOf(2), out.moments.map { it.no })
        val kept = out.moments.single()
        assertEquals(emptyList<String>(), kept.likes)
        assertEquals(listOf("c3"), kept.comments.map { it.id })
        // The floor record no longer remembers anything the removed contact produced.
        val record = out.storyImports.single()
        assertEquals(emptyList<String>(), record.momentPostIds)
        assertEquals(emptyList<String>(), record.momentCommentIds)
        assertEquals(emptyList<String>(), record.momentLikes)
    }

    // ----------------------------------------------------------------------
    // What the story sees ({{wxMoments}}) and the interactions ask
    // ----------------------------------------------------------------------

    @Test fun `inject text numbers likes comments and markers`() {
        val d = data(
            contacts = listOf(contact("p1", "林雨")),
            moments = listOf(
                post(1, WX_ME, "今天生日", awaitingInteractions = true),
                post(2, "p1", "出去玩吗", likes = listOf("p1"), comments = listOf(
                    comment("c1", WX_ME, "带上我", awaitingReply = true),
                    comment("c2", "p1", "必须的").copy(replyToId = "c1"),
                )),
            ),
        )
        val text = WechatMomentsOps.injectText(d, 10)
        assertTrue(text.contains("#1 阿测"))
        assertTrue(text.contains("（阿测 刚发的动态，还没有人评论点赞）"))
        assertTrue(text.contains("赞：林雨"))
        assertTrue(text.contains("评论："))
        assertTrue(text.contains("2.1 阿测"))
        assertTrue(text.contains("回复 阿测"))
        assertTrue(text.contains("（林雨 尚未回复）"))
    }

    @Test fun `inject text respects the cap but always carries owing posts`() {
        val moments = (1..12).map { no -> post(no, "p1", "第$no 条", createdAtMillis = no * 1000L) }
        // #2 owes an interaction and is older than the newest 10 (12…3).
        val withOwing = moments.map { if (it.no == 2) it.copy(awaitingInteractions = true) else it }
        val d = data(contacts = listOf(contact("p1", "林雨")), moments = withOwing)
        val text = WechatMomentsOps.injectText(d, 10)
        assertTrue(text.contains("最近 11 条"))
        assertTrue(text.contains("#3"))
        assertTrue(text.contains("#12"))
        assertFalse(text.contains("#1 "))
    }

    @Test fun `awaiting summary lists what the phone owes`() {
        val d = data(
            contacts = listOf(contact("p1", "林雨")),
            moments = listOf(
                post(1, WX_ME, "没人理我", awaitingInteractions = true),
                post(2, "p1", comments = listOf(comment("c1", WX_ME, "回我", awaitingReply = true))),
            ),
        )
        val summary = WechatMomentsOps.awaitingSummary(d)
        assertTrue(summary.contains("#1「没人理我」"))
        assertTrue(summary.contains("林雨 的动态"))
        assertTrue(summary.contains("「回我」"))
    }

    // ----------------------------------------------------------------------
    // Story floors ⇄ feed
    // ----------------------------------------------------------------------

    @Test fun `mergeStory imports a floor's moments and withdraws them on edit`() {
        val contact = contact("p1", "林雨")
        val content = "<CurrentDateTime>2026-12-05 23:20:30</CurrentDateTime>\n" +
            moments("""<post author="林雨" time="23:10" images="a tired desk">今天真累</post>""")
        val floor1 = floor("f1", content)
        val d = data(contacts = listOf(contact), nowMillis = at(2026, 12, 1, 12, 0))

        val first = WechatReplyAssembler.mergeStory(d, listOf(floor1))
        assertTrue(first.changed)
        assertEquals(1, first.data.moments.size)
        assertEquals("p1", first.data.moments.single().contactId)
        assertEquals(1, first.data.momentsUnread)
        assertEquals(1, first.data.storyImports.size)
        assertEquals(listOf("f1"), first.data.storyImports.map { it.storyMessageId })
        assertEquals(1, first.momentMedia.size)
        // The clock migrated to the story's time on the first sync ever.
        assertTrue(first.data.clockMigrated)

        // Re-reading the same floors changes nothing.
        assertFalse(WechatReplyAssembler.mergeStory(first.data, listOf(floor1)).changed)

        // Editing the floor withdraws what it had produced.
        val edited = floor("f1", content.replace("今天真累", "今天累但开心"))
        val second = WechatReplyAssembler.mergeStory(first.data, listOf(edited))
        assertTrue(second.changed)
        assertEquals(1, second.data.moments.size)
        assertEquals("今天累但开心", second.data.moments.single().text)
        // The unread count counts the re-imported post once more: the user has not seen it.
        assertEquals(2, second.data.momentsUnread)
    }

    @Test fun `a later floor can interact with an earlier floor's post`() {
        val contact = contact("p1", "林雨")
        val floor1 = floor(
            "f1",
            "<CurrentDateTime>2026-12-05 23:20:30</CurrentDateTime>\n" +
                moments("""<post author="林雨" time="23:10">新发型好看吗</post>"""),
        )
        val floor2 = floor(
            "f2",
            "<CurrentDateTime>2026-12-05 23:40:00</CurrentDateTime>\n" +
                moments("""<like post="1" by="陈阳"/>""", """<comment post="1" by="陈阳">好看</comment>"""),
        )
        val d = data(contacts = listOf(contact, contact("p2", "陈阳")))
        val out = WechatReplyAssembler.mergeStory(d, listOf(floor1, floor2))
        assertEquals(1, out.data.moments.size)
        val post1 = out.data.moments.single()
        assertEquals(listOf("p2"), post1.likes)
        assertEquals(1, post1.comments.size)
        assertEquals("p2", post1.comments.single().authorId)
        assertEquals(0, out.unroutedMoments)
    }

    @Test fun `an undated floor contributes nothing to the feed`() {
        val contact = contact("p1", "林雨")
        val out = WechatReplyAssembler.mergeStory(
            data(contacts = listOf(contact)),
            listOf(floor("f1", moments("""<post author="林雨">没有时间标签</post>"""))),
        )
        assertTrue(out.data.moments.isEmpty())
        assertTrue(out.data.storyImports.isEmpty())
        assertEquals(0, out.data.momentsUnread)
    }

    // ----------------------------------------------------------------------
    // Prompt slot seeding (round 2)
    // ----------------------------------------------------------------------

    @Test fun `blank moments prompt is seeded by round 2`() = runBlocking {
        val root = Files.createTempDirectory("tellev-wechat-moments-")
        try {
            val store = WechatSettingsStore(ExtensionSettingsStore(root))
            val loaded = store.load()
            // A fresh install seeds every slot including the round-2 one.
            assertEquals(WechatPromptKit.initialMomentsPrompt(), loaded.momentsPrompt)
            assertEquals(WechatSettingsStore.PROMPT_SEED_VERSION, loaded.promptSeedVersion)
            // A user who upgraded with an explicit prompt keeps theirs.
            store.save(WechatSettings(promptsInitialized = true, promptSeedVersion = 1, momentsPrompt = "我自己的"))
            val upgraded = store.load()
            assertEquals("我自己的", upgraded.momentsPrompt)
            assertEquals(WechatSettingsStore.PROMPT_SEED_VERSION, upgraded.promptSeedVersion)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test fun `initial moments prompt names the output format`() {
        val prompt = WechatPromptKit.initialMomentsPrompt()
        assertTrue(prompt.contains("<moments>"))
        assertTrue(prompt.contains("<post"))
        assertTrue(prompt.contains("<like"))
        assertTrue(prompt.contains("<comment"))
        assertTrue(prompt.contains("{{user}}"))
        assertTrue(prompt.contains("{{now}}"))
        // The story-side default tells the model about the same block.
        val story = WechatPromptKit.initialStoryWechatPrompt()
        assertTrue(story.contains("{{wxMoments}}"))
        assertTrue(story.contains("<moments>"))
    }
}
