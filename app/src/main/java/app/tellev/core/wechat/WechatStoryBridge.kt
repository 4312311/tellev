package app.tellev.core.wechat

import app.tellev.core.model.WorldBook
import app.tellev.core.model.WorldBookEntry

/**
 * Hands the story chat the phone's WeChat side: the user's 「正文微信提示词」 rules with the
 * phone's facts filled into its story variables ([WechatPromptKit.storyEntryContent]), as one
 * constant world book entry. The main chat adds it to its active world books for every request (see
 * GenerationRuntimeResolver), so the story's model knows who is on the phone, what was said in
 * every window, what is still unanswered and where the shared clock stands — and can answer in
 * `<wechat>` blocks, which the phone then imports ([WechatComms.syncWithStory]).
 */
class WechatStoryBridge(
    private val store: WechatStore,
    private val settingsStore: WechatSettingsStore,
    /**
     * The app's current persona (null when none), so the phone's "我" inherits its name the
     * same way the phone-side requests do ([withUser]); the story's `{{wxMe}}` then shows it.
     */
    private val personaProvider: (suspend () -> app.tellev.core.model.Persona?)? = null,
    /**
     * App 级「使用微信」开关。false 时正文上下文不注入任何微信内容（这是微信进
     * 正文的唯一通道），返回 null 即可整体跳过。默认恒真。
     */
    private val enabled: () -> Boolean = { true },
) {
    /** The conversation whose phone the story is told about; the phone sets it as it binds. */
    @Volatile
    var sessionId: String? = null

    /** The world book to inject; null when there is no phone (yet) to tell the story about. */
    suspend fun storyWorldBook(): WorldBook? {
        if (!enabled()) return null
        val id = sessionId ?: return null
        val data = (runCatching { store.read(id) }.getOrNull() ?: return null)
            .withUser(personaProvider?.invoke())
        val settings = runCatching { settingsStore.load() }.getOrNull() ?: return null
        val rules = settings.storyWechatPrompt.ifBlank { WechatPromptKit.initialStoryWechatPrompt() }
        // Null when the phone has nobody on it: nothing to tell the story then.
        val content = WechatPromptKit.storyEntryContent(
            rules, data, settings.storyInjectMaxMessages, settings.storyInjectMaxMoments,
        ) ?: return null
        return WorldBook(
            id = STORY_BOOK_ID,
            name = STORY_BOOK_NAME,
            entries = listOf(
                WorldBookEntry(
                    id = STORY_ENTRY_ID,
                    keys = emptyList(),
                    content = content,
                    enabled = true,
                    constant = true,
                    insertionOrder = STORY_INSERTION_ORDER,
                    // The user asked for this injection; the world-info budget must not drop it.
                    ignoreBudget = true,
                    comment = "正文里的微信",
                ),
            ),
        )
    }

    companion object {
        const val STORY_BOOK_ID = "__wechat_story"
        const val STORY_BOOK_NAME = "微信（正文）"
        private const val STORY_ENTRY_ID = "rules"

        /** Before the usual 100-order entries: it frames how the reply is to be written. */
        private const val STORY_INSERTION_ORDER = 1000
    }
}
