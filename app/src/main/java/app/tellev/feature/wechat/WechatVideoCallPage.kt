package app.tellev.feature.wechat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.LocalTellevGraph
import app.tellev.R
import app.tellev.core.wechat.WX_ME
import app.tellev.core.wechat.WX_MSG_IMAGE
import app.tellev.core.wechat.WX_MSG_QUOTE
import app.tellev.core.wechat.WX_MSG_TEXT
import app.tellev.core.wechat.WX_MEDIA_DONE
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WechatPromptKit
import app.tellev.core.wechat.WxChat
import app.tellev.core.wechat.WxMessage
import app.tellev.core.wechat.WxVideoCall
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 视频通话页的四种状态（docs/WECHAT_VIDEO_CALL_DESIGN.md §1/§3.4），状态由调用方传入：
 * - [Dialing] 用户主叫拨打页（假振铃 1-2s 必接通）；
 * - [InCall] 通话中（背景帧 + 计时 + 半透明气泡 + 输入/红挂断）；
 * - [Incoming] 正文来电页（app 级覆盖层）；
 * - [Snapshot] 已结束通话的只读快照（点私聊里的「通话时长」记录进入）。
 */
internal sealed interface VideoCallPageState {
    data class Dialing(val contactId: String) : VideoCallPageState
    data class InCall(
        val callId: String,
        val contactId: String,
        /** 接通瞬间的 SystemClock.elapsedRealtime，通话计时按它每秒刷新。 */
        val startedElapsed: Long,
        /** 对方已挂断：页面提示「通话已结束」，随后自动退出。 */
        val endedNotice: Boolean = false,
    ) : VideoCallPageState
    data class Incoming(val contactId: String) : VideoCallPageState
    data class Snapshot(val call: WxVideoCall) : VideoCallPageState
}

/**
 * 本场通话生成过的全部帧（相对数据根，按生成先后）：新文档用 [WxVideoCall.framePaths]
 * （声明帧与兜底续帧都在内）；旧文档没有该字段时回退——该通话的 DONE 帧消息按序，
 * 再加 [WxVideoCall.lastFramePath]（若不在末尾）。失败的帧（ERROR）不参与。
 */
internal fun callFramePaths(data: WechatData, chat: WxChat?, callId: String): List<String> {
    val call = data.videoCalls.firstOrNull { it.id == callId }
    val recorded = call?.framePaths.orEmpty().filter { it.isNotBlank() }
    val declared = chat?.messages?.mapNotNull {
        if (it.callId == callId && it.type == WX_MSG_IMAGE &&
            it.mediaStatus == WX_MEDIA_DONE && it.mediaPath.isNotBlank()
        ) it.mediaPath else null
    }.orEmpty()
    val base = recorded.ifEmpty { declared }
    val last = call?.lastFramePath?.takeIf { it.isNotBlank() }
    return if (last != null && base.lastOrNull() != last) base + last else base
}

/** 本场通话当前应展示的背景帧：帧序列的最后一张（最新）；没有任何帧时为 null。 */
internal fun callBackgroundPath(data: WechatData, chat: WxChat?, callId: String): String? =
    callFramePaths(data, chat, callId).lastOrNull()

/** 本场通话的对话消息（通话页气泡）：双方台词与引用；帧图走背景、记录行走私聊列表。 */
internal fun callDialogueMessages(chat: WxChat?, callId: String): List<WxMessage> =
    chat?.messages?.filter {
        it.callId == callId && (it.type == WX_MSG_TEXT || it.type == WX_MSG_QUOTE)
    }.orEmpty()

/** 本场通话里用户已发出、尚未被对方回复的消息条数（同私聊「待回复」口径）。 */
internal fun callPendingCount(chat: WxChat?, callId: String): Int {
    if (chat == null) return 0
    return WechatPromptKit.latestUserMessages(chat).count { it.callId == callId }
}

