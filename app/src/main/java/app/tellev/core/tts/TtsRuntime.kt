package app.tellev.core.tts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface TtsConnectResult {
    data class Success(val voices: List<String>) : TtsConnectResult
    data class Failure(val error: TtsException) : TtsConnectResult
}

/**
 * App-wide TTS state: persisted [TtsSettings] mirrored into a StateFlow, the server connection
 * action, and cached-or-synthesized audio files. Each provider keeps its own connection state
 * ([TtsProviderConn]); settings edits debounce-save (250 ms), [connect] saves immediately.
 */
class TtsRuntime(
    private val store: TtsSettingsStore,
    private val client: IndexTtsClient,
    private val cache: TtsCache,
    private val scope: CoroutineScope,
) {
    private val _settings = MutableStateFlow(TtsSettings())
    val settings: StateFlow<TtsSettings> = _settings.asStateFlow()

    private var saveJob: Job? = null
    private var touched = false

    init {
        scope.launch {
            val stored = store.load()
            if (!touched) _settings.value = stored
        }
    }

    /** Update the in-memory settings mirror; persist shortly after (debounced). */
    fun update(transform: (TtsSettings) -> TtsSettings) {
        touched = true
        _settings.value = transform(_settings.value)
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(250)
            persistNow()
        }
    }

    /**
     * 收藏 / 取消收藏一个音色（全局，与联系人、页面无关）。音色路径不存在于当前列表也允许
     * 收藏（服务端列表刷新前的窗口期），展示端会过滤。
     */
    fun toggleFavoriteVoice(voice: String) {
        val target = voice.trim().replace('\\', '/')
        if (target.isEmpty()) return
        update {
            val favorites = it.favoriteVoices
            it.copy(
                favoriteVoices =
                    if (target in favorites.map { f -> f.trim().replace('\\', '/') }) {
                        favorites.filterNot { f -> f.trim().replace('\\', '/') == target }
                    } else {
                        favorites + target
                    },
            )
        }
    }

    private suspend fun persistNow() {
        runCatching { store.save(_settings.value) }
    }

    /**
     * Fetch voices from [baseUrlInput] for provider [providerInput] and mark it connected on
     * success. A successful response with an empty voice list is still [TtsConnectResult.Success]
     * with an empty list (the UI explains that `voices/` has no wav files).
     */
    suspend fun connect(providerInput: String, baseUrlInput: String, apiKey: String): TtsConnectResult {
        touched = true
        saveJob?.cancel()
        val provider = normalizeTtsProvider(providerInput)
        val input = baseUrlInput.trim()
        val base = normalizeTtsBaseUrl(input)
        val key = apiKey.trim()
        return try {
            val voices = client.fetchVoices(base, key)
            _settings.value = _settings.value.copy(provider = provider).withConn {
                it.copy(
                    baseUrl = input,
                    apiKey = key,
                    voices = voices,
                    connected = true,
                    connectedBaseUrl = base,
                    previewVoice = resolveTtsVoice(it.previewVoice, voices) ?: voices.firstOrNull().orEmpty(),
                )
            }
            persistNow()
            TtsConnectResult.Success(voices)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TtsException) {
            markDisconnected(provider, input, key)
            TtsConnectResult.Failure(e)
        } catch (e: Throwable) {
            markDisconnected(provider, input, key)
            TtsConnectResult.Failure(
                TtsException(
                    TtsErrorKind.UNKNOWN,
                    e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName,
                ),
            )
        }
    }

    private suspend fun markDisconnected(provider: String, input: String, key: String) {
        _settings.value = _settings.value.copy(provider = provider).withConn {
            it.copy(
                baseUrl = input,
                apiKey = key,
                voices = emptyList(),
                connected = false,
                connectedBaseUrl = "",
                previewVoice = "",
            )
        }
        persistNow()
    }

    /**
     * Synthesize [rawText] with [voice] and the current emotion, or return the cached clip.
     * VoxCPM2 consumes the leading `(指令)` tone directives, so only its path skips the
     * bracket stripping; [contactId] non-null scopes the cache to one contact (voice-settings
     * preview); otherwise the global cache is used (chat voice bubbles, call lines).
     * [cfgValue] / [inferenceTimesteps] are per-contact overrides for VoxCPM2 (null = fall back
     * to the global settings); the cache key uses the effective values either way.
     * [emotionOverride] is the same kind of override for the IndexTTS emotion knob (a contact's
     * saved [app.tellev.core.wechat.WxContact.ttsEmotion]); null = use the global slider.
     *
     * Throws [TtsException]. On 404 the voice list is refreshed quietly so the next picker
     * open shows the server's current files.
     */
    suspend fun synthesize(
        voice: String,
        rawText: String,
        contactId: String? = null,
        cfgValue: Double? = null,
        inferenceTimesteps: Int? = null,
        emotionOverride: Double? = null,
    ): File {
        val current = _settings.value
        if (!current.isReady()) throw TtsException(TtsErrorKind.NOT_CONNECTED)
        val provider = normalizeTtsProvider(current.provider)
        val cleaned = TtsTextCleaner.clean(rawText, stripParentheses = current.stripsToneDirectives())
        if (cleaned.isBlank()) throw TtsException(TtsErrorKind.EMPTY_TEXT)
        // Emotion is an IndexTTS-only knob; VoxCPM2 gets no emotion field at all (never null).
        // Its own knobs (cfg_value / inference_timesteps) are likewise VoxCPM2-only, and a
        // contact-level override (voice settings saved on the contact) wins over the global.
        val emotion = if (current.supportsEmotion()) (emotionOverride ?: current.emotion) else null
        val vox = current.supportsVoxCpm2Params()
        val cfg = cfgValue ?: if (vox) current.cfgValue else null
        val timesteps = inferenceTimesteps ?: if (vox) current.inferenceTimesteps else null
        val conn = current.conn()
        val resolvedVoice = resolveTtsVoice(voice, conn.voices)
        if (resolvedVoice == null) {
            refreshVoicesQuietly(provider)
            throw TtsException(TtsErrorKind.NOT_FOUND, voice)
        }
        return withContext(Dispatchers.IO) {
            val cached = if (contactId != null) {
                cache.lookupContact(contactId, provider, resolvedVoice, emotion ?: 0.0, cleaned, cfg, timesteps)
            } else {
                cache.lookup(provider, resolvedVoice, emotion ?: 0.0, cleaned, cfg, timesteps)
            }
            if (cached != null) return@withContext cached
            val chunks = TtsTextCleaner.splitForTts(cleaned, TTS_MAX_INPUT_CHARS)
            val bytes = try {
                if (chunks.size == 1) {
                    client.synthesize(conn.baseUrl, conn.apiKey, resolvedVoice, emotion, chunks[0], cfg, timesteps)
                } else {
                    val parts = chunks.map { chunk ->
                        client.synthesize(conn.baseUrl, conn.apiKey, resolvedVoice, emotion, chunk, cfg, timesteps)
                    }
                    WavConcat.concat(parts)
                }
            } catch (e: TtsException) {
                if (e.kind == TtsErrorKind.NOT_FOUND) refreshVoicesQuietly(provider)
                throw e
            }
            if (contactId != null) {
                cache.storeContact(contactId, provider, resolvedVoice, emotion ?: 0.0, cleaned, bytes, cfg, timesteps)
            } else {
                cache.store(provider, resolvedVoice, emotion ?: 0.0, cleaned, bytes, cfg, timesteps)
            }
        }
    }

    /** Re-fetch the voice list for [provider]'s current server without surfacing failures. */
    private suspend fun refreshVoicesQuietly(providerInput: String) {
        val provider = normalizeTtsProvider(providerInput)
        val current = _settings.value
        val conn = current.conn()
        val base = normalizeTtsBaseUrl(conn.baseUrl)
        runCatching { client.fetchVoices(base, conn.apiKey) }.onSuccess { voices ->
            _settings.value = _settings.value.copy(provider = provider).withConn {
                it.copy(
                    voices = voices,
                    connected = true,
                    connectedBaseUrl = base,
                    previewVoice = resolveTtsVoice(it.previewVoice, voices) ?: voices.firstOrNull().orEmpty(),
                )
            }
            runCatching { persistNow() }
        }
    }
}
