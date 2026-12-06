@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.tellev.feature.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.HideImage
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.PopupProperties
import app.tellev.R
import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.media.ComfyListCache
import app.tellev.core.media.ComfyWorkflowSurgery
import app.tellev.core.media.MEDIA_TYPE_DISABLED
import app.tellev.core.media.MEDIA_TYPE_IMAGE
import app.tellev.core.media.MEDIA_TYPE_VIDEO
import app.tellev.core.media.MediaBeautyPack
import app.tellev.core.media.MediaGenPreset
import app.tellev.core.media.MediaGenSettings
import app.tellev.core.media.MediaGenSettingsStore
import app.tellev.core.media.MediaGenStatus
import app.tellev.core.media.PromptStyleEntry
import app.tellev.core.media.duplicated
import app.tellev.core.provider.ComfyConnectionLists
import app.tellev.core.provider.ComfyUiAdapter
import app.tellev.core.provider.ComfyWorkflowTemplate
import app.tellev.core.provider.ProviderCatalog
import app.tellev.core.provider.ProviderConfig
import app.tellev.feature.chat.VideoPlayer
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Edit state for the media-backed ComfyUI settings section. Hoisted above the inner tab
 * switcher so in-flight edits survive tab changes; the host composable owns the debounced
 * auto-save loop (600 ms) that used to live in the standalone media settings screen.
 */
internal class MediaGenEditState(private val store: MediaGenSettingsStore) {
    var settings by mutableStateOf<MediaGenSettings?>(null)
        private set
    var comfyStatusText by mutableStateOf("")
    var comfyConnecting by mutableStateOf(false)

    suspend fun load() {
        settings = store.load()
    }

    suspend fun save() {
        settings?.let { store.save(it) }
    }

    fun update(transform: (MediaGenSettings) -> MediaGenSettings) {
        settings = settings?.let(transform)
    }

    fun updatePreset(transform: (MediaGenPreset) -> MediaGenPreset) {
        update { s ->
            val active = s.activePreset() ?: return@update s
            val updated = transform(active)
            s.copy(
                presets = s.presets.map { if (it.name == active.name) updated else it },
            )
        }
    }

    /**
     * Connect button (plugin refreshComfyOptions): pull all five option lists from the server,
     * report connecting/success/partial/failure via [onNotify] (snackbar) and the inline status
     * line, and persist the lists in [ComfyListCache] so dropdowns survive restarts. A total
     * failure against the cached URL clears the cache (plugin resetComfyCache).
     */
    suspend fun connectComfy(adapter: ComfyUiAdapter, onNotify: (String) -> Unit) {
        val cur = settings ?: return
        val url = cur.comfyUrl.trim()
        if (url.isBlank() || comfyConnecting) return
        comfyConnecting = true
        comfyStatusText = UiStrings.get(S.mediagen_fetching, "")
        val config = ProviderConfig(providerType = ProviderCatalog.COMFYUI, baseUrl = url)
        val lists = try {
            kotlinx.coroutines.withTimeout(cur.fetchTimeoutSec * 1000L) {
                adapter.fetchConnectionLists(config)
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            comfyConnecting = false
            val reason = e.message ?: "timeout"
            comfyStatusText = "✗ " + UiStrings.get(S.mediagen_connect_failed, reason)
            onNotify(UiStrings.get(S.mediagen_connect_failed, reason))
            return
        }
        comfyConnecting = false
        if (lists.failures.size == FETCH_LIST_COUNT) {
            if (cur.comfyListCache?.url == url) update { it.copy(comfyListCache = null) }
            comfyStatusText = "✗ " + UiStrings.get(S.mediagen_connect_failed, firstFailure(lists))
            onNotify(UiStrings.get(S.mediagen_connect_failed, firstFailure(lists)))
            return
        }
        // Merge: refreshed lists replace their cache entries; failed categories keep old values.
        val old = cur.comfyListCache?.takeIf { it.url == url }
        val cache = ComfyListCache(
            url = url,
            checkpoints = lists.checkpoints.ifEmpty { old?.checkpoints.orEmpty() },
            checkpointLabels = lists.checkpointLabels.ifEmpty { old?.checkpointLabels.orEmpty() },
            samplers = lists.samplers.ifEmpty { old?.samplers.orEmpty() },
            schedulers = lists.schedulers.ifEmpty { old?.schedulers.orEmpty() },
            loras = lists.loras.ifEmpty { old?.loras.orEmpty() },
            upscaleModels = lists.upscaleModels.ifEmpty { old?.upscaleModels.orEmpty() },
        )
        update { it.copy(comfyListCache = cache) }
        comfyStatusText = "✓ " + UiStrings.get(
            S.mediagen_connect_success,
            cache.checkpoints.size, cache.samplers.size, cache.schedulers.size, cache.loras.size, cache.upscaleModels.size,
        )
        onNotify(
            if (lists.failures.isEmpty()) {
                UiStrings.get(
                    S.mediagen_connect_success,
                    cache.checkpoints.size, cache.samplers.size, cache.schedulers.size, cache.loras.size, cache.upscaleModels.size,
                )
            } else {
                UiStrings.get(S.mediagen_connect_partial, lists.failures.keys.joinToString(", "))
            },
        )
    }

    private fun firstFailure(lists: ComfyConnectionLists): String =
        lists.failures.values.firstOrNull() ?: "unknown error"

    private companion object {
        const val FETCH_LIST_COUNT = 5
    }
}

/**
 * Tab 1「连接与预设」: ComfyUI connection (URL, auth, list fetch) plus the active preset
 * chip row and its parameter card (replaces the legacy single-workflow ComfyUI block).
 */
internal fun LazyListScope.mediaGenConnectionItems(
    mg: MediaGenEditState,
    comfyAdapter: ComfyUiAdapter,
    onNotify: (String) -> Unit = {},
) {
    val s = mg.settings ?: return
    item(key = "mg_comfy_url") {
        LabeledSectionMediaGen(title = stringResource(R.string.mediagen_comfy_url)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = s.comfyUrl,
                    onValueChange = { v -> mg.update { it.copy(comfyUrl = v) } },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("http://192.168.1.10:8188") },
                )
                val scope = rememberCoroutineScope()
                TextButton(
                    onClick = { scope.launch { mg.connectComfy(comfyAdapter, onNotify) } },
                    enabled = !mg.comfyConnecting,
                ) { Text(stringResource(R.string.mediagen_fetch_lists)) }
            }
            if (mg.comfyStatusText.isNotBlank()) {
                Text(mg.comfyStatusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val active = s.activePreset()
        if (active != null) {
            LabeledSectionMediaGen(title = stringResource(R.string.mediagen_comfy_auth)) {
                OutlinedTextField(
                    value = active.comfyAuth,
                    onValueChange = { v -> mg.updatePreset { it.copy(comfyAuth = v) } },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("user:password") },
                )
            }
        }
    }

