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
     * 转正衔接（V4 docs/WECHAT_NEARBY_V4_DESIGN.md §2.4）：把已转正陌生人的三档作息
     * （[WxNearbyPerson.routine]）写进联系人的保底作息表（[WxMapData.contactDefaults]），
     * **已有表则不覆盖**（尊重联系人已有的保底作息）。homeStatus 等三句状态文案是陌生人档案
     * 私有，不迁移（联系人状态另有体系）。幂等：没有可写入的返回原数据。
     */
    fun withNearbyRoutineDefaults(data: WechatData): WechatData {
        val map = data.map ?: return data
        val toAdd = data.nearbyPeople.mapNotNull { person ->
            val routine = person.routine ?: return@mapNotNull null
            val contactId = person.promotedContactId ?: return@mapNotNull null
            if (map.contactDefaults.containsKey(contactId)) return@mapNotNull null
            contactId to WxContactPlaces(
                home = routine.home.takeIf { it.isNotBlank() },
                work = routine.work.takeIf { it.isNotBlank() },
                hangouts = routine.hangouts.filter { it.isNotBlank() }.distinct(),
            )
        }
        if (toAdd.isEmpty()) return data
        return data.copy(map = map.copy(contactDefaults = map.contactDefaults + toAdd))
    }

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
                        // 统一档案：结构化档案随重生成刷新；avatarPrompt 是用户可改字段，保留。
                        profile = fresh.profile,
                    )
                } ?: old
            }
        }
        val added = incoming.values.filter { fresh -> kept.none { it.id == fresh.id } }
        return linkWorldBookNearbyArchives(current.copy(contacts = kept + added))
    }

    /**
     * 增量添加：现有联系人完全不动（同名的也不刷新、不覆盖），只把本次结果里
     * 名字/ id 都不冲突的新联系人追加到末尾（结果内部也去重）。
     */
    fun appendNewContacts(current: WechatData, generated: List<WxContact>): WechatData {
        val takenIds = current.contacts.mapTo(HashSet()) { it.id }
        val takenNames = current.contacts
            .flatMap { listOf(it.nickname.trim(), it.displayName().trim()) }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        val added = mutableListOf<WxContact>()
        for (fresh in generated) {
            val name = fresh.nickname.trim()
            if (name.isEmpty() || fresh.id in takenIds || name in takenNames) continue
            added += fresh
            takenIds += fresh.id
            takenNames += name
            fresh.displayName().trim().takeIf { it.isNotEmpty() }?.let { takenNames += it }
        }
        if (added.isEmpty()) return current
        return linkWorldBookNearbyArchives(current.copy(contacts = current.contacts + added))
    }

    /**
     * 全量替换：清空全部现有联系人（含手动添加）——对应的单聊、朋友圈内容、攻略记录
     * 一并清理（与单个删除联系人同口径），再按本次 AI 结果重建联系人列表。
     */
    fun replaceAllContacts(current: WechatData, generated: List<WxContact>): WechatData {
        val removed = current.contacts.mapTo(HashSet()) { it.id }
        val withoutChats = current.copy(
            chats = current.chats.filterNot { it.type == WX_CHAT_SINGLE && it.contactId in removed },
        )
        val cleaned = with(WechatRelationshipOps) {
            WechatMomentsOps.cleanupRemovedContacts(withoutChats, removed)
                .withoutRelationshipsOf(removed)
        }
        return linkWorldBookNearbyArchives(cleaned.copy(contacts = generated.distinctBy { it.id }))
    }

    /**
     * 把「已有联系人的世界书附近档案」关联起来（让先联系人后扫描 / 先扫描后联系人的终态一致）：
     *  - 带有 [WxNearbyPerson.worldBookRef] 的附近记录若没有转正但名字对上现有联系人（规范化后
     *    昵称或显示名相等）→ 补 `promotedContactId`，按转正口径标 interacted/persisted；
     *  - 该档案的陌生人朋友圈迁入主流（contactId 改指向联系人、重新编号），person.moments 清空；
     *  - 给联系人补 `worldBookRef`（仅当它为 null）。
     * 非世界书来源的附近记录不自动关联；幂等，没有可关联的返回原数据。
     */
    fun linkWorldBookNearbyArchives(data: WechatData): WechatData {
        if (data.nearbyPeople.isEmpty() || data.contacts.isEmpty()) return data
        val contactByName = HashMap<String, WxContact>()
        for (contact in data.contacts) {
            WechatNearbyScan.normalizeName(contact.nickname)
                .takeIf { it.isNotEmpty() }?.let { contactByName.putIfAbsent(it, contact) }
            WechatNearbyScan.normalizeName(contact.displayName())
                .takeIf { it.isNotEmpty() }?.let { contactByName.putIfAbsent(it, contact) }
        }
        var nextNo = WechatMomentsOps.nextNo(data)
        val migrated = mutableListOf<WxMomentPost>()
        val contactRefs = HashMap<String, WxWorldBookRef>()
        var changed = false
        var chats = data.chats
        val nearby = data.nearbyPeople.map { person ->
            val ref = person.worldBookRef ?: return@map person
            val contact = person.promotedContactId?.let { id -> data.contacts.firstOrNull { it.id == id } }
                ?: contactByName[WechatNearbyScan.normalizeName(person.name)]
                ?: return@map person
            if (contact.worldBookRef == null) contactRefs.putIfAbsent(contact.id, ref)
            if (person.promotedContactId == contact.id && person.interacted && person.persisted && person.moments.isEmpty()) {
                return@map person
            }
            val moved = person.moments.map { post ->
                post.copy(
                    id = "wxp-link-" + java.util.UUID.randomUUID().toString().take(8),
                    no = nextNo++,
                    contactId = contact.id,
                )
            }
            migrated += moved
            changed = true
            // 同一人的临时会话也跟着转正：联系人 id 与 person.id 不同（自动关联命中的是
            // 既有联系人），会话改挂 contactId、清临时标记，旧消息补发送人名（id 不重写）。
            val nearbyChat = chats.firstOrNull { it.type == WX_CHAT_SINGLE && it.nearbyPersonId == person.id }
            if (nearbyChat != null) {
                chats = chats.map { chat ->
                    if (chat.id != nearbyChat.id) chat else chat.copy(
                        contactId = contact.id,
                        nearbyPersonId = "",
                        nearbyMeta = null,
                        messages = chat.messages.map { message ->
                            if (message.senderId == person.id) message.copy(senderName = person.name) else message
                        },
                    )
                }
            }
            person.copy(
                promotedContactId = contact.id,
                interacted = true,
                persisted = true,
                moments = emptyList(),
            )
        }
        if (!changed && contactRefs.isEmpty()) return data
        val contacts = if (contactRefs.isEmpty()) {
            data.contacts
        } else {
            data.contacts.map { contact ->
                val ref = contactRefs[contact.id] ?: return@map contact
                if (contact.worldBookRef != null) contact else contact.copy(worldBookRef = ref)
            }
        }
        return withNearbyRoutineDefaults(
            data.copy(
                nearbyPeople = nearby,
                contacts = contacts,
                chats = chats,
                moments = if (migrated.isEmpty()) data.moments else data.moments + migrated,
            ),
        )
    }
}
