package app.tellev.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaGenModelsTest {

    @Test
    fun `duplicated appends copy suffix and resets cursor`() {
        val preset = MediaGenPreset(
            name = "Anime",
            steps = 30,
            styleCursorRow = 2,
            styleCursorUsed = 1,
            styles = listOf(PromptStyleEntry(name = "a"), PromptStyleEntry(name = "b")),
        )
        val copy = preset.duplicated(listOf("Anime"))
        assertEquals("Anime copy", copy.name)
        assertEquals(30, copy.steps)
        assertEquals(0, copy.styleCursorRow)
        assertEquals(0, copy.styleCursorUsed)
        // Per-entry copies, not shared instances.
        assertNotSame(preset.styles[0], copy.styles[0])
        assertEquals(preset.styles, copy.styles)
    }

    @Test
    fun `duplicated walks the numeric suffix when the first candidate is taken`() {
        val preset = MediaGenPreset(name = "Preset")
        val occupied = listOf("Preset", "Preset copy")
        assertEquals("Preset copy 2", preset.duplicated(occupied).name)
        assertEquals(
            "Preset copy 3",
            preset.duplicated(listOf("Preset", "Preset copy", "Preset copy 2")).name,
        )
    }

    @Test
    fun `blank preset name falls back to Preset base`() {
        val copy = MediaGenPreset(name = "").duplicated(emptyList())
        assertEquals("Preset copy", copy.name)
    }

    @Test
    fun `effectiveBeautyPack resolves active then first then legacy map`() {
        val packs = listOf(
            MediaBeautyPack(name = "soft", items = mapOf("beauty:a" to "soft skin")),
            MediaBeautyPack(name = "sharp", items = mapOf("beauty:a" to "sharp")),
        )
        val byActive = MediaGenSettings(beautyPacks = packs, activeBeautyPack = "sharp")
        assertEquals(mapOf("beauty:a" to "sharp"), byActive.effectiveBeautyPack())

        val byFallback = MediaGenSettings(beautyPacks = packs)
        assertEquals(mapOf("beauty:a" to "soft skin"), byFallback.effectiveBeautyPack())

        val legacy = MediaGenSettings(beautyPack = mapOf("beauty:a" to "legacy"))
        assertEquals(mapOf("beauty:a" to "legacy"), legacy.effectiveBeautyPack())

        // Active name that no longer exists must not blank out the pack.
        val dangling = MediaGenSettings(beautyPacks = packs, activeBeautyPack = "gone")
        assertEquals(mapOf("beauty:a" to "soft skin"), dangling.effectiveBeautyPack())
    }

    @Test
    fun `genTimeoutSec switches per media type with defaults for invalid values`() {
        val settings = MediaGenSettings(imageGenTimeoutSec = 45, videoGenTimeoutSec = 600)
        assertEquals(45, settings.genTimeoutSec(MEDIA_TYPE_IMAGE))
        assertEquals(600, settings.genTimeoutSec(MEDIA_TYPE_VIDEO))
        assertEquals(DEFAULT_MEDIA_IMAGE_TIMEOUT_SEC, settings.copy(imageGenTimeoutSec = 0).genTimeoutSec(MEDIA_TYPE_IMAGE))
        assertEquals(DEFAULT_MEDIA_VIDEO_TIMEOUT_SEC, settings.copy(videoGenTimeoutSec = -1).genTimeoutSec(MEDIA_TYPE_VIDEO))
    }
}