@Composable
internal fun WechatVideoCallPage(
    state: VideoCallPageState,
    data: WechatData,
    chat: WxChat?,
    dataRoot: File,
    generating: Boolean = false,
    frameBusy: Boolean = false,
    onSend: (String) -> Unit = {},
    onGenerateReply: () -> Unit = {},
    onHangUp: () -> Unit = {},
    onMinimize: () -> Unit = {},
    onAccept: () -> Unit = {},
    onDecline: () -> Unit = {},
    onCancel: () -> Unit = {},
    onClose: () -> Unit = {},
) {
    when (state) {
        is VideoCallPageState.Dialing -> DialingPage(data = data, contactId = state.contactId, onCancel = onCancel)
        is VideoCallPageState.InCall -> CallPage(
            state = state, data = data, chat = chat, dataRoot = dataRoot,
            generating = generating, frameBusy = frameBusy,
            onSend = onSend, onGenerateReply = onGenerateReply,
            onHangUp = onHangUp, onMinimize = onMinimize,
        )
        is VideoCallPageState.Incoming -> IncomingPage(
            data = data, contactId = state.contactId, onAccept = onAccept, onDecline = onDecline,
        )
        is VideoCallPageState.Snapshot -> SnapshotPage(
            state = state, data = data, chat = chat, dataRoot = dataRoot,
            onClose = onClose,
        )
    }
}

// ----------------------------------------------------------------------
// 通话中 / 快照共用的画面舞台
// ----------------------------------------------------------------------

@Composable
private fun CallPage(
    state: VideoCallPageState.InCall,
    data: WechatData,
    chat: WxChat?,
    dataRoot: File,
    generating: Boolean,
    frameBusy: Boolean,
    onSend: (String) -> Unit,
    onGenerateReply: () -> Unit,
    onHangUp: () -> Unit,
    onMinimize: () -> Unit,
) {
    // 通话计时：从接通瞬间起算，每 0.4s 刷新一次（秒数显示稳定）。
    var nowElapsed by remember(state.callId) { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(state.callId) {
        while (true) {
            nowElapsed = android.os.SystemClock.elapsedRealtime()
            delay(400)
        }
    }
    val elapsed = (nowElapsed - state.startedElapsed).coerceAtLeast(0L)
    var input by rememberSaveable(state.callId) { mutableStateOf("") }
    var bubblesVisible by rememberSaveable(state.callId) { mutableStateOf(true) }
    val busy = generating && !state.endedNotice
    var busySec by remember(state.callId) { mutableStateOf(1) }
    LaunchedEffect(busy) {
        if (busy) {
            busySec = 1
            while (true) {
                delay(1000)
                busySec++
            }
        }
    }
    val pending = callPendingCount(chat, state.callId)
    // 返回键 / 侧边滑动返回 = 最小化（与左上角按钮一致）；挂断只走红色挂断钮 / 对方 [挂断]。
    BackHandler { if (!state.endedNotice) onMinimize() }
    CallStage(
        data = data,
        dataRoot = dataRoot,
        contactId = state.contactId,
        timerText = WechatPromptKit.callClock(elapsed),
        frames = callFramePaths(data, chat, state.callId),
        carouselKey = state.callId,
        frameBusy = frameBusy && !state.endedNotice,
        messages = callDialogueMessages(chat, state.callId),
        generating = busy,
        endedNotice = state.endedNotice,
        bubblesVisible = bubblesVisible,
        onBackgroundTap = { bubblesVisible = !bubblesVisible },
        onMinimize = if (state.endedNotice) null else onMinimize,
    ) {
        if (!state.endedNotice) {
            Column(Modifier.fillMaxWidth()) {
                if (pending > 0) {
                    CallNoticeBar(
                        pendingCount = pending,
                        generating = busy,
                        elapsedSec = busySec,
                        onGenerate = onGenerateReply,
                    )
                }
                CallInputBar(
                    value = input,
                    onValueChange = { input = it },
                    enabled = true,
                    sendEnabled = input.isNotBlank(),
                    placeholder = stringResource(R.string.wx_call_input_hint),
                    sendLabel = stringResource(R.string.wx_send),
                    hangUpLabel = stringResource(R.string.wx_call_hangup),
                    onSend = {
                        val text = input.trim()
                        if (text.isNotEmpty()) {
                            input = ""
                            onSend(text)
                        }
                    },
                    onHangUp = onHangUp,
                )
            }
        }
    }
}

@Composable
private fun SnapshotPage(
    state: VideoCallPageState.Snapshot,
    data: WechatData,
    chat: WxChat?,
    dataRoot: File,
    onClose: () -> Unit,
) {
    val call = state.call
    var bubblesVisible by rememberSaveable(call.id) { mutableStateOf(true) }
    BackHandler { onClose() }
    CallStage(
        data = data,
        dataRoot = dataRoot,
        contactId = call.contactId,
        timerText = WechatPromptKit.callClock(call.durationSec * 1000L),
        frames = callFramePaths(data, chat, call.id),
        carouselKey = call.id,
        frameBusy = false,
        messages = callDialogueMessages(chat, call.id),
        generating = false,
        endedNotice = false,
        bubblesVisible = bubblesVisible,
        onBackgroundTap = { bubblesVisible = !bubblesVisible },
    ) {
        // 快照只读：输入栏与挂断钮换成「关闭」（§1.6）。
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            WxPrimaryButton(stringResource(R.string.wx_call_close), onClick = onClose)
        }
    }
}