    item(key = "mg_presets_header") {
        Column {
            Text(stringResource(R.string.mediagen_presets), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                s.presets.forEach { preset ->
                    FilterChip(
                        selected = preset.name == s.activePresetName,
                        onClick = { mg.update { it.copy(activePresetName = preset.name) } },
                        label = { Text(preset.name) },
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = {
                        mg.update { cur ->
                            val name = "Preset ${cur.presets.size + 1}"
                            cur.copy(
                                presets = cur.presets + MediaGenPreset(name = name),
                                activePresetName = name,
                            )
                        }
                    },
                    label = { Icon(Icons.Filled.Add, contentDescription = null) },
                )
                // 复制当前配置档（plugin duplicatePreset）：名字去重 + 风格逐条拷贝 + 游标归零，并激活副本。
                FilterChip(
                    selected = false,
                    enabled = s.presets.isNotEmpty(),
                    onClick = {
                        mg.update { cur ->
                            val source = cur.activePreset() ?: return@update cur
                            val copy = source.duplicated(cur.presets.map { it.name })
                            cur.copy(
                                presets = cur.presets + copy,
                                activePresetName = copy.name,
                            )
                        }
                    },
                    label = {
                        Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.mediagen_duplicate_preset))
                    },
                )
            }
        }
    }

    val active = s.activePreset()
    if (active != null) {
        item(key = "mg_preset_params") {
            // Parameter titles stay in English (ComfyUI terms, deliberately not localized);
            // the used-placeholder set drives the green border on fields the workflow binds.
            val usedPlaceholders = remember(active.workflowJson) {
                ComfyWorkflowTemplate.placeholderReport(active.workflowJson).used.toSet()
            }
            Card(colors = CardDefaults.cardColors()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaGenTextFieldRow(stringResource(R.string.mediagen_preset_name), active.name) { v ->
                        mg.updatePreset { it.copy(name = v) }
                    }
                    val cache = s.comfyListCache
                    MediaGenComboField(
                        label = "Model",
                        value = active.model,
                        options = cache?.checkpoints.orEmpty(),
                        labels = cache?.checkpointLabels.orEmpty(),
                        usedInWorkflow = "model" in usedPlaceholders,
                    ) { v ->
                        mg.updatePreset { it.copy(model = v) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            MediaGenComboField(
                                label = "Sampler",
                                value = active.sampler,
                                options = cache?.samplers.orEmpty(),
                                usedInWorkflow = "sampler" in usedPlaceholders,
                            ) { v ->
                                mg.updatePreset { it.copy(sampler = v) }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            MediaGenComboField(
                                label = "Scheduler",
                                value = active.scheduler,
                                options = cache?.schedulers.orEmpty(),
                                usedInWorkflow = "scheduler" in usedPlaceholders,
                            ) { v ->
                                mg.updatePreset { it.copy(scheduler = v) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            MediaGenNumberFieldLabeled("Width", active.width.toString(), usedInWorkflow = "width" in usedPlaceholders) { v ->
                                v.toIntOrNull()?.let { n -> mg.updatePreset { it.copy(width = n) } }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            MediaGenNumberFieldLabeled("Height", active.height.toString(), usedInWorkflow = "height" in usedPlaceholders) { v ->
                                v.toIntOrNull()?.let { n -> mg.updatePreset { it.copy(height = n) } }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            MediaGenNumberFieldLabeled("Steps", active.steps.toString(), usedInWorkflow = "steps" in usedPlaceholders) { v ->
                                v.toIntOrNull()?.let { n -> mg.updatePreset { it.copy(steps = n) } }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            MediaGenNumberFieldLabeled("CFG Scale", active.scale.toString(), usedInWorkflow = "scale" in usedPlaceholders) { v ->
                                v.toDoubleOrNull()?.let { n -> mg.updatePreset { it.copy(scale = n) } }
                            }
                        }
                    }
                    MediaGenNumberFieldLabeled("Seed (-1 = random)", active.seed.toString(), usedInWorkflow = "seed" in usedPlaceholders) { v ->
                        v.toLongOrNull()?.let { n -> mg.updatePreset { it.copy(seed = n) } }
                    }
                    MediaGenSwitchRow(stringResource(R.string.mediagen_force_random_seed), active.forceRandomSeed) { v ->
                        mg.updatePreset { it.copy(forceRandomSeed = v) }
                    }
                    MediaGenWorkflowJsonField(mg = mg, workflowJson = active.workflowJson)
                }
            }
        }
    }
}

/**
 * Workflow JSON editor with the plugin's "?" help popover: clicking the question mark lists
 * every placeholder with ✓ used / ✗ unused plus ⚠ for unsupported tokens, re-evaluated live
 * while typing; malformed JSON shows an inline error like the plugin's red textarea border.
 */
@Composable
private fun MediaGenWorkflowJsonField(mg: MediaGenEditState, workflowJson: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        var helpExpanded by remember { mutableStateOf(false) }
        val report = remember(workflowJson) { ComfyWorkflowTemplate.placeholderReport(workflowJson) }
        val jsonValid = remember(workflowJson) {
            workflowJson.isBlank() || ComfyWorkflowTemplate.parse(workflowJson) != null
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.mediagen_workflow_json),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            Box {
                IconButton(onClick = { helpExpanded = !helpExpanded }) {
                    Icon(Icons.Outlined.HelpOutline, contentDescription = null)
                }
                DropdownMenu(expanded = helpExpanded, onDismissRequest = { helpExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.mediagen_placeholder_title)) },
                        onClick = {},
                        enabled = false,
                    )
                    report.used.forEach { key ->
                        DropdownMenuItem(
                            text = { Text("%$key%", fontFamily = FontFamily.Monospace) },
                            onClick = {},
                            trailingIcon = { Icon(Icons.Filled.Check, null, tint = MediagenUsedGreen) },
                        )
                    }
                    report.unused.forEach { key ->
                        DropdownMenuItem(
                            text = { Text("%$key%", fontFamily = FontFamily.Monospace) },
                            onClick = {},
                            trailingIcon = { Icon(Icons.Filled.Close, null, tint = MaterialTheme.colorScheme.error) },
                        )
                    }
                    report.unsupported.forEach { key ->
                        DropdownMenuItem(
                            text = { Text("%$key%", fontFamily = FontFamily.Monospace) },
                            onClick = {},
                            trailingIcon = { Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error) },
                        )
                    }
                }
            }
        }
        OutlinedTextField(
            value = workflowJson,
            onValueChange = { v -> mg.updatePreset { it.copy(workflowJson = v) } },
            modifier = Modifier.fillMaxWidth(),
            minLines = 4,
            maxLines = 10,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            supportingText = {
                if (!jsonValid) {
                    Text(
                        stringResource(R.string.mediagen_workflow_invalid_json),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

/**
 * Searchable dropdown (plugin renderComfySelect upgraded per user request): tapping the
 * field or the arrow opens the server-provided list; typing filters it case-insensitively
 * and an exact typed match commits so hand-entered values stay possible. With no options
 * it degrades to a plain editable field. Uses a plain DropdownMenu anchored under the
 * field — ExposedDropdownMenuBox's editable anchor swallowed taps in this screen's
 * LazyColumn and never opened the menu.
 */
@Composable
private fun MediaGenComboField(
    label: String,
    value: String,
    options: List<String>,
    usedInWorkflow: Boolean = false,
    /** value → display label ("UNet: x" for diffusion models); the committed value stays raw. */
    labels: Map<String, String> = emptyMap(),
    onValueChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // Field text = the selected value until the user turns it into a filter query;
    // re-keyed on external value changes (preset switch) so stale queries never linger.
    var query by remember(value) { mutableStateOf(value) }
    val focusManager = LocalFocusManager.current
    fun display(option: String): String = labels[option] ?: option
    // The non-focusable popup (see below) never sees the back key: without this handler
    // back would close the IME and then leave the screen with the menu still open.
    BackHandler(enabled = expanded) { expanded = false }
    OutlinedTextField(
        value = query,
        onValueChange = { v ->
            query = v
            expanded = options.isNotEmpty()
            if (options.isEmpty()) {
                onValueChange(v)
            } else {
                // Typing only filters; committing on an exact (case-insensitive) hit keeps
                // the stored value from churning while the query is half-typed.
                options.firstOrNull {
                    it.equals(v, ignoreCase = true) || display(it).equals(v, ignoreCase = true)
                }?.let(onValueChange)
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { if (it.isFocused && options.isNotEmpty()) expanded = true },
        label = { Text(label) },
        singleLine = true,
        colors = if (usedInWorkflow) mediagenUsedBorderColors() else OutlinedTextFieldDefaults.colors(),
        trailingIcon = {
            if (options.isNotEmpty()) {
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                }
            }
        },
    )
    if (options.isNotEmpty()) {
        // Opening on a selected value shows the full list; it narrows as soon as the query
        // diverges from the committed value.
        val filtered = if (query.isBlank() || query.equals(value, ignoreCase = true)) {
            options
        } else {
            options.filter { it.contains(query, ignoreCase = true) || display(it).contains(query, ignoreCase = true) }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            // Non-focusable popup: a focusable menu steals the window focus (and the IME)
            // from the text field, so typed filter characters never reach it.
            properties = PopupProperties(focusable = false),
        ) {
            filtered.forEach { option ->
                DropdownMenuItem(
                    // Ellipsis (not just maxLines=1): with softWrap still on, a long unbroken
                    // file name wraps to a hidden second line and renders as bare "UNet:".
                    text = { Text(display(option), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        onValueChange(option)
                        expanded = false
                        focusManager.clearFocus()
                    },
                )
            }
            if (filtered.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.mediagen_no_match)) },
                    onClick = {},
                    enabled = false,
                )
            }
        }
    }
}

/**
 * LoRA 新增行（plugin comfy_lora_add_row）：输入即过滤「连接」拉到的 LoRA 列表，最多展示 100 条，
 * 点选项直接写入工作流；确认按钮走原版 confirmLoraAdd 语义——精确匹配 > 唯一过滤项 >
 * 列表为空时用输入原文。列表缺失时提示先连接，匹配失败时提示从下拉选择。
 */
@Composable
private fun MediaGenLoraAddField(
    loras: List<String>,
    onAdd: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var pickHint by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    BackHandler(enabled = expanded) { expanded = false }

    fun confirm() {
        val name = query.trim()
        if (name.isEmpty()) return
        val exact = loras.firstOrNull { it.equals(name, ignoreCase = true) }
        var resolved = exact
        if (resolved == null) {
            val filtered = loras.filter { it.contains(name, ignoreCase = true) }
            if (filtered.size == 1) resolved = filtered[0]
            else if (loras.isEmpty()) resolved = name
        }
        if (resolved == null) {
            pickHint = true
            return
        }
        pickHint = false
        onAdd(resolved)
        query = ""
        expanded = false
        focusManager.clearFocus()
    }

    OutlinedTextField(
        value = query,
        onValueChange = { v ->
            query = v
            pickHint = false
            expanded = loras.isNotEmpty()
        },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.mediagen_add_lora)) },
        singleLine = true,
        supportingText = {
            val hintMessage = when {
                pickHint -> UiStrings.get(S.mediagen_lora_pick_hint)
                loras.isEmpty() -> UiStrings.get(S.mediagen_lora_no_list)
                else -> null
            }
            if (hintMessage != null) {
                Text(hintMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingIcon = {
            IconButton(onClick = { confirm() }) {
                Icon(Icons.Filled.Check, contentDescription = null)
            }
        },
    )
    if (loras.isNotEmpty() && expanded) {
        val filtered = if (query.isBlank()) loras else loras.filter { it.contains(query, ignoreCase = true) }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            // Non-focusable popup so the filter keystrokes keep reaching this field.
            properties = PopupProperties(focusable = false),
        ) {
            filtered.take(LORA_DROPDOWN_LIMIT).forEach { name ->
                DropdownMenuItem(
                    text = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        pickHint = false
                        onAdd(name)
                        query = ""
                        expanded = false
                        focusManager.clearFocus()
                    },
                )
            }
            if (filtered.size > LORA_DROPDOWN_LIMIT) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.mediagen_lora_more, filtered.size)) },
                    onClick = {},
                    enabled = false,
                )
            }
            if (filtered.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.mediagen_no_match)) },
                    onClick = {},
                    enabled = false,
                )
            }
        }
    }
}

