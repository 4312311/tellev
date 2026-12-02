package app.tellev.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.tellev.LocalTellevGraph
import app.tellev.R
import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.media.ComfyWorkflowSurgery
import app.tellev.core.media.MediaGenPreset
import app.tellev.core.media.MediaGenSettings
import app.tellev.core.media.MediaGenSettingsStore
import app.tellev.core.media.PromptStyleEntry
import app.tellev.core.provider.ComfyUiAdapter
import app.tellev.core.provider.ProviderCatalog
import app.tellev.core.provider.ProviderConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Media auto-generation settings (媒体自动生成). Standalone detail screen following the
 * settings/imagegen page pattern; edits auto-save with a short debounce.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaGenSettingsScreen(onBack: () -> Unit) {
    val graph = LocalTellevGraph.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val store = remember { MediaGenSettingsStore(graph.extensionSettingsStore) }
    val comfyAdapter = remember {
        (graph.providerRegistry.find(ProviderCatalog.COMFYUI) as? ComfyUiAdapter)
            ?: ComfyUiAdapter()
    }

    var settings by remember { mutableStateOf<MediaGenSettings?>(null) }
    var comfyStatusText by remember { mutableStateOf("") }
    var loraChoices by remember { mutableStateOf<List<String>>(emptyList()) }
    var upscaleChoices by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(Unit) { settings = store.load() }
    LaunchedEffect(settings) {
        val current = settings ?: return@LaunchedEffect
        delay(600)
        store.save(current)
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

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.mediagen_title)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.chat_back))
                }
            },
        )
    }) { padding ->
        val s = settings
        if (s == null) {
            Column(modifier = Modifier.padding(padding)) {}
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        ) {
            item(key = "master") {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.mediagen_enabled),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = s.enabled, onCheckedChange = { v -> update { it.copy(enabled = v) } })
                    }
                    Text(
                        stringResource(R.string.mediagen_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item(key = "trigger") {
                LabeledSection(title = stringResource(R.string.mediagen_tag_regex)) {
                    OutlinedTextField(
                        value = s.tagRegex,
                        onValueChange = { v -> update { it.copy(tagRegex = v) } },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
                LabeledSection(title = stringResource(R.string.mediagen_cooldown_sec)) {
                    NumberField(
                        value = (s.cooldownMs / 1000).toString(),
                        onChanged = { v ->
                            val sec = v.toLongOrNull() ?: return@NumberField
                            update { it.copy(cooldownMs = sec * 1000) }
                        },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        LabeledSection(title = stringResource(R.string.mediagen_fetch_timeout_sec)) {
                            NumberField(
                                value = s.fetchTimeoutSec.toString(),
                                onChanged = { v -> v.toIntOrNull()?.let { n -> update { it.copy(fetchTimeoutSec = n) } } },
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        LabeledSection(title = stringResource(R.string.mediagen_image_timeout_sec)) {
                            NumberField(
                                value = s.imageGenTimeoutSec.toString(),
                                onChanged = { v -> v.toIntOrNull()?.let { n -> update { it.copy(imageGenTimeoutSec = n) } } },
                            )
                        }
                    }
                }
            }

            item(key = "comfy_url") {
                LabeledSection(title = stringResource(R.string.mediagen_comfy_url)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = s.comfyUrl,
                            onValueChange = { v -> update { it.copy(comfyUrl = v) } },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("http://192.168.1.10:8188") },
                        )
                        TextButton(onClick = {
                            if (s.comfyUrl.isBlank()) return@TextButton
                            comfyStatusText = UiStrings.get(S.mediagen_fetching, "")
                            scope.launch {
                                val config = ProviderConfig(providerType = ProviderCatalog.COMFYUI, baseUrl = s.comfyUrl.trim())
                                comfyStatusText = UiStrings.get(S.mediagen_fetching, "...")
                                val loras = comfyAdapter.fetchLoras(config)
                                val upscales = comfyAdapter.fetchUpscaleModels(config)
                                loraChoices = loras
                                upscaleChoices = upscales
                                comfyStatusText = if (loras.isEmpty() && upscales.isEmpty()) {
                                    "✗ /object_info"
                                } else {
                                    "✓ LoRA ${loras.size} · upscale ${upscales.size}"
                                }
                            }
                        }) { Text(stringResource(R.string.mediagen_fetch_lists)) }
                    }
                    if (comfyStatusText.isNotBlank()) {
                        Text(comfyStatusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            item(key = "presets_header") {
                Column {
                    Text(stringResource(R.string.mediagen_presets), style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.presets.forEach { preset ->
                            FilterChip(
                                selected = preset.name == s.activePresetName,
                                onClick = { update { it.copy(activePresetName = preset.name) } },
                                label = { Text(preset.name) },
                            )
                        }
                        FilterChip(
                            selected = false,
                            onClick = {
                                update { cur ->
                                    val name = "Preset ${cur.presets.size + 1}"
                                    cur.copy(
                                        presets = cur.presets + MediaGenPreset(name = name),
                                        activePresetName = name,
                                    )
                                }
                            },
                            label = { Icon(Icons.Filled.Add, contentDescription = null) },
                        )
                    }
                }
            }

            val active = s.activePreset()
            if (active != null) {
                item(key = "preset_params") {
                    Card(colors = CardDefaults.cardColors()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextFieldRow(stringResource(R.string.mediagen_preset_name), active.name) { v ->
                                updatePreset { it.copy(name = v) }
                            }
                            TextFieldRow(stringResource(R.string.mediagen_model), active.model) { v ->
                                updatePreset { it.copy(model = v) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    TextFieldRow(stringResource(R.string.mediagen_sampler), active.sampler) { v ->
                                        updatePreset { it.copy(sampler = v) }
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    TextFieldRow(stringResource(R.string.mediagen_scheduler), active.scheduler) { v ->
                                        updatePreset { it.copy(scheduler = v) }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    NumberFieldLabeled(stringResource(R.string.mediagen_width), active.width.toString()) { v ->
                                        v.toIntOrNull()?.let { n -> updatePreset { it.copy(width = n) } }
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    NumberFieldLabeled(stringResource(R.string.mediagen_height), active.height.toString()) { v ->
                                        v.toIntOrNull()?.let { n -> updatePreset { it.copy(height = n) } }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    NumberFieldLabeled(stringResource(R.string.mediagen_steps), active.steps.toString()) { v ->
                                        v.toIntOrNull()?.let { n -> updatePreset { it.copy(steps = n) } }
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    NumberFieldLabeled(stringResource(R.string.mediagen_scale), active.scale.toString()) { v ->
                                        v.toDoubleOrNull()?.let { n -> updatePreset { it.copy(scale = n) } }
                                    }
                                }
                            }
                            NumberFieldLabeled(stringResource(R.string.mediagen_seed), active.seed.toString()) { v ->
                                v.toLongOrNull()?.let { n -> updatePreset { it.copy(seed = n) } }
                            }
                            SwitchRow(stringResource(R.string.mediagen_force_random_seed), active.forceRandomSeed) { v ->
                                updatePreset { it.copy(forceRandomSeed = v) }
                            }
                            TextFieldRow(stringResource(R.string.mediagen_negative_prompt), active.negativePrompt) { v ->
                                updatePreset { it.copy(negativePrompt = v) }
                            }
                            Text(stringResource(R.string.mediagen_workflow_json), style = MaterialTheme.typography.labelMedium)
                            OutlinedTextField(
                                value = active.workflowJson,
                                onValueChange = { v -> updatePreset { it.copy(workflowJson = v) } },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 4,
                                maxLines = 10,
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            )
                        }
                    }
                }

                item(key = "upscale_lora") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LabeledSection(title = stringResource(R.string.mediagen_upscale_model)) {
                            if (upscaleChoices.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    upscaleChoices.take(6).forEach { model ->
                                        FilterChip(
                                            selected = active.upscaleModel == model,
                                            onClick = {
                                                updatePreset { it.copy(upscaleModel = if (it.upscaleModel == model) "" else model) }
                                            },
                                            label = { Text(model, maxLines = 1) },
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = active.upscaleModel,
                                onValueChange = { v -> updatePreset { it.copy(upscaleModel = v) } },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )
                        }
                        LabeledSection(title = stringResource(R.string.mediagen_loras)) {
                            val loras = ComfyWorkflowSurgery.extractLoras(active.workflowJson)
                            loras.forEach { lora ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${lora.loraName} (${lora.strengthModel})",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = {
                                        val updated = ComfyWorkflowSurgery.removeLora(active.workflowJson, lora.nodeId)
                                        updatePreset { it.copy(workflowJson = updated) }
                                    }) { Icon(Icons.Filled.Delete, contentDescription = null) }
                                }
                            }
                            if (loraChoices.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    loraChoices.take(4).forEach { name ->
                                        FilterChip(
                                            selected = false,
                                            onClick = {
                                                val updated = ComfyWorkflowSurgery.addLora(active.workflowJson, name)
                                                if (updated != null) updatePreset { it.copy(workflowJson = updated) }
                                            },
                                            label = { Text("+ ${name.substringBeforeLast('.')}", maxLines = 1) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "styles") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.mediagen_styles), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Text(stringResource(R.string.mediagen_style_cycle), style = MaterialTheme.typography.bodySmall)
                            Switch(checked = active.styleCycle, onCheckedChange = { v -> updatePreset { it.copy(styleCycle = v) } })
                        }
                        if (!active.styleCycle && active.styles.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                active.styles.forEachIndexed { idx, style ->
                                    FilterChip(
                                        selected = active.activeStyleIndex == idx,
                                        onClick = { updatePreset { it.copy(activeStyleIndex = idx) } },
                                        label = { Text(style.name.ifBlank { "${idx + 1}" }) },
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
                                        IconButton(onClick = {
                                            updatePreset { it.copy(styles = it.styles.filterIndexed { i, _ -> i != idx }) }
                                        }) { Icon(Icons.Filled.Delete, contentDescription = null) }
                                    }
                                    TextFieldRow(stringResource(R.string.mediagen_style_name), style.name) { v ->
                                        updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(name = v) else e }) }
                                    }
                                    TextFieldRow(stringResource(R.string.mediagen_style_prefix), style.prefix) { v ->
                                        updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(prefix = v) else e }) }
                                    }
                                    TextFieldRow(stringResource(R.string.mediagen_style_suffix), style.suffix) { v ->
                                        updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(suffix = v) else e }) }
                                    }
                                    TextFieldRow(stringResource(R.string.mediagen_style_negative), style.negative) { v ->
                                        updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(negative = v) else e }) }
                                    }
                                    NumberFieldLabeled(stringResource(R.string.mediagen_style_count), style.count.toString()) { v ->
                                        v.toIntOrNull()?.let { n ->
                                            updatePreset { p -> p.copy(styles = p.styles.mapIndexed { i, e -> if (i == idx) e.copy(count = n) else e }) }
                                        }
                                    }
                                }
                            }
                        }
                        TextButton(onClick = {
                            updatePreset { it.copy(styles = it.styles + PromptStyleEntry(name = "")) }
                        }) {
                            Icon(Icons.Filled.Add, contentDescription = null)
                            Text(stringResource(R.string.mediagen_styles))
                        }
                    }
                }
            }

            item(key = "character_tags") {
                LabeledSection(title = stringResource(R.string.mediagen_character_tags)) {
                    Text(
                        stringResource(R.string.mediagen_character_tags_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val tagsText = s.characterTags.entries.joinToString("\n") { "${it.key}=${it.value}" }
                    OutlinedTextField(
                        value = tagsText,
                        onValueChange = { v ->
                            val map = v.lines().filter { it.contains('=') }.associate { line ->
                                val idx = line.indexOf('=')
                                line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                            }
                            update { it.copy(characterTags = map) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 6,
                    )
                }
            }

            item(key = "beauty_pack") {
                LabeledSection(title = stringResource(R.string.mediagen_beauty_pack)) {
                    Text(
                        stringResource(R.string.mediagen_beauty_pack_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    var beautyText by remember(s.beautyPack) {
                        mutableStateOf(
                            kotlinx.serialization.json.Json.encodeToString(
                                kotlinx.serialization.json.JsonObject.serializer(),
                                kotlinx.serialization.json.buildJsonObject {
                                    s.beautyPack.forEach { (k, v) -> put(k, kotlinx.serialization.json.JsonPrimitive(v)) }
                                },
                            ),
                        )
                    }
                    var beautyError by remember { mutableStateOf<String?>(null) }
                    OutlinedTextField(
                        value = beautyText,
                        onValueChange = { v ->
                            beautyText = v
                            val parsed = runCatching {
                                val obj = kotlinx.serialization.json.Json.parseToJsonElement(v).jsonObjectSafe()
                                obj.entries.associate { (k, e) -> k.trim() to (e as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty() }
                            }.getOrNull()
                            if (parsed != null) {
                                beautyError = null
                                update { it.copy(beautyPack = parsed.filterKeys { k -> k.isNotBlank() }) }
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
            }
        }
    }
}

private fun kotlinx.serialization.json.JsonElement.jsonObjectSafe(): kotlinx.serialization.json.JsonObject =
    this as kotlinx.serialization.json.JsonObject

@Composable
private fun LabeledSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

@Composable
private fun TextFieldRow(label: String, value: String, onChanged: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
    )
}

@Composable
private fun NumberFieldLabeled(label: String, value: String, onChanged: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChanged,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun NumberField(value: String, onChanged: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChanged,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChanged: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChanged)
    }
}
