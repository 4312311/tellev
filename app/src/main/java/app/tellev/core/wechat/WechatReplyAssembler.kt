package app.tellev.core.wechat

import app.tellev.core.media.DEFAULT_MEDIA_TAG_REGEX
import app.tellev.core.media.DEFAULT_MEDIA_VIDEO_TAG_REGEX
import app.tellev.core.media.MediaTagScanner
import app.tellev.core.model.ChatMessage
import app.tellev.core.model.MessageRole
import java.util.UUID

/**
 * The phone's pure reply assembly, free of storage and providers (so the rules are unit-tested
 * directly): parsed lines → stored messages, the window a story block belongs to, and how the
 * story's floors merge into the phone. [WechatComms] persists what these compute.
 */
object WechatReplyAssembler {

    /**
     * Parsed lines as stored messages of [chat]. Stamped times resolve against [clock] and never
     * precede the window's last message; an unstamped line takes the clock. In a window that has
     * no message yet they start from [earliest] instead (a story block is dated before the story's
     * end, so an empty window must not push its messages forward to the clock).
     */
    fun messagesFromLines(
        chat: WxChat,
        data: WechatData,
        lines: List<WechatReplyParser.ParsedLine>,
        clock: Long,
        earliest: Long = clock,
        clampToWindow: Boolean = true,
    ): List<WxMessage> {
        val members = WechatPromptKit.chatMembers(chat).mapNotNull { data.contact(it) }
        val myName = data.userInfo.nickname.ifBlank { "User" }
        val now = clock
        val newMessages = mutableListOf<WxMessage>()
        // Stamped `[date time]` values resolve against the phone clock and never precede the
        // message before them. Phone replies start from the last message already in the window;
        // story blocks dated by their own floor (clampToWindow = false) only stay monotonic
        // within the block — the floor's time is the truth, even when the window ran later.
        var prevTime = if (clampToWindow) {
            chat.messages.lastOrNull()?.createdAtMillis?.takeIf { it > 0L } ?: earliest
        } else {
            0L
        }
        // A line without a sender (the older prompt-only media lines) continues the previous speaker.
        var lastSenderName: String? = null

        // A name on a line → who sent it: the user, a contact of this window, or — in a single
        // chat — the peer. An unknown name in a group stays a raw label.
        fun senderOf(name: String?): Pair<String, String> {
            if (name != null && name == myName) return WX_ME to myName
            val member = members.firstOrNull { name != null && (it.displayName() == name || it.nickname == name) }
            if (member != null) return member.id to member.displayName()
            if (chat.type != WX_CHAT_GROUP) return chat.contactId to ""
            return "" to name.orEmpty()
        }

        for (line in lines) {
            val (senderId, senderName) = senderOf(line.sender ?: lastSenderName)
            lastSenderName = line.sender ?: lastSenderName
            val createdAt = WechatReplyParser.resolveMessageTime(line.time, now, prevTime)
            prevTime = createdAt
            fun message(type: String, text: String) = WxMessage(
                id = newId(), senderId = senderId, senderName = senderName,
                type = type, text = text, createdAtMillis = createdAt, fromAi = true,
            )
            when (line.type) {
                // Text lines may embed media tags (app media format parity).
                WX_MSG_TEXT -> for (segment in splitMediaSegments(line.text)) {
                    when (segment) {
                        is MediaSegment.Text -> newMessages += message(WX_MSG_TEXT, segment.value)
                        is MediaSegment.Tag -> newMessages += message(
                            if (segment.isVideo) WX_MSG_VIDEO else WX_MSG_IMAGE,
                            segment.originalTag,
                        ).copy(mediaStatus = WX_MEDIA_PENDING)
                    }
                }
                WX_MSG_IMAGE, WX_MSG_VIDEO -> newMessages += message(line.type, line.text).copy(mediaStatus = WX_MEDIA_PENDING)
                // There is no speech synthesis: the bubble shows a length derived from the words.
                WX_MSG_VOICE -> newMessages += message(WX_MSG_VOICE, line.text)
                    .copy(durationSec = (line.text.length / 4).coerceIn(1, 60))
                WX_MSG_REDPACKET -> newMessages += message(WX_MSG_REDPACKET, "")
                    .copy(amount = line.amount, note = line.note)
                WX_MSG_TRANSFER -> newMessages += message(WX_MSG_TRANSFER, "")
                    .copy(amount = line.amount, note = line.note, targetName = line.targetName)
                WX_MSG_LOCATION -> newMessages += message(WX_MSG_LOCATION, "")
                    .copy(targetName = line.targetName, note = line.note)
                WX_MSG_QUOTE -> {
                    val (quoteId, quoteName) = if (line.quoteSender == null) "" to "" else senderOf(line.quoteSender)
                    newMessages += message(WX_MSG_QUOTE, line.text).copy(
                        quoteSenderId = quoteId,
                        quoteSenderName = quoteName.ifBlank { line.quoteSender.orEmpty() },
                        quoteText = line.quoteText,
                    )
                }
            }
        }
        return newMessages
    }

