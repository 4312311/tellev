package app.tellev.feature.wechat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.coroutines.delay
import java.io.File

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
 * 本场通话的画面背景路径（相对数据根）：[WxVideoCall.lastFramePath]（最新一张已完成的
 * 帧——AI 显式声明的帧与兜底续帧都会刷新它）优先；无则取该通话最后一条 DONE 的帧消息
 * （§5）。失败的帧消息（ERROR）不参与。
 */
internal fun callBackgroundPath(data: WechatData, chat: WxChat?, callId: String): String? {
    val last = data.videoCalls.firstOrNull { it.id == callId }?.lastFramePath
    if (!last.isNullOrBlank()) return last
    return chat?.messages?.lastOrNull {
        it.callId == callId && it.type == WX_MSG_IMAGE &&
            it.mediaStatus == WX_MEDIA_DONE && it.mediaPath.isNotBlank()
    }?.mediaPath
}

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
    sessionCharacterId: String?,
    generating: Boolean = false,
    frameBusy: Boolean = false,
    onSend: (String) -> Unit = {},
    onGenerateReply: () -> Unit = {},
    onHangUp: () -> Unit = {},
    onAccept: () -> Unit = {},
    onDecline: () -> Unit = {},
    onCancel: () -> Unit = {},
    onClose: () -> Unit = {},
) {
    when (state) {
        is VideoCallPageState.Dialing -> DialingPage(data = data, contactId = state.contactId, onCancel = onCancel)
        is VideoCallPageState.InCall -> CallPage(
            state = state, data = data, chat = chat, dataRoot = dataRoot,
            sessionCharacterId = sessionCharacterId,
            generating = generating, frameBusy = frameBusy,
            onSend = onSend, onGenerateReply = onGenerateReply, onHangUp = onHangUp,
        )
        is VideoCallPageState.Incoming -> IncomingPage(
            data = data, contactId = state.contactId, onAccept = onAccept, onDecline = onDecline,
        )
        is VideoCallPageState.Snapshot -> SnapshotPage(
            state = state, data = data, chat = chat, dataRoot = dataRoot,
            sessionCharacterId = sessionCharacterId, onClose = onClose,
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
    sessionCharacterId: String?,
    generating: Boolean,
    frameBusy: Boolean,
    onSend: (String) -> Unit,
    onGenerateReply: () -> Unit,
    onHangUp: () -> Unit,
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
    BackHandler { if (!state.endedNotice) onHangUp() }
    CallStage(
        data = data,
        dataRoot = dataRoot,
        sessionCharacterId = sessionCharacterId,
        contactId = state.contactId,
        timerText = WechatPromptKit.callClock(elapsed),
        backgroundPath = callBackgroundPath(data, chat, state.callId),
        frameBusy = frameBusy && !state.endedNotice,
        messages = callDialogueMessages(chat, state.callId),
        generating = busy,
        endedNotice = state.endedNotice,
        bubblesVisible = bubblesVisible,
        onBackgroundTap = { bubblesVisible = !bubblesVisible },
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
    sessionCharacterId: String?,
    onClose: () -> Unit,
) {
    val call = state.call
    var bubblesVisible by rememberSaveable(call.id) { mutableStateOf(true) }
    BackHandler { onClose() }
    CallStage(
        data = data,
        dataRoot = dataRoot,
        sessionCharacterId = sessionCharacterId,
        contactId = call.contactId,
        timerText = WechatPromptKit.callClock(call.durationSec * 1000L),
        backgroundPath = callBackgroundPath(data, chat, call.id),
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
    sessionCharacterId: String?,
    contactId: String,
    timerText: String,
    backgroundPath: String?,
    frameBusy: Boolean,
    messages: List<WxMessage>,
    generating: Boolean,
    endedNotice: Boolean,
    bubblesVisible: Boolean,
    onBackgroundTap: () -> Unit,
    bottom: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 吃掉空白处的触摸，不漏给底下的聊天窗口（同 WxSlideOver 的教训）；
            // 点画面空白处收起/展开气泡层，方便看清整张画面。
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onBackgroundTap,
            ),
    ) {
        CallFrameBackground(
            data = data,
            dataRoot = dataRoot,
            backgroundPath = backgroundPath,
            contactId = contactId,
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
                    .height(360.dp)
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
                Text(timerText, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                // 右上角自己头像小窗（静态，不生成）。
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    WxMeAvatar(data = data, sessionCharacterId = sessionCharacterId, size = 64.dp)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                if (bubblesVisible) {
                    CallMessages(messages = messages, generating = generating)
                }
            }
            bottom()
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

/** 背景帧：Coil 加载媒体文件铺满裁切；呼吸缩放 + 极轻微位移抖动；换帧交叉淡入。首帧未到 = 头像暗化占位。 */
@Composable
private fun CallFrameBackground(
    data: WechatData,
    dataRoot: File,
    backgroundPath: String?,
    contactId: String,
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val path = backgroundPath
        if (path.isNullOrBlank()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(Modifier.alpha(0.45f)) {
                    WxContactAvatar(data = data, contactId = contactId, size = 140.dp)
                }
            }
        } else {
            val motion = rememberInfiniteTransition(label = "call-frame")
            val scale by motion.animateFloat(
                initialValue = 1.02f,
                targetValue = 1.08f,
                animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Reverse),
                label = "call-frame-scale",
            )
            val driftX by motion.animateFloat(
                initialValue = -6f,
                targetValue = 6f,
                animationSpec = infiniteRepeatable(tween(5300, easing = LinearEasing), RepeatMode.Reverse),
                label = "call-frame-x",
            )
            val driftY by motion.animateFloat(
                initialValue = -4f,
                targetValue = 4f,
                animationSpec = infiniteRepeatable(tween(3700, easing = LinearEasing), RepeatMode.Reverse),
                label = "call-frame-y",
            )
            Crossfade(targetState = path, animationSpec = tween(600), label = "call-frame-swap") { shown ->
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = driftX
                        translationY = driftY
                    },
                ) {
                    SubcomposeAsyncImage(
                        model = File(dataRoot, shown),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/**
 * 通话消息气泡区：只显示本场通话的台词；气泡区限高在底部约 1/3 屏、内部滚动；
 * 不再显示联系人头像；气泡用浅色磨砂透明样式（点气泡展开/收起 [内心]）。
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
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.36f).dp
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
    val activeCall by viewModel.videoCall.collectAsState()
    val dialing by viewModel.dialingChatId.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val pending = data.pendingVideoCall ?: return
    if (activeCall != null || dialing != null) return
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
            sessionCharacterId = null,
            onAccept = {
                viewModel.acceptIncomingCall()
                onOpenWechat()
            },
            onDecline = { viewModel.declineIncomingCall() },
        )
    }
}