@Composable
private fun CallStage(
    data: WechatData,
    dataRoot: File,
    contactId: String,
    timerText: String,
    frames: List<String>,
    carouselKey: String,
    frameBusy: Boolean,
    messages: List<WxMessage>,
    generating: Boolean,
    endedNotice: Boolean,
    bubblesVisible: Boolean,
    onBackgroundTap: () -> Unit,
    onMinimize: (() -> Unit)? = null,
    bottom: @Composable () -> Unit,
) {
    val lastIndex = frames.lastIndex
    var frameIndex by rememberSaveable(carouselKey) { mutableIntStateOf(-1) }
    // 帧序列变化（新帧落地）：跟到最右（最新）；用户滑回旧帧后来了新图也跳最新。
    LaunchedEffect(frames.size) {
        frameIndex = if (frames.isEmpty()) -1 else frames.lastIndex
    }
    val shownIndex = frameIndex.coerceIn(0, lastIndex.coerceAtLeast(0))
    val gradientHeight = (LocalConfiguration.current.screenHeightDp * 0.58f).dp
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 吃掉空白处的触摸，不漏给底下的聊天窗口（同 WxSlideOver 的教训）；
            // 点画面空白处收起/展开气泡层；横向拖动交给轮播翻帧。
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onBackgroundTap,
            ),
    ) {
        CallFrameCarousel(
            data = data,
            frames = frames,
            index = shownIndex,
            dataRoot = dataRoot,
            contactId = contactId,
            onIndexChange = { frameIndex = it },
        )
        // 帧生成中：旧帧上覆一层细微 shimmer（§1.3）。
        if (frameBusy) {
            val shimmer by rememberInfiniteTransition(label = "call-shimmer").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
                label = "call-shimmer-alpha",
            )
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.03f + 0.05f * shimmer)))
        }
        // 底部渐变压暗，气泡叠在图上可读；气泡收起时不压暗，整张画面无遮挡。
        if (bubblesVisible) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(gradientHeight)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onMinimize != null) {
                    // 最小化：只收起通话页，通话继续（微信内悬浮小窗，点它回全屏）。
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.30f))
                            .clickable(onClick = onMinimize),
                        contentAlignment = Alignment.Center,
                    ) {
                        WxIcon(
                            WxIcMinimize,
                            contentDescription = stringResource(R.string.wx_call_minimize),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                }
                Text(timerText, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                // 本轮画面正在生成：右上角的转圈（靠近页面上方，一眼能看到）。
                if (frameBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                if (bubblesVisible) {
                    CallMessages(messages = messages, generating = generating)
                }
            }
            bottom()
        }
        // 顶部中央的胶囊分页指示器：当前帧高亮长条，前后小点暗示还有更多。
        if (frames.size > 1) {
            FrameDots(
                count = frames.size,
                index = shownIndex,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp),
            )
        }
        if (endedNotice) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.wx_call_ended),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/**
 * 通话画面轮播：左右拖动手感（跟手、松手吸附、首尾 0.2 橡皮筋）；新帧落地自动跟到最新。
 * 每页一张静态帧图；首帧未到 = 头像暗化占位。
 */
