package app.tellev.feature.wechat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import app.tellev.LocalTellevGraph
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.R
import app.tellev.core.media.MediaRecord
import app.tellev.core.wechat.WX_ME
import app.tellev.core.wechat.WX_MEDIA_DONE
import app.tellev.core.wechat.WX_MEDIA_ERROR
import app.tellev.core.wechat.WX_MEDIA_GENERATING
import app.tellev.core.wechat.WX_MEDIA_PENDING
import app.tellev.core.wechat.WX_MSG_IMAGE
import app.tellev.core.wechat.WX_MSG_SYSTEM
import app.tellev.core.wechat.WX_MSG_TEXT
import app.tellev.core.wechat.WX_MSG_VIDEO
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxChat
import app.tellev.core.wechat.WxMessage
import coil.compose.SubcomposeAsyncImage
import java.io.File

/**
 * One WeChat chat window: WeChat-style bubbles (green = me, white = peers), an explicit send
 * button that triggers the silent generation, media slots driven by the shared ComfyUI pipeline
 * and a typing indicator while the reply is being generated.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WechatChatWindow(
    viewModel: WechatViewModel,
    data: WechatData,
    chat: WxChat,
    generating: Boolean,
    onBack: () -> Unit,
) {
    val graph = LocalTellevGraph.current
    val dataRoot = remember { graph.dataStore.layout.root.toFile() }
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    var lightboxRecord by remember { mutableStateOf<MediaRecord?>(null) }

    LaunchedEffect(chat.messages.size, generating) {
        if (chat.messages.isNotEmpty()) {
            listState.animateScrollToItem(chat.messages.size - 1)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(WechatTheme.ChatBackground)
            .imePadding(),
    ) {
        TopAppBar(
            title = {
                Text(
                    data.chatDisplayName(chat).ifBlank { stringResource(R.string.wx_chat_unnamed) },
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    maxLines = 1,
                )
            },
            navigationIcon = { WxBackIcon(onBack) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = WechatTheme.TitleBar),
        )

        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
            ) {
                items(chat.messages, key = { it.id }) { msg ->
                    WechatMessageRow(
                        data = data,
                        chat = chat,
                        message = msg,
                        dataRoot = dataRoot,
                        onMediaClick = { record -> lightboxRecord = record },
                        onRetryMedia = { viewModel.retryMedia(chat.id, msg.id) },
                    )
                }
                if (generating) {
                    item(key = "typing") {
                        Text(
                            stringResource(R.string.wx_typing_indicator),
                            fontSize = 12.sp,
                            color = Color(0xFF999999),
                            modifier = Modifier.padding(vertical = 6.dp),
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = WechatTheme.RowDivider)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.wx_input_hint), fontSize = 14.sp) },
                maxLines = 4,
                textStyle = MaterialTheme.typography.bodyMedium,
            )
            val canSend = input.isNotBlank() && !generating
            IconButton(
                onClick = {
                    viewModel.sendMessage(chat.id, input)
                    input = ""
                },
                enabled = canSend,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.wx_send),
                    tint = if (canSend) WechatTheme.Brand else Color(0xFFCCCCCC),
                )
            }
        }
    }

    lightboxRecord?.let { record ->
        app.tellev.feature.chat.MediaLightbox(
            record = record,
            dataRoot = dataRoot,
            defaultSound = false,
            onDismiss = { lightboxRecord = null },
        )
    }
}

@Composable
private fun WechatMessageRow(
    data: WechatData,
    chat: WxChat,
    message: WxMessage,
    dataRoot: File,
    onMediaClick: (MediaRecord) -> Unit,
    onRetryMedia: () -> Unit,
) {
    when (message.type) {
        WX_MSG_SYSTEM -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(message.text, fontSize = 12.sp, color = Color.White.copy(alpha = 0.9f))
        }
        else -> {
            val mine = message.senderId == WX_ME
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = if (mine) androidx.compose.foundation.layout.Arrangement.End else androidx.compose.foundation.layout.Arrangement.Start,
            ) {
                if (!mine) {
                    WxMessageAvatar(data, chat, message)
                    Spacer(Modifier.width(8.dp))
                }
                Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                    // Group chat shows the sender nickname above the bubble.
                    if (chat.type == app.tellev.core.wechat.WX_CHAT_GROUP && !mine) {
                        Text(
                            senderDisplayName(data, chat, message),
                            fontSize = 12.sp,
                            color = Color(0xFF888888),
                        )
                    }
                    when (message.type) {
                        WX_MSG_IMAGE, WX_MSG_VIDEO -> WechatMediaBubble(message, dataRoot, onMediaClick, onRetryMedia)
                        else -> WechatTextBubble(message.text, mine)
                    }
                }
                if (mine) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(40.dp))
                }
            }
        }
    }
}

private fun senderDisplayName(data: WechatData, chat: WxChat, message: WxMessage): String =
    when {
        message.senderId == WX_ME -> data.userInfo.nickname
        message.senderId.isNotBlank() -> data.contact(message.senderId)?.displayName() ?: message.senderName
        else -> message.senderName.ifBlank { "?" }
    }

@Composable
private fun WxMessageAvatar(data: WechatData, chat: WxChat, message: WxMessage) {
    if (message.senderId == WX_ME || message.senderId.isBlank()) {
        Box(
            Modifier
                .size(40.dp)
                .background(WechatTheme.Brand, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                data.userInfo.nickname.take(1).ifBlank { "?" },
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
        }
    } else {
        WxContactAvatar(data = data, contactId = message.senderId, size = 40.dp)
    }
}

@Composable
private fun WechatTextBubble(text: String, mine: Boolean) {
    Box(
        modifier = Modifier
            .widthIn(max = 260.dp)
            .background(
                if (mine) WechatTheme.BubbleMine else Color.White,
                RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Text(text, fontSize = 15.sp, color = Color(0xFF1A1A1A))
    }
}

@Composable
private fun WechatMediaBubble(
    message: WxMessage,
    dataRoot: File,
    onMediaClick: (MediaRecord) -> Unit,
    onRetryMedia: () -> Unit,
) {
    val size = Modifier.size(width = 180.dp, height = 140.dp)
    when (message.mediaStatus) {
        WX_MEDIA_DONE -> {
            val file = File(dataRoot, message.mediaPath)
            if (message.type == WX_MSG_VIDEO) {
                Box(
                    modifier = size.clickable {
                        onMediaClick(message.toMediaRecord())
                    },
                ) {
                    val poster = message.posterPath.takeIf { it.isNotBlank() }?.let { File(dataRoot, it) }
                    if (poster != null && poster.isFile) {
                        SubcomposeAsyncImage(
                            model = poster,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(Modifier.fillMaxSize().background(Color(0xFF222222)))
                    }
                    Text(
                        "▶",
                        color = Color.White,
                        fontSize = 32.sp,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            } else {
                SubcomposeAsyncImage(
                    model = file,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = size.clickable { onMediaClick(message.toMediaRecord()) },
                )
            }
        }
        WX_MEDIA_ERROR -> Column(
            modifier = size
                .background(Color(0xFFF0F0F0), RoundedCornerShape(6.dp))
                .clickable(onClick = onRetryMedia)
                .padding(8.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null, tint = WechatTheme.UnreadRed)
            Text(
                stringResource(R.string.wx_media_failed),
                fontSize = 12.sp,
                color = Color(0xFF999999),
            )
        }
        else -> Box(
            modifier = size.background(Color(0xFFF0F0F0), RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.dp,
                    color = if (message.mediaStatus == WX_MEDIA_GENERATING) WechatTheme.Brand else Color(0xFFBBBBBB),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(
                        if (message.mediaStatus == WX_MEDIA_GENERATING) R.string.wx_media_generating
                        else R.string.wx_media_queued
                    ),
                    fontSize = 11.sp,
                    color = Color(0xFF999999),
                )
            }
        }
    }
}

/** Synthesize a lightbox record from a phone message (same viewer as the chat floors). */
private fun WxMessage.toMediaRecord(): MediaRecord = MediaRecord(
    id = id,
    sessionId = "",
    messageId = id,
    occurrence = 0,
    promptHash = "",
    rawPrompt = text,
    status = app.tellev.core.media.MediaGenStatus.DONE,
    relativePath = mediaPath,
    mediaType = if (type == WX_MSG_VIDEO) app.tellev.core.media.MEDIA_TYPE_VIDEO else app.tellev.core.media.MEDIA_TYPE_IMAGE,
    format = mediaFormat,
    posterPath = posterPath.takeIf { it.isNotBlank() },
)
