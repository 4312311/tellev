package app.tellev.feature.chat

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.media.ComfyWorkflowSurgery
import app.tellev.core.media.MediaGenSettings
import app.tellev.core.media.MediaGenSettingsStore
import app.tellev.core.media.MediaGenStatus
import app.tellev.core.media.MediaGenerationQueue
import app.tellev.core.media.MediaGenerationStore
import app.tellev.core.media.MediaRecord
import app.tellev.core.media.MediaTagScanner
import app.tellev.core.media.MediaPromptPipeline
import app.tellev.core.model.ChatSession
import app.tellev.core.model.GenerationPreset
import app.tellev.core.model.MessageRole
import app.tellev.core.model.TellevError
import app.tellev.core.prompt.PromptBuildResult
import app.tellev.core.prompt.PromptDiagnostics
import app.tellev.core.prompt.PromptMessage
import app.tellev.core.provider.ComfyUiSettings
import app.tellev.core.provider.GenerateChunk
import app.tellev.core.provider.GenerateRequest
import app.tellev.core.provider.ProviderCatalog
import app.tellev.core.provider.ProviderConfig
import app.tellev.core.provider.ProviderConfigPersistence
import app.tellev.core.provider.ProviderRegistry
import app.tellev.core.security.SecretStore
import app.tellev.core.storage.DurableFileOps
import app.tellev.core.storage.StDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Native port of the media-auto-generation trigger/queue pipeline (image-only, phase 1).
 *
 * Message content is never modified: finalized AI messages are scanned for `[image]...[/image]`
 * tags, each match becomes a persisted [MediaRecord] and a serially queued ComfyUI job. The
 * bubble renderer resolves records into media slots at display time.
 */
