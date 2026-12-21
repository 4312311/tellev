package app.tellev.core.wechat

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings

/**
 * 通话动作条的动作语义（docs/WECHAT_VIDEO_CALL_DESIGN.md §8.5）。数据只有一个动作消息
 * （[WxMessage.act] 标 id、[WxMessage.text] 是进上下文的句子）；这里放三样东西：
 * 内置动作的默认清单（label / text 界面语言现算，进上下文的语言 = 界面语言）、可连发的
 * 动作判定（戳一戳 / ❤️ 长按自动加），以及连发合并的判定与计数句——1.5s 内重复点按
 * （含长按脉冲）改写最后一条未回复的动作消息，计数递增、没有上限。
 */
object WechatCallActions {

    /**
     * 连发合并的窗口：最后一条未被回复的动作消息落库后这么久内再触发（点按或长按脉冲），
     * 都并进同一条累加计数。窗口从「最近一次触发」起算——每触发一次就滑动一次，所以
     * 长按多久都合在一条里，不会像旧版那样从第一次点按起算、1.5s 后就断开。
     */
    const val MERGE_WINDOW_MILLIS = 1500L

    /**
     * 内置默认动作（[WechatSettings.callActions] 为 null 时生效）：戳一戳 / 凑近 / 沉默 / ❤️。
     * label 与句子按当前界面语言取（与「通话时长」记录同一惯例）；❤️ 的 chip 文案本身
     * 就是表情，不分语言。戳一戳的句子用单次形态（「（戳了戳你）」），连发计数句由
     * [countSentence] 现拼。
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

    /** 可连发的动作（长按自动加、连续触发合并计数）：内置的戳一戳与 ❤️；自定义动作单发。 */
    fun isMergeable(actionId: String?): Boolean =
        actionId == WX_CALL_ACT_POKE || actionId == WX_CALL_ACT_HEART

    /** 连发计数句：戳一戳「（连戳了你 N 下）」、❤️「（连发了 N 个爱心）」，按当前界面语言。 */
    fun countSentence(actionId: String, count: Int): String = when (actionId) {
        WX_CALL_ACT_HEART -> UiStrings.get(S.wx_call_act_heart_multi, count.coerceAtLeast(2))
        else -> UiStrings.get(S.wx_call_act_poke_multi, count.coerceAtLeast(2))
    }

    /**
     * 一条动作消息当前累计的次数：句子里的最后一个数字（「（连戳了你 3 下）」→ 3）；
     * 读不出数字（单次句）按 1。计数没有上限——句子多长都照解析。
     */
    fun mergeCount(text: String): Int =
        Regex("""\d+""").findAll(text).lastOrNull()?.value?.toIntOrNull()?.coerceAtLeast(1) ?: 1

    /**
     * 连发合并的目标消息：该聊天里带 [callId] 的最后一条「我」的、尚未被回复的同类动作
     * （[WxMessage.act] = [actionId]），且距上次触发（[lastActionAtMillis]，真实时钟，
     * **每次触发都刷新**）不超过 [MERGE_WINDOW_MILLIS]。命中返回那条消息（调用方改写它），
     * 否则 null（新开一条）。「尚未被回复」用 [WechatPromptKit.latestUserMessages] 的口径。
     */
    fun mergeTarget(
        chat: WxChat,
        callId: String,
        actionId: String,
        lastActionAtMillis: Long,
        wallNowMillis: Long,
    ): WxMessage? {
        if (lastActionAtMillis <= 0L || wallNowMillis - lastActionAtMillis > MERGE_WINDOW_MILLIS) return null
        return WechatPromptKit.latestUserMessages(chat).lastOrNull {
            it.callId == callId && it.act == actionId
        }
    }
}

/** 道具 id（[WxCallProp.id]）：大锤（砸屏 + 震动）、水枪（滋水）、口红印（唇印）。 */
const val WX_CALL_PROP_HAMMER = "hammer"
const val WX_CALL_PROP_SPLASH = "splash"
const val WX_CALL_PROP_LIPS = "lips"

/**
 * 通话道具（2026-12-21 通话三期）：双方共用的屏幕动画特效。AI 与用户都通过
 * `[prop:道具名]` 触发（提示词教的是中文名，硬编码中文不进 i18n）；[id] 是内部标识
 * （用户道具按钮发送用），[asset] 是 assets 下的 Lottie 文件。固定三个，不可自定义。
 */
data class WxCallProp(
    val id: String,
    /** 提示词与 `[prop:]` 行里的名字（中文，与「视频通话提示词」槽位默认文案一致）。 */
    val promptName: String,
    /** assets 下的 Lottie 动画路径。 */
    val asset: String,
    /** 特效层 / 选择浮层上的短标签（[S] 键，四语言，UI 侧用 [UiStrings.get] 现算）。 */
    val labelKey: String,
)

object WxCallProps {

    /** 全部道具（大锤 / 水枪 / 口红印）。 */
    val all: List<WxCallProp> = listOf(
        WxCallProp(WX_CALL_PROP_HAMMER, "大锤", "wx_call/hammer.json", S.wx_call_prop_hammer),
        WxCallProp(WX_CALL_PROP_SPLASH, "水枪", "wx_call/splash.json", S.wx_call_prop_splash),
        WxCallProp(WX_CALL_PROP_LIPS, "口红印", "wx_call/lips.json", S.wx_call_prop_lips),
    )

    fun byId(id: String): WxCallProp? = all.firstOrNull { it.id == id }

    /**
     * 宽松解析：`[prop:]` 行里来的名字可能是中文名、内部 id 或大小写变体——AI 没按教的
     * 写时尽量兜住，实在不认识的返回 null（消息照落，只是不播动画）。
     */
    fun resolve(nameOrId: String): WxCallProp? {
        val key = nameOrId.trim()
        if (key.isEmpty()) return null
        return all.firstOrNull { it.id.equals(key, ignoreCase = true) || it.promptName == key }
            ?: all.firstOrNull { it.promptName.contains(key) || key.contains(it.promptName) }
    }
}
