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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.tellev.LocalTellevGraph
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.R
import app.tellev.core.wechat.WX_API_CUSTOM
import app.tellev.core.wechat.WX_API_MAIN
import app.tellev.core.wechat.WX_GENDER_FEMALE
import app.tellev.core.wechat.WX_GENDER_MALE
import app.tellev.core.wechat.WX_GENDER_UNKNOWN
import app.tellev.core.wechat.WechatSettings
import app.tellev.core.wechat.WxContact
import app.tellev.feature.chat.ChatSessionAssets
import java.io.File

/**
 * 发现 tab (moments pages-only entry) and 我 tab (phone settings): API source, the four prompt
 * slots, phone-only world books and story-context options.
 */
@Composable
internal fun WechatDiscoverPage(viewModel: WechatViewModel) {
    var showMoments by rememberSaveable { mutableStateOf(false) }
    if (showMoments) {
        MomentsPlaceholderPage(onBack = { showMoments = false })
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .clickable { showMoments = true }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.wx_moments_entry), fontSize = 16.sp, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = Color(0xFFBBBBBB))
            }
        }
    }
}

/** Moments pages-only skeleton: dark cover header and an empty timeline. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MomentsPlaceholderPage(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(WechatTheme.PageBackground)) {
        TopAppBar(
            title = { Text(stringResource(R.string.wx_moments_title), color = Color.White, fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = Color.White)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF333333)),
        )
        Box(Modifier.fillMaxWidth().height(160.dp).background(Color(0xFF4A4A4A)))
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.wx_moments_empty), color = Color(0xFF999999), fontSize = 14.sp)
        }
    }
}

// ----------------------------------------------------------------------
// Avatar helper
// ----------------------------------------------------------------------

/** Resolve a contact avatar: linked character card file first, then the stored avatar path. */
@Composable
internal fun rememberWxAvatarFile(contact: WxContact?): File? {
    val graph = LocalTellevGraph.current
    return remember(contact?.id, contact?.characterId, contact?.avatarPath) {
        val characterFile = contact?.characterId?.takeIf { it.isNotBlank() }?.let {
            ChatSessionAssets.characterCardFile(it, graph.dataStore.layout)
        }
        characterFile ?: contact?.avatarPath?.takeIf { it.isNotBlank() }?.let {
            File(graph.dataStore.layout.root.toFile(), it).takeIf { f -> f.isFile }
        }
    }
}

// ----------------------------------------------------------------------
// 我 tab
// ----------------------------------------------------------------------

@Composable
internal fun WechatMePage(viewModel: WechatViewModel) {
    val settings by viewModel.settings.collectAsState()
    val sessionInfo by viewModel.sessionInfo.collectAsState()
    val data by viewModel.data.collectAsState()
    var page by rememberSaveable { mutableStateOf("") }
    var nicknameDialog by rememberSaveable { mutableStateOf(false) }

    when (page) {
        "api" -> WechatApiSettingsPage(viewModel, settings, onBack = { page = "" })
        "prompts" -> WechatPromptSettingsPage(viewModel, settings, onBack = { page = "" })
        "worlds" -> WechatWorldSettingsPage(viewModel, settings, onBack = { page = "" })
        "story" -> WechatStorySettingsPage(viewModel, settings, onBack = { page = "" })
        else -> {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(Color.White)
                            .clickable { nicknameDialog = true }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val graph = LocalTellevGraph.current
                        val avatar = remember(sessionInfo?.characterId) {
                            sessionInfo?.characterId?.let {
                                ChatSessionAssets.characterCardFile(it, graph.dataStore.layout)
                            }
                        }
                        app.tellev.ui.CharacterAvatar(
                            file = avatar,
                            fallbackText = data.userInfo.nickname.ifBlank { "?" },
                            modifier = Modifier.size(56.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                data.userInfo.nickname.ifBlank { stringResource(R.string.wx_me_default_nickname) },
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                sessionInfo?.title?.takeIf { it.isNotBlank() }
                                    ?: stringResource(R.string.wx_me_no_session),
                                fontSize = 12.sp,
                                color = Color(0xFF999999),
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(8.dp)) }
                item { SettingsRow(stringResource(R.string.wx_settings_api)) { page = "api" } }
                item { SettingsRow(stringResource(R.string.wx_settings_prompts)) { page = "prompts" } }
                item { SettingsRow(stringResource(R.string.wx_settings_worlds)) { page = "worlds" } }
                item { SettingsRow(stringResource(R.string.wx_settings_story)) { page = "story" } }
                item { Spacer(Modifier.height(8.dp)) }
                item {
                    Text(
                        stringResource(R.string.wx_settings_note),
                        fontSize = 12.sp,
                        color = Color(0xFF999999),
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }

    if (nicknameDialog) {
        NicknameDialog(
            current = data.userInfo.nickname,
            onSave = {
                viewModel.setNickname(it)
                nicknameDialog = false
            },
            onDismiss = { nicknameDialog = false },
        )
    }
}

@Composable
private fun SettingsRow(label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = Color(0xFFBBBBBB))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WechatSubPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(WechatTheme.PageBackground)) {
        TopAppBar(
            title = { Text(title, fontWeight = FontWeight.Bold) },
            navigationIcon = { WxBackIcon(onBack) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = WechatTheme.TitleBar),
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            content()
        }
    }
}

@Composable
private fun NicknameDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wx_me_nickname_edit)) },
        text = {
            OutlinedTextField(
                name, { name = it },
                label = { Text(stringResource(R.string.wx_field_nickname)) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onSave(name.trim()) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.wx_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.wx_cancel)) } },
    )
}