    // ----------------------------------------------------------------------
    // Story ⇄ phone
    // ----------------------------------------------------------------------

    /** What reading the story's floors changed; see [mergeStory]. */
    data class StoryMerge(
        /** The phone as it is after the merge. */
        val data: WechatData,
        /** False when reading the floors changed nothing at all (no write is needed then). */
        val changed: Boolean,
        /** Messages added, per window id. */
        val addedPerChat: Map<String, Int> = emptyMap(),
        /** Blocks whose `chatName` matched no contact or group, or held no usable line. */
        val unrouted: Int = 0,
        /** (window id, message id) of the pictures / videos added, for media generation. */
        val media: List<Pair<String, String>> = emptyList(),
        /** (postId, imageId) of the moments pictures added, for media generation. */
        val momentMedia: List<Pair<String, String>> = emptyList(),
        /** Moments lines whose author or referenced post matched nothing on the phone. */
        val unroutedMoments: Int = 0,
    )

    /**
     * [syncWithStory] without the storage: what reading the story's floors [messages] changes
     * in the phone [data]. Pure, so the rules are unit-tested directly.
     *
     * Every floor is read once — tracked by its id and the hash of its text — so a floor that is
     * regenerated or edited loses the messages it had produced and is read again, and a floor
     * that disappears takes its messages along. An AI floor without a valid time tag is not
     * story the phone can date: its blocks are skipped and it is left unread, so a later edit
     * that adds the tag brings its content in. The clock follows [scanStoryTime]: while the
     * story's time stays put the phone keeps whatever time it reached on its own; the moment it
     * moves — forward or back — the clock moves with it. The first sync ever also realigns once
     * unconditionally, retiring the real-clock seed older builds wrote into `nowMillis`.
     */
    fun mergeStory(data: WechatData, messages: List<ChatMessage>): StoryMerge {
        val scan = scanStoryTime(messages)
        val storyTime = scan.latestTag ?: 0L
        val byId = messages.associateBy { it.id }
        // 1. Floors read earlier that changed or are gone lose what they had produced.
        val valid = data.storyImports.filter { byId[it.storyMessageId]?.content?.hashCode() == it.contentHash }
        val stale = data.storyImports.filterNot { it in valid }
        var chats = data.chats
        var moments = data.moments
        if (stale.isNotEmpty()) {
            val gone = stale.flatMap { it.messageIds }.toSet()
            chats = chats.map { window -> window.copy(messages = window.messages.filterNot { it.id in gone }) }
            // Their moments contribution goes too: posts whole (comments with them), comments
            // and likes per the record, and replies to withdrawn comments as well.
            val gonePosts = stale.flatMap { it.momentPostIds }.toSet()
            val goneComments = stale.flatMap { it.momentCommentIds }.map { it.substringAfterLast(':') }.toSet()
            val goneLikes = stale.flatMap { it.momentLikes }.toSet()
            if (gonePosts.isNotEmpty() || goneComments.isNotEmpty() || goneLikes.isNotEmpty()) {
                moments = moments.mapNotNull { post ->
                    if (post.id in gonePosts) return@mapNotNull null
                    var updated = post.copy(
                        likes = post.likes.filterNot { (post.id + ":" + it) in goneLikes },
                        comments = post.comments.filterNot { it.id in goneComments },
                    )
                    var changed = true
                    while (changed) {
                        changed = false
                        val ids = updated.comments.map { it.id }.toSet()
                        val dropped = updated.comments.filter { it.replyToId.isNotBlank() && it.replyToId !in ids }
                        if (dropped.isNotEmpty()) {
                            updated = updated.copy(comments = updated.comments - dropped.toSet())
                            changed = true
                        }
                    }
                    updated
                }
            }
        }
        // 2. Floors not read yet (new, or changed in step 1) have their blocks added.
        val base = data.copy(chats = chats, moments = moments)
        val imports = valid.toMutableList()
        val addedPerChat = mutableMapOf<String, Int>()
        val media = mutableListOf<Pair<String, String>>()
        val momentMedia = mutableListOf<Pair<String, String>>()
        var unrouted = 0
        var unroutedMoments = 0
        var addedMomentPosts = 0
        // The feed as the floors so far have built it: each floor's interactions reach the
        // posts the floors before it created, never the ones it writes itself.
        var feedMoments = moments
        for (floor in messages) {
            if (floor.role != MessageRole.Character || imports.any { it.storyMessageId == floor.id }) continue
            // An undated floor is skipped whole: no blocks, no import record — until the user
            // edits the tag in, this read never happened.
            val floorTime = scan.floorTimes[floor.id] ?: continue
            val created = mutableListOf<String>()
            var momentApply: WechatMomentsOps.MomentApply? = null
            for (block in WechatReplyParser.extractReplyBlocks(floor.content)) {
                val routed = routeBlock(data, chats, block)
                if (routed == null) {
                    unrouted++
                    continue
                }
                val (window, isNew) = routed
                // Times resolve against this floor's own tag, not the window's last message.
                val fresh = messagesFromLines(
                    window, data, WechatReplyParser.parseBlock(block), floorTime, clampToWindow = false,
                )
                if (fresh.isEmpty()) {
                    unrouted++
                    continue
                }
                if (isNew) chats = chats + window
                chats = chats.map {
                    if (it.id != window.id) it else it.copy(messages = it.messages + fresh, unread = it.unread + fresh.size)
                }
                created += fresh.map { it.id }
                addedPerChat[window.id] = (addedPerChat[window.id] ?: 0) + fresh.size
                media += fresh.filter { it.type == WX_MSG_IMAGE || it.type == WX_MSG_VIDEO }.map { window.id to it.id }
            }
            // The same floor's moments: posts by contacts, likes and comments on the feed as
            // it stands. A floor never interacts with what it itself wrote.
            val momentBlocks = WechatReplyParser.extractMomentsBlocks(floor.content)
            if (momentBlocks.isNotEmpty()) {
                momentApply = WechatMomentsOps.applyMomentsBlocks(
                    base.copy(chats = chats, moments = feedMoments),
                    momentBlocks,
                    clock = floorTime,
                    fromAi = true,
                    storyMessageId = floor.id,
                )
                feedMoments = momentApply.data.moments
                addedMomentPosts += momentApply.addedPosts
                unroutedMoments += momentApply.unrouted
                momentMedia += momentApply.media
            }
            imports += WxStoryImport(
                storyMessageId = floor.id,
                contentHash = floor.content.hashCode(),
                messageIds = created,
                momentPostIds = momentApply?.createdPosts?.map { it.id } ?: emptyList(),
                momentCommentIds = momentApply?.createdComments?.map { "${it.first}:${it.second.id}" } ?: emptyList(),
                momentLikes = momentApply?.createdLikes?.map { "${it.first}:${it.second}" } ?: emptyList(),
            )
        }
        // The clock rules: migrate once, then follow the story's time whenever it moves —
        // including backwards and including to "none" — and keep the phone's own time otherwise.
        var nowMillis = data.nowMillis
        var clockMigrated = data.clockMigrated
        if (!clockMigrated) {
            nowMillis = storyTime
            clockMigrated = true
        } else if (storyTime != data.storyTimeMillis) {
            nowMillis = storyTime
        }
        // Whatever the floors built up to stands; the intermediate states fed the next floor only.
        val finalMoments = feedMoments
        val momentsUnread = data.momentsUnread + addedMomentPosts
        val changed = stale.isNotEmpty() || addedPerChat.isNotEmpty() || imports.size != data.storyImports.size ||
            nowMillis != data.nowMillis || clockMigrated != data.clockMigrated || storyTime != data.storyTimeMillis ||
            finalMoments != data.moments || momentsUnread != data.momentsUnread
        val merged = data.copy(
            chats = chats,
            moments = finalMoments,
            momentsUnread = momentsUnread,
            storyImports = imports,
            nowMillis = nowMillis,
            storyTimeMillis = storyTime,
            clockMigrated = clockMigrated,
        )
        return StoryMerge(merged, changed, addedPerChat, unrouted, media, momentMedia, unroutedMoments)
    }

