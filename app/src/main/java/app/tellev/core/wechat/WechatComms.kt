package app.tellev.core.wechat

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.media.DEFAULT_MEDIA_TAG_REGEX
import app.tellev.core.media.DEFAULT_MEDIA_VIDEO_TAG_REGEX
import app.tellev.core.media.MEDIA_TYPE_IMAGE
import app.tellev.core.media.MEDIA_TYPE_VIDEO
import app.tellev.core.media.MediaGenSettingsStore
import app.tellev.core.media.MediaGenerationRunner
import app.tellev.core.media.MediaPromptPipeline
import app.tellev.core.media.MediaTagScanner
import app.tellev.core.model.ChatMessage
import app.tellev.core.model.GenerationPreset
import app.tellev.core.model.MessageRole
import app.tellev.core.prompt.PromptBuildResult
import app.tellev.core.prompt.PromptDiagnostics
import app.tellev.core.prompt.PromptMessage
import app.tellev.core.provider.GenerateChunk
import app.tellev.core.provider.GenerateRequest
import app.tellev.core.provider.ProviderConfig
import app.tellev.core.provider.ProviderCatalog
import app.tellev.core.provider.ProviderConfigPersistence
import app.tellev.core.provider.ProviderDefaults
import app.tellev.core.provider.ProviderRegistry
import app.tellev.core.security.SecretStore
import app.tellev.core.storage.StDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import java.util.UUID

/**
 * Phone-side communication engine: silent LLM requests (no chat floors) + media generation for
 * `[image]`/`[video]` tags, reusing the app's shared ComfyUI pipeline. The chat request assembles
 * jailbreak + chat rules + phone world books + personas + story background + window history in a
 * single system prompt and one user turn, mirroring how a person opens WeChat and reads the
 * conversation before replying.
 */
