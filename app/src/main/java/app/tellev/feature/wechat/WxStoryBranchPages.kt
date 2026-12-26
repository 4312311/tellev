package app.tellev.feature.wechat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.LocalTellevGraph
import app.tellev.R
import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.model.ChatSession
import app.tellev.core.model.ChatSessionSummary
import app.tellev.core.model.MessageRole
import app.tellev.core.prompt.ChatTextProcessing
import app.tellev.core.wechat.BranchPrefixOptions
import app.tellev.core.wechat.WX_BRANCH_PROTAGONIST_GROUP
import app.tellev.core.wechat.WX_BRANCH_PROTAGONIST_NEARBY
import app.tellev.core.wechat.WechatPromptKit
import app.tellev.core.wechat.WechatSettings
import app.tellev.core.wechat.WechatStoryBranchSummary
import app.tellev.core.wechat.WxModuleMaterials
import app.tellev.core.wechat.WxModuleTaskKinds
import app.tellev.core.wechat.branchChatForProtagonist
import app.tellev.core.wechat.branchChatsSnapshot
import app.tellev.core.wechat.branchRecentChatMessages
import app.tellev.core.wechat.createWechatBranch
import app.tellev.core.wechat.moduleTaskMaterials
import app.tellev.core.wechat.renderBranchProfileSnapshot
import app.tellev.core.wechat.selectBranchPrefix
import app.tellev.core.wechat.wechatBranchMeta
import app.tellev.core.wechat.WX_STORY_FILTER_ALL
import app.tellev.feature.chat.ChatBubble
import app.tellev.feature.chat.ChatInputBar
import app.tellev.feature.chat.EditMessageCard
import app.tellev.feature.chat.StreamingBubble
import app.tellev.feature.chat.TavernMessageRuntime
import app.tellev.feature.chat.canRegenerateResponse
import app.tellev.feature.chat.visibleRegexDepths
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ======================================================================
// 创建页：选主线会话 / 锚点 / 带入材料预览 → 创建并开始
// ======================================================================

/**
 * 分支请求里固定必带的材料节（2026-12-26）：这些不走 branchContext 开关，列出来让用户
 * 知道请求里恒有什么；有对应设置页的给「前往设置」跳转（[openFixedSection]）。
 * [prefixContent] / [profileContent] 非空时附只读内容快照（默认折叠可展开，2026-12-26
 * 「会用到的上下文都要能看见」口径）；世界书与预设由正文引擎按会话激活，无法在这里
 * 枚举，只给说明 + 「前往设置」。聊天记录是可开关节，内容快照走编辑器的
 * [WxModuleContextEditor] sectionContents（见创建页接线）。
 */
private fun branchFixedSections(
    prefixContent: String? = null,
    profileContent: String? = null,
): List<WxFixedContextSection> = listOf(
    WxFixedContextSection(
        "prefix",
        R.string.wx_branch_ctx_fixed_prefix,
        R.string.wx_branch_ctx_fixed_prefix_desc,
        R.string.wx_branch_ctx_go_setting,
        contentText = prefixContent,
    ),
    WxFixedContextSection(
        "profile",
        R.string.wx_branch_ctx_fixed_profile,
        R.string.wx_branch_ctx_fixed_profile_desc,
        contentText = profileContent,
    ),
    WxFixedContextSection(
        "worldbook",
        R.string.wx_branch_ctx_fixed_worldbook,
        // 不给「前往设置」：分支世界书不读微信世界书设置（2026-12-26 复核），跳过去纯误导；
        // 真正的控制点（全局禁用 / 角色绑定）在正文侧世界书管理，见说明文案。
        R.string.wx_branch_ctx_fixed_worldbook_desc,
    ),
    WxFixedContextSection(
        "preset",
        R.string.wx_branch_ctx_fixed_preset,
        R.string.wx_branch_ctx_fixed_preset_desc,
    ),
)

/** 固定节的跳转目标：前缀过滤模式 → 剧情上下文设置（世界书不跳——微信世界书设置与分支无关）。 */
private fun openFixedSection(key: String, onOpenSettings: (String) -> Unit) {
    when (key) {
        "prefix" -> onOpenSettings("story")
    }
}

