package app.tellev.feature.chat

import app.tellev.core.media.MediaGenStatus
import app.tellev.core.media.MediaRecord
import app.tellev.core.model.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitMediaEntriesTest {

    private fun record(occurrence: Int, messageId: String = "m1") = MediaRecord(
        id = "s1:$messageId:$occurrence",
        sessionId = "s1",
        messageId = messageId,
        occurrence = occurrence,
        promptHash = "h$occurrence",
        rawPrompt = "raw $occurrence",
        finalPrompt = "final $occurrence",
        status = MediaGenStatus.DONE,
        relativePath = "user/images/x$occurrence.png",
        createdAtMillis = occurrence.toLong(),
    )

    @Test
    fun `text segments split around tags preserving order`() {
        val segments = listOf(
            TavernRenderSegment.Text("before [image]one[/image] middle [image]two[/image] after"),
        )
        val entries = splitMediaEntries(
            segments, MessageRole.Assistant, "m1",
            records = listOf(record(0), record(1)),
        )
        val kinds = entries.map { it::class.simpleName }
        assertEquals(listOf("TextEntry", "MediaEntry", "TextEntry", "MediaEntry", "TextEntry"), kinds)
        assertEquals("before ", (entries[0] as ChatDisplayEntry.TextEntry).segment.text)
        assertEquals(" middle ", (entries[2] as ChatDisplayEntry.TextEntry).segment.text)
        assertEquals(" after", (entries[4] as ChatDisplayEntry.TextEntry).segment.text)
        assertEquals("one", (entries[1] as ChatDisplayEntry.MediaEntry).rawPrompt)
        assertEquals("two", (entries[3] as ChatDisplayEntry.MediaEntry).rawPrompt)
    }

    @Test
    fun `occurrence numbering runs across segments`() {
        val segments = listOf(
            TavernRenderSegment.Text("a [image]p1[/image]"),
            TavernRenderSegment.Reasoning("thinking text"),
            TavernRenderSegment.Text("[image]p2[/image] b"),
        )
        val entries = splitMediaEntries(segments, MessageRole.Assistant, "m1", records = listOf(record(0), record(1)))
        val media = entries.filterIsInstance<ChatDisplayEntry.MediaEntry>()
        assertEquals(2, media.size)
        assertEquals(0, media[0].occurrence)
        assertEquals(1, media[1].occurrence)
        assertEquals("thinking text", (entries[2] as ChatDisplayEntry.Passthrough).segment.let { (it as TavernRenderSegment.Reasoning).content })
    }

    @Test
    fun `unmatched tags fall back to their original text`() {
        val segments = listOf(TavernRenderSegment.Text("x [image]orphan[/image] y"))
        val entries = splitMediaEntries(segments, MessageRole.Assistant, "m1", records = emptyList())
        assertEquals(1, entries.size)
        assertEquals("x [image]orphan[/image] y", (entries[0] as ChatDisplayEntry.TextEntry).segment.text)
    }

    @Test
    fun `user messages never split`() {
        val segments = listOf(TavernRenderSegment.Text("[image]ask[/image]"))
        val entries = splitMediaEntries(segments, MessageRole.User, "m1", records = listOf(record(0)))
        assertEquals(1, entries.size)
        assertTrue(entries[0] is ChatDisplayEntry.TextEntry)
    }

    @Test
    fun `frontend segments pass through`() {
        val segments = listOf(
            TavernRenderSegment.Frontend("<div>html</div>"),
            TavernRenderSegment.Text("[image]p[/image]"),
        )
        val entries = splitMediaEntries(segments, MessageRole.Assistant, "m1", records = listOf(record(0)))
        assertTrue(entries[0] is ChatDisplayEntry.Passthrough)
        assertTrue(entries[1] is ChatDisplayEntry.MediaEntry)
    }

    @Test
    fun `record lookup matches message and occurrence`() {
        val segments = listOf(TavernRenderSegment.Text("[image]a[/image] [image]b[/image]"))
        val entries = splitMediaEntries(
            segments, MessageRole.Assistant, "m1",
            records = listOf(record(0), record(1, messageId = "other")),
        )
        // Second tag's record belongs to another message → falls back to text.
        assertEquals(3, entries.size)
        assertTrue(entries[0] is ChatDisplayEntry.MediaEntry)
        assertTrue(entries[1] is ChatDisplayEntry.TextEntry)
        assertTrue(entries[2] is ChatDisplayEntry.TextEntry)
        assertEquals(" ", (entries[1] as ChatDisplayEntry.TextEntry).segment.text)
        assertEquals("[image]b[/image]", (entries[2] as ChatDisplayEntry.TextEntry).segment.text)
    }
}