internal class MediaGenerationCoordinator(
    private val dataStore: StDataStore,
    private val providerRegistry: ProviderRegistry,
    private val secretStore: SecretStore,
    private val mediaStore: MediaGenerationStore,
    private val settingsStore: MediaGenSettingsStore,
    scope: CoroutineScope,
) {
    private val queue = MediaGenerationQueue(scope)
    private val scope = scope

    private val _mediaRecords = MutableStateFlow<List<MediaRecord>>(emptyList())
    /** Records of the currently loaded session, ordered by creation. */
    val mediaRecords: StateFlow<List<MediaRecord>> = _mediaRecords

    /** Active tag regex, followed by the renderer so display splitting matches the scan. */
    private val _tagRegex = MutableStateFlow(app.tellev.core.media.DEFAULT_MEDIA_TAG_REGEX)
    val tagRegex: StateFlow<String> = _tagRegex

    /** Prompt hash → timestamp of last trigger (plugin `promptHistory` cooldown map). */
    private val promptHistory = ConcurrentHashMap<String, Long>()

    /** In-flight lock (plugin `processingHashes`). */
    private val processingHashes = ConcurrentHashMap.newKeySet<String>()

    /** Prompt hash → last error message, capped FIFO (plugin `failedPrompts`). */
    private val failedPrompts = object : LinkedHashMap<String, String>(0, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean = size > FAILED_PROMPTS_CAP
    }

    @Volatile
    private var loadedSessionId: String? = null

    // ------------------------------------------------------------------
    // Session state
    // ------------------------------------------------------------------

    fun loadSession(sessionId: String) {
        loadedSessionId = sessionId
        scope.launch {
            val records = withContext(kotlinx.coroutines.Dispatchers.IO) { mediaStore.read(sessionId) }
            val settings = settingsStore.load()
            if (loadedSessionId == sessionId) {
                _mediaRecords.value = records.sortedBy { it.createdAtMillis }
                _tagRegex.value = settings.tagRegex.trim().ifBlank {
                    app.tellev.core.media.DEFAULT_MEDIA_TAG_REGEX
                }
            }
        }
    }

    fun clearSession() {
        loadedSessionId = null
        _mediaRecords.value = emptyList()
    }

    private fun applyRecord(record: MediaRecord) {
        _mediaRecords.value = _mediaRecords.value.filterNot { it.id == record.id } + record
    }

    // ------------------------------------------------------------------
    // Trigger
    // ------------------------------------------------------------------

    /**
     * Scan a finalized AI message and queue a generation per media tag. Guards mirror the
     * plugin: in-flight hash lock, cooldown, previously-failed prompts, and already-recorded
     * slots (re-scans must not re-trigger).
     */
    fun onMessageFinalized(session: ChatSession, messageId: String) {
        scope.launch {
            val settings = settingsStore.load()
            if (!settings.enabled) return@launch
            val message = session.messages.firstOrNull { it.id == messageId } ?: return@launch
            if (message.role != MessageRole.Assistant && message.role != MessageRole.Character) return@launch
            if (message.metadata["interrupted"]?.let { (it as? JsonPrimitive)?.booleanOrNull } == true) return@launch
            if (message.content.isBlank()) return@launch

            val tags = MediaTagScanner.scanMediaTags(message.content, settings.tagRegex, settings.characterTags)
            if (tags.isEmpty()) return@launch

            val existing = withContext(kotlinx.coroutines.Dispatchers.IO) { mediaStore.read(session.id) }
            val now = System.currentTimeMillis()
            for (tag in tags) {
                val slotId = MediaRecord.slotKey(session.id, messageId, tag.occurrence)
                if (existing.any { it.id == slotId }) continue
                if (processingHashes.contains(tag.promptHash)) continue

                val record = MediaRecord(
                    id = slotId,
                    sessionId = session.id,
                    messageId = messageId,
                    occurrence = tag.occurrence,
                    promptHash = tag.promptHash,
                    rawPrompt = tag.rawPrompt,
                    declare = tag.declare,
                    status = MediaGenStatus.IDLE,
                    createdAtMillis = now,
                )

                val lastFailure = failedPrompts[tag.promptHash]
                if (lastFailure != null) {
                    // Surface as a retryable error card without re-attempting (plugin logic A-1).
                    upsert(record.copy(status = MediaGenStatus.ERROR, error = lastFailure))
                    continue
                }

                val lastTrigger = promptHistory[tag.promptHash]
                if (lastTrigger != null && now - lastTrigger < settings.cooldownMs) continue

                promptHistory[tag.promptHash] = now
                processingHashes.add(tag.promptHash)
                upsert(record.copy(status = MediaGenStatus.QUEUED))
                enqueue(record, tag.modifiedPrompt)
            }
        }
    }

    /** Explicit user retry; bypasses cooldown and the failure table (plugin semantics). */
    fun regenerate(recordId: String) {
        val record = _mediaRecords.value.firstOrNull { it.id == recordId } ?: return
        processingHashes.add(record.promptHash)
        failedPrompts.remove(record.promptHash)
        scope.launch {
            val settings = settingsStore.load()
            val tagModified = record.rawPrompt.let {
                MediaPromptPipeline.injectCharacterTags(it, settings.characterTags).modifiedPrompt
            }
            upsert(record.copy(status = MediaGenStatus.QUEUED, error = null))
            enqueue(record, tagModified)
        }
    }

    /** Drop records of deleted floors along with their generated media files. */
    fun removeForMessages(sessionId: String, messageIds: Set<String>) {
        scope.launch {
            val removed = withContext(kotlinx.coroutines.Dispatchers.IO) {
                val records = mediaStore.read(sessionId).filter { it.messageId in messageIds }
                mediaStore.removeForMessages(sessionId, messageIds)
                records
            }
            withContext(kotlinx.coroutines.Dispatchers.IO) { deleteMediaFiles(removed) }
            if (loadedSessionId == sessionId) {
                _mediaRecords.value = _mediaRecords.value.filterNot { it.messageId in messageIds }
            }
        }
    }

    /** Whole-session cascade (chat deletion). */
    fun deleteSessionMedia(sessionId: String) {
        scope.launch {
            val removed = withContext(kotlinx.coroutines.Dispatchers.IO) {
                val records = mediaStore.read(sessionId)
                mediaStore.delete(sessionId)
                records
            }
            withContext(kotlinx.coroutines.Dispatchers.IO) { deleteMediaFiles(removed) }
            if (loadedSessionId == sessionId) clearSession()
        }
    }

    private fun deleteMediaFiles(records: List<MediaRecord>) {
        records.forEach { record ->
            record.relativePath?.let { rel ->
                runCatching {
                    java.io.File(dataStore.layout.root.toFile(), rel).takeIf { it.isFile }?.delete()
                }
            }
        }
    }

    /** Cross-session records for the gallery view. */
    fun readAllMedia(onLoaded: (List<MediaRecord>) -> Unit) {
        scope.launch {
            val all = withContext(kotlinx.coroutines.Dispatchers.IO) { mediaStore.readAll() }
            onLoaded(all)
        }
    }

    /** Batch gallery delete; drops the generated image files alongside the records. */
    fun deleteMedia(records: List<MediaRecord>) {
        scope.launch {
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                records.forEach { record -> mediaStore.remove(record.sessionId, record.id) }
                deleteMediaFiles(records)
            }
            if (loadedSessionId != null) {
                _mediaRecords.value = _mediaRecords.value.filterNot { current ->
                    records.any { it.id == current.id }
                }
            }
        }
    }

    private suspend fun upsert(record: MediaRecord) {
        withContext(kotlinx.coroutines.Dispatchers.IO) { mediaStore.upsert(record) }
        if (loadedSessionId == record.sessionId) applyRecord(record)
    }

    // ------------------------------------------------------------------
    // Job execution
    // ------------------------------------------------------------------

    private fun enqueue(record: MediaRecord, modifiedPrompt: String) {
        queue.submit {
            executeJob(record, modifiedPrompt)
        }
    }

    private suspend fun executeJob(record: MediaRecord, modifiedPrompt: String) {
        // Re-read settings at job time: config edits made while queued apply immediately
        // (plugin `generateViaComfy` reads the active preset inside the task).
        val settings = settingsStore.load()
        var working = record.copy(status = MediaGenStatus.GENERATING)
        try {
            val preset = settings.activePreset()
                ?: error(UiStrings.get(S.mediagen_error_no_preset))

            val stylePick = MediaPromptPipeline.pickPromptStyle(preset)
            if (stylePick.updatedPreset != preset) {
                settingsStore.save(replacePreset(settings, stylePick.updatedPreset))
            }
            val finalPrompt = MediaPromptPipeline.buildFinalPrompt(modifiedPrompt, stylePick.style, settings.beautyPack)
            val negative = stylePick.style.negative.ifBlank { preset.negativePrompt }

            val workflowJson = if (preset.upscaleModel.isNotBlank()) {
                ComfyWorkflowSurgery.injectUpscale(preset.workflowJson, preset.upscaleModel)
            } else {
                preset.workflowJson
            }
            val comfySettings = ComfyUiSettings(
                workflowJson = workflowJson,
                negativePrompt = negative,
                steps = preset.steps,
                cfgScale = preset.scale,
                width = preset.width,
                height = preset.height,
                sampler = preset.sampler,
                scheduler = preset.scheduler,
                seed = if (preset.forceRandomSeed) -1L else preset.seed,
                denoise = preset.denoise,
            )
            var config: ProviderConfig = ProviderConfigPersistence.loadProviderConfig(secretStore, ProviderCatalog.COMFYUI)
            val baseUrl = settings.comfyUrl.trim().ifBlank { config.baseUrl }
            if (baseUrl.isBlank()) error(UiStrings.get(S.mediagen_error_no_comfy_url))
            config = config.copy(baseUrl = baseUrl, model = preset.model.ifBlank { config.model })

            working = working.copy(finalPrompt = finalPrompt, prefixName = stylePick.style.name.ifBlank { null })
            upsert(working)

            val request = GenerateRequest(
                prompt = PromptBuildResult(
                    messages = listOf(PromptMessage(role = MessageRole.User, content = finalPrompt)),
                    stop = emptyList(),
                    maxTokens = null,
                    providerType = ProviderCatalog.COMFYUI,
                    diagnostics = PromptDiagnostics(activatedWorldEntryIds = emptyList()),
                ),
                preset = GenerationPreset(id = "media", name = "Media generation", providerType = ProviderCatalog.COMFYUI),
                stream = false,
                metadata = buildJsonObject {
                    put("negative_prompt", negative)
                    put("comfy_settings", Json.encodeToJsonElement(ComfyUiSettings.serializer(), comfySettings))
                },
            )

            val adapter = providerRegistry.require(ProviderCatalog.COMFYUI)
            var base64: String? = null
            var failure: TellevError? = null
            withTimeout(settings.imageGenTimeoutSec * 1000L) {
                adapter.streamGenerate(config, request).collect { chunk ->
                    when (chunk) {
                        is GenerateChunk.Delta -> Unit
                        is GenerateChunk.Completed -> base64 = chunk.text
                        is GenerateChunk.Failed -> failure = chunk.error
                    }
                }
            }

            failure?.let { throw GenerationFailure(it.message) }
            val encoded = base64
            if (encoded.isNullOrBlank()) throw GenerationFailure(UiStrings.get(S.mediagen_error_no_data))

            val fileName = "mag-${System.currentTimeMillis()}-${UUID.randomUUID().toString().substring(0, 6)}.png"
            val bytes = withContext(kotlinx.coroutines.Dispatchers.IO) { Base64.getDecoder().decode(encoded) }
            kotlinx.coroutines.ensureActive(kotlinx.coroutines.currentCoroutineContext())
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                val dir = dataStore.layout.userImages.toFile().apply { mkdirs() }
                DurableFileOps.write(java.io.File(dir, fileName).toPath(), bytes)
            }

            failedPrompts.remove(record.promptHash)
            upsert(
                working.copy(
                    status = MediaGenStatus.DONE,
                    relativePath = "user/images/$fileName",
                    error = null,
                ),
            )
        } catch (e: TimeoutCancellationException) {
            fail(working, UiStrings.get(S.mediagen_error_timeout, settings.imageGenTimeoutSec))
        } catch (e: GenerationFailure) {
            fail(working, e.message ?: "generation failed")
        } catch (e: kotlinx.coroutines.CancellationException) {
            processingHashes.remove(record.promptHash)
            throw e
        } catch (e: Exception) {
            fail(working, e.message ?: e.javaClass.simpleName)
        } finally {
            processingHashes.remove(record.promptHash)
        }
    }

    private suspend fun fail(record: MediaRecord, message: String) {
        failedPrompts[record.promptHash] = message
        upsert(record.copy(status = MediaGenStatus.ERROR, error = message))
    }

    private class GenerationFailure(message: String) : Exception(message)

    private fun replacePreset(settings: MediaGenSettings, updated: app.tellev.core.media.MediaGenPreset): MediaGenSettings =
        settings.copy(presets = settings.presets.map { if (it.name == updated.name) updated else it })

    private companion object {
        const val FAILED_PROMPTS_CAP = 200
    }
}
