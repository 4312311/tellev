package app.tellev.feature.wechat.nearby

import app.tellev.core.wechat.NearbyChatStore
import app.tellev.core.wechat.WX_CHAT_SINGLE
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxChat
import app.tellev.core.wechat.WxMessage
import app.tellev.core.wechat.WX_ME
import app.tellev.core.wechat.WxNearbyChatMeta
import app.tellev.core.wechat.WxNearbyPerson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 附近页分类过滤（V5 §3.1 → 2026-12-27 改版）：计数与归属都是现算的纯函数——
 * 新生成 / 聊过（user 回过）/ 新招呼（对方打过、user 没回过）/ 已转正；
 * 「聊过」chip 的红点口径 = 有新消息（未读对方消息或未看敲门）。
 */
class NearbyCategoryFilterTest {

    private fun person(
        id: String,
        isNew: Boolean = false,
        greetedByMe: Boolean = false,
        greetedMe: Boolean = false,
        promotedContactId: String? = null,
    ): WxNearbyPerson = WxNearbyPerson(
        id = id,
        name = "人$id",
        gender = "女",
        isNew = isNew,
        greetedByMe = greetedByMe,
        greetedMe = greetedMe,
        promotedContactId = promotedContactId,
    )

    /** 一条对方发来的临时会话消息（readMessageCount=0 → 未读 1）。 */
    private fun chat(personId: String, knockSeen: Boolean): WxChat = WxChat(
        id = "wxc-$personId",
        type = WX_CHAT_SINGLE,
        contactId = personId,
        nearbyPersonId = personId,
        nearbyMeta = WxNearbyChatMeta(knockSeen = knockSeen, readMessageCount = 0),
        messages = listOf(WxMessage(id = "m1", senderId = personId, text = "在吗", createdAtMillis = 1L)),
        unread = 1,
    )

    /** 给打招呼会话追加一条我发的消息（回复落库的形状）。 */
    private fun withReply(base: WxChat): WxChat = base.copy(
        messages = base.messages + WxMessage(id = "m2", senderId = WX_ME, text = "你好", createdAtMillis = 2L),
        nearbyMeta = base.nearbyMeta?.copy(readMessageCount = base.messages.size),
    )

    @Test
    fun `counts follow the whole list`() {
        val data = WechatData(
            nearbyPeople = listOf(
                person("a", isNew = true),
                person("b", greetedByMe = true),
                person("c", greetedMe = true),
                person("d", promotedContactId = "c1"),
            ),
            chats = listOf(withReply(chat("b", knockSeen = true))),
        )
        val counts = nearbyCategoryCounts(data, data.nearbyPeople)
        assertEquals(1, counts[NEARBY_CAT_NEW])
        // b：对方来过一条、我回过 → 聊过；c：打过招呼但没回 → 新招呼。
        assertEquals(1, counts[NEARBY_CAT_CHATTED])
        assertEquals(1, counts[NEARBY_CAT_NEW_GREETING])
        assertEquals(1, counts[NEARBY_CAT_PROMOTED])
    }

    @Test
    fun `unread covers greeting messages and unseen knocks`() {
        val data = WechatData(
            nearbyPeople = listOf(person("a"), person("b"), person("c")),
            chats = listOf(chat("a", knockSeen = true), chat("b", knockSeen = false)),
        )
        assertTrue(nearbyHasUnread(data, person("a")))
        assertTrue(nearbyHasUnread(data, person("b")))
        assertFalse(nearbyHasUnread(data, person("c")))
    }

    @Test
    fun `promoted people never show greeting unread`() {
        // 2026-12-27 修复「头像跳、发消息进去是空的」：敲门误落到已转正的人时，
        // 打招呼通道的未读对转正者一律不显示（读侧兜底，写侧 applyKnockEvents 同口径拦截）。
        val data = WechatData(
            nearbyPeople = listOf(person("a", promotedContactId = "c1")),
            chats = listOf(chat("a", knockSeen = false)),
        )
        assertFalse(nearbyHasUnread(data, person("a", promotedContactId = "c1")))
        assertEquals(0, app.tellev.core.wechat.WechatGreetingOps.unreadGreetingCount(data, "a"))
        assertFalse(nearbyIsNewGreeting(data, person("a", promotedContactId = "c1")))
    }

    @Test
    fun `chatted requires a reply from me`() {
        // 只有对方的开场白、没回过 → 新招呼，不是聊过；我回了一条 → 聊过。
        val base = WechatData(
            nearbyPeople = listOf(person("a", greetedMe = true)),
            chats = listOf(chat("a", knockSeen = true)),
        )
        assertTrue(nearbyIsNewGreeting(base, person("a", greetedMe = true)))
        assertFalse(nearbyHasReplied(base, person("a")))
        val replied = base.copy(chats = listOf(withReply(chat("a", knockSeen = true))))
        assertTrue(nearbyHasReplied(replied, person("a")))
        assertFalse(nearbyIsNewGreeting(replied, person("a", greetedMe = true)))
    }

    @Test
    fun `promoted counts as chatted once the formal chat has my message`() {
        // 转正后打招呼会话已并进正式私聊（nearbyPersonId 清空）：私聊里有我发的消息就算聊过。
        val formal = WxChat(
            id = "c1",
            type = WX_CHAT_SINGLE,
            contactId = "c1",
            messages = listOf(WxMessage(id = "f1", senderId = WX_ME, text = "嗨", createdAtMillis = 3L)),
        )
        val data = WechatData(
            nearbyPeople = listOf(person("a", promotedContactId = "c1")),
            chats = listOf(formal),
        )
        assertTrue(nearbyHasReplied(data, person("a", promotedContactId = "c1")))
        assertFalse(nearbyIsNewGreeting(data, person("a", promotedContactId = "c1")))
    }

    @Test
    fun `in category matches the chip definitions`() {
        val data = WechatData(
            nearbyPeople = listOf(person("a", isNew = true, greetedMe = true)),
            chats = listOf(chat("a", knockSeen = false)),
        )
        val p = person("a", isNew = true, greetedMe = true)
        assertTrue(nearbyInCategory(data, p, NEARBY_CAT_ALL))
        assertTrue(nearbyInCategory(data, p, NEARBY_CAT_NEW))
        assertTrue(nearbyInCategory(data, p, NEARBY_CAT_NEW_GREETING))
        assertFalse(nearbyInCategory(data, p, NEARBY_CAT_CHATTED))
        assertFalse(nearbyInCategory(data, p, NEARBY_CAT_PROMOTED))
    }

    @Test
    fun `mood refresh targets drop this round's new people when serial`() {
        val old = person("old", promotedContactId = "c1")
        val fresh = person("fresh", isNew = true)
        val data = WechatData(nearbyPeople = listOf(old, fresh))
        // 强制全量：本地人都在（转正者也刷），排除名单直接不进请求。
        val forced = nearbyMoodRefreshTargets(data, force = true, segment = "seg", excludePersonIds = setOf("fresh"))
        assertEquals(listOf("old"), forced.map { it.id })
        // 不带排除名单（并行分支）：全量都在。
        val all = nearbyMoodRefreshTargets(data, force = true, segment = "seg")
        assertEquals(listOf("old", "fresh"), all.map { it.id })
    }
}
