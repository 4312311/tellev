package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通话动作（§8.5 通话互动增强）的纯逻辑：内置清单、连发计数句与连发合并目标。
 * 界面语言在 JVM 测试里走 fallback 中文（UiStrings 无 Resources）。
 */
class WechatCallActionsTest {

    private fun chat(vararg messages: WxMessage) = WxChat(
        id = "p1", type = WX_CHAT_SINGLE, contactId = "p1", messages = messages.toList(),
    )

    private fun act(id: String, text: String, createdAtMillis: Long) = WxMessage(
        id = id, senderId = WX_ME, type = WX_MSG_TEXT, text = text,
        createdAtMillis = createdAtMillis, callId = "c1", act = id,
    )

    @Test fun `builtin list has four actions with localized labels and the heart emoji`() {
        val builtin = WechatCallActions.builtin()
        assertEquals(4, builtin.size)
        assertEquals(
            listOf(WX_CALL_ACT_POKE, WX_CALL_ACT_CLOSEUP, WX_CALL_ACT_SILENT, WX_CALL_ACT_HEART),
            builtin.map { it.id },
        )
        assertEquals("❤️", builtin[3].emoji)
        assertEquals("", builtin[0].emoji)
        // 内置的句子与标签都不为空（界面语言现算）。
        assertTrue(builtin.all { it.label.isNotBlank() && it.text.isNotBlank() })
    }

    @Test fun `effective falls back to builtin for null or empty custom lists`() {
        assertEquals(WechatCallActions.builtin(), WechatCallActions.effective(null))
        assertEquals(WechatCallActions.builtin(), WechatCallActions.effective(emptyList()))
        val custom = listOf(WxCallAction("x", "X", "（X）"))
        assertEquals(custom, WechatCallActions.effective(custom))
    }

    @Test fun `poke and heart are mergeable, custom actions are not`() {
        assertTrue(WechatCallActions.isMergeable(WX_CALL_ACT_POKE))
        assertTrue(WechatCallActions.isMergeable(WX_CALL_ACT_HEART))
        assertFalse(WechatCallActions.isMergeable(WX_CALL_ACT_CLOSEUP))
        assertFalse(WechatCallActions.isMergeable("custom-1"))
        assertFalse(WechatCallActions.isMergeable(null))
    }

    @Test fun `merge count reads the trailing number and has no upper bound`() {
        assertEquals(1, WechatCallActions.mergeCount("（戳了戳你）"))
        assertEquals(3, WechatCallActions.mergeCount(WechatCallActions.countSentence(WX_CALL_ACT_POKE, 3)))
        assertEquals(100, WechatCallActions.mergeCount(WechatCallActions.countSentence(WX_CALL_ACT_POKE, 100)))
        // 计数句没有上限：多大都照拼、照解析。
        assertEquals(999, WechatCallActions.mergeCount(WechatCallActions.countSentence(WX_CALL_ACT_HEART, 999)))
        assertTrue(WechatCallActions.countSentence(WX_CALL_ACT_HEART, 5).contains("5"))
    }

    @Test fun `merge target needs a pending un-replied action inside the sliding window`() {
        val reply = WxMessage(
            id = "r1", senderId = "p1", type = WX_MSG_TEXT, text = "怎么了",
            createdAtMillis = 4L, fromAi = true,
        )
        // 窗口内：最后一条未被回复的动作 → 命中。
        val fresh = chat(act(WX_CALL_ACT_POKE, "（戳了戳你）", 1L))
        assertEquals(
            "a1".let { fresh.messages.first().id },
            WechatCallActions.mergeTarget(
                fresh, "c1", WX_CALL_ACT_POKE,
                lastActionAtMillis = 1000L, wallNowMillis = 2000L,
            )?.id,
        )
        // 超过 1.5s 窗口（最后一次触发起算）：不合并（新开一条）。
        assertNull(
            WechatCallActions.mergeTarget(
                fresh, "c1", WX_CALL_ACT_POKE,
                lastActionAtMillis = 0L, wallNowMillis = 2000L,
            ),
        )
        assertNull(
            WechatCallActions.mergeTarget(
                fresh, "c1", WX_CALL_ACT_POKE,
                lastActionAtMillis = 400L, wallNowMillis = 2000L,
            ),
        )
        // 已被回复（动作在最后一条 AI 消息之前）：不再是待回复，不合并。
        val answered = chat(act(WX_CALL_ACT_POKE, "（戳了戳你）", 1L), reply)
        assertNull(
            WechatCallActions.mergeTarget(
                answered, "c1", WX_CALL_ACT_POKE,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
        // 同类才合并：戳不会并进爱心那条。
        val heart = chat(act(WX_CALL_ACT_HEART, "（给你发了个爱心）", 1L))
        assertNull(
            WechatCallActions.mergeTarget(
                heart, "c1", WX_CALL_ACT_POKE,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
        assertEquals(
            heart.messages.first().id,
            WechatCallActions.mergeTarget(
                heart, "c1", WX_CALL_ACT_HEART,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            )?.id,
        )
        // 别场通话的动作不算。
        val otherCall = chat(act(WX_CALL_ACT_POKE, "（戳了戳你）", 1L).copy(callId = "c2"))
        assertNull(
            WechatCallActions.mergeTarget(
                otherCall, "c1", WX_CALL_ACT_POKE,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
        // 不是动作的普通消息不算。
        val plain = chat(WxMessage(id = "t1", senderId = WX_ME, text = "在吗", createdAtMillis = 1L))
        assertNull(
            WechatCallActions.mergeTarget(
                plain, "c1", WX_CALL_ACT_POKE,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
    }
}