@Composable
internal fun WxStoryBranchCreatePage(
    viewModel: WechatViewModel,
    protagonistKind: String,
    protagonistId: String,
    onBack: () -> Unit,
    onCreated: (String) -> Unit,
    /** 上下文设置里「前往设置」的出口：转到「我」tab 的对应设置子页（worlds / story）。 */
    onOpenSettings: (String) -> Unit = {},
    /** 上下文面板开合提在屏幕级（WechatScreen）：「前往设置」往返要活过分支层重建。 */
    showCtx: Boolean = false,
    onShowCtx: (Boolean) -> Unit = {},
) {
    val data by viewModel.data.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val boundSessionId by viewModel.sessionId.collectAsState()
    val scope = rememberCoroutineScope()

    var summaries by remember { mutableStateOf<List<ChatSessionSummary>>(emptyList()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var baseSession by remember { mutableStateOf<ChatSession?>(null) }
    var anchorIndex by rememberSaveable { mutableIntStateOf(-1) }
    var useFilter by rememberSaveable { mutableStateOf(false) }
    val story = data.sessionSettings
    var filterFloors by rememberSaveable { mutableIntStateOf((story?.storyContextFloors ?: 10).coerceIn(1, 50)) }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showSessionPicker by remember { mutableStateOf(false) }

    BackHandler(enabled = !showCtx) { onBack() }

    LaunchedEffect(Unit) {
        val list = runCatching { viewModel.dataStore.listChatSessionSummaries() }.getOrDefault(emptyList())
        summaries = list
        val defaultId = boundSessionId?.takeIf { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id
        if (selectedId == null) selectedId = defaultId
    }
    LaunchedEffect(selectedId) {
        val id = selectedId
        baseSession = if (id == null) null else runCatching { viewModel.dataStore.readChatSession(id) }.getOrNull()
        anchorIndex = baseSession?.messages?.lastIndex ?: -1
    }

    val profilePreview = remember(data, protagonistKind, protagonistId) {
        renderBranchProfileSnapshot(data, protagonistKind, protagonistId)
    }
    val isGroupTarget = protagonistKind == WX_BRANCH_PROTAGONIST_GROUP
    val chatFor = remember(data, protagonistKind, protagonistId) {
        branchChatForProtagonist(data, protagonistKind, protagonistId)
    }
    val recentChatCount = remember(data, chatFor, settings.branchContext) {
        branchRecentChatMessages(data, chatFor, settings.branchContext).size
    }
    // 只读内容快照（2026-12-26「会用到的上下文都要能看见」）：前缀楼层逐楼全文、档案快照
    // 全文、聊天记录块全文（群聊分支含「群成员与用户的私聊」）；世界书 / 预设由正文引擎
    // 按会话激活，无法在这里枚举，面板只给说明 + 「前往设置」。
    val ctx = LocalContext.current
    val userLabel = stringResource(R.string.wx_branch_ctx_floor_user)
    val aiLabel = stringResource(R.string.wx_branch_ctx_floor_ai)
    val prefixFloors = remember(baseSession, anchorIndex, useFilter, filterFloors, story) {
        val opts = BranchPrefixOptions(
            useStoryFilter = useFilter,
            storyFloors = filterFloors,
            storyFilter = story?.storyContextFilter ?: WX_STORY_FILTER_ALL,
            storyFilterTags = story?.storyContextFilterTags.orEmpty(),
        )
        selectBranchPrefix(baseSession?.messages.orEmpty(), anchorIndex, opts)
    }
    val prefixCount = prefixFloors.size
    val prefixPreview = remember(prefixFloors, userLabel, aiLabel) {
        prefixFloors.mapIndexed { index, msg ->
            val role = when (msg.role) {
                MessageRole.Character -> aiLabel
                else -> userLabel
            }
            ctx.getString(R.string.wx_branch_ctx_floor_fmt, index + 1, role, msg.content.trim())
        }.joinToString("\n\n")
    }
    val chatsPreview = remember(data, chatFor, settings, profilePreview) {
        branchChatsSnapshot(data, settings, chatFor, profilePreview.first).second
    }
    val anchorSnippet = baseSession?.messages?.getOrNull(anchorIndex)?.content?.trim()?.take(120).orEmpty()

    Box(Modifier.fillMaxSize().background(Wx.bg0)) {
        Column(Modifier.fillMaxSize()) {
            WxTopBar(title = stringResource(R.string.wx_branch_create_title), onBack = onBack)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                WxSectionTitle(stringResource(R.string.wx_branch_create_base))
                WxCellsGroup {
                    val current = summaries.firstOrNull { it.id == selectedId }
                    WxCell(
                        title = current?.displayTitle?.ifBlank { current.title } ?: "—",
                        desc = current?.let { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(it.modifiedAtMillis)) },
                        onClick = { showSessionPicker = true },
                    )
                }
                Spacer(Modifier.height(16.dp))
                WxSectionTitle(stringResource(R.string.wx_branch_create_anchor))
                WxCellsGroup {
                    Column(Modifier.fillMaxWidth().background(Wx.bg2).padding(16.dp)) {
                        val total = baseSession?.messages?.size ?: 0
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (anchorIndex >= 0) {
                                    stringResource(R.string.wx_branch_create_anchor_fmt, anchorIndex + 1, total)
                                } else {
                                    stringResource(R.string.wx_branch_create_anchor_empty)
                                },
                                fontSize = 16.sp,
                                color = Wx.fg0,
                                modifier = Modifier.weight(1f),
                            )
                            if (total > 0) {
                                WxTextButton("−", onClick = { anchorIndex = (anchorIndex - 1).coerceAtLeast(0) })
                                WxTextButton("+", onClick = { anchorIndex = (anchorIndex + 1).coerceAtMost(total - 1) })
                            }
                        }
                        if (anchorSnippet.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(anchorSnippet, fontSize = 13.sp, lineHeight = 18.sp, color = Wx.fg1)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                WxSectionTitle(stringResource(R.string.wx_branch_create_prefix, prefixCount))
                WxCellsGroup {
                    Column(Modifier.fillMaxWidth().background(Wx.bg2).padding(16.dp)) {
                        Text(
                            stringResource(R.string.wx_branch_create_prefix, prefixCount),
                            fontSize = 16.sp,
                            color = Wx.fg0,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.wx_branch_create_filter),
                                    fontSize = 15.sp,
                                    color = Wx.fg0,
                                )
                                Text(
                                    stringResource(R.string.wx_branch_create_filter_hint),
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    color = Wx.fg1,
                                )
                            }
                            Switch(checked = useFilter, onCheckedChange = { useFilter = it })
                        }
                        if (useFilter) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(R.string.wx_branch_create_filter_floors, filterFloors),
                                    fontSize = 15.sp,
                                    color = Wx.fg0,
                                    modifier = Modifier.weight(1f),
                                )
                                WxTextButton("−", onClick = { filterFloors = (filterFloors - 1).coerceAtLeast(1) })
                                WxTextButton("+", onClick = { filterFloors = (filterFloors + 1).coerceAtMost(50) })
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                WxSectionTitle(stringResource(R.string.wx_branch_create_materials))
                WxCellsGroup {
                    Column(Modifier.fillMaxWidth().background(Wx.bg2).padding(16.dp)) {
                        Text(
                            text = if (profilePreview.second.isNotBlank()) {
                                stringResource(
                                    if (isGroupTarget) R.string.wx_branch_create_group_profile else R.string.wx_branch_create_profile,
                                    profilePreview.first,
                                )
                            } else {
                                stringResource(
                                    if (isGroupTarget) R.string.wx_branch_create_group_profile_empty
                                    else R.string.wx_branch_create_profile_empty,
                                )
                            },
                            fontSize = 15.sp,
                            color = Wx.fg0,
                        )
                        if (profilePreview.second.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(profilePreview.second.take(160), fontSize = 12.sp, lineHeight = 16.sp, color = Wx.fg1)
                        }
                        Spacer(Modifier.height(8.dp))
                        val cfg = settings.branchContext
                        Text(
                            text = if (cfg.chats && recentChatCount > 0) {
                                stringResource(R.string.wx_branch_create_chats, recentChatCount, cfg.chatDays)
                            } else {
                                stringResource(R.string.wx_branch_create_chats_off)
                            },
                            fontSize = 15.sp,
                            color = Wx.fg0,
                        )
                        Spacer(Modifier.height(8.dp))
                        WxTextButton(
                            text = stringResource(R.string.wx_branch_ctx_entry),
                            onClick = { onShowCtx(true) },
                        )
                    }
                }
                error?.let { message ->
                    Spacer(Modifier.height(12.dp))
                    Text(message, fontSize = 14.sp, color = Wx.red)
                }
                Spacer(Modifier.height(20.dp))
                WxPrimaryButton(
                    text = stringResource(R.string.wx_branch_create_start),
                    enabled = !creating && baseSession != null,
                    onClick = {
                        val base = baseSession ?: return@WxPrimaryButton
                        creating = true
                        error = null
                        val prefixOptions = BranchPrefixOptions(
                            useStoryFilter = useFilter,
                            storyFloors = filterFloors,
                            storyFilter = story?.storyContextFilter ?: WX_STORY_FILTER_ALL,
                            storyFilterTags = story?.storyContextFilterTags.orEmpty(),
                        )
                        scope.launch {
                            val result = runCatching {
                                createWechatBranch(
                                    dataStore = viewModel.dataStore,
                                    data = data,
                                    settings = settings,
                                    base = base,
                                    anchorIndex = anchorIndex,
                                    protagonistKind = protagonistKind,
                                    protagonistId = protagonistId,
                                    prefixOptions = prefixOptions,
                                    createdAtMillis = data.nowMillis,
                                )
                            }
                            creating = false
                            result.onSuccess { branch -> onCreated(branch.id) }
                                .onFailure { e -> error = UiStrings.get(S.wx_branch_create_failed, e.message.orEmpty()) }
                        }
                    },
                )
                Spacer(Modifier.height(24.dp))
            }
        }
        if (showCtx) {
            WxModuleContextSettingsPage(
                titleRes = R.string.wx_branch_ctx_title,
                hintRes = R.string.wx_branch_ctx_hint,
                ctx = settings.branchContext,
                onContext = { next -> viewModel.saveSettings(settings.copy(branchContext = next)) },
                includeKeys = setOf(WxModuleMaterials.CHATS),
                fixedSections = branchFixedSections(prefixPreview, profilePreview.second),
                onOpenFixed = { key -> openFixedSection(key, onOpenSettings) },
                descOverrides = mapOf(WxModuleMaterials.CHATS to R.string.wx_branch_ctx_desc_chats),
                sectionContents = mapOf(WxModuleMaterials.CHATS to chatsPreview),
                onDismiss = { onShowCtx(false) },
            )
        }
    }

    if (showSessionPicker) {
        WxDialog(
            onDismiss = { showSessionPicker = false },
            title = stringResource(R.string.wx_branch_create_base),
            content = {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    summaries.forEach { summary ->
                        val selected = summary.id == selectedId
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedId = summary.id
                                    showSessionPicker = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    summary.displayTitle.ifBlank { summary.title },
                                    fontSize = 16.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) Wx.brand else Wx.fg0,
                                )
                                Text(
                                    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(summary.lastMessageAtMillis)),
                                    fontSize = 12.sp,
                                    color = Wx.fg1,
                                )
                            }
                        }
                    }
                }
            },
            dismissText = stringResource(R.string.wx_cancel),
            onDismissConfirm = { showSessionPicker = false },
        )
    }
}

