package app.tellev.feature.wechat

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import app.tellev.core.wechat.WxMessage

/**
 * 会话窗口的可选插槽与能力位（docs/WECHAT_CONVERSATION_UNIFY_DESIGN.md §3.5 / §9）。
 * 默认全空 = 正式聊天原行为；陌生人临时会话用它在同一套窗口上挂「加好友 / 开场白 / 说明行」，
 * 并关掉联系人专属功能。**不许**为陌生人再写第二个窗口实现。
 */
internal data class ChatExtras(
    /** 覆盖顶栏副标题（陌生人显示「陌生人 · 临时会话」）。 */
    val subtitle: (@Composable () -> String)? = null,
    /** 顶栏右侧附加操作（加好友）。 */
    val topActions: (@Composable RowScope.() -> Unit)? = null,
    /** 输入栏上方的附加内容（被拒 / 已结束 / 已转正说明、开场白 chips）。 */
    val aboveInput: (@Composable ColumnScope.() -> Unit)? = null,
    /** 空会话占位。 */
    val emptyState: (@Composable () -> Unit)? = null,
    /** 发送文字：覆盖正式聊天的 sendMessage（陌生人 → 打招呼模块）。 */
    val sendText: ((String) -> Unit)? = null,
    /** 发送语音：覆盖 sendVoiceMessage。 */
    val sendVoice: ((String) -> Unit)? = null,
    /** 发送即自动回复：true 时隐藏「生成回复」按钮（本轮还在生成）。 */
    val autoReply: Boolean = false,
    /** ＋ 面板：红包 / 转账 / 视频通话 / AI 代发（陌生人默认也开）。 */
    val plusPanel: Boolean = true,
    /**
     * ＋ 面板里的「重新生成」：默认开（正式聊天）；临时会话走打招呼提示词，没有对应的
     * 重新生成语义——WxGreetingWindow 显式传 false 关掉。
     */
    val regenerate: Boolean = true,
    /** 「生成回复」按钮的动作覆盖（陌生人 → 打招呼模块按现有记录续一轮）。 */
    val generateReply: (() -> Unit)? = null,
    /** 联系人专属功能：资料 / 攻略 / TTS 菜单、引用、删除会话。 */
    val contactFeatures: Boolean = true,
    /** 输入总开关（对方结束 / 已转正时为 false；未同步另由窗口自己判）。 */
    val inputEnabled: Boolean = true,
    /** 头像点击：覆盖「进联系人资料页」（陌生人 → 附近档案）。 */
    val onAvatarTap: ((WxMessage) -> Unit)? = null,
)