    /**
     * The window a block belongs to, by its `chatName`: a contact's display name or nickname
     * (私聊 — a contact without a window yet gets one), or a group's name (群聊). When the block
     * does not say which kind, a contact is tried first. A name that matches nothing is not a
     * window: the block is skipped rather than misfiled. Second value: the window is new.
     */
    fun routeBlock(
        data: WechatData,
        chats: List<WxChat>,
        block: WechatReplyParser.ReplyBlock,
    ): Pair<WxChat, Boolean>? {
        val name = block.chatName?.trim().orEmpty()
        if (name.isEmpty()) return null
        fun group() = chats.firstOrNull { it.type == WX_CHAT_GROUP && it.groupName == name }?.let { it to false }
        fun single(): Pair<WxChat, Boolean>? {
            val contact = data.contacts.firstOrNull { it.displayName() == name || it.nickname == name } ?: return null
            val existing = chats.firstOrNull { it.type == WX_CHAT_SINGLE && it.contactId == contact.id }
            return (existing ?: WxChat(id = contact.id, type = WX_CHAT_SINGLE, contactId = contact.id)) to (existing == null)
        }
        return when (block.chatType) {
            WX_CHAT_GROUP -> group()
            WX_CHAT_SINGLE -> single()
            else -> single() ?: group()
        }
    }

