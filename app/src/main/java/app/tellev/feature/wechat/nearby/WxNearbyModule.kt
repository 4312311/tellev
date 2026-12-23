package app.tellev.feature.wechat.nearby

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.wechat.WechatGreetingOps
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WechatNearbyGenerator
import app.tellev.core.wechat.WechatNearbyScan
import app.tellev.core.wechat.WechatNearbyKnock
import app.tellev.core.wechat.WechatPromptKit
import app.tellev.core.wechat.WechatTimeFormat
import app.tellev.core.wechat.WxModuleMaterials
import app.tellev.core.wechat.WxModuleTask
import app.tellev.core.wechat.WxModuleTaskKinds
import app.tellev.core.wechat.moduleTaskMaterials
import app.tellev.core.wechat.WxNearbyPerson
import app.tellev.core.wechat.WxWorldBookRef
import app.tellev.core.wechat.WxWorldBookScan
import app.tellev.feature.wechat.WxModuleHost
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 附近的人模块状态与动作宿主（M4；设计纪要 §3 / §4 / §16 / §17.2）。
 * 负责：三类来源的生成（首批 6~8 / 换一批 4~6 / 用户创建）、世界书全量扫描、
 * 心情懒刷新（4 段，一次调用全量含氛围事件与主动敲门——敲门一节走 [WechatNearbyKnock]）、
 * 档案合成与注入回填（WechatModuleHooks）。AI 调用走 [WxModuleHost.comms] 的
 * `runModuleGeneration`；提示词与解析都在 core/wechat 的纯函数里（可 JVM 单测）。
 */
/** 换一批确认层里「全部保留」时自动打的标签（V2 §9.3：规则只有一条——有标签就不刷）。 */
internal const val WX_NEARBY_KEEP_TAG = "保留"

/** 换一批确认层可列的人（V2 §9.3）：本地、非世界书角色、非用户创建、未转正。 */
internal fun nearbyRefreshCandidates(data: WechatData): List<WxNearbyPerson> =
    data.nearbyPeople.filter {
        it.region.isBlank() && it.worldBookRef == null && it.source != "user" && it.promotedContactId == null
    }

/** 确认层的默认勾选（勾 = 刷掉）：没互动且没标签的（V2 §9.3）。 */
internal fun nearbyRefreshDefaultChecked(candidates: List<WxNearbyPerson>): Set<String> =
    candidates.filter { !it.interacted && it.tags.isEmpty() }.map { it.id }.toSet()

/** 确认后自动打「保留」标签的：被取消勾选、原本既没互动又没标签的（V2 §9.3）。 */
internal fun nearbyRefreshAutoKeepTags(candidates: List<WxNearbyPerson>, checked: Set<String>): Set<String> =
    candidates.filter { it.id !in checked && !it.interacted && it.tags.isEmpty() }.map { it.id }.toSet()

internal class WxNearbyModule(private val host: WxModuleHost) {

