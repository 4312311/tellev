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

/** WeChat page theme: [WX_WX_THEME_FOLLOW_APP] skins the page with the app's accent color. */
const val WX_WX_THEME_FOLLOW_APP = "follow_app"
/** WeChat page theme: the stock light WeChat look (official green), regardless of app theme. */
const val WX_WX_THEME_CLASSIC = "classic"
/** WeChat page theme: the stock dark WeChat look (official green on near-black). */
const val WX_WX_THEME_NIGHT = "night"

/**
 * Global WeChat module settings (app-wide, not per session), persisted in the extension settings
 * JSON under the `wechat` extension id. Blank prompt fields fall back to the built-in defaults in
 * [WechatPromptKit] at assembly time, so shipping improved defaults does not rewrite user data.
 */
@Serializable
data class WechatSettings(
    /** [WX_API_MAIN] = reuse the main chat provider; [WX_API_CUSTOM] = the fields below. */
    val apiMode: String = WX_API_MAIN,
    /** Legacy: a provider id from the main settings. Unused since the custom mode grew its own URL/key/model fields. */
    val customProviderId: String = "",
    /** 独立 API 的接口地址（Base URL，同主设置的自定义服务；/v1 拼接去重由适配器处理）。 */
    val customBaseUrl: String = "",
    /** 独立 API 的模型名。 */
    val customModel: String = "",
    /** 模型列表路径与对话接口路径：不同中转的拼接习惯不同，可改（同主设置的高级兼容字段）。 */
    val customModelsPath: String = "/v1/models",
    val customChatPath: String = "/v1/chat/completions",
    /** 破限提示词: prepended to every phone-side request. */
    val jailbreakPrompt: String = "",
    /** 聊天提示词 (legacy): applied to both windows when the split slots below are blank. */
    val chatPrompt: String = "",
    /** 单聊提示词: one-on-one window output rules; blank = built-in default. */
    val singleChatPrompt: String = "",
    /** 群聊提示词: group window output rules; blank = built-in default. */
    val groupChatPrompt: String = "",
    /** 朋友圈提示词: the rules of the moments requests (refresh / 生成互动). */
    val momentsPrompt: String = "",
    /** AI 联系人生成规则; blank = built-in default. */
    val aiContactPrompt: String = "",
    /**
     * World books attached to the phone — legacy, app-wide. These now live per conversation
     * ([WechatSessionSettings]); the value here only seeds a conversation's phone the first
     * time it is opened, and nothing reads it afterwards.
     */
    val worldBookIds: List<String> = emptyList(),
    /** Character budget for the attached world books per request; 0 = unlimited. */
    val worldBookCharLimit: Int = 24000,
    /** Legacy app-wide entry exclusions (see [worldBookIds]); seeds [WechatSessionSettings] once. */
    val worldBookExcludedEntries: Map<String, List<String>> = emptyMap(),
    /** Carry recent story floors into phone requests as background context. */
    val includeStoryContext: Boolean = true,
    /** Legacy app-wide story floor count / filter (see [worldBookIds]); seeds the conversation once. */
    val storyContextFloors: Int = 10,
    val storyContextFilter: String = WX_STORY_FILTER_INSIDE,
    val storyContextFilterTags: String = "",
    /** How many recent window messages to include as chat history. */
    val historyMessageLimit: Int = 40,
    /** Generation sampling temperature for phone requests. */
    val temperature: Double = 0.7,
    /**
     * Max tokens for a phone reply. Reasoning models spend it on hidden reasoning first, so a
     * small value can leave the reply itself empty.
     */
    val maxTokens: Int = 20000,
    /**
     * 正文微信提示词: the rules the story chat gets for writing WeChat replies inside the
     * story (injected like a constant world book entry); blank = built-in default.
     */
    val storyWechatPrompt: String = "",
    /** Most recent messages per conversation that go into the story's request with those rules. */
    val storyInjectMaxMessages: Int = 200,
    /** Most recent moments posts that go into the story's request (`{{wxMoments}}`). */
    val storyInjectMaxMoments: Int = 10,
    /** Whether the prompt slots have been seeded with the built-in texts (one-time init). */
    val promptsInitialized: Boolean = false,
    /**
     * True once the legacy app-wide world books / story filter have been handed to the first
     * conversation that needed them, so they do not leak into other characters' phones.
     */
    val legacySessionSettingsMigrated: Boolean = false,
    /**
     * Which round of built-in texts the slots were seeded with. Slots added later are filled
     * when a stored value is below the current round ([WechatSettingsStore.PROMPT_SEED_VERSION]).
     */
    val promptSeedVersion: Int = 0,
    /**
     * WeChat page skin: [WX_WX_THEME_FOLLOW_APP] (brand color from the app accent, light/dark
     * tracks the app mode), [WX_WX_THEME_CLASSIC] (stock light WeChat) or [WX_WX_THEME_NIGHT]
     * (stock dark WeChat). Unknown values resolve to follow-app at read time.
     */
    val wxTheme: String = WX_WX_THEME_FOLLOW_APP,
)

