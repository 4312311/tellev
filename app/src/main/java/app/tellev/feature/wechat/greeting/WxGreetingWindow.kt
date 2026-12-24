package app.tellev.feature.wechat.greeting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.R
import app.tellev.core.wechat.NearbyChatStore
import app.tellev.feature.wechat.Wx
import app.tellev.feature.wechat.WechatViewModel
import app.tellev.feature.wechat.WxDialog
import app.tellev.feature.wechat.ChatExtras
import app.tellev.feature.wechat.WechatChatWindow
import app.tellev.feature.wechat.WxIcAddFriends
import app.tellev.feature.wechat.WxIcon
import app.tellev.feature.wechat.WxInputBar
import app.tellev.feature.wechat.WxNoticeBar
import app.tellev.core.wechat.WX_MSG_VOICE
import app.tellev.feature.wechat.WxTextButton
import app.tellev.feature.wechat.WxTextField
import app.tellev.feature.wechat.WxTopBar

/**
 * 陌生人临时会话窗口：与正式聊天**同一套** [WechatChatWindow]，差异全部走 [ChatExtras]
 * （顶栏「加好友」、输入上方说明行 / 开场白、关掉联系人功能；发送走打招呼模块、发送即回复）。
 * 数据仍是同一条 `chats` 里的临时会话（`nearbyPersonId` 标记），转正后原地变正式私聊。
 */
@Composable
internal fun WxGreetingWindow(
    viewModel: WechatViewModel,
    personId: String,
    onBack: () -> Unit,
) {
    val data by viewModel.data.collectAsState()
    val friendDenied by viewModel.greetingModule.friendDenied.collectAsState()
    val notice by viewModel.greetingModule.notice.collectAsState()
    val busyChats by viewModel.busyChats.collectAsState()
    val person = data.nearbyPeople.firstOrNull { it.id == personId }
    val promoted = person?.promotedContactId != null
    val chat = NearbyChatStore.chat(data, personId)
    val greeting = NearbyChatStore.view(data, personId)
    val ended = greeting?.ended == true
    val incomingFriendRequest = greeting?.pendingFriendRequest == true && !promoted
    var showFriendDialog by remember { mutableStateOf(false) }

    // 空会话先建出来（窗口按 chat 渲染；发送落库 / 已读游标都依赖它）。
    LaunchedEffect(personId) {
        if (person != null && person.promotedContactId == null) viewModel.ensureNearbyChat(personId)
    }
    // 进了会话 / 新消息落下 = 已读：地图徽章熄灭、回复按钮角标清零。
    LaunchedEffect(personId, greeting?.messages?.size) { viewModel.greetingModule.markKnockSeen(personId) }

    if (chat == null) {
        // ensureNearbyChat 是异步的：第一帧先画空壳，避免闪到别的会话。
        Column(Modifier.fillMaxSize().background(Wx.bg0)) {
            WxTopBar(
                title = person?.name.orEmpty().ifBlank { stringResource(R.string.wx_hi_title) },
                subtitle = stringResource(R.string.wx_hi_subtitle),
                onBack = onBack,
            )
            Box(Modifier.fillMaxSize().weight(1f)) { WxEmptyHint() }
        }
    } else {
        WechatChatWindow(
            viewModel = viewModel,
            data = data,
            chat = chat,
            generating = busyChats.containsKey(chat.id),
            onBack = onBack,
            extras = ChatExtras(
                subtitle = { stringResource(R.string.wx_hi_subtitle) },
                topActions = {
                    if (!promoted && person != null) {
                        // 图标式「加好友」：比文字按钮轻，和顶栏其他图标同规格。
                        androidx.compose.material3.IconButton(onClick = { showFriendDialog = true }) {
                            WxIcon(
                                WxIcAddFriends,
                                contentDescription = stringResource(R.string.wx_hi_add_friend),
                                tint = Wx.fg0,
                            )
                        }
                    }
                },
                aboveInput = {
                    when {
                        promoted -> WxNoteLine(stringResource(R.string.wx_hi_promoted_note))
                        ended -> WxNoteLine(stringResource(R.string.wx_hi_ended_note))
                        friendDenied != null -> WxNoteLine(friendDenied.orEmpty())
                    }
                    },
                emptyState = { WxEmptyHint() },
                sendText = { text -> viewModel.greetingModule.sendGreetingMessage(personId, text.trim()) },
                sendVoice = { text ->
                    viewModel.greetingModule.sendGreetingMessage(personId, text, WX_MSG_VOICE)
                },
                // 发送即自动回复（按钮在生成中藏起）；红包 / 转账这类由正式窗口落地的动作
// 不会自动触发，留下「生成回复」按钮按现有记录续一轮。
                autoReply = false,
                regenerate = false,
                generateReply = { viewModel.greetingModule.generateGreetingReply(personId) },
                contactFeatures = false,
                inputEnabled = !ended && !promoted && !busyChats.containsKey(chat.id),
            ),
        )
    }

    if (showFriendDialog && person != null) {
        WxFriendRequestDialog(
            onDismiss = { showFriendDialog = false },
            onConfirm = { verify ->
                showFriendDialog = false
                viewModel.greetingModule.requestFriend(personId, verify)
            },
        )
    }

    // 对方主动加你为好友：同意 → 原地转正；婉拒 → 标记处理过，之后不再提。
    if (incomingFriendRequest) {
        WxDialog(
            onDismiss = {},
            title = stringResource(R.string.wx_hi_incoming_title, person?.name.orEmpty()),
            text = greeting?.friendRequestReason.orEmpty()
                .ifBlank { stringResource(R.string.wx_hi_incoming_text_no_reason) },
            confirmText = stringResource(R.string.wx_hi_incoming_accept),
            onConfirm = { viewModel.greetingModule.acceptIncomingFriendRequest(personId) },
            dismissText = stringResource(R.string.wx_hi_incoming_decline),
            onDismissConfirm = { viewModel.greetingModule.rejectIncomingFriendRequest(personId) },
        )
    }

    // 好友申请结果的一次性提示（同意 / 婉拒都有）：转正后回退到附近页，婉拒留在会话里。
    notice?.let { text ->
        val dismissNotice = {
            viewModel.greetingModule.clearNotice()
            if (promoted) onBack()
        }
        WxDialog(
            onDismiss = dismissNotice,
            title = stringResource(R.string.wx_hi_friend_notice_title),
            text = text,
            confirmText = stringResource(R.string.wx_ok),
            onConfirm = dismissNotice,
        )
    }
}

