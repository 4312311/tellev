package app.tellev.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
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
    var loraChoices by mutableStateOf<List<String>>(emptyList())
    var upscaleChoices by mutableStateOf<List<String>>(emptyList())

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
}

/**
 * Tab 1「连接与预设」: ComfyUI connection (URL, auth, list fetch) plus the active preset
 * chip row and its parameter card (replaces the legacy single-workflow ComfyUI block).
 */
internal fun LazyListScope.mediaGenConnectionItems(mg: MediaGenEditState, comfyAdapter: ComfyUiAdapter) {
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
                TextButton(onClick = {
                    if (s.comfyUrl.isBlank()) return@TextButton
                    scope.launch {
                        val config = ProviderConfig(providerType = ProviderCatalog.COMFYUI, baseUrl = s.comfyUrl.trim())
                        mg.comfyStatusText = UiStrings.get(S.mediagen_fetching, "...")
                        val loras = comfyAdapter.fetchLoras(config)
                        val upscales = comfyAdapter.fetchUpscaleModels(config)
                        mg.loraChoices = loras
                        mg.upscaleChoices = upscales
                        mg.comfyStatusText = if (loras.isEmpty() && upscales.isEmpty()) {
                            "✗ /object_info"
                        } else {
                            "✓ LoRA ${loras.size} · upscale ${upscales.size}"
                        }
                    }
                }) { Text(stringResource(R.string.mediagen_fetch_lists)) }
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
            }
        }
    }

    val active = s.activePreset()
    if (active != null) {
        item(key = "mg_preset_params") {
            Card(colors = CardDefaults.cardColors()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaGenTextFieldRow(stringResource(R.string.mediagen_preset_name), active.name) { v ->
                        mg.updatePreset { it.copy(name = v) }
                    }
                    MediaGenTextFieldRow(stringResource(R.string.mediagen_model), active.model) { v ->
                        mg.updatePreset { it.copy(model = v) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            MediaGenTextFieldRow(stringResource(R.string.mediagen_sampler), active.sampler) { v ->
                                mg.updatePreset { it.copy(sampler = v) }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            MediaGenTextFieldRow(stringResource(R.string.mediagen_scheduler), active.scheduler) { v ->
                                mg.updatePreset { it.copy(scheduler = v) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            MediaGenNumberFieldLabeled(stringResource(R.string.mediagen_width), active.width.toString()) { v ->
                                v.toIntOrNull()?.let { n -> mg.updatePreset { it.copy(width = n) } }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            MediaGenNumberFieldLabeled(stringResource(R.string.mediagen_height), active.height.toString()) { v ->
                                v.toIntOrNull()?.let { n -> mg.updatePreset { it.copy(height = n) } }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            MediaGenNumberFieldLabeled(stringResource(R.string.mediagen_steps), active.steps.toString()) { v ->
                                v.toIntOrNull()?.let { n -> mg.updatePreset { it.copy(steps = n) } }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            MediaGenNumberFieldLabeled(stringResource(R.string.mediagen_scale), active.scale.toString()) { v ->
                                v.toDoubleOrNull()?.let { n -> mg.updatePreset { it.copy(scale = n) } }
                            }
                        }
                    }
                    MediaGenNumberFieldLabeled(stringResource(R.string.mediagen_seed), active.seed.toString()) { v ->
                        v.toLongOrNull()?.let { n -> mg.updatePreset { it.copy(seed = n) } }
                    }
                    MediaGenSwitchRow(stringResource(R.string.mediagen_force_random_seed), active.forceRandomSeed) { v ->
                        mg.updatePreset { it.copy(forceRandomSeed = v) }
                    }
                    MediaGenTextFieldRow(stringResource(R.string.mediagen_negative_prompt), active.negativePrompt) { v ->
                        mg.updatePreset { it.copy(negativePrompt = v) }
                    }
                    Text(stringResource(R.string.mediagen_workflow_json), style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(
                        value = active.workflowJson,
                        onValueChange = { v -> mg.updatePreset { it.copy(workflowJson = v) } },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                        maxLines = 10,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }
}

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
                if (mg.upscaleChoices.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        mg.upscaleChoices.take(6).forEach { model ->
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${lora.loraName} (${lora.strengthModel})",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            val updated = ComfyWorkflowSurgery.removeLora(active.workflowJson, lora.nodeId)
                            mg.updatePreset { it.copy(workflowJson = updated) }
                        }) { Icon(Icons.Filled.Delete, contentDescription = null) }
                    }
                }
                if (mg.loraChoices.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        mg.loraChoices.take(4).forEach { name ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    val updated = ComfyWorkflowSurgery.addLora(active.workflowJson, name)
                                    if (updated != null) mg.updatePreset { it.copy(workflowJson = updated) }
                                },
                                label = { Text("+ ${name.substringBeforeLast('.')}", maxLines = 1) },
                            )
                        }
                    }
                }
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
            var beautyText by remember {
                mutableStateOf(
                    Json.encodeToString(
                        JsonObject.serializer(),
                        buildJsonObject { s.beautyPack.forEach { (k, v) -> put(k, JsonPrimitive(v)) } },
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
                        mg.update { it.copy(beautyPack = parsed.filterKeys { k -> k.isNotBlank() }) }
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

@Composable
private fun MediaGenNumberFieldLabeled(label: String, value: String, onChanged: (String) -> Unit) {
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