class WechatComms(
    private val dataStore: StDataStore,
    private val providerRegistry: ProviderRegistry,
    private val secretStore: SecretStore,
    private val settingsStore: WechatSettingsStore,
    private val store: WechatStore,
    private val mediaRunner: MediaGenerationRunner,
    private val mediaSettingsStore: MediaGenSettingsStore,
) {

    /** Outcome of an attempted generation; [error] is a user-presentable message. */
    data class SendResult(val ok: Boolean, val error: String? = null) {
        companion object {
            val Ok = SendResult(true)
            fun fail(message: String) = SendResult(false, message)
        }
    }

    /** Result of an AI contact generation round. */
    data class ContactsResult(val contacts: List<WxContact>, val error: String? = null)

    // ----------------------------------------------------------------------
    // Provider resolution
    // ----------------------------------------------------------------------

    /** The provider config phone requests use: the main selection, or the custom override. */
    suspend fun resolveProviderConfig(settings: WechatSettings): ProviderConfig? {
        val providerId = if (settings.apiMode == WX_API_CUSTOM && settings.customProviderId.isNotBlank()) {
            settings.customProviderId
        } else {
            secretStore.readSecret(ProviderDefaults.SELECTED_PROVIDER_SECRET_ID)
                ?: ProviderCatalog.OPENAI_COMPATIBLE
        }
        return runCatching {
            ProviderConfigPersistence.loadProviderConfig(secretStore, providerId)
        }.getOrNull()?.takeIf { it.baseUrl.isNotBlank() }
    }

    // ----------------------------------------------------------------------
    // Chat reply generation
    // ----------------------------------------------------------------------

    /**
     * Generate one reply for [chatId] and append the parsed messages. Media tags in the reply
     * become media messages whose generation continues in the background.
     */
    suspend fun replyToChat(sessionId: String, chatId: String): SendResult {
        val settings = settingsStore.load()
        val config = resolveProviderConfig(settings)
            ?: return SendResult.fail(UiStrings.get(S.wx_error_no_provider))
        val data = store.read(sessionId)
        val chat = data.chat(chatId) ?: return SendResult.fail(UiStrings.get(S.wx_error_chat_missing))
        val latest = WechatPromptKit.latestUserMessages(chat)
        if (latest.isEmpty()) return SendResult.fail(UiStrings.get(S.wx_error_no_new_message))

        val systemPrompt = buildChatPrompt(sessionId, settings, data, chat)
        val myName = data.userInfo.nickname.ifBlank { "User" }
        val userTurn = latest.joinToString("\n") { "$myName: ${it.text}" }

        val reply = runGeneration(config, systemPrompt, userTurn, settings)
            ?: return SendResult.fail(UiStrings.get(S.wx_error_generation_failed))

        appendReply(sessionId, chatId, data, reply)
        return SendResult.Ok
    }

    /** Prompt assembly kept internal so tests can inspect it without calling the provider. */
    suspend fun buildChatPrompt(
        sessionId: String,
        settings: WechatSettings,
        data: WechatData,
        chat: WxChat,
    ): String {
        val worldText = buildWorldText(settings.worldBookIds)
        val story = if (settings.includeStoryContext) buildStoryContext(sessionId, settings) else ""
        val characterContext = buildCharacterContext(sessionId)
        return WechatPromptKit.buildChatSystemPrompt(
            settings = settings,
            data = data,
            chat = chat,
            worldText = worldText,
            storyContext = story,
            characterContext = characterContext,
            nowMillis = System.currentTimeMillis(),
        )
    }

    private suspend fun buildWorldText(bookIds: List<String>): String {
        if (bookIds.isEmpty()) return ""
        val chunks = mutableListOf<String>()
        for (id in bookIds) {
            val book = runCatching { dataStore.readWorldBook(id) }.getOrNull() ?: continue
            val text = book.entries.filter { it.enabled }.sortedBy { it.insertionOrder }
                .joinToString("\n") { it.content.trim() }
            if (text.isNotBlank()) chunks += text
        }
        return chunks.joinToString("\n\n")
    }

    /** Recent story floors of the owning session (truncated), oldest first. */
    private suspend fun buildStoryContext(sessionId: String, settings: WechatSettings): String {
        val session = runCatching { dataStore.readChatSession(sessionId) }.getOrNull() ?: return ""
        val limit = settings.storyContextFloors.coerceIn(0, 50)
        val charLimit = settings.storyContextFloorCharLimit.coerceIn(50, 4000)
        return session.messages
            .asReversed()
            .filter { it.role != MessageRole.System && it.content.isNotBlank() }
            .take(limit)
            .asReversed()
            .joinToString("\n") { msg ->
                val name = msg.name.ifBlank { if (msg.role == MessageRole.User) "User" else "Character" }
                "${name}: ${msg.content.take(charLimit)}"
            }
    }

    /** The owning session's character card as loose background (contacts carry their own personas). */
    private suspend fun buildCharacterContext(sessionId: String): String {
        val session = runCatching { dataStore.readChatSession(sessionId) }.getOrNull() ?: return ""
        val characterId = session.characterId ?: return ""
        val card = runCatching { dataStore.readCharacter(characterId) }.getOrNull() ?: return ""
        val parts = mutableListOf("主角设定角色：${card.name}")
        if (card.description.isNotBlank()) parts += card.description.take(600)
        if (card.scenario.isNotBlank()) parts += "场景：${card.scenario.take(200)}"
        return parts.joinToString("\n")
    }

    /** Shared request/collect loop (media-runner pattern: stream=false, Completed.text). */
    private suspend fun runGeneration(
        config: ProviderConfig,
        systemPrompt: String,
        userTurn: String,
        settings: WechatSettings,
    ): String? {
        val adapter = providerRegistry.require(config.providerType)
        val request = GenerateRequest(
            prompt = PromptBuildResult(
                messages = listOf(
                    PromptMessage(role = MessageRole.System, content = systemPrompt),
                    PromptMessage(role = MessageRole.User, content = userTurn),
                ),
                stop = emptyList(),
                maxTokens = settings.maxTokens,
                providerType = config.providerType,
                diagnostics = PromptDiagnostics(activatedWorldEntryIds = emptyList()),
            ),
            preset = GenerationPreset(
                id = "wechat",
                name = "WeChat phone",
                providerType = config.providerType,
                temperature = settings.temperature,
                maxTokens = settings.maxTokens,
            ),
            stream = false,
            metadata = buildJsonObject { },
        )
        var text: String? = null
        var failure: String? = null
        withContext(Dispatchers.IO) {
            adapter.streamGenerate(config, request).collect { chunk ->
                when (chunk) {
                    is GenerateChunk.Delta -> Unit
                    is GenerateChunk.Completed -> text = chunk.text
                    is GenerateChunk.Failed -> failure = chunk.error.message
                }
            }
        }
        if (failure != null) return null
        return text?.takeIf { it.isNotBlank() }
    }

    /** Parse [reply] into messages and persist them. Exposed for tests. */
    suspend fun appendReply(sessionId: String, chatId: String, data: WechatData, reply: String) {
        val chat = data.chat(chatId) ?: return
        val members = WechatPromptKit.chatMembers(chat).mapNotNull { data.contact(it) }
        val myName = data.userInfo.nickname.ifBlank { "User" }
        val now = System.currentTimeMillis()
        val newMessages = mutableListOf<WxMessage>()

        for (line in WechatReplyParser.parseLines(reply)) {
            // Sender attribution: group lines carry `昵称: `; unknown names stay as raw labels.
            var senderId: String
            var senderName: String = line.sender ?: ""
            when {
                chat.type != WX_CHAT_GROUP -> {
                    senderId = chat.contactId
                    senderName = ""
                }
                line.sender == null -> {
                    senderId = members.firstOrNull()?.id ?: ""
                    senderName = members.firstOrNull()?.displayName() ?: ""
                }
                line.sender == myName -> {
                    senderId = WX_ME
                    senderName = myName
                }
                else -> {
                    val member = members.firstOrNull {
                        it.displayName() == line.sender || it.nickname == line.sender
                    }
                    senderId = member?.id ?: ""
                    senderName = line.sender
                }
            }
            // Split the line into text parts and media tags (app media format parity).
            val segments = splitMediaSegments(line.text)
            for (segment in segments) {
                when (segment) {
                    is MediaSegment.Text -> newMessages += WxMessage(
                        id = newId(), senderId = senderId, senderName = senderName,
                        type = WX_MSG_TEXT, text = segment.value, createdAtMillis = now, fromAi = true,
                    )
                    is MediaSegment.Tag -> newMessages += WxMessage(
                        id = newId(), senderId = senderId, senderName = senderName,
                        type = if (segment.isVideo) WX_MSG_VIDEO else WX_MSG_IMAGE,
                        text = segment.originalTag, mediaStatus = WX_MEDIA_PENDING,
                        createdAtMillis = now, fromAi = true,
                    )
                }
            }
        }
        if (newMessages.isEmpty()) return

        store.update(sessionId) { current ->
            val updatedChat = current.chat(chatId)?.let { c ->
                c.copy(messages = c.messages + newMessages, unread = 0)
            } ?: return@update current
            current.copy(chats = current.chats.map { if (it.id == chatId) updatedChat else it })
        }

        // Kick off media generation for the freshly added image/video messages.
        for (msg in newMessages.filter { it.type == WX_MSG_IMAGE || it.type == WX_MSG_VIDEO }) {
            generateMedia(sessionId, chatId, msg.id)
        }
    }

    // ----------------------------------------------------------------------
    // Media generation (shared ComfyUI pipeline)
    // ----------------------------------------------------------------------

    /**
     * Generate the media for one message: `[image]prompt[/image]`/`[video]…` text → shared
     * runner (active preset, styles, upscale). Status transitions are persisted so the bubble
     * can show pending → generating → done/error.
     */
    suspend fun generateMedia(sessionId: String, chatId: String, messageId: String) {
        val data = store.read(sessionId)
        val chat = data.chat(chatId) ?: return
        val msg = chat.messages.firstOrNull { it.id == messageId } ?: return
        val tag = MediaTagScanner.scanMediaTagsMulti(
            msg.text,
            listOf(DEFAULT_MEDIA_TAG_REGEX, DEFAULT_MEDIA_VIDEO_TAG_REGEX),
        ).firstOrNull() ?: return
        val isVideo = msg.type == WX_MSG_VIDEO || tag.originalTag.startsWith("[video]", ignoreCase = true)
        val mediaSettings = mediaSettingsStore.load()
        val modified = MediaPromptPipeline.injectCharacterTags(tag.rawPrompt, mediaSettings.characterTags).modifiedPrompt

        setMediaStatus(sessionId, chatId, messageId, WX_MEDIA_GENERATING)
        try {
            val output = mediaRunner.generate(modified, if (isVideo) MEDIA_TYPE_VIDEO else MEDIA_TYPE_IMAGE)
            patchMessage(sessionId, chatId, messageId) {
                it.copy(
                    mediaStatus = WX_MEDIA_DONE,
                    mediaPath = output.relativePath,
                    mediaFormat = output.format,
                    posterPath = output.posterPath ?: "",
                    mediaError = "",
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            patchMessage(sessionId, chatId, messageId) {
                it.copy(mediaStatus = WX_MEDIA_ERROR, mediaError = e.message ?: "generation failed")
            }
        }
    }

    private suspend fun setMediaStatus(sessionId: String, chatId: String, messageId: String, status: String) {
        patchMessage(sessionId, chatId, messageId) { it.copy(mediaStatus = status) }
    }

    private suspend fun patchMessage(sessionId: String, chatId: String, messageId: String, transform: (WxMessage) -> WxMessage) {
        store.update(sessionId) { current ->
            val updatedChats = current.chats.map { chat ->
                if (chat.id != chatId) chat else chat.copy(
                    messages = chat.messages.map { if (it.id == messageId) transform(it) else it }
                )
            }
            current.copy(chats = updatedChats)
        }
    }

    // ----------------------------------------------------------------------
    // AI contact generation
    // ----------------------------------------------------------------------

    /** Ask the model for [count] new contacts; returns parsed drafts (not yet persisted). */
    suspend fun generateContacts(sessionId: String, count: Int, hint: String): ContactsResult {
        val settings = settingsStore.load()
        val config = resolveProviderConfig(settings)
            ?: return ContactsResult(emptyList(), UiStrings.get(S.wx_error_no_provider))
        val data = store.read(sessionId)
        val story = if (settings.includeStoryContext) buildStoryContext(sessionId, settings) else ""
        val characterContext = buildCharacterContext(sessionId)
        val systemPrompt = WechatPromptKit.buildContactSystemPrompt(
            settings = settings,
            count = count,
            hint = hint,
            storyContext = story,
            characterContext = characterContext,
            existingNames = data.contacts.map { it.displayName() },
            nowMillis = System.currentTimeMillis(),
        )
        val reply = runGeneration(config, systemPrompt, UiStrings.get(S.wx_contact_generate_user_turn), settings)
            ?: return ContactsResult(emptyList(), UiStrings.get(S.wx_error_generation_failed))
        val parsed = WechatReplyParser.parseContacts(reply)
        if (parsed.isEmpty()) return ContactsResult(emptyList(), UiStrings.get(S.wx_error_contact_parse))
        return ContactsResult(parsed.map { p ->
            WxContact(
                id = newId(),
                nickname = p.nickname,
                remark = p.remark,
                gender = p.gender,
                relation = p.relation,
                persona = p.persona,
                source = "ai",
            )
        })
    }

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