/** 一行灰色说明（被拒 / 已结束 / 已转正）。 */
@Composable
private fun WxNoteLine(text: String) {
    Box(Modifier.fillMaxWidth().background(Wx.bg1)) {
        Text(
            text,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = Wx.fg1,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** 没有消息时的占位（对方主动敲门时消息已在记录里，进来直接看得到）。 */
@Composable
private fun WxEmptyHint() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.wx_hi_empty_hint), fontSize = 14.sp, color = Wx.fg1)
    }
}

/** 「AI 帮我想开场白」的 chip 行：点选回填输入框，「×」清掉。 */
@Composable
private fun WxOpenerChips(openers: List<String>, onPick: (String) -> Unit, onClear: () -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().background(Wx.bg0),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Box(
                modifier = Modifier
                    .background(Wx.bg1, RoundedCornerShape(6.dp))
                    .clickable(onClick = onClear)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text("×", fontSize = 14.sp, color = Wx.fg1)
            }
        }
        items(openers.size) { index ->
            Box(
                modifier = Modifier
                    .background(Wx.bg1, RoundedCornerShape(6.dp))
                    .clickable(onClick = { onPick(openers[index]) })
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .widthIn(max = 260.dp),
            ) {
                Text(openers[index], fontSize = 13.sp, lineHeight = 18.sp, color = Wx.fg0)
            }
        }
    }
}

/** 申请加好友弹层：验证语可空，确认交给 AI 裁决。 */
@Composable
private fun WxFriendRequestDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var verify by remember { mutableStateOf("") }
    WxDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.wx_hi_add_friend),
        text = stringResource(R.string.wx_hi_add_friend_text),
        confirmText = stringResource(R.string.wx_hi_add_friend_confirm),
        onConfirm = { onConfirm(verify.trim()) },
        dismissText = stringResource(R.string.wx_cancel),
        content = {
            WxTextField(
                value = verify,
                onValueChange = { verify = it },
                placeholder = stringResource(R.string.wx_hi_verify_hint),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
        },
    )
}