@Composable
private fun CallFrameCarousel(
    data: WechatData,
    frames: List<String>,
    index: Int,
    dataRoot: File,
    contactId: String,
    onIndexChange: (Int) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().background(Color.Black)) {
        val widthPx = constraints.maxWidth.toFloat()
        if (frames.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(Modifier.alpha(0.45f)) {
                    WxContactAvatar(data = data, contactId = contactId, size = 140.dp)
                }
            }
            return@BoxWithConstraints
        }
        // 轮播位移（像素）：拖动直接写它；吸附/新帧归位用动画协程写它。
        var offsetPx by remember { mutableFloatStateOf(0f) }
        var current by remember { mutableIntStateOf(index.coerceIn(0, frames.lastIndex)) }
        var settleJob by remember { mutableStateOf<Job?>(null) }
        val scope = rememberCoroutineScope()
        val slideSpec = tween<Float>(400, easing = CubicBezierEasing(0.25f, 1f, 0.5f, 1f))
        // 外部改目标（新帧落地）：相邻页滑过去，跨多页直接跳。
        LaunchedEffect(index, frames.size, widthPx) {
            val target = index.coerceIn(0, frames.lastIndex)
            if (target == current) return@LaunchedEffect
            settleJob?.cancel()
            if (abs(target - current) > 1) {
                current = target
                offsetPx = 0f
            } else {
                val dir = if (target > current) 1 else -1
                animate(offsetPx, -dir * widthPx, animationSpec = slideSpec) { value, _ -> offsetPx = value }
                current = target
                offsetPx = 0f
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(frames.size, current, widthPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var total = 0f
                        var dragging = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = change.positionChange().x
                            total += dx
                            if (!dragging && abs(total) > viewConfiguration.touchSlop) {
                                dragging = true
                                settleJob?.cancel()
                            }
                            if (dragging) {
                                change.consume()
                                val next = offsetPx + dx
                                val overscroll =
                                    (current == 0 && next > 0f) || (current == frames.lastIndex && next < 0f)
                                // 首尾越界阻尼 0.2：还能拉动，但明显发涩，松手回弹。
                                offsetPx += if (overscroll) dx * 0.2f else dx
                            }
                        }
                        if (!dragging) return@awaitEachGesture
                        val threshold = widthPx * 0.2f
                        val target = when {
                            offsetPx <= -threshold && current < frames.lastIndex -> current + 1
                            offsetPx >= threshold && current > 0 -> current - 1
                            else -> current
                        }
                        if (target == current) {
                            // 没到翻页阈值 / 边界回弹：轻微弹性回位。
                            settleJob = scope.launch {
                                animate(offsetPx, 0f, animationSpec = spring(dampingRatio = 0.72f, stiffness = 480f)) { value, _ ->
                                    offsetPx = value
                                }
                            }
                        } else {
                            val dir = if (target > current) 1 else -1
                            settleJob = scope.launch {
                                animate(offsetPx, -dir * widthPx, animationSpec = slideSpec) { value, _ -> offsetPx = value }
                                current = target
                                offsetPx = 0f
                                onIndexChange(target)
                            }
                        }
                    }
                },
        ) {
            for (i in (current - 1)..(current + 1)) {
                if (i !in frames.indices) continue
                key(i) {
                    FrameImage(
                        path = frames[i],
                        dataRoot = dataRoot,
                        modifier = Modifier
                            .fillMaxSize()
                            .offset {
                                IntOffset(
                                    ((i - current) * widthPx + offsetPx).roundToInt(),
                                    0,
                                )
                            },
                    )
                }
            }
        }
    }
}

