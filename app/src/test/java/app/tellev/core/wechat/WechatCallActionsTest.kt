package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通话动作（§8.5 通话互动增强）的纯逻辑：内置清单、连戳计数句与连戳合并目标。
 * 界面语言在 JVM 测试里走 fallback 中文（UiStrings 无 Resources）。
 */
class WechatCallActionsTest {

    private fun chat(vararg messages: WxMessage) = WxChat(
        id = "p1", type = WX_CHAT_SINGLE, contactId = "p1", messages = messages.toList(),
    )

    private fun poke(id: String, text: String, createdAtMillis: Long) = WxMessage(
        id = id, senderId = WX_ME, type = WX_MSG_TEXT, text = text,
        createdAtMillis = createdAtMillis, callId = "c1", act = WX_CALL_ACT_POKE,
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

    @Test fun `poke count reads the trailing number of the merge sentence`() {
        assertEquals(1, WechatCallActions.pokeCount("（戳了戳你）"))
        assertEquals(3, WechatCallActions.pokeCount(WechatCallActions.pokeSentence(3)))
        assertEquals(10, WechatCallActions.pokeCount(WechatCallActions.pokeSentence(10)))
    }

    @Test fun `poke merge target needs a pending un-replied poke inside the window`() {
        val reply = WxMessage(
            id = "r1", senderId = "p1", type = WX_MSG_TEXT, text = "怎么了",
            createdAtMillis = 4L, fromAi = true,
        )
        // 窗口内：最后一条未被回复的戳 → 命中。
        val fresh = chat(poke("a1", "（戳了戳你）", 1L))
        assertEquals(
            "a1",
            WechatCallActions.pokeMergeTarget(
                fresh, "c1", lastPokeAtMillis = 1000L, wallNowMillis = 2000L,
            )?.id,
        )
        // 超过 1.5s 窗口：不合并（新开一条）。
        assertNull(
            WechatCallActions.pokeMergeTarget(
                fresh, "c1", lastPokeAtMillis = 0L, wallNowMillis = 2000L,
            ),
        )
        assertNull(
            WechatCallActions.pokeMergeTarget(
                fresh, "c1", lastPokeAtMillis = 400L, wallNowMillis = 2000L,
            ),
        )
        // 已被回复（戳在最后一条 AI 消息之前）：不再是待回复，不合并。
        val answered = chat(poke("a1", "（戳了戳你）", 1L), reply)
        assertNull(
            WechatCallActions.pokeMergeTarget(
                answered, "c1", lastPokeAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
        // 别场通话的戳不算。
        val otherCall = chat(poke("a1", "（戳了戳你）", 1L).copy(callId = "c2"))
        assertNull(
            WechatCallActions.pokeMergeTarget(
                otherCall, "c1", lastPokeAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
        // 不是戳的普通消息不算。
        val plain = chat(WxMessage(id = "t1", senderId = WX_ME, text = "在吗", createdAtMillis = 1L))
        assertNull(
            WechatCallActions.pokeMergeTarget(
                plain, "c1", lastPokeAtMillis = 1000L, wallNowMillis = 1500L,
            ),
        )
    }
}