    /** 刷新 / 生成中的 busy 态（附近页细进度提示；不阻塞浏览已有人）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    // ------------------------------------------------------------------
    // 对外动作（UI 按这些签名绑定）
    // ------------------------------------------------------------------

    /** 打开附近的人：附近池空 → 首批生成（6~8 人）；否则只做懒刷新（世界书需要时顺带重扫）。 */
    fun openNearby() = launchBusy {
        if (!requireSession()) return@launchBusy
        val data = host.data.value
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return@launchBusy
        }
        normalizeWorldBookNames()
        rescanWorldBooks(force = false)
        if (localPoolEmpty()) {
            generateBatch(WechatNearbyGenerator.FIRST_BATCH_MIN..WechatNearbyGenerator.FIRST_BATCH_MAX)
                ?.let { appendPeople(it) }
        }
        refreshMoods()
    }

    /**
     * 换一批（V2 §9.3 / §9.4）：[dropIds] = 确认层里勾「刷掉」的人；[autoTagIds] = 被取消勾选、
     * 原本既没互动又没标签的人（自动打 [WX_NEARBY_KEEP_TAG]，规则只有一条——有标签就不刷）。
     * 顺序 = 先生成新一批 → 成功 → 删勾中的人（连打招呼记录）→ 打保留标签 → 心情刷新；
     * 生成失败什么都不动（存档里旧的人一个不删）。
     */
    fun refreshBatch(dropIds: Set<String> = emptySet(), autoTagIds: Set<String> = emptySet()) = launchBusy {
        if (!requireSession()) return@launchBusy
        val data = host.data.value
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return@launchBusy
        }
        // 先生成（不写档）；失败（返回 null）时旧存档原样保留。
        val generated = generateBatch(WechatNearbyGenerator.REFRESH_MIN..WechatNearbyGenerator.REFRESH_MAX)
            ?: return@launchBusy
        host.updatePhone { current ->
            var next = dropPeople(current, dropIds)
            if (autoTagIds.isNotEmpty()) {
                next = next.copy(
                    nearbyPeople = next.nearbyPeople.map { person ->
                        if (person.id in autoTagIds && person.tags.isEmpty()) {
                            person.copy(tags = person.tags + WX_NEARBY_KEEP_TAG)
                        } else {
                            person
                        }
                    },
                )
            }
            next.copy(nearbyPeople = next.nearbyPeople + generated)
        }
        refreshMoods()
    }

    /** 用户创建（第 3 类）：按提示词生成指定人数，创建即持久。 */
    fun createNearby(prompt: String, count: Int) = launchBusy {
        if (!requireSession()) return@launchBusy
        val data = host.data.value
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return@launchBusy
        }
        if (prompt.isBlank()) return@launchBusy
        val clamped = count.coerceIn(1, WechatNearbyGenerator.USER_CREATE_MAX)
        generateBatch(clamped..clamped, directive = prompt, persisted = true)
            ?.let { appendPeople(it) }
        refreshMoods()
    }

    /** 手动重新扫描世界书（找第 2 类角色；条目数变化时也自动扫）。 */
    fun rescanWorldBooks() = launchBusy {
        if (!requireSession()) return@launchBusy
        rescanWorldBooks(force = true)
    }

    /** 删除一个附近的人：打招呼记录 / 档案 / 印象一起清（已转正的走联系人删除，不经这里）。 */
    fun deleteNearbyPerson(personId: String) {
        host.scope.launch {
            host.updatePhone { current -> dropPeople(current, setOf(personId)) }
        }
    }

    /** 用户打标签（V2 §9.2：自由输入 + 从已有标签里选，可多个；有标签的人换一批不刷）。 */
    fun setPersonTags(personId: String, tags: List<String>) {
        host.scope.launch {
            host.updatePhone { current ->
                current.copy(
                    nearbyPeople = current.nearbyPeople.map {
                        if (it.id == personId) {
                            it.copy(tags = tags.map { t -> t.trim() }.filter { t -> t.isNotEmpty() }.distinct())
                        } else {
                            it
                        }
                    },
                )
            }
        }
    }

    /** 拉黑（V2 §9.5）：删除（人 + 打招呼记录）+ 名字进黑名单；之后批量生成不许同名、解析丢同名、永不敲门。 */
    fun blockPerson(personId: String) {
        host.scope.launch {
            host.updatePhone { current ->
                val person = current.nearbyPeople.firstOrNull { it.id == personId }
                val without = dropPeople(current, setOf(personId))
                if (person == null) {
                    without
                } else {
                    without.copy(nearbyBlocklist = (without.nearbyBlocklist + person.name.trim()).distinct())
                }
            }
        }
    }

    /** 用户手动改名（§3：第 1/3 类只允许改名，其余档案 AI 生成不重写；世界书角色的名字跟条目）。 */
    fun renameNearbyPerson(personId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        host.scope.launch {
            host.updatePhone { current ->
                current.copy(
                    nearbyPeople = current.nearbyPeople.map {
                        if (it.id == personId && it.worldBookRef == null) it.copy(name = trimmed) else it
                    },
                )
            }
        }
    }

    /** 进附近的人页：未读清零（照 markMomentsSeen）。 */
    fun markNearbySeen() {
        host.scope.launch {
            if (host.data.value.nearbyUnread > 0) {
                host.updatePhone { it.copy(nearbyUnread = 0) }
            }
        }
    }

    // ------------------------------------------------------------------
    // 陌生人的朋友圈（V2 §7）
    // ------------------------------------------------------------------

    /** 我对一个陌生人朋友圈帖的点赞开关（写回 [WxNearbyPerson.moments] 的 likes；V2 §7.1）。 */
    fun togglePersonMomentLike(postId: String) {
        host.scope.launch {
            host.updatePhone { app.tellev.core.wechat.WechatMomentsOps.toggleMyStrangerLike(it, postId) }
        }
    }

    /** 手动重试一张陌生人朋友圈的配图（照 retryMomentMedia；失败静默，卡片上保留可重试槽位）。 */
    fun retryPersonMomentMedia(postId: String, imageId: String) {
        host.scope.launch {
            val sessionId = host.sessionId.value ?: return@launch
            runCatching { host.comms.generateMomentMedia(sessionId, postId, imageId) }
            host.updatePhone { it }
        }
    }

    // ------------------------------------------------------------------
    // 批量生成
    // ------------------------------------------------------------------

    /**
     * 生成一批附近的人（V2 §10.5 协议：走 [WechatComms.runModuleTask]，跟随强力破限），
     * **不写档**——调用方决定何时落（V2 §9.4 换一批先生成后删：生成成功才动存档）。
     * 返回 null = 请求失败 / 解析为空（调用方报错后什么都不动）。
     * [range] 随机取人数；[persisted] = 第 3 类（创建即持久，换一批不刷）；
     * [directive] = 用户点题（仅第 3 类）。
     */
    private suspend fun generateBatch(range: IntRange, directive: String = "", persisted: Boolean = false): List<WxNearbyPerson>? {
        val data = host.data.value
        val map = data.map ?: run {
            host.reportError(UiStrings.get(S.wx_nearby_error_no_map))
            return null
        }
        val sessionId = host.sessionId.value ?: return null
        val settings = host.settingsStore.load()
        val ctx = runCatching {
            host.comms.collectModuleContext(sessionId, data, moduleTaskMaterials(WxModuleTaskKinds.NEARBY_BATCH))
        }.getOrDefault(app.tellev.core.wechat.WxModuleContext())
        val inputs = collectInputs(ctx)
        val segment = WechatTimeFormat.nearbySegmentKey(data.nowMillis)
        val existingNames = data.contacts.map { it.displayName() } + data.nearbyPeople.map { it.name }
        val count = range.random()
        val prompt = WechatNearbyGenerator.buildBatchPrompt(
            inputs = inputs,
            count = count,
            existingNames = existingNames.toSet() + data.nearbyBlocklist.toSet(),
            placeNames = localPlaces(map).associate { it.name to it.displayName },
            directive = directive,
            genderMode = settings.nearbyGenderMode,
            edgePeople = settings.nearbyEdgePeople,
            materials = ctx.toText(
                listOf(
                    WxModuleMaterials.CHATS, WxModuleMaterials.CONTACTS, WxModuleMaterials.MOMENTS,
                    WxModuleMaterials.NEARBY, WxModuleMaterials.FEED,
                ),
            ),
        )
        val reply = host.comms.runModuleTask(
            sessionId, data,
            WxModuleTask(
                kind = WxModuleTaskKinds.NEARBY_BATCH,
                instruction = prompt,
                userTurn = WechatNearbyGenerator.USER_TURN,
                context = ctx,
                validate = { WechatNearbyGenerator.hasPeoplePayload(it) },
            ),
        )
        if (!reply.ok) {
            host.reportError(reply.error)
            return null
        }
        val parsed = WechatNearbyGenerator.parsePeople(
            reply = reply.text,
            existingNames = existingNames.toSet(),
            validRegions = map.fogRegions.map { it.name }.toSet(),
            // 只有第 3 类可以指定进远方雾团（第 1 类只出在本地主城，§3）。
            allowRegion = persisted,
            genderMode = settings.nearbyGenderMode,
            edgePeople = settings.nearbyEdgePeople,
            blockedNames = data.nearbyBlocklist.toSet(),
        )
        if (parsed.people.isEmpty()) {
            host.reportError(UiStrings.get(S.wx_nearby_error_parse))
            return null
        }
        val now = data.nowMillis
        val people = parsed.people.map { draft ->
            WxNearbyPerson(
                id = newId(),
                name = draft.name,
                gender = draft.gender,
                source = if (persisted) "user" else "generated",
                region = draft.region,
                placeName = draft.placeName,
                profile = draft.profile,
                shade = draft.shade,
                avatarPrompt = draft.avatarPrompt,
                mood = draft.mood,
                statusText = draft.statusText,
                recentNotes = draft.recentNotes,
                moments = personMoments(draft, now),
                persisted = persisted,
                moodSegment = segment,
                createdAtMillis = now,
            )
        }
        return people
    }

    /** 生成结果落盘 + 按需补头像与朋友圈配图（首推 / 用户创建共用）。 */
    private suspend fun appendPeople(people: List<WxNearbyPerson>) {
        host.updatePhone { it.copy(nearbyPeople = it.nearbyPeople + people) }
        generateAvatars(people)
        generateMomentMediaFor(people)
    }

    /** 从存档里删掉 [ids] 的人（连打招呼记录）；空集合原样返回。 */
    private fun dropPeople(current: WechatData, ids: Set<String>): WechatData {
        if (ids.isEmpty()) return current
        return current.copy(
            nearbyPeople = current.nearbyPeople.filterNot { it.id in ids },
            greetingChats = current.greetingChats.filterNot { it.personId in ids },
        )
    }

    /** 解析草稿 → 陌生人的朋友圈帖（V2 §7：contactId 留空、no 本地序号、时间按微信时间往前推）。 */
    private fun personMoments(draft: WechatNearbyGenerator.Draft, now: Long): List<app.tellev.core.wechat.WxMomentPost> =
        draft.moments.mapIndexed { index, m ->
            app.tellev.core.wechat.WxMomentPost(
                id = "wxnp-" + UUID.randomUUID().toString().take(8),
                no = index + 1,
                contactId = "",
                text = m.text,
                images = if (m.imagePrompt.isBlank()) {
                    emptyList()
                } else {
                    listOf(app.tellev.core.wechat.WxMomentImage(id = "wxni-" + UUID.randomUUID().toString().take(8), prompt = m.imagePrompt))
                },
                createdAtMillis = (now - (m.hoursAgo.coerceAtLeast(0.0) * 3_600_000.0).toLong()).coerceAtMost(now),
                fromAi = true,
                location = m.location.takeIf { it.isNotBlank() },
            )
        }

    /** 朋友圈配图走现有管线（[WechatComms.generateMomentMedia]，不裁方）；没配生图就纯文字。 */
    private suspend fun generateMomentMediaFor(people: List<WxNearbyPerson>) {
        if (!runCatching { host.comms.imageGenerationReady() }.getOrDefault(false)) return
        val sessionId = host.sessionId.value ?: return
        var started = false
        for (person in people) {
            for (post in person.moments) {
                for (image in post.images) {
                    if (image.prompt.isBlank()) continue
                    runCatching {
                        host.comms.generateMomentMedia(sessionId, post.id, image.id) { started = true }
                    }
                }
            }
        }
        // generateMomentMedia 直接写文档不走 updatePhone：图开跑 / 落定后刷一次屏幕数据。
        if (started) host.updatePhone { it }
    }

    /** 附近池是否为空：没有「未互动且不持久」的本地人（都是熟面孔 / 已转正就再生成一批）。 */
    private fun localPoolEmpty(): Boolean {
        val data = host.data.value
        return data.nearbyPeople.none { it.region.isBlank() && !it.interacted && !it.persisted }
    }

    // ------------------------------------------------------------------
    // 世界书扫描（第 2 类）
    // ------------------------------------------------------------------

    /**
     * 逐本勾选的世界书扫描：缺该 book 的记录、或条目数变了（[force] 时无条件）才扫。
     * 结果写 `worldBookScans`，新发现的条目建成 WxNearbyPerson（source=worldbook，
     * 档案实时读条目、persisted=true——永不消失）。
     */
    private suspend fun rescanWorldBooks(force: Boolean) {
        val data = host.data.value
        val bookIds = selectedWorldBookIds(data)
        if (bookIds.isEmpty()) return
        val shared = host.sessionId.value?.let {
            runCatching { host.comms.sharedContext(it, data) }.getOrNull()
        }
        for (bookId in bookIds) {
            val book = runCatching { host.dataStore.readWorldBook(bookId) }.getOrNull() ?: continue
            if (!force && !WechatNearbyScan.needsRescan(data.worldBookScans[bookId], book)) continue
            val entries = book.entries.filter { it.content.isNotBlank() }
            val now = data.nowMillis
            if (entries.isEmpty()) {
                host.updatePhone {
                    it.copy(worldBookScans = it.worldBookScans + (bookId to WxWorldBookScan(bookId, book.entries.size, emptyList(), now)))
                }
                continue
            }
            val prompt = WechatNearbyScan.buildPrompt(
                bookName = book.name.ifBlank { bookId },
                entries = entries.map { entry ->
                    WechatNearbyScan.ScanEntry(
                        entryId = entry.id,
                        name = entry.comment.ifBlank { entry.keys.firstOrNull().orEmpty() },
                        content = shared?.expand(entry.content) ?: entry.content,
                    )
                },
            )
            val reply = host.comms.runModuleGeneration(prompt, WechatNearbyGenerator.USER_TURN)
            if (!reply.ok) {
                host.reportError(reply.error)
                return
            }
            val found = WechatNearbyScan.parseReply(reply.text, entries.map { it.id }.toSet())
            host.updatePhone { current ->
                val refs = found.map { WxWorldBookRef(bookId, it.entryId) }
                // 已存在同 entryId 的不重建（改名跟随条目，角色本体不重复）。
                val known = current.nearbyPeople
                    .filter { it.worldBookRef?.bookId == bookId }
                    .map { it.worldBookRef?.entryId }
                    .toSet()
                val newPeople = found
                    .filter { it.entryId !in known }
                    .map { scan ->
                        WxNearbyPerson(
                            id = newId(),
                            name = scan.name,
                            source = "worldbook",
                            worldBookRef = WxWorldBookRef(bookId, scan.entryId),
                            persisted = true,
                            moodSegment = "",
                            createdAtMillis = now,
                        )
                    }
                current.copy(
                    nearbyPeople = current.nearbyPeople + newPeople,
                    worldBookScans = current.worldBookScans + (bookId to WxWorldBookScan(bookId, book.entries.size, refs, now)),
                )
            }
        }
    }

    /** 旧存档里带「/深度」等世界书条目注释的名字（如「林芝夏/深度」）顺手恢复成人物本名。 */
    private suspend fun normalizeWorldBookNames() {
        val current = host.data.value
        val fixed = current.nearbyPeople.map { person ->
            if (person.worldBookRef == null) return@map person
            val cleaned = WechatNearbyScan.cleanCharacterName(person.name)
            if (cleaned.isNotBlank() && cleaned != person.name) person.copy(name = cleaned) else person
        }
        if (fixed != current.nearbyPeople) {
            host.updatePhone { it.copy(nearbyPeople = fixed) }
        }
    }

    /** 当前会话选中的世界书：有会话级设置就用它（与聊天 `forSession` 同口径），否则回落全局设置。 */
    private suspend fun selectedWorldBookIds(data: WechatData): List<String> =
        data.sessionSettings?.worldBookIds ?: host.settingsStore.load().worldBookIds

    // ------------------------------------------------------------------
    // 心情懒刷新（§4：4 段固定，一次调用全量不分批）
    // ------------------------------------------------------------------

    private suspend fun refreshMoods() {
        val data = host.data.value
        val sessionId = host.sessionId.value ?: return
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return
        }
        val segment = WechatTimeFormat.nearbySegmentKey(data.nowMillis)
        if (segment.isBlank() || data.nearbyRefreshedSegment == segment) return
        val settings = host.settingsStore.load()
        // 主动敲门频率来自设置（0~3，0 = 关闭）；读时钳进合法范围。
        val knockMax = WechatGreetingOps.clampKnocksPerSegment(settings.knockMaxPerSegment)
        val stale = WechatNearbyGenerator.stalePeople(data.nearbyPeople, segment)
        val map = data.map
        val ctx = runCatching {
            host.comms.collectModuleContext(sessionId, data, moduleTaskMaterials(WxModuleTaskKinds.MOOD_REFRESH))
        }.getOrDefault(app.tellev.core.wechat.WxModuleContext())
        val inputs = collectInputs(ctx)
        val shared = host.sessionId.value?.let { runCatching { host.comms.sharedContext(it, data) }.getOrNull() }
        // V2 §10.7：persona 改用 v2 档案文本（含隐藏层）；地点为空的人也进刷新名单。
        val prompt = WechatNearbyGenerator.buildMoodRefreshPrompt(
            inputs = inputs,
            stale = stale.map { person ->
                WechatNearbyGenerator.StalePerson(
                    id = person.id,
                    name = person.name,
                    persona = WechatGreetingOps.profileText(
                        person,
                    ).ifBlank { WechatNearbyGenerator.personaText(person, worldEntryContent(person.worldBookRef, shared)) },
                    placeName = person.placeName,
                    interacted = person.interacted,
                )
            },
            // 敲门一节（V2 §10.6 新稿；没有合格的人返回空串照常拼接）。
            extraSections = WechatNearbyKnock.promptSection(
                data, segment, data.nowMillis, knockMax,
                genderMode = settings.nearbyGenderMode,
                myPlaceName = inputs.myPlaceName,
            ),
            recentActions = WechatNearbyKnock.myRecentActions(data),
        )
        val reply = host.comms.runModuleTask(
            sessionId, data,
            WxModuleTask(
                kind = WxModuleTaskKinds.MOOD_REFRESH,
                instruction = prompt,
                userTurn = WechatNearbyGenerator.USER_TURN,
                context = ctx,
                validate = { WechatNearbyGenerator.hasMoodPayload(it) },
            ),
        )
        if (!reply.ok) {
            host.reportError(reply.error)
            return
        }
        val parsed = WechatNearbyGenerator.parseMoodRefresh(
            reply = reply.text,
            personIds = stale.map { it.id }.toSet(),
            validPlaceNames = map?.places.orEmpty().map { it.name }.toSet(),
            segment = segment,
        )
        // V2 §8.1：knocks 进心情刷新的 JSON（旧的「JSON 里夹 [敲门] 行」机制已移除）。
        val knockEvents = WechatNearbyKnock.parseKnockEvents(reply.text, host.data.value)
        host.updatePhone { current ->
            var updated = WechatNearbyGenerator.applyMoodRefresh(
                current, parsed.updates, parsed.events, segment, nowMillis = current.nowMillis,
            )
            updated = WechatGreetingOps.applyKnockEvents(updated, knockEvents, segment, current.nowMillis, knockMax)
            updated
        }
        // 追加的朋友圈可能带配图提示词：补图走现有管线。
        generateMomentMediaFor(host.data.value.nearbyPeople)
    }

    // ------------------------------------------------------------------
    // 头像（§3：配置了引擎就后台批量出，没配置 UI 用首字占位）
    // ------------------------------------------------------------------

    private suspend fun generateAvatars(people: List<WxNearbyPerson>) {
        if (!runCatching { host.comms.imageGenerationReady() }.getOrDefault(false)) return
        val sessionId = host.sessionId.value ?: return
        for (person in people) {
            val prompt = person.avatarPrompt
            if (prompt.isBlank()) continue
            runCatching { host.comms.generateAvatarImage(sessionId, person.id, prompt) }
                .onSuccess { result ->
                    host.updatePhone { current ->
                        current.copy(
                            nearbyPeople = current.nearbyPeople.map {
                                if (it.id == person.id) it.copy(avatarPath = result.avatarPath) else it
                            },
                        )
                    }
                }
                // 单人失败跳过，不中断整批（§3：没配引擎 / 出不了图就用首字占位）。
                .onFailure { host.reportError(it.message) }
        }
    }

    // ------------------------------------------------------------------
    // 输入材料收集
    // ------------------------------------------------------------------

    /** 生成 / 刷新共用的背景材料：走 runModuleTask 采到的模块材料（会话世界书设置 / 宏展开 / 正文过滤同聊天）。 */
    private suspend fun collectInputs(ctx: app.tellev.core.wechat.WxModuleContext): WechatNearbyGenerator.Inputs {
        val data = host.data.value
        val map = data.map
        val myPlace = map?.places?.firstOrNull { it.name == map.myPlace }
        return WechatNearbyGenerator.Inputs(
            worldBackground = ctx.character.trim(),
            worldBookText = ctx.worldBook.trim(),
            storySummary = ctx.story.trim(),
            placeDigest = localPlaces(map).joinToString("\n") { it.name },
            myIdentity = buildString {
                if (ctx.me.isNotBlank()) append(ctx.me)
            }.trim().ifBlank {
                data.userInfo.nickname
            },
            myPlaceName = myPlace?.displayName.orEmpty().ifBlank { map?.myFogRegion.orEmpty() },
            segmentKey = WechatTimeFormat.nearbySegmentKey(data.nowMillis),
        )
    }

    private fun localPlaces(map: app.tellev.core.wechat.WxMapData?) =
        map?.places.orEmpty().filter { it.region.isBlank() }

    private suspend fun worldEntryContent(ref: WxWorldBookRef?, shared: app.tellev.core.wechat.WxSharedContext?): String? {
        if (ref == null || ref.bookId.isBlank() || ref.entryId.isBlank()) return null
        return runCatching {
            host.dataStore.readWorldBook(ref.bookId).entries.firstOrNull { it.id == ref.entryId }?.content
        }.getOrNull()?.let { content -> shared?.expand(content) ?: content }
    }

    // ------------------------------------------------------------------
    // 骨架
    // ------------------------------------------------------------------

    private fun requireSession(): Boolean {
        if (host.sessionId.value.isNullOrBlank()) {
            host.reportError(UiStrings.get(S.wx_nearby_error_no_session))
            return false
        }
        return true
    }

    /** busy 串行闸：进行中再来一次直接忽略（附近页的换一批 / 创建按钮防连点）。 */
    private fun launchBusy(block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        host.scope.launch {
            try {
                block()
            } catch (error: Exception) {
                host.reportError(error.message)
            } finally {
                _busy.value = false
            }
        }
    }

    private fun newId(): String = "wxn-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}"
}
