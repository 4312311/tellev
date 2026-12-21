package app.tellev.core.wechat

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings

/**
 * 通话动作条的动作语义（docs/WECHAT_VIDEO_CALL_DESIGN.md §8.5）。数据只有一个动作消息
 * （[WxMessage.act] 标 id、[WxMessage.text] 是进上下文的句子）；这里放两样东西：
 * 内置动作的默认清单（label / text 界面语言现算，进上下文的语言 = 界面语言），以及
 * 连戳合并的判定与计数句——戳一戳在 1.5s 内重复点按改写最后一条未回复的戳，而不是新开一条。
 */
object WechatCallActions {

    /** 连戳合并的窗口：最后一条未被回复的戳落库后这么久内再戳，是同一条的累加。 */
    const val POKE_MERGE_WINDOW_MILLIS = 1500L

    /**
     * 内置默认动作（[WechatSettings.callActions] 为 null 时生效）：戳一戳 / 凑近 / 沉默 / ❤️。
     * label 与句子按当前界面语言取（与「通话时长」记录同一惯例）；❤️ 的 chip 文案本身
     * 就是表情，不分语言。戳一戳的句子用单次形态（「（戳了戳你）」），连戳计数句由
     * [pokeSentence] 现拼。
     */
    fun builtin(): List<WxCallAction> = listOf(
        WxCallAction(
            id = WX_CALL_ACT_POKE,
            label = UiStrings.get(S.wx_call_act_poke_label),
            text = UiStrings.get(S.wx_call_act_poke_text),
        ),
        WxCallAction(
            id = WX_CALL_ACT_CLOSEUP,
            label = UiStrings.get(S.wx_call_act_closeup_label),
            text = UiStrings.get(S.wx_call_act_closeup_text),
        ),
        WxCallAction(
            id = WX_CALL_ACT_SILENT,
            label = UiStrings.get(S.wx_call_act_silent_label),
            text = UiStrings.get(S.wx_call_act_silent_text),
        ),
        WxCallAction(
            id = WX_CALL_ACT_HEART,
            label = "❤️",
            text = UiStrings.get(S.wx_call_act_heart_text),
            emoji = "❤️",
        ),
    )

    /**
     * [WechatSettings.callActions] 的生效清单：null 用内置；空列表也回内置（用户删光自定义
     * 又没恢复默认时动作条不至于空着）。
     */
    fun effective(custom: List<WxCallAction>?): List<WxCallAction> =
        custom.orEmpty().ifEmpty { builtin() }

    /** 连戳计数句：「（连戳了你 N 下）」，按当前界面语言。 */
    fun pokeSentence(count: Int): String = UiStrings.get(S.wx_call_act_poke_multi, count.coerceAtLeast(2))

    /**
     * 一条戳消息当前累计的次数：句子里的最后一个数字（「（连戳了你 3 下）」→ 3）；
     * 读不出数字（单次句「（戳了戳你）」）按 1。自定义语言下没有数字也落在 1，下次连戳
     * 从 2 重写，不算丢数据。
     */
    fun pokeCount(text: String): Int =
        Regex("""\d+""").findAll(text).lastOrNull()?.value?.toIntOrNull()?.coerceAtLeast(1) ?: 1

    /**
     * 连戳合并的目标消息：该聊天里带 [callId] 的最后一条「我」的、尚未被回复的戳
     * （[WxMessage.act] = poke），且距上次戳（[lastPokeAtMillis]，真实时钟）不超过
     * [POKE_MERGE_WINDOW_MILLIS]。命中返回那条消息（调用方改写它），否则 null（新开一条）。
     * 「尚未被回复」用 [WechatPromptKit.latestUserMessages] 的口径：最后一条 AI 消息之后
     * 我发的才算待回复。
     */
    fun pokeMergeTarget(chat: WxChat, callId: String, lastPokeAtMillis: Long, wallNowMillis: Long): WxMessage? {
        if (lastPokeAtMillis <= 0L || wallNowMillis - lastPokeAtMillis > POKE_MERGE_WINDOW_MILLIS) return null
        return WechatPromptKit.latestUserMessages(chat).lastOrNull {
            it.callId == callId && it.act == WX_CALL_ACT_POKE
        }
    }
}