/** Dropdown caps at 100 entries like the plugin's renderLoraAddDropdown; typing narrows it. */
private const val LORA_DROPDOWN_LIMIT = 100

private fun mediaGenStrengthText(strength: Double): String =
    if (strength == strength.toLong().toDouble()) strength.toLong().toString() else strength.toString()

/** Tab 2「风格·增强」: style entries + cycling, upscale model, LoRA surgery on the workflow. */
internal fun LazyListScope.mediaGenStyleItems(mg: MediaGenEditState) {
    val s = mg.settings ?: return
    val active = s.activePreset()
    if (active == null) {
        item(key = "mg_no_preset_hint") {
            Text(
                stringResource(R.string.mediagen_no_preset_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    item(key = "mg_styles") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.mediagen_styles), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.mediagen_style_cycle), style = MaterialTheme.typography.bodySmall)
                Switch(checked = active.styleCycle, onCheckedChange = { v -> mg.updatePreset { it.copy(styleCycle = v) } })
            }
            if (!active.styleCycle && active.styles.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    active.styles.forEachIndexed { idx, style ->
                        FilterChip(
                            selected = active.activeStyleIndex == idx,
                            onClick = { mg.updatePreset { it.copy(activeStyleIndex = idx) } },
                            label = { Text(style.name.ifBlank { "${idx + 1}" }) },
                            leadingIcon = style.image.takeIf { it.isNotBlank() }?.let {
                                { StyleThumb(it) }
                            },
                        )
                    }
                }
            }
            active.styles.forEachIndexed { idx, style ->
                Card(colors = CardDefaults.cardColors()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.mediagen_style_name) + " ${idx + 1}",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f),
                            )
                            // 复制本风格条目（plugin per-entry style copy）。
                            IconButton(onClick = {
                                mg.updatePreset { it.copy(styles = it.styles + style.copy()) }
                            }) { Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.mediagen_duplicate_style)) }
                            IconButton(onClick = {
                                mg.updatePreset { it.copy(styles = it.styles.filterIndexed { i, _ -> i != idx }) }
                            }) { Icon(Icons.Filled.Delete, contentDescription = null) }
                        }
                        MediaGenTextFieldRow(stringResource(R.string.mediagen_style_name), style.name) { v ->
                            mg.updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(name = v) else e }) }
                        }
                        MediaGenTextFieldRow(stringResource(R.string.mediagen_style_prefix), style.prefix) { v ->
                            mg.updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(prefix = v) else e }) }
                        }
                        MediaGenTextFieldRow(stringResource(R.string.mediagen_style_suffix), style.suffix) { v ->
                            mg.updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(suffix = v) else e }) }
                        }
                        MediaGenTextFieldRow(stringResource(R.string.mediagen_style_negative), style.negative) { v ->
                            mg.updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(negative = v) else e }) }
                        }
                        MediaGenNumberFieldLabeled(stringResource(R.string.mediagen_style_count), style.count.toString()) { v ->
                            v.toIntOrNull()?.let { n ->
                                mg.updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(count = n) else e }) }
                            }
                        }
                        // 风格参考图：相册选图 → 压缩 data URL；点击缩略图放大，可替换/移除。
                        MediaGenStyleImageRow(mg = mg, idx = idx, image = style.image)
                    }
                }
            }
            TextButton(onClick = {
                mg.updatePreset { it.copy(styles = it.styles + PromptStyleEntry(name = "")) }
            }) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Text(stringResource(R.string.mediagen_styles))
            }
        }
    }

    item(key = "mg_upscale_lora") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LabeledSectionMediaGen(title = stringResource(R.string.mediagen_upscale_model)) {
                val upscaleChoices = s.comfyListCache?.upscaleModels.orEmpty()
                if (upscaleChoices.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        upscaleChoices.take(6).forEach { model ->
                            FilterChip(
                                selected = active.upscaleModel == model,
                                onClick = {
                                    mg.updatePreset { it.copy(upscaleModel = if (it.upscaleModel == model) "" else model) }
                                },
                                label = { Text(model, maxLines = 1) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = active.upscaleModel,
                    onValueChange = { v -> mg.updatePreset { it.copy(upscaleModel = v) } },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
            LabeledSectionMediaGen(title = stringResource(R.string.mediagen_loras)) {
                val loras = ComfyWorkflowSurgery.extractLoras(active.workflowJson)
                loras.forEach { lora ->
                    // Editing state keyed on the parsed strength: keystrokes that parse (incl.
                    // "0.") keep the local text alive, external changes (delete/re-add) resync.
                    var strengthText by remember(lora.nodeId, lora.strengthModel) {
                        mutableStateOf(mediaGenStrengthText(lora.strengthModel))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            lora.loraName,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        OutlinedTextField(
                            value = strengthText,
                            onValueChange = { v ->
                                strengthText = v
                                v.toDoubleOrNull()?.let { strength ->
                                    val updated = ComfyWorkflowSurgery.setLoraStrength(active.workflowJson, lora.nodeId, strength)
                                    if (updated != active.workflowJson) mg.updatePreset { it.copy(workflowJson = updated) }
                                }
                            },
                            modifier = Modifier.width(96.dp),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                        IconButton(onClick = {
                            val updated = ComfyWorkflowSurgery.removeLora(active.workflowJson, lora.nodeId)
                            mg.updatePreset { it.copy(workflowJson = updated) }
                        }) { Icon(Icons.Filled.Delete, contentDescription = null) }
                    }
                }
                MediaGenLoraAddField(
                    loras = s.comfyListCache?.loras.orEmpty(),
                    onAdd = { name ->
                        ComfyWorkflowSurgery.addLora(active.workflowJson, name)?.let { updated ->
                            mg.updatePreset { it.copy(workflowJson = updated) }
                        }
                    },
                )
            }
        }
    }
}

/** Tab 3「媒体自动生成」: trigger behavior — master switch, regex, cooldown, tags, beauty pack. */
internal fun LazyListScope.mediaGenAutoItems(mg: MediaGenEditState) {
    val s = mg.settings ?: return
    item(key = "mg_master") {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.mediagen_enabled),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = s.enabled, onCheckedChange = { v -> mg.update { it.copy(enabled = v) } })
            }
            Text(
                stringResource(R.string.mediagen_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 媒体类型（plugin mediaType 单选）：关闭 = 不自动生成；图片/视频决定扫描哪套标签。
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = s.mediaType == MEDIA_TYPE_DISABLED,
                    onClick = { mg.update { it.copy(mediaType = MEDIA_TYPE_DISABLED) } },
                    label = { Text(stringResource(R.string.mediagen_media_type_disabled)) },
                )
                FilterChip(
                    selected = s.mediaType == MEDIA_TYPE_IMAGE,
                    onClick = { mg.update { it.copy(mediaType = MEDIA_TYPE_IMAGE) } },
                    label = { Text(stringResource(R.string.mediagen_media_type_image)) },
                )
                FilterChip(
                    selected = s.mediaType == MEDIA_TYPE_VIDEO,
                    onClick = { mg.update { it.copy(mediaType = MEDIA_TYPE_VIDEO) } },
                    label = { Text(stringResource(R.string.mediagen_media_type_video)) },
                )
            }
        }
    }

    item(key = "mg_trigger") {
        LabeledSectionMediaGen(title = stringResource(R.string.mediagen_tag_regex)) {
            OutlinedTextField(
                value = s.tagRegex,
                onValueChange = { v -> mg.update { it.copy(tagRegex = v) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
        if (s.mediaType == MEDIA_TYPE_VIDEO) {
            LabeledSectionMediaGen(title = stringResource(R.string.mediagen_video_regex)) {
                OutlinedTextField(
                    value = s.videoRegex,
                    onValueChange = { v -> mg.update { it.copy(videoRegex = v) } },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    placeholder = { Text("[video]…[/video]", fontFamily = FontFamily.Monospace) },
                )
            }
        }
        LabeledSectionMediaGen(title = stringResource(R.string.mediagen_cooldown_sec)) {
            MediaGenNumberField(
                value = (s.cooldownMs / 1000).toString(),
                onChanged = { v ->
                    val sec = v.toLongOrNull() ?: return@MediaGenNumberField
                    mg.update { it.copy(cooldownMs = sec * 1000) }
                },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                LabeledSectionMediaGen(title = stringResource(R.string.mediagen_fetch_timeout_sec)) {
                    MediaGenNumberField(
                        value = s.fetchTimeoutSec.toString(),
                        onChanged = { v -> v.toIntOrNull()?.let { n -> mg.update { it.copy(fetchTimeoutSec = n) } } },
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                LabeledSectionMediaGen(title = stringResource(R.string.mediagen_image_timeout_sec)) {
                    MediaGenNumberField(
                        value = s.imageGenTimeoutSec.toString(),
                        onChanged = { v -> v.toIntOrNull()?.let { n -> mg.update { it.copy(imageGenTimeoutSec = n) } } },
                    )
                }
            }
        }
        if (s.mediaType == MEDIA_TYPE_VIDEO) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    LabeledSectionMediaGen(title = stringResource(R.string.mediagen_video_timeout_sec)) {
                        MediaGenNumberField(
                            value = s.videoGenTimeoutSec.toString(),
                            onChanged = { v -> v.toIntOrNull()?.let { n -> mg.update { it.copy(videoGenTimeoutSec = n) } } },
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    LabeledSectionMediaGen(title = stringResource(R.string.mediagen_video_default_sound)) {
                        MediaGenSwitchRow(stringResource(R.string.mediagen_video_default_sound_hint), s.videoDefaultSound) { v ->
                            mg.update { it.copy(videoDefaultSound = v) }
                        }
                    }
                }
            }
        }
    }

    item(key = "mg_character_tags") {
        LabeledSectionMediaGen(title = stringResource(R.string.mediagen_character_tags)) {
            Text(
                stringResource(R.string.mediagen_character_tags_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val tagsText = s.characterTags.entries.joinToString("\n") { "${it.key}=${it.value}" }
            // Local text state: rebuilding the map on every keystroke would drop
            // lines that do not contain '=' yet and snap the field mid-typing.
            var tagsEdit by remember { mutableStateOf(tagsText) }
            OutlinedTextField(
                value = tagsEdit,
                onValueChange = { v ->
                    tagsEdit = v
                    val map = v.lines().filter { it.contains('=') }.associate { line ->
                        val idx = line.indexOf('=')
                        line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                    }
                    mg.update { it.copy(characterTags = map) }
                },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 6,
            )
        }
    }

    item(key = "mg_beauty_pack") {
        LabeledSectionMediaGen(title = stringResource(R.string.mediagen_beauty_pack)) {
            Text(
                stringResource(R.string.mediagen_beauty_pack_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val packs = s.beautyPacks
            // 生效包名：active 命中 → 首包（settings.effectiveBeautyPack 的 UI 侧同款解析）。
            val activePackName = packs.firstOrNull { it.name == s.activeBeautyPack }?.name
                ?: packs.firstOrNull()?.name.orEmpty()
            var renameOpen by remember { mutableStateOf(false) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                packs.forEach { pack ->
                    FilterChip(
                        selected = pack.name == activePackName,
                        onClick = { mg.update { it.copy(activeBeautyPack = pack.name) } },
                        label = { Text(pack.name) },
                    )
                }
                // ＋新建：首个包继承旧版 beautyPack 内容，之后新建空包；名字去重。
                FilterChip(
                    selected = false,
                    onClick = {
                        mg.update { cur ->
                            val base = UiStrings.get(S.mediagen_beauty_pack_default)
                            val name = uniquePackName(base, cur.beautyPacks.map { it.name })
                            val seed = if (cur.beautyPacks.isEmpty()) cur.beautyPack else emptyMap()
                            cur.copy(
                                beautyPacks = cur.beautyPacks + MediaBeautyPack(name = name, items = seed),
                                activeBeautyPack = name,
                            )
                        }
                    },
                    label = { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.mediagen_beauty_pack_new)) },
                )
                if (packs.isNotEmpty()) {
                    FilterChip(
                        selected = false,
                        onClick = { renameOpen = true },
                        label = {
                            Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.mediagen_beauty_pack_rename))
                        },
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            mg.update { cur ->
                                val remaining = cur.beautyPacks.filter { it.name != activePackName }
                                cur.copy(
                                    beautyPacks = remaining,
                                    activeBeautyPack = remaining.firstOrNull()?.name.orEmpty(),
                                )
                            }
                        },
                        label = {
                            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.mediagen_beauty_pack_delete))
                        },
                    )
                }
            }
            if (renameOpen && packs.isNotEmpty()) {
                var renameText by remember(activePackName) { mutableStateOf(activePackName) }
                AlertDialog(
                    onDismissRequest = { renameOpen = false },
                    title = { Text(stringResource(R.string.mediagen_beauty_pack_rename)) },
                    text = {
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            singleLine = true,
                        )
                    },
                    confirmButton = {
                        TextButton(
                            enabled = renameText.trim().isNotEmpty() &&
                                (renameText.trim() == activePackName || packs.none { it.name == renameText.trim() }),
                            onClick = {
                                val newName = renameText.trim()
                                mg.update { cur ->
                                    cur.copy(
                                        beautyPacks = cur.beautyPacks.map {
                                            if (it.name == activePackName) it.copy(name = newName) else it
                                        },
                                        activeBeautyPack = if (cur.activeBeautyPack == activePackName) newName else cur.activeBeautyPack,
                                    )
                                }
                                renameOpen = false
                            },
                        ) { Text(stringResource(R.string.setimg_ok)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { renameOpen = false }) { Text(stringResource(R.string.setimg_cancel)) }
                    },
                )
            }
            if (packs.isEmpty()) {
                BeautyPackJsonEditor(
                    initial = s.beautyPack,
                    key = "legacy",
                    onChange = { parsed -> mg.update { it.copy(beautyPack = parsed) } },
                )
            } else {
                val activeItems = packs.firstOrNull { it.name == activePackName }?.items.orEmpty()
                BeautyPackJsonEditor(
                    initial = activeItems,
                    key = activePackName,
                    onChange = { parsed ->
                        mg.update { cur ->
                            cur.copy(beautyPacks = cur.beautyPacks.map {
                                if (it.name == activePackName) it.copy(items = parsed) else it
                            })
                        }
                    },
                )
            }
        }
    }
}

/** `"${base}"`, `"${base} 2"`, … 首个未占用名（配置档复制同款规则）。 */
private fun uniquePackName(base: String, occupied: Collection<String>): String {
    var candidate = base
    var i = 2
    while (occupied.any { it == candidate }) {
        candidate = "$base $i"
        i++
    }
    return candidate
}

/**
 * 美化包 JSON 编辑器：文本与外部状态经 [key] 重置（切包不串内容），解析成功即写回。
 */
@Composable
private fun BeautyPackJsonEditor(initial: Map<String, String>, key: String, onChange: (Map<String, String>) -> Unit) {
    var beautyText by remember(key) {
        mutableStateOf(
            Json.encodeToString(
                JsonObject.serializer(),
                buildJsonObject { initial.forEach { (k, v) -> put(k, JsonPrimitive(v)) } },
            ),
        )
    }
    var beautyError by remember { mutableStateOf<String?>(null) }
    OutlinedTextField(
        value = beautyText,
        onValueChange = { v ->
            beautyText = v
            val parsed = runCatching {
                val obj = Json.parseToJsonElement(v) as? JsonObject
                obj?.entries?.associate { (k, e) -> k.trim() to (e as? JsonPrimitive)?.content.orEmpty() }
            }.getOrNull()
            if (parsed != null) {
                beautyError = null
                onChange(parsed.filterKeys { k -> k.isNotBlank() })
            } else {
                beautyError = "invalid JSON"
            }
        },
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
        maxLines = 8,
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        supportingText = { beautyError?.let { Text(it, color = MaterialTheme.colorScheme.error) } },
    )
}

@Composable
private fun LabeledSectionMediaGen(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

@Composable
private fun MediaGenTextFieldRow(label: String, value: String, onChanged: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
    )
}

/**
 * Muted green shared with the help popover's ✓ tint: marks preset parameters the workflow
 * actually binds (placeholder present in the JSON). Dimmed when unfocused so it stays
 * coordinated with the warm theme without shouting.
 */
private val MediagenUsedGreen = Color(0xFF5D9E5D)

@Composable
private fun mediagenUsedBorderColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MediagenUsedGreen,
    unfocusedBorderColor = MediagenUsedGreen.copy(alpha = 0.45f),
)

