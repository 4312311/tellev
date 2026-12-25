package app.tellev.feature.wechat.nearby

import app.tellev.core.wechat.NearbyChatStore
import app.tellev.core.wechat.WX_CHAT_SINGLE
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxChat
import app.tellev.core.wechat.WxMessage
import app.tellev.core.wechat.WxNearbyChatMeta
import app.tellev.core.wechat.WxNearbyPerson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 附近页分类过滤（V5 §3.1）：计数与归属都是现算的纯函数——
 * 新生成 / 我打过招呼 / 对方打过招呼 / 有新消息 / 已转正。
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

    @Test
    fun `counts follow the whole list`() {
        val people = listOf(
            person("a", isNew = true),
            person("b", greetedByMe = true),
            person("c", greetedMe = true),
            person("d", promotedContactId = "c1"),
        )
        val counts = nearbyCategoryCounts(WechatData(), people)
        assertEquals(1, counts[NEARBY_CAT_NEW])
        assertEquals(1, counts[NEARBY_CAT_GREETED_ME])
        assertEquals(1, counts[NEARBY_CAT_GREETED_BY])
        assertEquals(1, counts[NEARBY_CAT_PROMOTED])
        assertEquals(0, counts[NEARBY_CAT_UNREAD])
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
    fun `in category matches the chip definitions`() {
        val data = WechatData()
        val p = person("a", isNew = true, greetedMe = true, promotedContactId = "c1")
        assertTrue(nearbyInCategory(data, p, NEARBY_CAT_ALL))
        assertTrue(nearbyInCategory(data, p, NEARBY_CAT_NEW))
        assertTrue(nearbyInCategory(data, p, NEARBY_CAT_GREETED_BY))
        assertTrue(nearbyInCategory(data, p, NEARBY_CAT_PROMOTED))
        assertFalse(nearbyInCategory(data, p, NEARBY_CAT_GREETED_ME))
        assertFalse(nearbyInCategory(data, p, NEARBY_CAT_UNREAD))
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