/** 单帧：Coil 加载媒体文件铺满裁切（静态，不做呼吸缩放/位移动画）。 */
@Composable
private fun FrameImage(path: String, dataRoot: File, modifier: Modifier) {
    Box(modifier) {
        SubcomposeAsyncImage(
            model = File(dataRoot, path),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/** 顶部胶囊分页指示器：激活项拉伸成高亮长条，超过 5 张时两端的点缩小并随窗口跟随。 */
@Composable
private fun FrameDots(count: Int, index: Int, modifier: Modifier = Modifier) {
    val window = 5
    val start = (index - window / 2).coerceIn(0, (count - window).coerceAtLeast(0))
    val end = (start + window).coerceAtMost(count)
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.28f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in start until end) {
            val active = i == index
            val edge = count > window && ((i == start && start > 0) || (i == end - 1 && end < count))
            val width by animateDpAsState(
                targetValue = when {
                    active -> 18.dp
                    edge -> 4.dp
                    else -> 6.dp
                },
                animationSpec = tween(260, easing = CubicBezierEasing(0.25f, 1f, 0.5f, 1f)),
                label = "dot-width",
            )
            Box(
                Modifier
                    .size(width = width, height = if (active) 6.dp else if (edge) 4.dp else 6.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (active) 0.95f else 0.45f)),
            )
        }
    }
}


/**
 * 通话消息气泡区：只显示本场通话的台词；气泡区限高在底部约 3/5 屏（比旧版抬高 60%、
 * 半透明不挡背景）、内部滚动；不再显示联系人头像；气泡用浅色磨砂透明样式
 * （点气泡展开/收起 [内心]）。
 */
@Composable
private fun CallMessages(
    messages: List<WxMessage>,
    generating: Boolean,
) {
    val scroll = rememberScrollState()
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(messages.size, generating) {
        scroll.animateScrollTo(scroll.maxValue)
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.576f).dp
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(scroll)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        messages.forEach { msg ->
            val mine = msg.senderId == WX_ME
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
            ) {
                CallBubble(
                    msg = msg,
                    mine = mine,
                    expanded = expanded[msg.id] == true,
                    onToggleInner = { expanded[msg.id] = expanded[msg.id] != true },
                )
            }
        }
        if (generating) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.14f)),
                            ),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        stringResource(R.string.wx_call_typing),
                        fontSize = 15.sp,
                        color = Color.White.copy(alpha = 0.92f),
                    )
                }
            }
        }
    }
}

/** 通话气泡：浅色磨砂玻璃（半透明乳白渐变 + 细白描边）；我方用主题色半透明。 */
@Composable
private fun CallBubble(
    msg: WxMessage,
    mine: Boolean,
    expanded: Boolean,
    onToggleInner: () -> Unit,
) {
    val hasInner = msg.inner.isNotBlank()
    val maxWidth = ((LocalConfiguration.current.screenWidthDp - 24).dp) * 0.78f
    val shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (mine) 18.dp else 6.dp,
        bottomEnd = if (mine) 6.dp else 18.dp,
    )
    val gradient = if (mine) {
        listOf(Wx.brand.copy(alpha = 0.62f), Wx.brand.copy(alpha = 0.40f))
    } else {
        listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.15f))
    }
    val textShadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 1f), 2f)
    Box(
        Modifier
            .widthIn(max = maxWidth)
            .clip(shape)
            .background(Brush.verticalGradient(gradient))
            .border(1.dp, Color.White.copy(alpha = 0.32f), shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { if (hasInner) onToggleInner() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column {
            Text(
                msg.text,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                color = Color.White,
                style = TextStyle(shadow = textShadow),
            )
            if (hasInner) {
                if (expanded) {
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.22f)))
                    Spacer(Modifier.height(8.dp))
                    Text(
                        msg.inner,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        fontStyle = FontStyle.Italic,
                        color = Color.White.copy(alpha = 0.82f),
                        style = TextStyle(shadow = textShadow),
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        stringResource(R.string.wx_inner_collapse),
                        fontSize = 11.sp,
                        color = Color.White.copy(alpha = 0.65f),
                    )
                } else {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WxIcon(
                            WxIcInner,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(R.string.wx_inner_label),
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.78f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 通话页待回复条（同私聊窗口的待回复条）：有用户消息未回复时出现，「生成回复」按钮才请求；
 * 生成中换成转圈 + 已等待秒数。
 */
@Composable
private fun CallNoticeBar(
    pendingCount: Int,
    generating: Boolean,
    elapsedSec: Int,
    onGenerate: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(shape)
            .background(Color.Black.copy(alpha = 0.38f))
            .border(1.dp, Color.White.copy(alpha = 0.18f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (generating) {
                stringResource(R.string.wx_typing_indicator)
            } else {
                stringResource(R.string.wx_pending_bar, pendingCount)
            },
            fontSize = 13.sp,
            color = Color.White,
            modifier = Modifier.weight(1f),
        )
        if (generating) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = Color.White,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.wx_typing_elapsed, elapsedSec),
                fontSize = 12.sp,
                color = Color.White.copy(alpha = 0.82f),
            )
        } else {
            Text(
                stringResource(R.string.wx_generate_reply),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Wx.brand)
                    .clickable(onClick = onGenerate)
                    .padding(horizontal = 14.dp, vertical = 5.dp),
            )
        }
    }
}

