package app.tellev.feature.chat

/**
 * 沉浸式聊天三栏（顶栏 / 底部导航栏 / 输入栏）显隐状态机。纯逻辑，可 JVM 单测。
 *
 * 规则（事件来源见 ChatScreen 的列表手势监听）：
 * - 拖动列表：不改变三栏显隐（收起/展开只由双击切换）。
 * - 拖动（含惯性）停下来时位于最底部：显示，并视为一次「到达底部」；这次拖动
 *   必须确实离开过最底部（在最底部原地曳动不算，避免把双击收起立刻顶回去）。
 * - 双击消息区：切换（单击不算，见 ChatScreen 的手势监听）。
 * - 流式生成等程序化滚动：不触发任何事件，不改变状态。
 * - 键盘弹出：强制显示。
 * - [reset]：开关关闭 / 离开聊天页等场景直接回到显示。
 */
class ChatBarsVisibility(initialVisible: Boolean = true) {

    var visible: Boolean = initialVisible
        private set

    /** 状态变化回调（宿主用它镜像到 Compose state 驱动重组）。 */
    var onTransition: ((Boolean) -> Unit)? = null

    /** 最近一次显隐转换是否由「停在/到达最底部」引发（显示时用于吸附回底部）。 */
    var settledAtBottom: Boolean = false
        private set

    private var dragging = false
    private var dragLeftBottom = false

    /** 用户手势开始拖动。[atBottom]：此刻列表是否停在最底部。 */
    fun onDragStart(atBottom: Boolean) {
        dragging = true
        dragLeftBottom = !atBottom
        settledAtBottom = false
    }

    /** 拖动/惯性过程中列表位置变化时调用（程序化滚动不会走到这里）。 */
    fun onDragMove(atBottom: Boolean) {
        if (dragging && !atBottom) dragLeftBottom = true
    }

    /** 手势（含惯性）停下来。[atBottom]：停点是否在最底部。 */
    fun onDragSettled(atBottom: Boolean) {
        if (!dragging) return
        dragging = false
        if (!dragLeftBottom) {
            // 在底部原地曳动：不算到达事件，保持现状（避免把双击收起顶回去）。
            settledAtBottom = false
            return
        }
        settledAtBottom = atBottom
        if (atBottom) set(true)
    }

    /** 点击消息区切换。 */
    fun onTap() {
        settledAtBottom = false
        set(!visible)
    }

    /** 键盘弹出时强制显示；收起不改状态。 */
    fun onImeChanged(open: Boolean) {
        if (open) set(true)
    }

    /** 外部要求回到显示（开关关闭、微信覆盖层打开等）。 */
    fun reset(show: Boolean = true) {
        dragging = false
        settledAtBottom = false
        set(show)
    }

    private fun set(value: Boolean) {
        if (visible == value) return
        visible = value
        onTransition?.invoke(value)
    }
}
