package app.tellev.feature.chat

import app.tellev.core.media.DEFAULT_MEDIA_TAG_REGEX
import app.tellev.core.media.MediaRecord
import app.tellev.core.media.MediaTagScanner
import app.tellev.core.model.MessageRole

/**
 * UI-side display entries produced by splitting rendered text segments on media tags.
 * Lives entirely outside the cross-process render pipeline: [TavernRenderSegment] stays
 * untouched, the split happens after segments reach composition.
 */
sealed interface ChatDisplayEntry {
    data class TextEntry(val segment: TavernRenderSegment.Text) : ChatDisplayEntry
    data class MediaEntry(
        /** Matching persisted record; non-null whenever the coordinator scanned this message. */
        val record: MediaRecord?,
        val messageId: String,
        val occurrence: Int,
        val originalTag: String,
        val rawPrompt: String,
    ) : ChatDisplayEntry

    /** Reasoning / frontend segments pass through untouched. */
    data class Passthrough(val segment: TavernRenderSegment) : ChatDisplayEntry
}

/**
 * Split rendered segments into text/media display entries. Tags without a matching record
 * fall back to their original text so a disabled or unscanned message renders unchanged.
 * Occurrence numbering runs sequentially across segments so it matches the coordinator's
 * raw-content scan for unmodified display text. [regexSources] merges the image and video
 * patterns into one scan so media slots survive a mode switch (plugin display parity).
 */
fun splitMediaEntries(
    segments: List<TavernRenderSegment>,
    messageRole: MessageRole,
    messageId: String,
    records: List<MediaRecord>,
    regexSources: List<String> = listOf(DEFAULT_MEDIA_TAG_REGEX),
    characterTags: Map<String, String> = emptyMap(),
): List<ChatDisplayEntry> {
    if (messageRole == MessageRole.User || records.isEmpty()) {
        return segments.map { segment ->
            (segment as? TavernRenderSegment.Text)
                ?.let(ChatDisplayEntry::TextEntry)
                ?: ChatDisplayEntry.Passthrough(segment)
        }
    }
    val entries = mutableListOf<ChatDisplayEntry>()
    var occurrence = 0
    for (segment in segments) {
        val textSegment = segment as? TavernRenderSegment.Text
        if (textSegment == null) {
            entries += ChatDisplayEntry.Passthrough(segment)
            continue
        }
        val text = textSegment.text
        val tags = MediaTagScanner.scanMediaTagsMulti(text, regexSources, characterTags)
        if (tags.isEmpty()) {
            entries += ChatDisplayEntry.TextEntry(textSegment)
            continue
        }
        var cursor = 0
        for (tag in tags) {
            val occ = occurrence++
            val record = records.firstOrNull { it.messageId == messageId && it.occurrence == occ }
            val start = tag.matchIndex
            if (start > cursor) {
                entries += ChatDisplayEntry.TextEntry(textSegment.copy(text = text.substring(cursor, start)))
            }
            if (record != null) {
                entries += ChatDisplayEntry.MediaEntry(
                    record = record,
                    messageId = messageId,
                    occurrence = occ,
                    originalTag = tag.originalTag,
                    rawPrompt = tag.rawPrompt,
                )
            } else {
                // No record for this slot (regex rewrote the display text, settings changed):
                // keep the original tag visible instead of swallowing it.
                entries += ChatDisplayEntry.TextEntry(textSegment.copy(text = tag.originalTag))
            }
            cursor = start + tag.originalTag.length
        }
        if (cursor < text.length) {
            entries += ChatDisplayEntry.TextEntry(textSegment.copy(text = text.substring(cursor)))
        }
    }
    return entries
}
