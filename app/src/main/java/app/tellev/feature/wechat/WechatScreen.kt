package app.tellev.feature.wechat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.R
import app.tellev.core.wechat.WX_CHAT_GROUP
import app.tellev.core.wechat.WX_MSG_IMAGE
import app.tellev.core.wechat.WX_MSG_SYSTEM
import app.tellev.core.wechat.WX_MSG_TEXT
import app.tellev.core.wechat.WX_MSG_VIDEO
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxChat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** WeChat palette (visual mimicry of the standard WeChat client). */
object WechatTheme {
    val Brand = Color(0xFF07C160)
    val BubbleMine = Color(0xFF95EC69)
    val PageBackground = Color(0xFFF7F7F7)
    val ChatBackground = Color(0xFFEDEDED)
    val RowDivider = Color(0xFFE5E5E5)
    val UnreadRed = Color(0xFFFA5151)
    val TitleBar = Color(0xFFEDEDED)
}

/**
 * Root of the WeChat phone experience: a full-screen WeChat-like client with its own bottom
 * tab bar (微信 / 通讯录 / 发现 / 我). Reached as a first-class destination from the app's
 * bottom navigation; system back leaves the phone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WechatScreen(viewModel: WechatViewModel) {
    // The WeChat UI mimics the light WeChat client regardless of the app theme; without this
    // wrapper dark-theme onSurface colors would render white text on the white list rows.
    MaterialTheme(
        colorScheme = lightColorScheme(
            background = WechatTheme.PageBackground,
            surface = Color.White,
            onSurface = Color.Black,
            onBackground = Color.Black,
            primary = WechatTheme.Brand,
        ),
    ) {
        WechatScreenContent(viewModel)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WechatScreenContent(viewModel: WechatViewModel) {
    val data by viewModel.data.collectAsState()
    val busyChatId by viewModel.busyChatId.collectAsState()
    val error by viewModel.error.collectAsState()
    val generatingContacts by viewModel.generatingContacts.collectAsState()
    val settings by viewModel.settings.collectAsState()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var openChatId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(error) {
        error?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeError()
        }
    }

    val chat = openChatId?.let { id -> data.chat(id) }
    // The chat window is in-page state, not a nav destination: system back closes it first.
    BackHandler(enabled = chat != null) { openChatId = null }
    if (chat != null) {
        WechatChatWindow(
            viewModel = viewModel,
            data = data,
            chat = chat,
            generating = busyChatId == chat.id,
            onBack = { openChatId = null },
        )
        return
    }

    Scaffold(
        containerColor = WechatTheme.PageBackground,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            when (tab) {
                                0 -> R.string.wx_tab_chats
                                1 -> R.string.wx_tab_contacts
                                2 -> R.string.wx_tab_discover
                                else -> R.string.wx_tab_me
                            }
                        ),
                        fontWeight = FontWeight.Bold,
                    )
                },
                actions = {
                    when (tab) {
                        0 -> WechatChatListMenu(viewModel, data, onOpenChat = { openChatId = it })
                        1 -> WechatChatListMenu(viewModel, data, onOpenChat = { openChatId = it })
                        else -> Unit
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WechatTheme.TitleBar),
            )
        },
        bottomBar = { WechatBottomBar(tab, data.chats.sumOf { it.unread }, onTab = { tab = it }) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                0 -> WechatChatListPage(viewModel, data, onOpen = { openChatId = it })
                1 -> WechatContactsPage(viewModel, data, onOpen = { openChatId = it })
                2 -> WechatDiscoverPage(viewModel)
                else -> WechatMePage(viewModel)
            }
        }
    }
}

@Composable
private fun WechatBottomBar(tab: Int, unreadTotal: Int, onTab: (Int) -> Unit) {
    val labels = listOf(
        R.string.wx_tab_chats,
        R.string.wx_tab_contacts,
        R.string.wx_tab_discover,
        R.string.wx_tab_me,
    )
    Column {
        HorizontalDivider(color = WechatTheme.RowDivider)
        Row(
            modifier = Modifier.fillMaxWidth().background(Color.White).height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { index, labelRes ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clickable { onTab(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            stringResource(labelRes),
                            fontSize = 11.sp,
                            color = if (tab == index) WechatTheme.Brand else Color(0xFF999999),
                            fontWeight = if (tab == index) FontWeight.Bold else FontWeight.Normal,
                        )
                        if (index == 0 && unreadTotal > 0) {
                            Spacer(Modifier.height(2.dp))
                            Badge(containerColor = WechatTheme.UnreadRed) {
                                Text("$unreadTotal", fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------------------------
// Chat list page
// ----------------------------------------------------------------------

@Composable
internal fun WechatChatListPage(
    viewModel: WechatViewModel,
    data: WechatData,
    onOpen: (String) -> Unit,
) {
    val chats = data.chats.sortedWith(
        compareByDescending<WxChat> { it.pinned }
            .thenByDescending { it.messages.lastOrNull()?.createdAtMillis ?: 0L }
    )
    if (chats.isEmpty()) {
        EmptyHint(stringResource(R.string.wx_empty_chats))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(chats, key = { it.id }) { chat ->
            WechatChatRow(data, chat) {
                viewModel.openChat(chat.id)
                onOpen(chat.id)
            }
            HorizontalDivider(color = WechatTheme.RowDivider, modifier = Modifier.padding(start = 68.dp))
        }
    }
}

@Composable
private fun WechatChatRow(data: WechatData, chat: WxChat, onClick: () -> Unit) {
    val name = data.chatDisplayName(chat).ifBlank { stringResource(R.string.wx_chat_unnamed) }
    val last = chat.messages.lastOrNull()
    val preview = when (last?.type) {
        WX_MSG_IMAGE -> stringResource(R.string.wx_preview_image)
        WX_MSG_VIDEO -> stringResource(R.string.wx_preview_video)
        WX_MSG_SYSTEM -> last.text
        WX_MSG_TEXT, null -> last?.text ?: ""
        else -> last.text
    }
    val senderPrefix = if (chat.type == WX_CHAT_GROUP && last != null && last.type == WX_MSG_TEXT) {
        val sender = if (last.senderId == "me") {
            data.userInfo.nickname
        } else {
            data.contact(last.senderId)?.displayName() ?: last.senderName
        }
        sender.ifBlank { "" }.let { if (it.isBlank()) "" else "$it: " }
    } else {
        ""
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WxAvatarBox(data = data, chat = chat, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 16.sp, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(
                senderPrefix + preview,
                fontSize = 13.sp,
                color = Color(0xFF999999),
                maxLines = 1,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatChatListTime(last?.createdAtMillis ?: 0L), fontSize = 11.sp, color = Color(0xFFB2B2B2))
            if (chat.unread > 0) {
                Spacer(Modifier.height(4.dp))
                Badge(containerColor = WechatTheme.UnreadRed) { Text("${chat.unread}", fontSize = 10.sp) }
            }
        }
    }
}

internal fun formatChatListTime(millis: Long): String {
    if (millis <= 0L) return ""
    val now = Date()
    val sameDay = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(now) ==
        SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date(millis))
    return if (sameDay) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))
    } else {
        SimpleDateFormat("MM/dd", Locale.getDefault()).format(Date(millis))
    }
}

@Composable
internal fun EmptyHint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = Color(0xFF999999), fontSize = 14.sp)
    }
}

// ----------------------------------------------------------------------
// Shared avatar resolution
// ----------------------------------------------------------------------

/** Group avatar: a brand-colored bubble icon with the member count; single: peer avatar. */
@Composable
internal fun WxAvatarBox(data: WechatData, chat: WxChat, size: androidx.compose.ui.unit.Dp) {
    if (chat.type == WX_CHAT_GROUP) {
        Box(
            modifier = Modifier
                .size(size)
                .background(WechatTheme.Brand, RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("${chat.memberIds.size}", color = Color.White, fontWeight = FontWeight.Bold)
        }
    } else {
        WxContactAvatar(data = data, contactId = chat.contactId, size = size)
    }
}

@Composable
internal fun WxContactAvatar(data: WechatData, contactId: String, size: androidx.compose.ui.unit.Dp) {
    val contact = data.contact(contactId)
    val file = rememberWxAvatarFile(contact)
    app.tellev.ui.CharacterAvatar(
        file = file,
        fallbackText = contact?.displayName().orEmpty().ifBlank { "?" },
        modifier = Modifier.size(size),
        shape = RoundedCornerShape(4.dp),
    )
}

@Composable
internal fun WxBackIcon(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Color.Black)
    }
}
