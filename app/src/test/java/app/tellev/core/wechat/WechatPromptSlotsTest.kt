package app.tellev.core.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WechatPromptSlotsTest {
    /** [base] with one preset for [slot] and the slot picked on it. */
    private fun using(slot: WechatPromptSlot, text: String, base: WechatSettings = WechatSettings()) = base.copy(
        promptPresets = base.promptPresets + (slot.id to listOf(WechatPromptPreset("id", "我的版本", text))),
        promptSelection = base.promptSelection + (slot.id to "id"),
    )

    @Test fun `a slot with nothing picked uses its built-in text`() {
        val settings = WechatSettings()
        val defaults = WechatPromptSlot.entries.map { it.defaultText() }
        // Every slot has one, each its own.
        assertTrue(defaults.all { it.isNotBlank() })
        assertEquals(defaults.size, defaults.toSet().size)
        for (slot in WechatPromptSlot.entries) {
            assertEquals(slot.defaultText(), settings.promptText(slot))
            assertNull(settings.pickedPrompt(slot))
        }
    }

    @Test fun `the picked preset's text is what the slot sends`() {
        val settings = using(WechatPromptSlot.GROUP, "  群聊专属规则\n")
        assertEquals("群聊专属规则", settings.promptText(WechatPromptSlot.GROUP))
        assertEquals("我的版本", settings.pickedPrompt(WechatPromptSlot.GROUP)?.name)
        // Only that slot: the others still send their built-in texts.
        assertEquals(WechatPromptSlot.SINGLE.defaultText(), settings.promptText(WechatPromptSlot.SINGLE))
    }

    @Test fun `a pick that points at nothing, or at a blank preset, falls back to the built-in text`() {
        val slot = WechatPromptSlot.STORY
        val gone = WechatSettings(promptSelection = mapOf(slot.id to "deleted"))
        assertEquals(slot.defaultText(), gone.promptText(slot))
        assertNull(gone.pickedPrompt(slot))

        val blank = using(slot, "   ")
        assertEquals(slot.defaultText(), blank.promptText(slot))
        assertNull(blank.pickedPrompt(slot))
    }

    @Test fun `presets belong to their own slot`() {
        val settings = using(WechatPromptSlot.MOMENTS, "朋友圈规则")
        assertEquals(1, settings.promptPresets(WechatPromptSlot.MOMENTS).size)
        assertTrue(settings.promptPresets(WechatPromptSlot.JAILBREAK).isEmpty())
        assertFalse(settings.promptText(WechatPromptSlot.JAILBREAK).contains("朋友圈规则"))
    }

    @Test fun `new preset ids do not repeat`() {
        val ids = List(200) { newPromptPresetId() }
        assertEquals(ids.size, ids.toSet().size)
    }
}
