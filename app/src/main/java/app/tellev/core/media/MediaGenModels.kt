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

/** `[video]` trigger tag, same two-branch shape as the image regex (plugin videoRegex default). */
const val DEFAULT_MEDIA_VIDEO_TAG_REGEX: String =
    """\[video\][ \t]*([\s\S]*?)[ \t]*\[/video\]|\[video\][ \t]*([^\n\[]+)"""

/** Timeout for a single video generation request (multi-frame sampling takes minutes). */
const val DEFAULT_MEDIA_VIDEO_TIMEOUT_SEC: Int = 300

/** mediaType values (plugin mediaType select): disabled = no auto generation. */
const val MEDIA_TYPE_DISABLED = "disabled"
const val MEDIA_TYPE_IMAGE = "image"
const val MEDIA_TYPE_VIDEO = "video"

/** Video container extensions the output filename is checked against (plugin VIDEO_FORMATS). */
val MEDIA_VIDEO_FORMATS: Set<String> = setOf("mp4", "webm", "mov", "avi", "mkv")

@Serializable
data class PromptStyleEntry(
    val name: String = "",
    /** Positive prefix; may contain the literal `[%style%]` marker handled by the pipeline. */
    val prefix: String = "",
    val suffix: String = "",
    val negative: String = "",
    /** How many consecutive generations use this style while cycling; 0 = skipped when cycling. */
    val count: Int = 1,
    /** Style thumbnail as a compressed data URL (plugin stores an ST file path instead). */
    val image: String = "",
)

/** Named `[%beauty:name%]` token set; exactly one pack is active app-wide (plugin beautyPacks). */
@Serializable
data class MediaBeautyPack(
    val name: String = "",
    val items: Map<String, String> = emptyMap(),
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
 * Plugin duplicatePreset: unique `"${name} copy"` (then `"${base} 2"`, `"${base} 3"` …),
 * per-entry style copies, cycle cursor reset so the copy starts from the first entry.
 * The caller activates the returned copy.
 */
fun MediaGenPreset.duplicated(occupiedNames: Collection<String>): MediaGenPreset {
    val base = "${name.ifBlank { "Preset" }} copy"
    var candidate = base
    var i = 2
    while (occupiedNames.any { it == candidate }) {
        candidate = "$base $i"
        i++
    }
    return copy(
        name = candidate,
        styles = styles.map { it.copy() },
        styleCursorRow = 0,
        styleCursorUsed = 0,
    )
}

/**
 * ComfyUI option lists cached across sessions (plugin comfyListCache): the connect button
 * refreshes them, the model/sampler/scheduler dropdowns and LoRA/upscale chips read them
 * without reconnecting. Reset when a connect against the same URL fails entirely.
 */
@Serializable
data class ComfyListCache(
    val url: String = "",
    val checkpoints: List<String> = emptyList(),
    /** value → display label for diffusion-model entries ("UNet: x" / "GGUF: x"). */
    val checkpointLabels: Map<String, String> = emptyMap(),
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
    /** ── video generation (plugin mediaType block) ── */
    /** Global single-select: disabled = no auto generation, image / video otherwise. */
    val mediaType: String = MEDIA_TYPE_DISABLED,
    /** `[video]` trigger regex; active while [mediaType] is video (display scans keep both). */
    val videoRegex: String = DEFAULT_MEDIA_VIDEO_TAG_REGEX,
    val videoGenTimeoutSec: Int = DEFAULT_MEDIA_VIDEO_TIMEOUT_SEC,
    /** Chat/gallery/test video playback default: false = start muted, sound on user gesture. */
    val videoDefaultSound: Boolean = false,
    /** ── multi beauty packs (plugin beautyPacks) ── */
    /** Named packs; empty = the legacy single [beautyPack] map is still the effective one. */
    val beautyPacks: List<MediaBeautyPack> = emptyList(),
    /** Globally active pack name; falls back to the first pack, then the legacy map. */
    val activeBeautyPack: String = "",
) {
    fun activePreset(): MediaGenPreset? =
        presets.firstOrNull { it.name == activePresetName } ?: presets.firstOrNull()

    /** True when ComfyUI generation can run: an active preset with a pasted workflow. */
    fun comfyGenerationReady(): Boolean = activePreset()?.workflowJson?.isNotBlank() == true

    /**
     * The beauty pack the pipeline expands tokens against: the active named pack, else the
     * first pack, else the legacy flat map. Keeps old settings.json working without migration.
     */
    fun effectiveBeautyPack(): Map<String, String> =
        beautyPacks.firstOrNull { it.name == activeBeautyPack }?.items
            ?: beautyPacks.firstOrNull()?.items
            ?: beautyPack

    /** Generation timeout seconds for the media type (plugin mediaGenTimeoutMs). */
    fun genTimeoutSec(mediaType: String): Int = when (mediaType) {
        MEDIA_TYPE_VIDEO -> videoGenTimeoutSec.takeIf { it > 0 } ?: DEFAULT_MEDIA_VIDEO_TIMEOUT_SEC
        else -> imageGenTimeoutSec.takeIf { it > 0 } ?: DEFAULT_MEDIA_IMAGE_TIMEOUT_SEC
    }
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
    /** "image" | "video" (plugin record mediaType); defaults keep old records as images. */
    val mediaType: String = MEDIA_TYPE_IMAGE,
    /** Actual container extension of [relativePath] ("png"/"mp4"/...; plugin format). */
    val format: String = "png",
    /** Extracted first-frame poster for video records, path relative to the data root. */
    val posterPath: String? = null,
    val error: String? = null,
    val createdAtMillis: Long = 0L,
) {
    fun slotKey(): String = slotKey(sessionId, messageId, occurrence)

    companion object {
        fun slotKey(sessionId: String, messageId: String, occurrence: Int): String =
            "$sessionId:$messageId:$occurrence"
    }
}