// ======================================================================
// 分支列表页（发现页入口）：按挂靠角色分组、未合并在前；点击进窗口、长按删除
// ======================================================================

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WxStoryBranchListPage(
    viewModel: WechatViewModel,
    onBack: () -> Unit,
    onOpenBranch: (String) -> Unit,
    onBranchDeleted: (String) -> Unit = {},
    /** 分支窗口控制器表（后台流式/未读状态来源）；无控制器的分支只显示磁盘状态。 */
    controllers: Map<String, StoryBranchController> = emptyMap(),
    /** 上下文设置里「前往设置」的出口：转到「我」tab 的对应设置子页（worlds / story）。 */
    onOpenSettings: (String) -> Unit = {},
    /** 上下文面板开合提在屏幕级（WechatScreen）：「前往设置」往返要活过分支层重建。 */
    showCtx: Boolean = false,
    onShowCtx: (Boolean) -> Unit = {},
) {
    val settings by viewModel.settings.collectAsState()
    val sessionId by viewModel.sessionId.collectAsState()
    val scope = rememberCoroutineScope()
    var refreshKey by remember { mutableIntStateOf(0) }
    var branches by remember { mutableStateOf<List<ChatSession>>(emptyList()) }
    var pendingDelete by remember { mutableStateOf<ChatSession?>(null) }

    BackHandler(enabled = !showCtx && pendingDelete == null) { onBack() }

    LaunchedEffect(sessionId, refreshKey) {
        branches = runCatching { viewModel.dataStore.listWechatBranchSessions(sessionId) }.getOrDefault(emptyList())
    }

    // 分组：挂靠角色为组头；组内未合并（还有锚点后的楼层未并入）在前，其余按创建时间倒序。
    val groups: List<Pair<String, List<ChatSession>>> = remember(branches) {
        branches.groupBy { branch ->
            val meta = branch.wechatBranchMeta()
            "${meta?.protagonistKind ?: ""}|${meta?.protagonistId ?: ""}"
        }.toList().sortedWith(
            compareByDescending<Pair<String, List<ChatSession>>> { (_, list) ->
                list.any { branch ->
                    val meta = branch.wechatBranchMeta()
                    meta != null && WechatStoryBranchSummary.hasUnmergedFloors(branch, meta)
                }
            }.thenByDescending { (_, list) ->
                list.maxOfOrNull { it.wechatBranchMeta()?.createdAtMillis ?: 0L } ?: 0L
            },
        )
    }

    Box(Modifier.fillMaxSize().background(Wx.bg0)) {
        Column(Modifier.fillMaxSize()) {
            WxTopBar(
                title = stringResource(R.string.wx_branch_list_title),
                onBack = onBack,
                actions = {
                    WxTextButton(
                        text = stringResource(R.string.wx_branch_ctx_entry),
                        onClick = { onShowCtx(true) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                },
            )
            if (branches.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.wx_branch_list_empty),
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                        color = Wx.fg1,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    groups.forEach { (key, list) ->
                        val meta0 = list.firstOrNull()?.wechatBranchMeta()
                        item(key = "hdr-$key") {
                            WxSectionTitle(meta0?.protagonistName?.ifBlank { meta0.protagonistId }.orEmpty())
                        }
                        itemsIndexed(
                            items = list.sortedWith(
                                compareByDescending<ChatSession> { branch ->
                                    val meta = branch.wechatBranchMeta()
                                    meta != null && WechatStoryBranchSummary.hasUnmergedFloors(branch, meta)
                                }.thenByDescending { it.wechatBranchMeta()?.createdAtMillis ?: 0L },
                            ),
                            key = { _, branch -> branch.id },
                        ) { _, branch ->
                            val meta = branch.wechatBranchMeta()
                            val timeText = meta?.createdAtMillis?.takeIf { it > 0L }?.let {
                                SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(it))
                            } ?: "—"
                            val desc = if (meta != null && meta.mergedUpToFloor >= 0) {
                                stringResource(R.string.wx_branch_list_desc_merged, timeText, meta.mergedUpToFloor + 1)
                            } else {
                                stringResource(R.string.wx_branch_list_desc_unmerged, timeText)
                            }
                            val live = controllers[branch.id]?.state?.collectAsState()?.value
                            val statusText = when (live?.activityKind()) {
                                BranchActivityKind.THINKING -> stringResource(R.string.wx_branch_activity_thinking)
                                BranchActivityKind.STREAMING -> stringResource(R.string.wx_branch_activity_streaming)
                                BranchActivityKind.READY -> stringResource(R.string.wx_branch_activity_ready)
                                BranchActivityKind.FAILED -> stringResource(R.string.wx_branch_activity_failed)
                                null -> null
                            }
                            Box(
                                Modifier.combinedClickable(
                                    onClick = { onOpenBranch(branch.id) },
                                    onLongClick = { pendingDelete = branch },
                                ),
                            ) {
                                WxCell(
                                    title = meta?.protagonistName?.ifBlank { meta.protagonistId } ?: branch.title,
                                    desc = if (statusText != null) "$statusText · $desc" else desc,
                                    leading = { WxIconChip(WxIcNote, Wx.brand) },
                                    trailing = {
                                        if (live != null && (live.isGenerating || live.unread)) {
                                            WxBadge(1, dot = true)
                                        }
                                    },
                                )
                            }
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
        if (showCtx) {
            WxModuleContextSettingsPage(
                titleRes = R.string.wx_branch_ctx_title,
                hintRes = R.string.wx_branch_ctx_hint,
                ctx = settings.branchContext,
                onContext = { next -> viewModel.saveSettings(settings.copy(branchContext = next)) },
                includeKeys = setOf(WxModuleMaterials.CHATS),
                // 列表页没有「待建的分支」，只给口径说明不给内容快照（具体内容在创建页看）。
                fixedSections = branchFixedSections(),
                onOpenFixed = { key -> openFixedSection(key, onOpenSettings) },
                descOverrides = mapOf(WxModuleMaterials.CHATS to R.string.wx_branch_ctx_desc_chats),
                onDismiss = { onShowCtx(false) },
            )
        }
    }

    pendingDelete?.let { branch ->
        val name = branch.wechatBranchMeta()?.protagonistName.orEmpty()
        WxDialog(
            onDismiss = { pendingDelete = null },
            title = stringResource(R.string.wx_branch_delete_title),
            text = stringResource(R.string.wx_branch_delete_message, name),
            confirmText = stringResource(R.string.wx_branch_delete),
            onConfirm = {
                val id = branch.id
                pendingDelete = null
                scope.launch {
                    runCatching { viewModel.dataStore.deleteChatSession(id) }
                    onBranchDeleted(id)
                    refreshKey++
                }
            },
            destructive = true,
            dismissText = stringResource(R.string.wx_cancel),
            onDismissConfirm = { pendingDelete = null },
        )
    }
}

// ======================================================================
// 分支窗口：复用正文气泡/输入栏/流式组件；前缀只读；顶部「融入正文」
// ======================================================================

@Composable
internal fun WxStoryBranchWindow(
    viewModel: WechatViewModel,
    controller: StoryBranchController,
    appColorScheme: androidx.compose.material3.ColorScheme,
    onBack: () -> Unit,
) {
    val st by controller.state.collectAsState()
    val graph = LocalTellevGraph.current
    val dataRoot = remember(graph) { graph.dataStore.layout.root.toFile() }
    // 正文气泡的预设显示正则会把 <summary>/<comment>/<options> 等块转成 ```html 前端卡片，
    // TavernHtmlPanel 需要非空 RuntimeToken 才会真正渲染（token==null 直接 return）。
    // 分支窗口用稳定的合成 token + 只读的变量/上下文快照，让分支里的正文卡片跟正文一样显示。
    val runtimeToken = remember(controller) {
        app.tellev.core.extension.RuntimeToken(
            sessionId = controller.state.value.branchId,
            generation = 0L,
            source = "wechat_branch",
        )
    }
    fun branchRuntime(messageIndex: Int, messageId: String) = TavernMessageRuntime(
        token = runtimeToken,
        messageIndex = messageIndex,
        messageId = messageId,
        variablesJson = { controller.messageVariablesJson() },
        contextJson = { controller.messageContextJson() },
        contextFieldsJson = { controller.messageContextJson(it) },
        request = { _, _, callback -> callback(false, "{}") },
    )
    // 分支窗口可见性：离开后后台生成完成/失败才亮未读红点；进入窗口即清除未读。
    DisposableEffect(controller) {
        controller.setWindowVisible(true)
        onDispose { controller.setWindowVisible(false) }
    }
    val scope = rememberCoroutineScope()
    var inputText by rememberSaveable(controller) { mutableStateOf("") }
    var editingIndex by remember(controller) { mutableStateOf<Int?>(null) }
    var editText by remember(controller) { mutableStateOf("") }
    var mergeOpen by remember(controller) { mutableStateOf(false) }
    var undoConfirm by remember(controller) { mutableStateOf(false) }
    // 长按发送键：先确认再重新生成最近一次回复（与正文 ChatScreen 同口径）。
    var showRegenerateConfirm by remember(controller) { mutableStateOf(false) }
    var mergeToFloor by remember(controller) { mutableIntStateOf(-1) }
    var hadDraft by remember(controller) { mutableStateOf(false) }
    if (st.mergeDraft != null) hadDraft = true
    LaunchedEffect(st.mergeDraft) {
        if (st.mergeDraft == null && hadDraft) {
            mergeOpen = false
            hadDraft = false
        }
    }
    var editingRecap by remember(controller, st.mergeDraft) {
        mutableStateOf(st.mergeDraft?.recap.orEmpty())
    }
    val meta = st.meta
    val anchorIndex = meta?.anchorIndex ?: -1
    val messages = st.messages
    val canMerge = meta != null && messages.lastIndex >= WechatStoryBranchSummary.nextMergeFrom(meta)
    val listState = rememberLazyListState()
    val depths = remember(messages) { visibleRegexDepths(messages) }
    val macroContext = remember(st.session, st.character, st.personaName, st.worldBooks) {
        val character = st.character
        val session = st.session
        if (character != null && session != null) {
            ChatTextProcessing.context(
                character = character,
                session = session,
                userName = st.personaName.ifBlank { "User" },
                persona = WechatPromptKit.presetModePersona(st.personaName.ifBlank { "User" }, ""),
                worldBooks = st.worldBooks,
            )
        } else {
            null
        }
    }

    BackHandler(enabled = mergeOpen || editingIndex != null) {
        if (mergeOpen) mergeOpen = false else editingIndex = null
    }
    BackHandler(enabled = !mergeOpen && editingIndex == null) { onBack() }

    LaunchedEffect(messages.size, st.isGenerating) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(if (st.isGenerating) messages.size else messages.lastIndex)
        }
    }
    LaunchedEffect(mergeOpen, meta, messages.size) {
        if (mergeOpen && meta != null) {
            val from = WechatStoryBranchSummary.nextMergeFrom(meta)
            if (mergeToFloor < from || mergeToFloor > messages.lastIndex) {
                mergeToFloor = messages.lastIndex.coerceAtLeast(from)
            }
        }
    }

    MaterialTheme(colorScheme = appColorScheme) {
    androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides appColorScheme.onSurface) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Wx.bg0)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        WxTopBar(
            title = stringResource(R.string.wx_branch_window_title, meta?.protagonistName.orEmpty()),
            subtitle = when {
                meta == null -> null
                meta.mergedUpToFloor >= 0 -> stringResource(R.string.wx_branch_status_merged, meta.mergedUpToFloor + 1)
                else -> stringResource(R.string.wx_branch_status_unmerged)
            },
            onBack = {
                if (mergeOpen) {
                    mergeOpen = false
                } else {
                    onBack()
                }
            },
            actions = {
                if (meta != null && !st.mergeWriting) {
                    if (!mergeOpen && canMerge) {
                        WxTextButton(
                            text = stringResource(R.string.wx_branch_merge_entry),
                            onClick = { mergeOpen = true },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    } else if (mergeOpen) {
                        WxTextButton(
                            text = stringResource(R.string.wx_cancel),
                            onClick = { mergeOpen = false },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                    if (!mergeOpen && meta.mergeHistory.isNotEmpty()) {
                        WxTextButton(
                            text = stringResource(R.string.wx_branch_undo),
                            onClick = { undoConfirm = true },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            },
        )

        // 提示 / 报错条（点击清除）
        val banner = st.mergeNotice ?: st.mergeError ?: st.error
        if (banner != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (st.mergeNotice != null) controller.clearMergeNotice()
                        else if (st.mergeError != null) controller.clearMergeError()
                        else controller.clearError()
                    }
                    .background(Wx.bg1)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(banner, fontSize = 13.sp, color = if (st.error != null || st.mergeError != null) Wx.red else Wx.fg0)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                st.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
                mergeOpen -> {
                    // 融入正文页：范围选择 → 生成总结 → 编辑回顾 → 写入正文
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                    ) {
                        val from = meta?.let { WechatStoryBranchSummary.nextMergeFrom(it) } ?: 0
                        val lastIndex = messages.lastIndex
                        val minTo = from.coerceAtMost(lastIndex)
                        val to = mergeToFloor.coerceIn(minTo, maxOf(minTo, lastIndex))
                        WxSectionTitle(stringResource(R.string.wx_branch_merge_title))
                        WxCellsGroup {
                            Column(Modifier.fillMaxWidth().background(Wx.bg2).padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        stringResource(R.string.wx_branch_merge_range, from + 1, to + 1),
                                        fontSize = 15.sp,
                                        color = Wx.fg0,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (to > minTo) {
                                        WxTextButton("−", onClick = { mergeToFloor = to - 1 })
                                    }
                                    if (to < lastIndex) {
                                        WxTextButton("+", onClick = { mergeToFloor = to + 1 })
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                if (!st.mergeSummarizing && !st.mergeWriting) {
                                    WxPrimaryButton(
                                        text = if (st.mergeDraft == null) {
                                            stringResource(R.string.wx_branch_merge_generate)
                                        } else {
                                            stringResource(R.string.wx_branch_merge_regenerate)
                                        },
                                        enabled = lastIndex >= from,
                                        tonal = st.mergeDraft != null,
                                        onClick = {
                                            mergeToFloor = to
                                            controller.requestSummary(from, to)
                                        },
                                    )
                                } else {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            stringResource(
                                                if (st.mergeSummarizing) R.string.wx_branch_merge_working
                                                else R.string.wx_branch_merge_write,
                                            ),
                                            fontSize = 15.sp,
                                            color = Wx.fg1,
                                        )
                                    }
                                }
                            }
                        }
                        st.mergeDraft?.let { draft ->
                            Spacer(Modifier.height(16.dp))
                            if (draft.points.isNotEmpty()) {
                                WxSectionTitle(stringResource(R.string.wx_branch_merge_points_label))
                                WxCellsGroup {
                                    Column(Modifier.fillMaxWidth().background(Wx.bg2).padding(16.dp)) {
                                        draft.points.forEach { point ->
                                            Text("· $point", fontSize = 14.sp, lineHeight = 20.sp, color = Wx.fg0)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(16.dp))
                            }
                            WxSectionTitle(stringResource(R.string.wx_branch_merge_recap_label))
                            WxTextField(
                                value = editingRecap,
                                onValueChange = { editingRecap = it },
                                minLines = 6,
                                maxLines = 16,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(16.dp))
                            WxPrimaryButton(
                                text = stringResource(R.string.wx_branch_merge_write),
                                enabled = !st.mergeWriting && !st.mergeSummarizing,
                                onClick = { controller.writeMerge(editingRecap) },
                            )
                            Spacer(Modifier.height(8.dp))
                            WxTextButton(
                                text = stringResource(R.string.wx_cancel),
                                onClick = { mergeOpen = false },
                            )
                        }
                        if (!st.mergeSummarizing && st.mergeDraft == null && lastIndex < from) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                stringResource(R.string.wx_branch_merge_no_floors),
                                fontSize = 14.sp,
                                color = Wx.fg1,
                            )
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(messages, key = { _, msg -> msg.id }) { index, message ->
                            if (editingIndex == index) {
                                EditMessageCard(
                                    initialText = editText,
                                    onConfirm = { newText ->
                                        controller.editMessage(index, newText)
                                        editingIndex = null
                                    },
                                    onCancel = { editingIndex = null },
                                )
                            } else {
                                val readOnly = index <= anchorIndex
                                ChatBubble(
                                    message = message,
                                    character = st.character,
                                    characterAvatar = null,
                                    dataRoot = dataRoot,
                                    preset = st.preset,
                                    userName = st.personaName.ifBlank { "User" },
                                    depth = depths.getOrElse(index) { 0 },
                                    htmlPanelMaxHeight = 420.dp,
                                    bubbleAlpha = 0.85f,
                                    chatFontSizeSp = 16,
                                    tavernRuntime = branchRuntime(index, message.id),
                                    onHtmlBoundaryDrag = {},
                                    onSwipeLeft = { controller.swipeMessage(index, 1) },
                                    onSwipeRight = { controller.swipeMessage(index, -1) },
                                    canRegenerate = !readOnly && !st.isGenerating && canRegenerateResponse(messages, index),
                                    onRegenerate = { controller.regenerateResponse(message.id) },
                                    onEdit = {
                                        editingIndex = index
                                        editText = message.content
                                    },
                                    onDelete = { controller.deleteMessage(index) },
                                    macroContext = macroContext,
                                    readOnly = readOnly,
                                )
                            }
                            if (index == anchorIndex && anchorIndex >= 0) {
                                Column(
                                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        stringResource(R.string.wx_branch_prefix_divider, anchorIndex + 1),
                                        fontSize = 12.sp,
                                        color = Wx.fg2,
                                    )
                                    Text(
                                        stringResource(R.string.wx_branch_prefix_readonly),
                                        fontSize = 11.sp,
                                        color = Wx.fg2,
                                    )
                                }
                            }
                        }
                        if (st.isGenerating && (st.streamingText.isNotEmpty() || st.streamingReasoning.isNotEmpty())) {
                            item(key = "streaming") {
                                StreamingBubble(
                                    text = st.streamingText,
                                    reasoning = st.streamingReasoning,
                                    characterName = st.character?.name ?: "",
                                    character = st.character,
                                    preset = st.preset,
                                    bubbleAlpha = 0.85f,
                                    chatFontSizeSp = 16,
                                    userName = st.personaName.ifBlank { "User" },
                                    availableMaxHeight = 420.dp,
                                    tavernRuntime = branchRuntime(messages.size, "streaming"),
                                    onHtmlBoundaryDrag = {},
                                    macroContext = macroContext,
                                    dataRoot = dataRoot,
                                )
                            }
                        } else if (st.isGenerating) {
                            item(key = "loading-bubble") {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!mergeOpen) {
            ChatInputBar(
                text = inputText,
                onTextChange = { inputText = it },
                isGenerating = st.isGenerating,
                attachments = emptyList(),
                bubbleAlpha = 0.9f,
                dataRoot = dataRoot,
                onPickImage = {},
                onRemoveAttachment = {},
                onSend = {
                    val text = inputText.trim()
                    if (text.isNotEmpty() && !st.isGenerating) {
                        controller.sendMessage(text)
                        inputText = ""
                    }
                },
                onStop = { controller.stopGeneration() },
                onRegenerateLast = { showRegenerateConfirm = true },
            )
        }
    }

    if (showRegenerateConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRegenerateConfirm = false },
            title = { Text(stringResource(R.string.chat_regen_last_title)) },
            text = { Text(stringResource(R.string.chat_regen_last_message)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    showRegenerateConfirm = false
                    controller.regenerateLatestReply()
                }) { Text(stringResource(R.string.chat_regenerate)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showRegenerateConfirm = false }) {
                    Text(stringResource(R.string.chat_cancel))
                }
            },
        )
    }
    if (undoConfirm) {
        WxDialog(
            onDismiss = { undoConfirm = false },
            title = stringResource(R.string.wx_branch_undo_title),
            text = stringResource(R.string.wx_branch_undo_confirm),
            confirmText = stringResource(R.string.wx_branch_undo),
            onConfirm = {
                undoConfirm = false
                controller.undoLatestMerge()
            },
            destructive = true,
            dismissText = stringResource(R.string.wx_cancel),
            onDismissConfirm = { undoConfirm = false },
        )
    }
    }
    }
}