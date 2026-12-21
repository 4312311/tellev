package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通话动作 / 道具（§8.5 + 2026-12-21 修正轮）的纯逻辑：内置清单、道具解析（带次数）与
 * 道具连发合并目标。界面语言在 JVM 测试里走 fallback 中文（UiStrings 无 Resources）。
 */
class WechatCallActionsTest {

    private fun chat(vararg messages: WxMessage) = WxChat(
        id = "p1", type = WX_CHAT_SINGLE, contactId = "p1", messages = messages.toList(),
    )

    private fun act(id: String, text: String, createdAtMillis: Long) = WxMessage(
        id = id, senderId = WX_ME, type = WX_MSG_TEXT, text = text,
        createdAtMillis = createdAtMillis, callId = "c1", act = id,
    )

    private val poke = WxCallProps.byId(WX_CALL_PROP_POKE)!!
    private val heart = WxCallProps.byId(WX_CALL_PROP_HEART)!!

    @Test fun `builtin list has the two prompt-only actions`() {
        val builtin = WechatCallActions.builtin()
        assertEquals(2, builtin.size)
        assertEquals(
            listOf(WX_CALL_ACT_CLOSEUP, WX_CALL_ACT_SILENT),
            builtin.map { it.id },
        )
        // 互动型的戳一戳 / 爱心已归入道具（2026-12-21 修正轮），不再是动作。
        assertTrue(builtin.none { it.id == WX_CALL_PROP_POKE || it.id == WX_CALL_PROP_HEART })
        // 内置的句子与标签都不为空（界面语言现算）。
        assertTrue(builtin.all { it.label.isNotBlank() && it.text.isNotBlank() })
    }

    @Test fun `effective falls back to builtin for null or empty custom lists`() {
        assertEquals(WechatCallActions.builtin(), WechatCallActions.effective(null))
        assertEquals(WechatCallActions.builtin(), WechatCallActions.effective(emptyList()))
        val custom = listOf(WxCallAction("x", "X", "（X）"))
        assertEquals(custom, WechatCallActions.effective(custom))
    }

    @Test fun `props resolve by id and chinese name with lenient matching`() {
        assertEquals(5, WxCallProps.all.size)
        assertEquals(poke, WxCallProps.resolve("戳一戳"))
        assertEquals(heart, WxCallProps.resolve("爱心"))
        assertEquals(WxCallProps.byId(WX_CALL_PROP_HAMMER), WxCallProps.resolve("hammer"))
        assertEquals(WxCallProps.byId(WX_CALL_PROP_LIPS), WxCallProps.resolve("口红印"))
        assertNull(WxCallProps.resolve("不存在的道具"))
    }

    @Test fun `parseAct reads name and optional count`() {
        val (prop, count) = WxCallProps.parseAct("prop:戳一戳:3")
        assertEquals(poke, prop)
        assertEquals(3, count)
        assertEquals(poke, WxCallProps.parseAct("prop:戳一戳").first)
        assertEquals(1, WxCallProps.parseAct("prop:戳一戳").second)
        // 次数不是数字 / 小于 1 时不炸。
        assertEquals(1, WxCallProps.parseAct("prop:戳一戳:x").second)
        assertEquals(1, WxCallProps.parseAct("prop:戳一戳:0").second)
        // 全角冒号与 actOf 往返。
        assertEquals(poke to 2, WxCallProps.parseAct(WxCallProps.actOf(poke, 2)))
        assertNull(WxCallProps.parseAct("act").first)
        assertNull(WxCallProps.parseAct(null).first)
    }

    @Test fun `poke and heart prop messages are mergeable, others are not`() {
        assertTrue(WechatCallActions.mergeableProp(WxCallProps.actOf(poke)) != null)
        assertTrue(WechatCallActions.mergeableProp(WxCallProps.actOf(heart)) != null)
        assertNull(WechatCallActions.mergeableProp(WxCallProps.actOf(WxCallProps.byId(WX_CALL_PROP_HAMMER)!!)))
        assertNull(WechatCallActions.mergeableProp(WX_CALL_ACT_CLOSEUP))
        assertNull(WechatCallActions.mergeableProp(null))
    }

    @Test fun `merge target needs a pending un-replied prop inside the sliding window`() {
        val reply = WxMessage(
            id = "r1", senderId = "p1", type = WX_MSG_TEXT, text = "怎么了",
            createdAtMillis = 4L, fromAi = true,
        )
        // 窗口内：最后一条未被回复的同类道具 → 命中（次数写在 act 里，旧次数不影响命中）。
        val fresh = chat(act(WxCallProps.actOf(poke, 2), "[prop:戳一戳:2]", 1L))
        assertEquals(
            fresh.messages.first().id,
            WechatCallActions.mergeTarget(
                fresh, "c1", poke,
                lastActionAtMillis = 1000L, wallNowMillis = 2000L,
            )?.id,
        )
        // 超过 1.5s 窗口（最后一次触发起算）：不合并（新开一条）。
        assertNull(
            WechatCallActions.mergeTarget(
                fresh, "c1", poke,
                lastActionAtMillis = 0L, wallNowMillis = 2000L,
            ),
        )
        assertNull(
            WechatCallActions.mergeTarget(
                fresh, "c1", poke,
                lastActionAtMillis = 400L, wallNowMillis = 2000L,
            ),
        )
        // 已被回复（道具在最后一条 AI 消息之前）：不再是待回复，不合并。
        val answered = chat(act(WxCallProps.actOf(poke), "[prop:戳一戳]", 1L), reply)
        assertNull(
            WechatCallActions.mergeTarget(
                answered, "c1", poke,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
        // 同类才合并：戳不会并进爱心那条。
        val heartMsg = chat(act(WxCallProps.actOf(heart), "[prop:爱心]", 1L))
        assertNull(
            WechatCallActions.mergeTarget(
                heartMsg, "c1", poke,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
        assertEquals(
            heartMsg.messages.first().id,
            WechatCallActions.mergeTarget(
                heartMsg, "c1", heart,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            )?.id,
        )
        // 别场通话的道具不算。
        val otherCall = chat(act(WxCallProps.actOf(poke), "[prop:戳一戳]", 1L).copy(callId = "c2"))
        assertNull(
            WechatCallActions.mergeTarget(
                otherCall, "c1", poke,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
        // 不是道具的普通消息不算。
        val plain = chat(WxMessage(id = "t1", senderId = WX_ME, text = "在吗", createdAtMillis = 1L))
        assertNull(
            WechatCallActions.mergeTarget(
                plain, "c1", poke,
                lastActionAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
    }
}