// ----------------------------------------------------------------------
// API source page
// ----------------------------------------------------------------------

@Composable
private fun WechatApiSettingsPage(viewModel: WechatViewModel, settings: WechatSettings, onBack: () -> Unit) {
    var options by remember { mutableStateOf<List<WechatViewModel.ProviderOption>>(emptyList()) }
    LaunchedEffectCompat { viewModel.listProviderOptions { options = it } }
    var customId by rememberSaveable { mutableStateOf(settings.customProviderId) }

    WechatSubPage(stringResource(R.string.wx_settings_api), onBack) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = settings.apiMode == WX_API_MAIN, onClick = {
                    viewModel.saveSettings(settings.copy(apiMode = WX_API_MAIN))
                })
                Text(stringResource(R.string.wx_api_main), fontSize = 14.sp)
            }
            Text(
                stringResource(R.string.wx_api_main_desc),
                fontSize = 12.sp,
                color = Color(0xFF999999),
                modifier = Modifier.padding(start = 40.dp),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = settings.apiMode == WX_API_CUSTOM, onClick = {
                    viewModel.saveSettings(
                        settings.copy(
                            apiMode = WX_API_CUSTOM,
                            customProviderId = customId.ifBlank { options.firstOrNull()?.id ?: "" },
                        )
                    )
                })
                Text(stringResource(R.string.wx_api_custom), fontSize = 14.sp)
            }
            Text(
                stringResource(R.string.wx_api_custom_desc),
                fontSize = 12.sp,
                color = Color(0xFF999999),
                modifier = Modifier.padding(start = 40.dp),
            )
            if (settings.apiMode == WX_API_CUSTOM) {
                Spacer(Modifier.height(8.dp))
                if (options.isEmpty()) {
                    Text(stringResource(R.string.wx_api_no_options), fontSize = 13.sp, color = Color(0xFF999999))
                } else {
                    options.forEach { option ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    customId = option.id
                                    viewModel.saveSettings(settings.copy(customProviderId = option.id))
                                }
                                .padding(start = 24.dp),
                        ) {
                            RadioButton(
                                selected = settings.customProviderId == option.id,
                                onClick = null,
                            )
                            Text(option.label, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LaunchedEffectCompat(block: suspend () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(Unit) { block() }
}

// ----------------------------------------------------------------------
// Prompts page (four slots)
// ----------------------------------------------------------------------

@Composable
private fun WechatPromptSettingsPage(viewModel: WechatViewModel, settings: WechatSettings, onBack: () -> Unit) {
    var jailbreak by rememberSaveable(settings.jailbreakPrompt) { mutableStateOf(settings.jailbreakPrompt) }
    var chat by rememberSaveable(settings.chatPrompt) { mutableStateOf(settings.chatPrompt) }
    var moments by rememberSaveable(settings.momentsPrompt) { mutableStateOf(settings.momentsPrompt) }
    var aiContacts by rememberSaveable(settings.aiContactPrompt) { mutableStateOf(settings.aiContactPrompt) }

    WechatSubPage(stringResource(R.string.wx_settings_prompts), onBack) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.wx_prompt_jailbreak_label), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                jailbreak, { jailbreak = it },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                placeholder = { Text(stringResource(R.string.wx_prompt_default_note), fontSize = 12.sp) },
                minLines = 2, maxLines = 6,
            )
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.wx_prompt_chat_label), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                chat, { chat = it },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                placeholder = { Text(stringResource(R.string.wx_prompt_chat_default), fontSize = 12.sp, maxLines = 3) },
                minLines = 2, maxLines = 10,
            )
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.wx_prompt_moments_label), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                moments, { moments = it },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                placeholder = { Text(stringResource(R.string.wx_prompt_default_note), fontSize = 12.sp) },
                minLines = 2, maxLines = 6,
            )
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.wx_prompt_ai_contacts_label), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                aiContacts, { aiContacts = it },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                placeholder = { Text(stringResource(R.string.wx_prompt_ai_default), fontSize = 12.sp, maxLines = 3) },
                minLines = 2, maxLines = 6,
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    viewModel.saveSettings(
                        settings.copy(
                            jailbreakPrompt = jailbreak,
                            chatPrompt = chat,
                            momentsPrompt = moments,
                            aiContactPrompt = aiContacts,
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.wx_save)) }
            Text(
                stringResource(R.string.wx_prompt_note),
                fontSize = 12.sp,
                color = Color(0xFF999999),
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

// ----------------------------------------------------------------------
// World books page
// ----------------------------------------------------------------------

@Composable
private fun WechatWorldSettingsPage(viewModel: WechatViewModel, settings: WechatSettings, onBack: () -> Unit) {
    var options by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffectCompat { viewModel.listWorldBookOptions { options = it } }
    val selected = settings.worldBookIds.toSet()

    WechatSubPage(stringResource(R.string.wx_settings_worlds), onBack) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.wx_worlds_desc), fontSize = 12.sp, color = Color(0xFF999999))
            Spacer(Modifier.height(8.dp))
            if (options.isEmpty()) {
                Text(stringResource(R.string.wx_worlds_empty), fontSize = 13.sp, color = Color(0xFF999999))
            } else {
                options.forEach { (id, name) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val next = if (id in selected) selected - id else selected + id
                                viewModel.saveSettings(settings.copy(worldBookIds = next.toList()))
                            },
                    ) {
                        Checkbox(checked = id in selected, onCheckedChange = null)
                        Text(name, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------------------------
// Story context page
// ----------------------------------------------------------------------

@Composable
private fun WechatStorySettingsPage(viewModel: WechatViewModel, settings: WechatSettings, onBack: () -> Unit) {
    var include by rememberSaveable(settings.includeStoryContext) { mutableStateOf(settings.includeStoryContext) }
    var floors by rememberSaveable(settings.storyContextFloors) { mutableStateOf(settings.storyContextFloors.toString()) }
    var charLimit by rememberSaveable(settings.storyContextFloorCharLimit) { mutableStateOf(settings.storyContextFloorCharLimit.toString()) }

    WechatSubPage(stringResource(R.string.wx_settings_story), onBack) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.wx_story_include), fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = include, onCheckedChange = { include = it })
            }
            Text(stringResource(R.string.wx_story_include_desc), fontSize = 12.sp, color = Color(0xFF999999))
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                floors, { floors = it.filter(Char::isDigit).take(2) },
                label = { Text(stringResource(R.string.wx_story_floors)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                charLimit, { charLimit = it.filter(Char::isDigit).take(4) },
                label = { Text(stringResource(R.string.wx_story_char_limit)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = {
                    viewModel.saveSettings(
                        settings.copy(
                            includeStoryContext = include,
                            storyContextFloors = floors.toIntOrNull() ?: settings.storyContextFloors,
                            storyContextFloorCharLimit = charLimit.toIntOrNull() ?: settings.storyContextFloorCharLimit,
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.wx_save)) }
        }
    }
}