/** 通话页输入栏：半透明输入框 + 发送 + 红色挂断钮。 */
@Composable
private fun CallInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    sendEnabled: Boolean,
    placeholder: String,
    sendLabel: String,
    hangUpLabel: String,
    onSend: () -> Unit,
    onHangUp: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .background(Color.White.copy(alpha = 0.2f), RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            val style = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = Color.White)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                maxLines = 4,
                textStyle = style,
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier.fillMaxWidth(),
            )
            if (value.isEmpty()) {
                Text(placeholder, style = style.copy(color = Color.White.copy(alpha = 0.62f)), maxLines = 1)
            }
        }
        if (value.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .height(40.dp)
                    .background(Wx.brand, RoundedCornerShape(8.dp))
                    .clickable(enabled = sendEnabled, onClick = onSend)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(sendLabel, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(Wx.red)
                .clickable(onClick = onHangUp),
            contentAlignment = Alignment.Center,
        ) {
            WxIcon(WxIcCallEnd, contentDescription = hangUpLabel, tint = Color.White, modifier = Modifier.size(26.dp))
        }
    }
}

// ----------------------------------------------------------------------
// 拨打页 / 来电页
// ----------------------------------------------------------------------

@Composable
private fun DialingPage(data: WechatData, contactId: String, onCancel: () -> Unit) {
    BackHandler { onCancel() }
    val name = data.contact(contactId)?.displayName().orEmpty().ifBlank { "?" }
    val pulse by rememberInfiniteTransition(label = "dialing").animateFloat(
        initialValue = 1f,
        targetValue = 1.32f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "dialing-pulse",
    )
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Wx.coverTop, Wx.coverBottom)))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Column(
            Modifier.fillMaxSize().navigationBarsPadding().statusBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Box(contentAlignment = Alignment.Center) {
                // 呼叫动画：头像外一圈缓慢呼吸的白色光晕。
                Box(
                    Modifier
                        .size(132.dp)
                        .graphicsLayer {
                            scaleX = pulse
                            scaleY = pulse
                            alpha = 0.22f
                        }
                        .background(Color.White, CircleShape),
                )
                WxContactAvatar(data = data, contactId = contactId, size = 100.dp)
            }
            Spacer(Modifier.height(20.dp))
            Text(name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.wx_call_dialing),
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 14.sp,
            )
            Spacer(Modifier.weight(1.3f))
            Box(
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Wx.red)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                WxIcon(
                    WxIcCallEnd,
                    contentDescription = stringResource(R.string.wx_call_hangup),
                    tint = Color.White,
                    modifier = Modifier.size(30.dp),
                )
            }
            Spacer(Modifier.height(44.dp))
        }
    }
}

@Composable
private fun IncomingPage(data: WechatData, contactId: String, onAccept: () -> Unit, onDecline: () -> Unit) {
    val name = data.contact(contactId)?.displayName().orEmpty().ifBlank { "?" }
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Wx.coverTop, Wx.coverBottom)))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Column(
            Modifier.fillMaxSize().navigationBarsPadding().statusBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            WxContactAvatar(data = data, contactId = contactId, size = 110.dp)
            Spacer(Modifier.height(20.dp))
            Text(name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.wx_call_incoming),
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 15.sp,
            )
            Spacer(Modifier.weight(1.2f))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 56.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                CallRoundButton(
                    color = Wx.red,
                    icon = WxIcCallEnd,
                    label = stringResource(R.string.wx_call_decline),
                    onClick = onDecline,
                )
                CallRoundButton(
                    color = Wx.brand,
                    icon = WxIcCall,
                    label = stringResource(R.string.wx_call_accept),
                    onClick = onAccept,
                )
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

