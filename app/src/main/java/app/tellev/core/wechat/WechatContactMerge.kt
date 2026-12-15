package app.tellev.core.wechat

/**
 * Merge of one AI contact generation into the phone's contact list.
 *
 * AI contacts are keyed by name ([aiContactId]), so a character the model produces again is
 * the same contact: it keeps its id, its chats, its group memberships and
 * the user's own edits to it (avatar, character link, blocking). The rules:
 *  - manual contacts always stay, and win over a generated contact with the same name;
 *  - an AI contact that is generated again gets its generated fields refreshed;
 *  - an AI contact that is not generated any more stays as it is: a generation only ever
 *    adds and refreshes, it never removes. Keyword-triggered world books reveal the cast
 *    gradually, so a later generation sees only part of the story and must not wipe the
 *    contacts an earlier one produced. Taking a contact off the phone is a manual act.
 */
object WechatContactMerge {

    /**
     * Id of an AI-generated contact: its nickname. The model only ever names contacts, so the
     * name is the identity and a regenerated character is the same contact. `me` is the user's
     * own sender id and stays reserved.
     */
    fun aiContactId(nickname: String): String {
        val name = nickname.trim()
        return if (name == WX_ME) "wxa-$name" else name
    }

    fun mergeAiContacts(current: WechatData, generated: List<WxContact>): WechatData {
        val manualNames = current.contacts
            .filter { it.source != "ai" }
            .flatMap { listOf(it.nickname.trim(), it.displayName().trim()) }
            .toSet()
        val incoming = generated
            .filter { it.nickname.isNotBlank() && it.nickname.trim() !in manualNames }
            .associateBy { it.id }
        val kept = current.contacts.map { old ->
            when {
                old.source != "ai" -> old
                else -> incoming[old.id]?.let { fresh ->
                    old.copy(
                        nickname = fresh.nickname,
                        remark = fresh.remark,
                        gender = fresh.gender,
                        relation = fresh.relation,
                        persona = fresh.persona,
                    )
                } ?: old
            }
        }
        val added = incoming.values.filter { fresh -> kept.none { it.id == fresh.id } }
        return current.copy(contacts = kept + added)
    }
}
