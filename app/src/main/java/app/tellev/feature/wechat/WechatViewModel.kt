package app.tellev.feature.wechat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.tellev.core.provider.ProviderConfigPersistence
import app.tellev.core.security.SecretStore
import app.tellev.core.storage.StDataStore
import app.tellev.core.wechat.WechatComms
import app.tellev.core.wechat.WX_CHAT_GROUP
import app.tellev.core.wechat.WX_CHAT_SINGLE
import app.tellev.core.wechat.WX_ME
import app.tellev.core.wechat.WX_MSG_TEXT
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WechatSettings
import app.tellev.core.wechat.WechatSettingsStore
import app.tellev.core.wechat.WechatStore
import app.tellev.core.wechat.WxChat
import app.tellev.core.wechat.WxContact
import app.tellev.core.wechat.WxMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * ViewModel of the WeChat phone screen. Owns one phone document (per main chat session) and
 * exposes mutations that persist through [WechatStore]. The phone binds to the most recently
 * active chat session so personas/story context follow whichever story the user is playing.
 */
class WechatViewModel(
    private val dataStore: StDataStore,
    private val comms: WechatComms,
    private val settingsStore: WechatSettingsStore,
    private val store: WechatStore,
    private val secretStore: SecretStore,
) : ViewModel() {

    private val _data = MutableStateFlow(WechatData())
    val data: StateFlow<WechatData> = _data

    private val _settings = MutableStateFlow(WechatSettings())
    val settings: StateFlow<WechatSettings> = _settings

    /** Main session the phone is bound to; null only before the async init resolves. */
    private val _sessionId = MutableStateFlow<String?>(null)
    val sessionId: StateFlow<String?> = _sessionId

    /** Display info of the bound session (title + character name) for the phone header. */
    private val _sessionInfo = MutableStateFlow<SessionInfo?>(null)
    val sessionInfo: StateFlow<SessionInfo?> = _sessionInfo

    /** Chat id currently generating a reply, or null when idle (typing indicator). */
    private val _busyChatId = MutableStateFlow<String?>(null)
    val busyChatId: StateFlow<String?> = _busyChatId

    /** True while AI contact generation is running. */
    private val _generatingContacts = MutableStateFlow(false)
    val generatingContacts: StateFlow<Boolean> = _generatingContacts

    /** One-shot error snackbar text. */
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    data class SessionInfo(val sessionId: String, val title: String, val characterId: String?)

    init {
        viewModelScope.launch {
            _settings.value = settingsStore.load()
            val summaries = runCatching { dataStore.listChatSessionSummaries() }.getOrDefault(emptyList())
            val session = summaries.firstOrNull()
            val id = session?.id ?: DEFAULT_SESSION_ID
            _sessionId.value = id
            _sessionInfo.value = SessionInfo(
                sessionId = id,
                title = session?.title ?: "",
                characterId = runCatching { dataStore.readChatSession(id).characterId }.getOrNull(),
            )
            _data.value = store.read(id)
        }
    }

    fun consumeError() {
        _error.value = null
    }

    private fun reportError(message: String?) {
        if (!message.isNullOrBlank()) _error.value = message
    }

    // ----------------------------------------------------------------------
    // Chats
    // ----------------------------------------------------------------------

    fun openChat(chatId: String) {
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            val updated = store.update(id) { current ->
                current.copy(chats = current.chats.map {
                    if (it.id == chatId && it.unread > 0) it.copy(unread = 0) else it
                })
            }
            _data.value = updated
        }
    }

    /**
     * Open (creating on first use) the single chat with a contact — the entry action from the
     * contact editor's 发消息 button. [onOpened] receives the chat id on the main thread.
     */
    fun openSingleChat(contactId: String, onOpened: (String) -> Unit) {
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            var chatId = ""
            _data.value = store.update(id) { current ->
                val existing = current.chats.firstOrNull { it.type == WX_CHAT_SINGLE && it.contactId == contactId }
                chatId = existing?.id ?: newChatId()
                if (existing != null) current else current.copy(chats = current.chats + WxChat(
                    id = chatId,
                    type = WX_CHAT_SINGLE,
                    contactId = contactId,
                ))
            }
            onOpened(chatId)
        }
    }

    /**
     * Persist the user's message and start the reply generation. Returns immediately; progress
     * is observable via [busyChatId].
     */
    fun sendMessage(chatId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            store.update(id) { current ->
                val chats = current.chats.map { chat ->
                    if (chat.id != chatId) chat else chat.copy(
                        messages = chat.messages + WxMessage(
                            id = newMessageId(),
                            senderId = WX_ME,
                            type = WX_MSG_TEXT,
                            text = trimmed,
                            createdAtMillis = now,
                        ),
                    )
                }
                current.copy(chats = chats)
            }
            _data.value = store.read(id)
            runReply(id, chatId)
        }
    }

    /** Manual media retry from a failed bubble. */
    fun retryMedia(chatId: String, messageId: String) {
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            comms.generateMedia(id, chatId, messageId)
            _data.value = store.read(id)
        }
    }

    private suspend fun runReply(sessionId: String, chatId: String) {
        _busyChatId.value = chatId
        val result = comms.replyToChat(sessionId, chatId)
        _busyChatId.value = null
        if (!result.ok) reportError(result.error)
        _data.value = store.read(sessionId)
    }

    fun deleteChat(chatId: String) {
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            _data.value = store.update(id) { current ->
                current.copy(chats = current.chats.filterNot { it.id == chatId })
            }
        }
    }

    // ----------------------------------------------------------------------
    // Contacts & groups
    // ----------------------------------------------------------------------

    fun saveContact(contact: WxContact) {
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            _data.value = store.update(id) { current ->
                val exists = current.contacts.any { it.id == contact.id }
                val contacts = if (exists) {
                    current.contacts.map { if (it.id == contact.id) contact else it }
                } else {
                    current.contacts + contact
                }
                current.copy(contacts = contacts)
            }
        }
    }

    fun deleteContact(contactId: String) {
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            _data.value = store.update(id) { current ->
                current.copy(
                    contacts = current.contacts.filterNot { it.id == contactId },
                    chats = current.chats.filterNot { chat ->
                        chat.type == WX_CHAT_SINGLE && chat.contactId == contactId
                    },
                )
            }
        }
    }

    fun createGroup(name: String, memberIds: List<String>) {
        if (memberIds.isEmpty()) return
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            _data.value = store.update(id) { current ->
                if (current.chats.any { it.type == WX_CHAT_GROUP && it.groupName == name }) {
                    return@update current
                }
                current.copy(chats = current.chats + WxChat(
                    id = newChatId(),
                    type = WX_CHAT_GROUP,
                    groupName = name,
                    memberIds = memberIds,
                ))
            }
        }
    }

    /** Ask the model for contact drafts; the UI shows them for confirmation via [onDone]. */
    fun generateContacts(count: Int, hint: String, onDone: (List<WxContact>, String?) -> Unit) {
        val id = _sessionId.value ?: return
        _generatingContacts.value = true
        viewModelScope.launch {
            val result = comms.generateContacts(id, count, hint)
            _generatingContacts.value = false
            reportError(result.error)
            onDone(result.contacts, result.error)
        }
    }

    fun addContacts(contacts: List<WxContact>) {
        if (contacts.isEmpty()) return
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            _data.value = store.update(id) { current ->
                val existing = current.contacts.map { it.displayName() }.toSet()
                val fresh = contacts.filter { it.nickname.isNotBlank() && it.nickname !in existing }
                current.copy(contacts = current.contacts + fresh)
            }
        }
    }

    // ----------------------------------------------------------------------
    // Profile
    // ----------------------------------------------------------------------

    /** Persist the user's WeChat nickname into the bound session document. */
    fun setNickname(name: String) {
        val id = _sessionId.value ?: return
        viewModelScope.launch {
            _data.value = store.update(id) { current ->
                current.copy(userInfo = current.userInfo.copy(nickname = name.trim()))
            }
        }
    }

    // ----------------------------------------------------------------------
    // Settings
    // ----------------------------------------------------------------------

    fun saveSettings(settings: WechatSettings) {
        viewModelScope.launch {
            settingsStore.save(settings)
            _settings.value = settings
        }
    }

    /** World book options for the settings picker: id + name. */
    fun listWorldBookOptions(onLoaded: (List<Pair<String, String>>) -> Unit) {
        viewModelScope.launch {
            val options = runCatching {
                dataStore.listWorldBookSummaries().map { it.id to it.name }
            }.getOrDefault(emptyList())
            onLoaded(options)
        }
    }

    /**
     * Provider options for the phone API picker: built-in chat-capable catalog ids plus the
     * user's custom configs (`custom:<id>`, display name kept for the label).
     */
    fun listProviderOptions(onLoaded: (List<ProviderOption>) -> Unit) {
        viewModelScope.launch {
            val customs = runCatching {
                ProviderConfigPersistence.listCustomConfigs(secretStore).map {
                    ProviderOption(id = ProviderConfigPersistence.selectedIdFor(it.id), label = it.name)
                }
            }.getOrDefault(emptyList())
            val builtins = BUILTIN_CHAT_PROVIDERS.map { ProviderOption(it, it) }
            onLoaded(builtins + customs)
        }
    }

    data class ProviderOption(val id: String, val label: String)

    private companion object {
        /** Pseudo session when the app has no chat sessions yet; the phone still works. */
        const val DEFAULT_SESSION_ID = "default"

        /** Chat-capable built-in providers offered in the API picker. */
        val BUILTIN_CHAT_PROVIDERS = listOf(
            "openai-compatible", "anthropic", "gemini", "openrouter", "deepseek",
            "kobold", "koboldcpp", "textgen-webui", "ollama", "llama-cpp", "azure-openai",
        )

        fun newMessageId() = "wxm-${System.currentTimeMillis()}-${UUID.randomUUID().toString().substring(0, 6)}"
        fun newChatId() = "wxc-${System.currentTimeMillis()}-${UUID.randomUUID().toString().substring(0, 6)}"
    }
}

class WechatViewModelFactory(
    private val dataStore: StDataStore,
    private val comms: WechatComms,
    private val settingsStore: WechatSettingsStore,
    private val store: WechatStore,
    private val secretStore: SecretStore,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        WechatViewModel(dataStore, comms, settingsStore, store, secretStore) as T
}