@Composable
private fun CallRoundButton(color: Color, icon: WxIconData, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(68.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            WxIcon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
    }
}

// ----------------------------------------------------------------------
// 最小化悬浮小窗（微信根层挂载，只在微信内可见）
// ----------------------------------------------------------------------

/**
 * 最小化后的通话小窗：最新帧缩略图 + 计时，点卡片恢复全屏，右下小红钮挂断。
 * 通话状态本身在 ViewModel 里，离开微信只是不渲染这个窗，切回来还在。
 */
@Composable
internal fun WechatMinimizedCall(
    call: WechatViewModel.VideoCallSession,
    data: WechatData,
    dataRoot: File,
    onExpand: () -> Unit,
    onHangUp: () -> Unit,
) {
    var nowElapsed by remember(call.callId) { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(call.callId) {
        while (true) {
            nowElapsed = android.os.SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val elapsed = (nowElapsed - call.startedElapsed).coerceAtLeast(0L)
    val thumb = callFramePaths(data, data.chat(call.chatId), call.callId).lastOrNull()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp)
                .width(104.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black.copy(alpha = 0.72f))
                .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(12.dp))
                .clickable(onClick = onExpand),
        ) {
            Box(Modifier.fillMaxWidth().height(124.dp), contentAlignment = Alignment.Center) {
                if (thumb != null) {
                    SubcomposeAsyncImage(
                        model = File(dataRoot, thumb),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(Modifier.alpha(0.8f)) {
                        WxContactAvatar(data = data, contactId = call.contactId, size = 56.dp)
                    }
                }
                Text(
                    WechatPromptKit.callClock(elapsed),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.wx_call_mini_hint),
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Wx.red)
                        .clickable(onClick = onHangUp),
                    contentAlignment = Alignment.Center,
                ) {
                    WxIcon(
                        WxIcCallEnd,
                        contentDescription = stringResource(R.string.wx_call_hangup),
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

// ----------------------------------------------------------------------
// app 级来电覆盖层（根导航层挂载）
// ----------------------------------------------------------------------

/**
 * app 级全屏来电覆盖层（§1.4/§3.4）：挂在根导航层，无论用户当前在正文页、角色页还是
 * 任何界面，有待处理来电就盖上来电页（挂在根级才能盖住正文页）。正在通话/拨打中不弹，
 * 通话结束后 pending 还在就自动补弹（§5）；不自动过期。接听 → 打开微信并进该私聊的
 * 通话页；拒接 → 私聊落「未接来电」。
 */
@Composable
internal fun WechatIncomingCallHost(
    viewModel: WechatViewModel,
    onOpenWechat: () -> Unit,
) {
    val data by viewModel.data.collectAsState()
    val dialing by viewModel.dialingChatId.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val pending = data.pendingVideoCall ?: return
    // 正在拨打时先不盖；通话中照常弹——接听会先结束当前通话（§1.5 修订）。
    if (dialing != null) return
    val graph = LocalTellevGraph.current
    val accent by graph.themeAccentFlow.collectAsState()
    val appDark = androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = resolveWxPalette(settings.wxTheme, appDark, accent)
    val dataRoot = remember { graph.dataStore.layout.root.toFile() }
    androidx.compose.runtime.CompositionLocalProvider(LocalWxPalette provides palette) {
        WechatVideoCallPage(
            state = VideoCallPageState.Incoming(pending.contactId),
            data = data,
            chat = null,
            dataRoot = dataRoot,
            onAccept = {
                viewModel.acceptIncomingCall()
                onOpenWechat()
            },
            onDecline = { viewModel.declineIncomingCall() },
        )
    }
}
