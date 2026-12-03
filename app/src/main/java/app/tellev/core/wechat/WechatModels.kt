package app.tellev.core.wechat

import kotlinx.serialization.Serializable

/**
 * WeChat module data model (native WeChat-like phone, original design — no third-party plugin
 * code). Persisted per chat session as one JSON document under `<root>/wechat/<sessionId>.json`;
 * media files live under `user/images/` and only their relative paths are stored here.
 */

/** Contact gender values. */
const val WX_GENDER_UNKNOWN = "unknown"
const val WX_GENDER_MALE = "male"
const val WX_GENDER_FEMALE = "female"

/** Chat types. */
const val WX_CHAT_SINGLE = "single"
const val WX_CHAT_GROUP = "group"

/** Message types. Text messages carry the raw content; media messages keep [WxMessage.text] as
 *  the original prompt tag so the model context keeps seeing it (media-auto-gen parity). */
const val WX_MSG_TEXT = "text"
const val WX_MSG_IMAGE = "image"
const val WX_MSG_VIDEO = "video"
const val WX_MSG_SYSTEM = "system"

/** Media delivery states for [WxMessage.mediaStatus]. */
const val WX_MEDIA_PENDING = "pending"
const val WX_MEDIA_GENERATING = "generating"
const val WX_MEDIA_DONE = "done"
const val WX_MEDIA_ERROR = "error"

/** Sender id used for the user's own messages. */
const val WX_ME = "me"

@Serializable
data class WxContact(
    val id: String,
    /** Display name (WeChat shows the remark when set). */
    val nickname: String,
    /** User-assigned remark; wins over [nickname] in lists. */
    val remark: String = "",
    val gender: String = WX_GENDER_UNKNOWN,
    /** Relationship description fed to the model as persona context. */
    val relation: String = "",
    /** Free-form persona description fed to the model. */
    val persona: String = "",
    /** Avatar path relative to the data root; blank = initials fallback. */
    val avatarPath: String = "",
    /** Linked app character card id; when set, the card file doubles as the avatar. */
    val characterId: String = "",
    val blocked: Boolean = false,
    /** "manual" | "ai" */
    val source: String = "manual",
) {
    fun displayName(): String = remark.ifBlank { nickname }
}

@Serializable
data class WxMessage(
    val id: String,
    /** [WX_ME] or a contact id; [senderName] is the fallback display for unlisted group senders. */
    val senderId: String,
    val senderName: String = "",
    val type: String = WX_MSG_TEXT,
    /** Text content; for media messages the original `[image]…`/`[video]…` tag. */
    val text: String = "",
    val mediaStatus: String = "",
    /** Generated media path relative to the data root (see [WX_MEDIA_DONE]). */
    val mediaPath: String = "",
    /** "png" | "mp4" | … */
    val mediaFormat: String = "png",
    /** First-frame poster for videos, path relative to the data root. */
    val posterPath: String = "",
    val mediaError: String = "",
    val createdAtMillis: Long = 0L,
    /** Floor index of the story message that produced this entry (-1 = user/phone-side). */
    val floorIndex: Int = -1,
    val fromAi: Boolean = false,
)

@Serializable
data class WxChat(
    val id: String,
    /** [WX_CHAT_SINGLE] or [WX_CHAT_GROUP]. */
    val type: String,
    /** Single chat: the peer contact id. */
    val contactId: String = "",
    /** Group chat fields. */
    val groupName: String = "",
    val memberIds: List<String> = emptyList(),
    val unread: Int = 0,
    val pinned: Boolean = false,
    val messages: List<WxMessage> = emptyList(),
)

@Serializable
data class WxUserInfo(
    val nickname: String = "",
    val avatarPath: String = "",
)

/** Moments post — structure reserved for a later phase; the UI ships pages-only first. */
@Serializable
data class WxMomentPost(
    val id: String,
    val contactId: String,
    val text: String = "",
    val imagePaths: List<String> = emptyList(),
    val createdAtMillis: Long = 0L,
)

/** One session's whole phone state. */
@Serializable
data class WechatData(
    val userInfo: WxUserInfo = WxUserInfo(),
    val contacts: List<WxContact> = emptyList(),
    val chats: List<WxChat> = emptyList(),
    val moments: List<WxMomentPost> = emptyList(),
) {
    fun contact(id: String): WxContact? = contacts.firstOrNull { it.id == id }

    fun chat(id: String): WxChat? = chats.firstOrNull { it.id == id }

    /** Chat display name: peer remark/nickname, or the group name. */
    fun chatDisplayName(chat: WxChat): String = when (chat.type) {
        WX_CHAT_GROUP -> chat.groupName
        else -> contact(chat.contactId)?.displayName() ?: ""
    }
}