@Composable
private fun MediaGenNumberFieldLabeled(
    label: String,
    value: String,
    usedInWorkflow: Boolean = false,
    onChanged: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = if (usedInWorkflow) mediagenUsedBorderColors() else OutlinedTextFieldDefaults.colors(),
    )
}

@Composable
private fun MediaGenNumberField(value: String, onChanged: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChanged,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun MediaGenSwitchRow(label: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChanged)
    }
}

/** 风格缩略图小片（配置风格 chip / 测试区共用）：28dp 圆角裁剪。 */
@Composable
private fun StyleThumb(dataUrl: String) {
    AsyncImage(
        model = dataUrl,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(28.dp)
            .clip(MaterialTheme.shapes.extraSmall),
    )
}

/**
 * 风格参考图行（plugin 上传图片，落在风格条目里）：相册 Photo Picker 选图 → 压缩为 data URL
 * 存进风格条目；已有图时按钮变为替换，并出现移除；点击缩略图全屏放大。
 */
@Composable
private fun MediaGenStyleImageRow(mg: MediaGenEditState, idx: Int, image: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var zoomed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val url = MediaStyleImage.decodeToDataUrl(context, uri)
            busy = false
            if (url != null) {
                mg.updatePreset { p ->
                    p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(image = url) else e })
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            if (image.isNotBlank()) {
                AsyncImage(
                    model = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { zoomed = true },
                )
            }
            if (busy) CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        TextButton(
            enabled = !busy,
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        ) {
            Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(if (image.isBlank()) R.string.mediagen_style_image_upload else R.string.mediagen_style_image_replace))
        }
        if (image.isNotBlank()) {
            TextButton(onClick = {
                mg.updatePreset { p ->
                    p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(image = "") else e })
                }
            }) {
                Icon(Icons.Filled.HideImage, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.mediagen_style_image_remove))
            }
        }
    }
    if (zoomed && image.isNotBlank()) {
        Dialog(onDismissRequest = { zoomed = false }) {
            AsyncImage(
                model = image,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { zoomed = false },
            )
        }
    }
}

