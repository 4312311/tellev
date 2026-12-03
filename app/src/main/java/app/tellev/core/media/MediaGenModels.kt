package app.tellev.core.media

import app.tellev.core.provider.ComfyUiSettings
import kotlinx.serialization.Serializable

/**
 * Media auto-generation (port of the SillyTavern extension "media-auto-generation", image-only core).
 *
 * The chat message content is never mutated: `[image]prompt[/image]` tags stay in the message text
 * (so the LLM context keeps seeing the raw tag, exactly what the plugin's outbound regex scripts
 * restored). Generated media lives in [MediaRecord]s persisted per chat session, and the bubble
 * renderer splits text segments into media slots at display time.
 */

/** BBCode-style trigger tag; pair branch first, unclosed inline fallback second. */
const val DEFAULT_MEDIA_TAG_REGEX: String =
    """\[image\][ \t]*([\s\S]*?)[ \t]*\[/image\]|\[image\][ \t]*([^\n\[]+)"""

/** Prompt cooldown before the same (normalized) prompt triggers a new generation again. */
const val DEFAULT_MEDIA_COOLDOWN_MS: Long = 180_000L

/** Timeout for ComfyUI object-info list fetches (models / samplers / loras / upscale models). */
const val DEFAULT_MEDIA_FETCH_TIMEOUT_SEC: Int = 20

/** Timeout for a single image generation request. */
const val DEFAULT_MEDIA_IMAGE_TIMEOUT_SEC: Int = 60

@Serializable
data class PromptStyleEntry(
    val name: String = "",
    /** Positive prefix; may contain the literal `[%style%]` marker handled by the pipeline. */
    val prefix: String = "",
    val suffix: String = "",
    val negative: String = "",
    /** How many consecutive generations use this style while cycling; 0 = skipped when cycling. */
    val count: Int = 1,
)

@Serializable
data class MediaGenPreset(
    val name: String,
    /** ComfyUI API-format workflow JSON with quoted `"%key%"` placeholders. */
    val workflowJson: String = "",
    // Generation parameters substituted into the workflow placeholders.
    val model: String = "",
    val sampler: String = "",
    val scheduler: String = "",
    val width: Int = 1024,
    val height: Int = 1024,
    val steps: Int = 20,
    val scale: Double = 7.0,
    val denoise: Double = 1.0,
    /** Negative seed = random per generation. */
    val seed: Long = -1L,
    val forceRandomSeed: Boolean = false,
    /** Optional HTTP basic auth passed to ComfyUI. */
    val comfyAuth: String = "",
    val styleCycle: Boolean = false,
    /** Style used when [styleCycle] is off; clamped into range at use time. */
    val activeStyleIndex: Int = 0,
    /** At least one entry: the style negative is the only negative-prompt source (plugin semantics). */
    val styles: List<PromptStyleEntry> = listOf(PromptStyleEntry()),
    /** Cycle cursor, persisted: generation consumes (row, used) even when it fails. */
    val styleCursorRow: Int = 0,
    val styleCursorUsed: Int = 0,
    /** Empty = no upscale injection; non-empty = model name injected before terminal image nodes. */
    val upscaleModel: String = "",
)

/**
 * ComfyUI option lists cached across sessions (plugin comfyListCache): the connect button
 * refreshes them, the model/sampler/scheduler dropdowns and LoRA/upscale chips read them
 * without reconnecting. Reset when a connect against the same URL fails entirely.
 */
@Serializable
data class ComfyListCache(
    val url: String = "",
    val checkpoints: List<String> = emptyList(),
    val samplers: List<String> = emptyList(),
    val schedulers: List<String> = emptyList(),
    val loras: List<String> = emptyList(),
    val upscaleModels: List<String> = emptyList(),
)

@Serializable
data class MediaGenSettings(
    val enabled: Boolean = false,
    /** JS-style regex literal allowed (`/.../gi`); plain pattern bodies also accepted. */
    val tagRegex: String = DEFAULT_MEDIA_TAG_REGEX,
    val cooldownMs: Long = DEFAULT_MEDIA_COOLDOWN_MS,
    val fetchTimeoutSec: Int = DEFAULT_MEDIA_FETCH_TIMEOUT_SEC,
    val imageGenTimeoutSec: Int = DEFAULT_MEDIA_IMAGE_TIMEOUT_SEC,
    /** ComfyUI base URL, e.g. `http://192.168.1.10:8188`. */
    val comfyUrl: String = "",
    /** Option lists pulled by the connect button; keyed by the URL they were fetched from. */
    val comfyListCache: ComfyListCache? = null,
    val presets: List<MediaGenPreset> = emptyList(),
    val activePresetName: String = "",
    /** Character name → fixed tag list; injected as `Name, tag` on prompt mention. */
    val characterTags: Map<String, String> = emptyMap(),
    /** `[%beauty:name%]` token → replacement text; shared across presets. */
    val beautyPack: Map<String, String> = emptyMap(),
) {
    fun activePreset(): MediaGenPreset? =
        presets.firstOrNull { it.name == activePresetName } ?: presets.firstOrNull()

    /** True when ComfyUI generation can run: an active preset with a pasted workflow. */
    fun comfyGenerationReady(): Boolean = activePreset()?.workflowJson?.isNotBlank() == true
}

enum class MediaGenStatus { IDLE, QUEUED, GENERATING, DONE, ERROR }

/**
 * Map a preset onto the ComfyUI adapter request settings. Shared by the media generation queue
 * and the manual "生成图片" button so both run the exact same substitution set. Pass
 * [workflowJson] when upscale injection already rewired a copy of the workflow.
 */
fun MediaGenPreset.toComfyUiSettings(
    negativePrompt: String,
    workflowJson: String = this.workflowJson,
): ComfyUiSettings = ComfyUiSettings(
    workflowJson = workflowJson,
    negativePrompt = negativePrompt,
    steps = steps,
    cfgScale = scale,
    width = width,
    height = height,
    sampler = sampler,
    scheduler = scheduler,
    seed = if (forceRandomSeed) -1L else seed,
    denoise = denoise,
)

/**
 * One media slot keyed by `sessionId:messageId:occurrence`. The message content keeps the raw
 * `[image]` tag; this record carries the resolved media and everything needed to display it.
 */
@Serializable
data class MediaRecord(
    val id: String,
    val sessionId: String,
    val messageId: String,
    /** 0-based index of this occurrence within its message (duplicate prompts get distinct ids). */
    val occurrence: Int,
    /** Queue key: cooldown / in-flight lock. Occurrence-suffixed for duplicate prompts. */
    val promptHash: String,
    val rawPrompt: String,
    /** Fully assembled prompt snapshot (character tags + style prefix/suffix + beauty pack). */
    val finalPrompt: String = "",
    /** Prompt-adjacent `[img_Declare]` / `<pic_Declare>` description, when present. */
    val declare: String? = null,
    /** Style entry name used for this generation, when one applied. */
    val prefixName: String? = null,
    val status: MediaGenStatus = MediaGenStatus.IDLE,
    /** Path relative to the data root, e.g. `user/images/mag-....png`. */
    val relativePath: String? = null,
    val error: String? = null,
    val createdAtMillis: Long = 0L,
) {
    fun slotKey(): String = slotKey(sessionId, messageId, occurrence)

    companion object {
        fun slotKey(sessionId: String, messageId: String, occurrence: Int): String =
            "$sessionId:$messageId:$occurrence"
    }
}
