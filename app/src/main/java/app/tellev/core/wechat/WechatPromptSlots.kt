package app.tellev.core.wechat

import kotlinx.serialization.Serializable
import java.util.UUID

/** A prompt the user wrote for a slot. The built-in text is never one of these (see [WechatPromptSlot]). */
@Serializable
data class WechatPromptPreset(
    /** Fixed for the preset's life; a slot's selection points at it, so renaming changes nothing else. */
    val id: String,
    /** What the slot's picker shows. */
    val name: String,
    /** The text a request is built from. Blank counts as no text: the slot falls back to its built-in one. */
    val text: String,
)

/** A fresh id for a new [WechatPromptPreset]. */
fun newPromptPresetId(): String = "p-${UUID.randomUUID().toString().substring(0, 8)}"

/**
 * The prompt slots of the WeChat module. Each slot offers its built-in text — the same on every
 * phone, read-only — plus whatever presets the user added for it ([WechatSettings.promptPresets]).
 */
enum class WechatPromptSlot(val id: String) {
    /** Prepended to every phone-side request. */
    JAILBREAK("jailbreak"),
    /** Output rules of a one-on-one window. */
    SINGLE("single"),
    /** Output rules of a group window. */
    GROUP("group"),
    /** The rules the story chat gets for the WeChat inside it (injected as a world book entry). */
    STORY("story"),
    /** Rules of the request that writes the contacts. */
    AI_CONTACTS("aiContacts"),
    /** Rules of the moments requests (refresh / 生成互动). */
    MOMENTS("moments");

    /**
     * The built-in text. It lives in the app and not on the phone, so a new build's wording
     * reaches every user of the slot, and a user's own presets are never rewritten.
     */
    fun defaultText(): String = when (this) {
        JAILBREAK -> WechatPromptKit.INITIAL_JAILBREAK_PROMPT
        SINGLE -> WechatPromptKit.initialSingleChatPrompt()
        GROUP -> WechatPromptKit.initialGroupChatPrompt()
        STORY -> WechatPromptKit.initialStoryWechatPrompt()
        AI_CONTACTS -> WechatPromptKit.initialContactPrompt()
        MOMENTS -> WechatPromptKit.initialMomentsPrompt()
    }
}

/** The presets a slot has. */
fun WechatSettings.promptPresets(slot: WechatPromptSlot): List<WechatPromptPreset> = promptPresets[slot.id].orEmpty()

/**
 * The preset a slot has picked, or null when it is on its built-in text: nothing is picked, the
 * pick points at a preset that is gone, or the picked preset has no text.
 */
fun WechatSettings.pickedPrompt(slot: WechatPromptSlot): WechatPromptPreset? {
    val pickedId = promptSelection[slot.id] ?: return null
    return promptPresets(slot).firstOrNull { it.id == pickedId && it.text.isNotBlank() }
}

/** The text a request is built from for [slot]: the picked preset's, else the built-in one. */
fun WechatSettings.promptText(slot: WechatPromptSlot): String =
    pickedPrompt(slot)?.let { it.text.trim() } ?: slot.defaultText()