/**
 * Tab 4「测试生成」(plugin runTestGenerate)：用当前激活配置档的完整管线（风格 + 美化包 + 放大）
 * 单次生成，不带角色 tag、不吃冷却；产物落入以配置档名为会话名的媒体库，聊天图库可见。
 */
internal fun LazyListScope.mediaGenTestItems(
    mg: MediaGenEditState,
    viewModel: SettingsViewModel,
) {
    val s = mg.settings ?: return
    item(key = "mg_test") {
        val run = viewModel.mediaTestRun.collectAsState().value
        val record = run?.record
        // 默认跟随当前媒体类型（关闭时按图片处理），切换可局部改。
        var testType by remember(s.mediaType) {
            mutableStateOf(if (s.mediaType == MEDIA_TYPE_VIDEO) MEDIA_TYPE_VIDEO else MEDIA_TYPE_IMAGE)
        }
        var prompt by remember { mutableStateOf("") }
        var elapsed by remember { mutableIntStateOf(0) }
        LaunchedEffect(run) {
            elapsed = 0
            if (run?.running == true) {
                while (true) {
                    delay(1000)
                    elapsed++
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.mediagen_test_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = testType == MEDIA_TYPE_IMAGE,
                    onClick = { testType = MEDIA_TYPE_IMAGE },
                    label = { Text(stringResource(R.string.mediagen_media_type_image)) },
                )
                FilterChip(
                    selected = testType == MEDIA_TYPE_VIDEO,
                    onClick = { testType = MEDIA_TYPE_VIDEO },
                    label = { Text(stringResource(R.string.mediagen_media_type_video)) },
                )
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.mediagen_test_prompt)) },
                minLines = 2,
                maxLines = 5,
            )
            TextButton(
                enabled = prompt.isNotBlank() && run?.running != true && s.comfyGenerationReady(),
                onClick = { viewModel.runMediaTest(prompt, testType) },
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Text(
                    if (run?.running == true) {
                        UiStrings.get(S.mediagen_status_generating, elapsed.toString())
                    } else if (testType == MEDIA_TYPE_VIDEO) {
                        stringResource(R.string.mediagen_test_generate_video)
                    } else {
                        stringResource(R.string.mediagen_test_generate_image)
                    },
                )
            }
            when {
                run?.running == true -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                record?.status == MediaGenStatus.DONE -> {
                    val file = remember(record.relativePath) {
                        record.relativePath?.let { viewModel.mediaDataRoot.resolve(it).takeIf { f -> f.isFile } }
                    }
                    if (file != null) {
                        if (record.mediaType == MEDIA_TYPE_VIDEO) {
                            VideoPlayer(file = file, initiallyMuted = true, modifier = Modifier.fillMaxWidth())
                        } else {
                            AsyncImage(
                                model = file,
                                contentDescription = record.rawPrompt,
                                contentScale = ContentScale.FillWidth,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Text(
                        record.prefixName ?: "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                record?.status == MediaGenStatus.ERROR -> {
                    Text(
                        record.error ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                else -> {}
            }
        }
    }
}
