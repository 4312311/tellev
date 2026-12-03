package app.tellev.core.wechat

import app.tellev.core.extension.ExtensionSettingsStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** API source for phone-side generation. */
const val WX_API_MAIN = "main"
const val WX_API_CUSTOM = "custom"

/**
 * Global WeChat module settings (app-wide, not per session), persisted in the extension settings
 * JSON under the `wechat` extension id. Blank prompt fields fall back to the built-in defaults in
 * [WechatPromptKit] at assembly time, so shipping improved defaults does not rewrite user data.
 */
@Serializable
data class WechatSettings(
    /** [WX_API_MAIN] = reuse the main chat provider; [WX_API_CUSTOM] = separate provider id. */
    val apiMode: String = WX_API_MAIN,
    /** Selected provider id when [apiMode] is custom (built-in catalog id or `custom:<name>`). */
    val customProviderId: String = "",
    /** 破限提示词: prepended to every phone-side request. */
    val jailbreakPrompt: String = "",
    /** 聊天提示词: single/group chat output rules (the {{...}} macros are expanded per request). */
    val chatPrompt: String = "",
    /** 朋友圈提示词: reserved for the moments phase. */
    val momentsPrompt: String = "",
    /** AI 联系人生成规则; blank = built-in default. */
    val aiContactPrompt: String = "",
    /** Phone-only world book ids; contents are injected into phone-side requests only. */
    val worldBookIds: List<String> = emptyList(),
    /** Carry recent story floors into phone requests as background context. */
    val includeStoryContext: Boolean = true,
    /** How many most-recent floors to include (each truncated). */
    val storyContextFloors: Int = 10,
    /** Story context truncation per floor, in characters. */
    val storyContextFloorCharLimit: Int = 400,
    /** How many recent window messages to include as chat history. */
    val historyMessageLimit: Int = 40,
    /** Generation sampling temperature for phone requests. */
    val temperature: Double = 0.7,
    /** Max tokens for a phone reply. */
    val maxTokens: Int = 1024,
)

/** Typed accessor over [ExtensionSettingsStore] for [WechatSettings] (media-gen store pattern). */
class WechatSettingsStore(private val settingsStore: ExtensionSettingsStore) {

    suspend fun load(): WechatSettings = runCatching {
        val root = settingsStore.getSettings(EXTENSION_ID)
        val element = root[SETTINGS_KEY] ?: return@runCatching WechatSettings()
        json.decodeFromJsonElement(WechatSettings.serializer(), element.jsonObject)
    }.getOrDefault(WechatSettings())

    suspend fun save(settings: WechatSettings) {
        val root = settingsStore.getSettings(EXTENSION_ID)
        val merged = JsonObject(
            root.toMutableMap().apply {
                put(SETTINGS_KEY, json.encodeToJsonElement(WechatSettings.serializer(), settings))
            }
        )
        settingsStore.saveSettings(EXTENSION_ID, merged)
    }

    companion object {
        const val EXTENSION_ID = "wechat"
        const val SETTINGS_KEY = "settings"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
