package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 私聊 / 群聊上下文里的「互动过的动态」：只收用户与对端真实发生过的点赞 / 评论（双向），
 * 没互动过的帖子不出现；同城动态、朋友圈、未转正附近人 `person.moments` 三份数据都扫。
 */
class WechatInteractionOpsTest {

    private val now = 1_763_600_000_000L

    private val nearby = WxNearbyPerson(
        id = "n1",
        name = "林夏",
        source = "generated",
        moments = listOf(
            WxMomentPost(
                id = "pm1", no = 1, contactId = "", text = "夜市出摊了",
                likes = listOf(WX_ME), createdAtMillis = now - 100,
            ),
            WxMomentPost(id = "pm2", no = 2, contactId = "", text = "没互动的小动态", createdAtMillis = now - 200),
        ),
    )

    private val contact = WxContact(id = "阿澄", nickname = "阿澄")

    private fun data(): WechatData = WechatData(
        userInfo = WxUserInfo(nickname = "江棠"),
        contacts = listOf(contact),
        nearbyPeople = listOf(nearby),
        localFeed = WxLocalFeed(
            posts = listOf(
                WxFeedPost(
                    id = "f1", authorId = "n1", authorKind = WechatLocalFeedOps.KIND_NEARBY,
                    text = "咖啡新豆到了", likes = listOf(WX_ME), createdAtMillis = now - 10,
                ),
                WxFeedPost(
                    id = "f2", authorId = "n1", authorKind = WechatLocalFeedOps.KIND_NEARBY,
                    text = "无关动态", createdAtMillis = now - 20,
                ),
                WxFeedPost(
                    id = "f3", authorId = WX_ME, authorKind = WechatLocalFeedOps.KIND_ME,
                    text = "我的动态", likes = listOf("n1"),
                    comments = listOf(
                        WxFeedComment(id = "fc1", authorId = "n1", authorKind = WechatLocalFeedOps.KIND_NEARBY, text = "不错"),
                    ),
                    createdAtMillis = now - 30,
                ),
            ),
        ),
        moments = listOf(
            WxMomentPost(
                id = "m1", no = 1, contactId = "阿澄", text = "阿澄的圈", createdAtMillis = now - 40,
                comments = listOf(WxMomentComment(id = "mc1", authorId = WX_ME, text = "好看")),
            ),
            WxMomentPost(
                id = "m2", no = 2, contactId = WE_ME_POST, text = "我的圈",
                likes = listOf("阿澄"), createdAtMillis = now - 50,
            ),
            WxMomentPost(id = "m3", no = 3, contactId = "阿澄", text = "没互动的圈", createdAtMillis = now - 60),
        ),
        nowMillis = now,
    )

    private companion object {
        /** 用户自己发的朋友圈：contactId 空 / WX_ME / WX_MOMENT_ME 都算。 */
        const val WE_ME_POST = WX_ME
    }

    @Test fun `private chat sees both directions and skips untouched posts`() {
        val text = WechatInteractionOps.interactedText(data(), listOf("n1", "阿澄"))
        assertTrue(text.contains("咖啡新豆到了"))
        assertTrue(text.contains("用户赞过这条"))
        assertTrue(text.contains("我的动态"))
        assertTrue(text.contains("林夏赞过这条"))
        assertTrue(text.contains("不错"))
        assertTrue(text.contains("阿澄的圈"))
        assertTrue(text.contains("用户评论「好看」"))
        assertTrue(text.contains("我的圈"))
        assertTrue(text.contains("阿澄赞过这条"))
        assertTrue(text.contains("夜市出摊了"))
        // 没互动过的帖子一律不出现。
        assertFalse(text.contains("无关动态"))
        assertFalse(text.contains("没互动的小动态"))
        assertFalse(text.contains("没互动的圈"))
    }

    @Test fun `peer filter keeps other contacts out`() {
        val text = WechatInteractionOps.interactedText(data(), listOf("n1"))
        assertTrue(text.contains("咖啡新豆到了"))
        assertFalse(text.contains("阿澄的圈"))
        assertFalse(text.contains("阿澄赞过这条"))
    }

    @Test fun `no peers or no interactions yields blank`() {
        assertEquals("", WechatInteractionOps.interactedText(data(), emptyList()))
        assertEquals("", WechatInteractionOps.interactedText(data(), listOf("不存在的人")))
        // 只有点赞、没有评论也算互动（被点赞的人要知道）。
        val likedOnly = WechatInteractionOps.interactedText(data(), listOf("n1"))
        assertTrue(likedOnly.contains("用户赞过这条"))
    }
}