    /** How the story's floors date themselves; see [scanStoryTime]. */
    data class StoryTimeScan(
        /** The newest valid tag scanning backwards from the latest AI floor; null = none. */
        val latestTag: Long?,
        /** Whether the newest AI floor itself carries a tag (true when there is no AI floor). */
        val latestFloorHasTag: Boolean,
        /** Valid tag of each dated AI floor, by floor id (the newest 200 floors only). */
        val floorTimes: Map<String, Long>,
        /** Ids of the AI floors without a valid tag — the phone skips them whole. */
        val untagged: Set<String>,
    )

    /**
     * Where the story's timeline stands: scanning backwards from the newest AI floor, the first
     * valid `<CurrentDateTime>` tag is the story's time (a floor without a tag does not stop the
     * scan — the floor before it still dates the phone). Only AI floors count; a tag in a user
     * message is the user's quoting, not the story's clock. Only the newest 200 floors are read:
     * only floors at the end ever get imported, and a long session must not rescan everything.
     */
    fun scanStoryTime(messages: List<ChatMessage>): StoryTimeScan {
        val aiFloors = messages.filter { it.role == MessageRole.Character }.takeLast(200)
        val floorTimes = mutableMapOf<String, Long>()
        val untagged = mutableSetOf<String>()
        for (floor in aiFloors) {
            val time = WechatReplyParser.extractCurrentTime(floor.content)
            if (time == null) untagged += floor.id else floorTimes[floor.id] = time
        }
        val latestTag = aiFloors.lastOrNull { it.id in floorTimes }?.let { floorTimes[it.id] }
        val latestFloorHasTag = aiFloors.isEmpty() || aiFloors.last().id in floorTimes
        return StoryTimeScan(latestTag, latestFloorHasTag, floorTimes, untagged)
    }

