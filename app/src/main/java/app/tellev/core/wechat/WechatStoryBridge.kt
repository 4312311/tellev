package app.tellev.core.wechat

import app.tellev.core.model.WorldBook
import app.tellev.core.model.WorldBookEntry
import app.tellev.core.prompt.WorldInfoPosition

/**
 * Hands the story chat the phone's WeChat side, as world book entries the main chat adds to
 * its active books for every request (see GenerationRuntimeResolver):
 *  - the rules: the user's 「正文微信提示词」 with the phone's facts filled into its story
 *    variables ([WechatPromptKit.storyEntryContent]), as one constant entry — so the story's
 *    model knows who is on the phone, what was said in every window, what is still unanswered
 *    — and can answer in `<wechat>` blocks, which the phone then imports
 *    ([WechatComms.syncWithStory]);
 *  - the time tag, said once more next to where the model writes ([timeTagEntry]).
 */
class WechatStoryBridge(
    private val store: WechatStore,
    private val settingsStore: WechatSettingsStore,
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
        // 用户信息是微信自有存档（跟随正文身份拷贝一次），不实时读 App。
        val data = runCatching { store.read(id) }.getOrNull() ?: return null
        val settings = runCatching { settingsStore.load() }.getOrNull() ?: return null
        // Null when the phone has nobody on it: nothing to tell the story then.
        val content = WechatPromptKit.storyEntryContent(
            settings.promptText(WechatPromptSlot.STORY), data, settings.storyInjectMaxMessages, settings.storyInjectMaxMoments,
            settings.slotTier(WechatPromptSlot.STORY),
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
                    // ↓Char (after the character definitions): cards keep personas at ↑Char
                    // and their deeper lore at ↓Char, and a position bucket always renders
                    // before any ↓Char entry — this must join the card's deeper lore for the
                    // big order below to put it last (verified with the 熟女双人的夜恋 card).
                    position = WorldInfoPosition.AFTER.value,
                    // The user asked for this injection; the world-info budget must not drop it.
                    ignoreBudget = true,
                    comment = "正文里的微信",
                ),
                timeTagEntry(),
            ),
        )
    }

    companion object {
        const val STORY_BOOK_ID = "__wechat_story"
        const val STORY_BOOK_NAME = "微信（正文）"
        const val STORY_ENTRY_ID = "rules"
        const val TIME_ENTRY_ID = "time-tag"

        /**
         * After the card's own entries: world info sorts ascending by order within one
         * position bucket, so a large order only helps once this entry sits in the last
         * bucket (↓Char) — cards commonly keep their personas at ↑Char and everything else
         * at ↓Char, and order alone would then leave it stuck mid-lore. This entry — the
         * one block whose chat records and moments change every turn — ends up the last
         * thing read before the chat history. Only a card entry at ↓Char with a yet larger
         * order would come after it.
         */
        private const val STORY_INSERTION_ORDER = 100_000

        /**
         * The one thing every story reply owes the phone, said right where the model writes.
         * The rules entry sits with the rest of the world info, far above the chat; after a
         * long floor of story the model now and then drops the `<CurrentDateTime>` tag on the
         * way from the narrative to whatever format follows it — most often on floors that had
         * no WeChat in them — and the phone then cannot date the floor. This entry goes into
         * the chat, one message from the end, so it is the last thing read before the reply;
         * it rides whatever text the story slot uses, the user's own included. It is a
         * reminder, not the rule: the format and the reasoning stay in the rules entry.
         */
        private fun timeTagEntry() = WorldBookEntry(
            id = TIME_ENTRY_ID,
            keys = emptyList(),
            content = "【时间标签 · 每次回复必有】这次回复要带一个 <CurrentDateTime>年-月-日 时:分</CurrentDateTime>，" +
                "表示这段正文结束时的时间。只写正文、没有任何微信内容时也必须写，一次都不能漏。" +
                "位置：所有 <wechat>、<moments> 块的后面；没有块就紧跟在正文叙述结束的地方。" +
                "时间按剧情自己的时间线写，不能早于微信聊天记录里最晚一条消息的时间。",
            enabled = true,
            constant = true,
            insertionOrder = STORY_INSERTION_ORDER,
            ignoreBudget = true,
            comment = "时间标签提醒",
            // Into the chat, one message from the end, as a system line.
            position = WorldInfoPosition.AT_DEPTH.value,
            depth = 1,
            role = 0,
        )
    }
}