/** Typed accessor over [ExtensionSettingsStore] for [WechatSettings] (media-gen store pattern). */
class WechatSettingsStore(private val settingsStore: ExtensionSettingsStore) {

    suspend fun load(): WechatSettings {
        val loaded = runCatching {
            val root = settingsStore.getSettings(EXTENSION_ID)
            val element = root[SETTINGS_KEY] ?: return@runCatching WechatSettings()
            json.decodeFromJsonElement(WechatSettings.serializer(), element.jsonObject)
        }.getOrDefault(WechatSettings())
        // One-time seeding: write the built-in prompt texts into the slots so the
        // settings page shows editable strings. Afterwards user edits rule; clearing
        // a slot falls back to the built-in default at request time.
        if (loaded.promptsInitialized && loaded.promptSeedVersion >= PROMPT_SEED_VERSION) return loaded
        var seeded = loaded
        if (!seeded.promptsInitialized) {
            seeded = seeded.copy(
                jailbreakPrompt = seeded.jailbreakPrompt.ifBlank { WechatPromptKit.INITIAL_JAILBREAK_PROMPT },
                singleChatPrompt = seeded.singleChatPrompt.ifBlank { WechatPromptKit.initialSingleChatPrompt() },
                groupChatPrompt = seeded.groupChatPrompt.ifBlank { WechatPromptKit.initialGroupChatPrompt() },
                aiContactPrompt = seeded.aiContactPrompt.ifBlank { WechatPromptKit.initialContactPrompt() },
                promptsInitialized = true,
            )
        }
        // Round 1 added the story-WeChat slot: fill it for phones set up before it existed.
        // (Seeded texts already on a phone are the user's to keep or reset; nothing is replaced.)
        if (seeded.promptSeedVersion < 1) {
            seeded = seeded.copy(storyWechatPrompt = seeded.storyWechatPrompt.ifBlank { WechatPromptKit.initialStoryWechatPrompt() })
        }
        // Round 2 added the moments slot (the moments phase went live).
        if (seeded.promptSeedVersion < 2) {
            seeded = seeded.copy(momentsPrompt = seeded.momentsPrompt.ifBlank { WechatPromptKit.initialMomentsPrompt() })
        }
        // Round 3 rewrote the moments protocol (posts and comments carry ids, a reply can
        // interact with the posts it writes itself): the old example taught a pattern the new
        // parser cannot route, so the two slots are replaced outright — this deliberately
        // overwrites edited texts once, because an old-format prompt cannot drive the parser.
        if (seeded.promptSeedVersion < 3) {
            seeded = seeded.copy(
                storyWechatPrompt = WechatPromptKit.initialStoryWechatPrompt(),
                momentsPrompt = WechatPromptKit.initialMomentsPrompt(),
            )
        }
        seeded = seeded.copy(promptSeedVersion = PROMPT_SEED_VERSION)
        runCatching { save(seeded) }
        return seeded
    }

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
        /** The round of built-in prompt slots the current build seeds (bump when adding a slot). */
        const val PROMPT_SEED_VERSION = 3
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}