    // ----------------------------------------------------------------------
    // The user's own edits to a window
    // ----------------------------------------------------------------------

    /** A message the user sends, as [WechatViewModel.sendMessage] stores it. */
    fun userMessage(
        data: WechatData,
        id: String,
        text: String,
        createdAtMillis: Long,
        quote: WxMessage? = null,
        quoteText: String = quote?.text.orEmpty(),
    ): WxMessage {
        // The quoted line names its sender the way the window shows them.
        val quotedName = quote?.let { q ->
            when {
                q.senderId == WX_ME -> data.userInfo.nickname
                q.senderId.isBlank() -> q.senderName
                else -> data.contact(q.senderId)?.displayName() ?: q.senderName
            }
        }.orEmpty()
        return WxMessage(
            id = id,
            senderId = WX_ME,
            // Answering an earlier message makes it a quote, like the AI's own replies.
            type = if (quote != null) WX_MSG_QUOTE else WX_MSG_TEXT,
            text = text,
            createdAtMillis = createdAtMillis,
            quoteSenderId = quote?.senderId.orEmpty(),
            quoteSenderName = quotedName,
            quoteText = quoteText.trim(),
        )
    }

    /** The phone with the message [messageId] of the window [chatId] saying [text] instead. */
    fun editedMessage(data: WechatData, chatId: String, messageId: String, text: String): WechatData = data.copy(
        chats = data.chats.map { chat ->
            if (chat.id != chatId) chat else chat.copy(messages = chat.messages.map {
                if (it.id != messageId) it else it.copy(text = text)
            })
        },
    )

    /**
     * The phone without the message [messageId] of the window [chatId]. A story floor that had
     * produced it no longer lists it, so the floor counts as read and does not bring it back.
     */
    fun deletedMessage(data: WechatData, chatId: String, messageId: String): WechatData = data.copy(
        chats = data.chats.map { chat ->
            if (chat.id != chatId) chat else chat.copy(messages = chat.messages.filterNot { it.id == messageId })
        },
        storyImports = data.storyImports.map { it.copy(messageIds = it.messageIds - messageId) },
    )

    private fun newId(): String = "wx-${System.currentTimeMillis()}-${UUID.randomUUID().toString().substring(0, 6)}"

    /** Text/media segmentation of one reply line. */
    private sealed class MediaSegment {
        data class Text(val value: String) : MediaSegment()
        data class Tag(val originalTag: String, val isVideo: Boolean) : MediaSegment()
    }

    private fun splitMediaSegments(text: String): List<MediaSegment> {
        val tags = MediaTagScanner.scanMediaTagsMulti(
            text,
            listOf(DEFAULT_MEDIA_TAG_REGEX, DEFAULT_MEDIA_VIDEO_TAG_REGEX),
        ).sortedBy { it.matchIndex }
        if (tags.isEmpty()) {
            return if (text.isBlank()) emptyList() else listOf(MediaSegment.Text(text.trim()))
        }
        val out = mutableListOf<MediaSegment>()
        var cursor = 0
        for (tag in tags) {
            val before = text.substring(cursor, tag.matchIndex).trim()
            if (before.isNotEmpty()) out += MediaSegment.Text(before)
            val isVideo = tag.originalTag.startsWith("[video]", ignoreCase = true)
            out += MediaSegment.Tag(tag.originalTag, isVideo)
            cursor = tag.matchIndex + tag.originalTag.length
        }
        val tail = text.substring(cursor).trim()
        if (tail.isNotEmpty()) out += MediaSegment.Text(tail)
        return out
    }
}
