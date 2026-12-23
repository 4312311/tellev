package app.tellev.feature.wechat.nearby

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.wechat.WechatGreetingOps
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WechatNearbyGenerator
import app.tellev.core.wechat.WechatNearbyScan
import app.tellev.core.wechat.WechatNearbyKnock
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
 * 附近的人模块状态与动作宿主（V3 docs/WECHAT_NEARBY_V3_DESIGN.md）。
 * 页面零自动刷新，一切由用户手动触发：
 *  - [openNearby] 只做本地数据整理 + 世界书指纹比对（[worldbookDirty] 让按钮闪烁），不发请求；
 *  - 「刷新随机陌生人」= 先强制全量刷老人心情（秒上屏）→ 再生成一批新人（含内嵌敲门）→ 成功才删人加人；
 *  - 「刷新世界书陌生人」= 按视野（全量 / 关键词）扫描，协议是「更新已有 + 新增新增」；
 *  - 首次空池只发一次生成请求（新人 + 心情 + 朋友圈 + 敲门一次全齐）。
 * AI 调用走 [WxModuleHost.comms] 的 `runModuleTask`；提示词与解析都在 core/wechat 的纯函数里。
 */
/** 确认层里「全部保留」时自动打的标签（V2 §9.3：规则只有一条——有标签就不刷）。 */
internal const val WX_NEARBY_KEEP_TAG = "保留"

/** 确认层可列的人（V2 §9.3）：本地、非世界书角色、非用户创建、未转正。 */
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

    /** 刷新 / 生成中的 busy 态（附近页两个按钮共用；生成中禁重复触发）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** 世界书视野变了（指纹与上次扫描记录对不上）：按钮②闪烁，提醒用户可刷（V3 §3.2）。 */
    private val _worldbookDirty = MutableStateFlow(false)
    val worldbookDirty: StateFlow<Boolean> = _worldbookDirty

    // ------------------------------------------------------------------
    // 对外动作（UI 按这些签名绑定）
    // ------------------------------------------------------------------

    /**
     * 进附近的人页（V3 §1.1）：只做本地数据整理（名字清洗、世界书指纹比对），
     * **不**自动重扫 / 自动首批 / 自动心情刷新——一切由用户点按钮触发。
     */
    fun openNearby() {
        host.scope.launch {
            if (host.sessionId.value.isNullOrBlank()) return@launch
            runCatching { normalizeWorldBookNames() }
            refreshWorldbookDirty()
        }
    }

    /**
     * 首次空池生成（V3 §1.4）：只发**一次**生成请求——新人（含初始心情、朋友圈、内嵌敲门）
     * 一次全齐，不弹确认层。失败报错、页面保持空态。
     */
    fun firstBatch() = launchBusy {
        if (!requireSession()) return@launchBusy
        val data = host.data.value
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return@launchBusy
        }
        val generated = generateBatch(
            WechatNearbyGenerator.FIRST_BATCH_MIN..WechatNearbyGenerator.FIRST_BATCH_MAX,
            includeKnocks = true,
        ) ?: return@launchBusy
        appendPeople(generated.people)
        applyNewKnocks(generated.knocks)
    }

    /**
     * 「刷新随机陌生人」（V3 §1.2 / §2.3）：[dropIds] = 确认层里勾「刷掉」的人；
     * [autoTagIds] = 被取消勾选、原本既没互动又没标签的人（自动打 [WX_NEARBY_KEEP_TAG]）。
     * 严格串行、分步落库：
     *  ① 心情刷新（老人：心情 / 近况 / 敲门 / 朋友圈追加，**忽略刷新段强制全量**）→ 返回即上屏；
     *  ② 批量生成（新人 + 内嵌敲门）→ 成功后才删勾掉的人（连打招呼记录）、打保留标签、加新人。
     * 心情刷新失败 → 整轮中止（什么都不动）；生成失败 → 已上屏的心情保留，不删不加（V2 §9.4 规则不变）。
     */
    fun refreshRandom(dropIds: Set<String> = emptySet(), autoTagIds: Set<String> = emptySet()) = launchBusy {
        if (!requireSession()) return@launchBusy
        val data = host.data.value
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return@launchBusy
        }
        // 地图没初始化就不必先花一次心情刷新调用：直接报错（生成阶段本来也缺地图）。
        if (data.map == null) {
            host.reportError(UiStrings.get(S.wx_nearby_error_no_map))
            return@launchBusy
        }
        val moodOk = refreshMoods(force = true)
        if (!moodOk) return@launchBusy
        val segment = WechatTimeFormat.nearbySegmentKey(host.data.value.nowMillis)
        val generated = generateBatch(
            WechatNearbyGenerator.REFRESH_MIN..WechatNearbyGenerator.REFRESH_MAX,
            includeKnocks = true,
        ) ?: return@launchBusy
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
            next.copy(nearbyPeople = next.nearbyPeople + generated.people)
        }
        applyNewKnocks(generated.knocks, segment)
        generateAvatars(generated.people)
        generateMomentMediaFor(generated.people)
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
        val generated = generateBatch(clamped..clamped, directive = prompt, persisted = true)
            ?: return@launchBusy
        appendPeople(generated.people)
        refreshMoods(force = false)
    }

    /**
     * 「刷新世界书陌生人」（V3 §1.3 / §3）：按视野扫描，协议 = 更新已有 + 新增新增。
     * 点过之后无论结果如何闪烁都清除（是否扫成由失败提示告知）。
     */
    fun refreshWorldbooks() = launchBusy {
        if (!requireSession()) return@launchBusy
        if (!host.data.value.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return@launchBusy
        }
        try {
            scanWorldBooks()
        } finally {
            _worldbookDirty.value = false
        }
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

    /** 一次批量生成的结果：新人 + 已对回本批新人 id 的敲门事件（V3 §2.2①）。 */
    private data class GeneratedBatch(
        val people: List<WxNearbyPerson>,
        val knocks: List<WechatNearbyKnock.KnockEvent> = emptyList(),
    )

    /**
     * 生成一批附近的人（V2 §10.5 协议 + V3 §2.2 的 knocks / 同一地点已有谁），
     * **不写档**——调用方决定何时落。返回 null = 请求失败 / 解析为空（调用方报错后什么都不动）。
     * [range] 随机取人数；[persisted] = 第 3 类（创建即持久，换一批不刷）；
     * [directive] = 用户点题（仅第 3 类）；[includeKnocks] = 本批新人可内嵌敲门（首次 / 换一批）。
     */
    private suspend fun generateBatch(
        range: IntRange,
        directive: String = "",
        persisted: Boolean = false,
        includeKnocks: Boolean = false,
    ): GeneratedBatch? {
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
        // V3 §2.2③：同一地点已有谁（本地人的地点 → 名字）。
        val occupants = data.nearbyPeople
            .filter { it.region.isBlank() && it.placeName.isNotBlank() }
            .groupBy({ it.placeName }, { it.name })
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
            occupants = occupants,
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
        // V3 §2.2①：本批新人里的敲门（按 name 对回本批新人、上限 2、无打分门槛）。
        val knocks = if (includeKnocks) {
            WechatNearbyKnock.bindBatchKnocks(WechatNearbyKnock.parseKnockEvents(reply.text), people)
        } else {
            emptyList()
        }
        return GeneratedBatch(people, knocks)
    }

    /** 生成结果落盘 + 按需补头像与朋友圈配图（首推 / 用户创建共用）。 */
    private suspend fun appendPeople(people: List<WxNearbyPerson>) {
        host.updatePhone { it.copy(nearbyPeople = it.nearbyPeople + people) }
        generateAvatars(people)
        generateMomentMediaFor(people)
    }

    /** 本批新人敲门落档（V3 §2.2①：复用心情刷新同一套纯函数，上限 2）。 */
    private suspend fun applyNewKnocks(events: List<WechatNearbyKnock.KnockEvent>, segment: String = "") {
        if (events.isEmpty()) return
        val seg = segment.ifBlank { WechatTimeFormat.nearbySegmentKey(host.data.value.nowMillis) }
        host.updatePhone { current ->
            WechatGreetingOps.applyKnockEvents(
                current, events, seg, current.nowMillis,
                maxPerSegment = WechatNearbyKnock.MAX_BATCH_KNOCKS,
            )
        }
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
                    listOf(
                        app.tellev.core.wechat.WxMomentImage(
                            id = "wxni-" + UUID.randomUUID().toString().take(8),
                            prompt = m.imagePrompt,
                            declare = m.declare,
                        ),
                    )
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

    // ------------------------------------------------------------------
    // 世界书扫描（第 2 类）
    // ------------------------------------------------------------------

    /** 视野是否与上次扫描的指纹对不上（V3 §3.2）：只读本地，不发请求。 */
    private suspend fun refreshWorldbookDirty() {
        val data = host.data.value
        val sessionId = host.sessionId.value
        if (sessionId.isNullOrBlank()) {
            _worldbookDirty.value = false
            return
        }
        val views = runCatching { host.comms.worldBookView(sessionId, data) }.getOrNull().orEmpty()
        _worldbookDirty.value = views.any { (bookId, entries) ->
            WechatNearbyScan.fingerprint(entries.map { it.id }) != data.worldBookScans[bookId]?.fingerprint
        }
    }

    /**
     * 逐本勾选的世界书扫描（V3 §3）：视野跟随微信世界书模式（全量 / 关键词），协议「更新已有 +
     * 新增新增」。按 entryId upsert：已存在的更新 v2 档案 / 头像提示词 / 性别 / 朋友圈（保留
     * 互动、心情、敲门原因、标签等运行时字段）；removed 且在本档的删除（连打招呼记录）。
     */
    private suspend fun scanWorldBooks() {
        val data = host.data.value
        val sessionId = host.sessionId.value ?: return
        val views = runCatching { host.comms.worldBookView(sessionId, data) }.getOrNull()
        if (views.isNullOrEmpty()) {
            host.reportError(UiStrings.get(S.wx_nearby_error_no_worlds))
            return
        }
        val shared = runCatching { host.comms.sharedContext(sessionId, data) }.getOrNull()
        // 本轮实际落档的变更数（新增 / 更新 / 删除）；全程为零就提示「没发现角色」。
        var changed = 0
        val excluded = excludedNames(data, shared?.characterName.orEmpty())
        for ((bookId, entries) in views) {
            val book = runCatching { host.dataStore.readWorldBook(bookId) }.getOrNull() ?: continue
            val scanEntries = entries.map { entry ->
                WechatNearbyScan.ScanEntry(
                    entryId = entry.id,
                    name = entry.comment.ifBlank { entry.keys.firstOrNull().orEmpty() },
                    content = shared?.expand(entry.content) ?: entry.content,
                )
            }
            val known = host.data.value.nearbyPeople
                .filter { it.worldBookRef?.bookId == bookId }
                .mapNotNull { person ->
                    person.worldBookRef?.entryId?.takeIf { it.isNotBlank() }?.let {
                        WechatNearbyScan.KnownCharacter(it, person.name)
                    }
                }
            val prompt = WechatNearbyScan.buildPrompt(
                bookName = book.name.ifBlank { bookId },
                entries = scanEntries,
                known = known,
            )
            val reply = host.comms.runModuleTask(
                sessionId, host.data.value,
                WxModuleTask(
                    kind = WxModuleTaskKinds.BOOK_SCAN,
                    instruction = prompt,
                    userTurn = WechatNearbyGenerator.USER_TURN,
                    validate = { WechatNearbyGenerator.hasScanPayload(it) },
                ),
            )
            if (!reply.ok) {
                host.reportError(reply.error)
                return
            }
            val result = WechatNearbyScan.parseReply(
                reply = reply.text,
                validEntryIds = entries.map { it.id }.toSet(),
                excludedNames = excluded,
            )
            val now = host.data.value.nowMillis
            val refreshed = mutableListOf<WxNearbyPerson>()
            val created = mutableListOf<WxNearbyPerson>()
            host.updatePhone { current ->
                val existing = current.nearbyPeople
                    .filter { it.worldBookRef?.bookId == bookId }
                    .associateBy { it.worldBookRef?.entryId.orEmpty() }
                var list = current.nearbyPeople
                for (scan in result.characters) {
                    // 同名条目跨书去重（V3 §3.3）：已有另一条目的世界书角色同名 → 不再建第二个。
                    val sameNameElsewhere = current.nearbyPeople.any { other ->
                        other.worldBookRef != null &&
                            normalizePersonName(other.name) == normalizePersonName(scan.name) &&
                            !(other.worldBookRef.bookId == bookId && other.worldBookRef.entryId == scan.entryId)
                    }
                    if (sameNameElsewhere) continue
                    val old = existing[scan.entryId]
                    if (old != null) {
                        // 更新档案 / 头像提示词 / 性别 / 朋友圈；运行时字段（互动 / 心情 / 敲门原因 /
                        // 标签 / 印象 / 转正位）原样保留（V3 §3.3）。
                        val updated = old.copy(
                            name = scan.name,
                            gender = scan.draft.gender.ifBlank { old.gender },
                            profile = scan.draft.profile,
                            shade = scan.draft.shade,
                            avatarPrompt = scan.draft.avatarPrompt.ifBlank { old.avatarPrompt },
                            moments = personMoments(scan.draft, now),
                        )
                        refreshed += updated
                        changed++
                        list = list.map { if (it.id == old.id) updated else it }
                    } else {
                        val person = WxNearbyPerson(
                            id = newId(),
                            name = scan.name,
                            gender = scan.draft.gender,
                            source = "worldbook",
                            worldBookRef = WxWorldBookRef(bookId, scan.entryId),
                            profile = scan.draft.profile,
                            shade = scan.draft.shade,
                            avatarPrompt = scan.draft.avatarPrompt,
                            statusText = scan.draft.statusText,
                            moments = personMoments(scan.draft, now),
                            persisted = true,
                            moodSegment = "",
                            createdAtMillis = now,
                        )
                        created += person
                        changed++
                        list = list + person
                    }
                }
                val removedEntryIds = result.removed.toSet()
                val removedIds = current.nearbyPeople
                    .filter { it.worldBookRef?.bookId == bookId && it.worldBookRef?.entryId in removedEntryIds }
                    .map { it.id }
                    .toSet()
                if (removedIds.isNotEmpty()) {
                    changed += removedIds.size
                    list = list.filterNot { it.id in removedIds }
                }
                current.copy(
                    nearbyPeople = list,
                    greetingChats = current.greetingChats.filterNot { it.personId in removedIds },
                    worldBookScans = current.worldBookScans + (
                        bookId to WxWorldBookScan(
                            bookId = bookId,
                            entryCount = book.entries.size,
                            characterRefs = result.characters.map { WxWorldBookRef(bookId, it.entryId) },
                            scannedAtMillis = now,
                            fingerprint = WechatNearbyScan.fingerprint(entries.map { it.id }),
                        )
                        ),
                )
            }
            generateAvatars(refreshed.filter { it.avatarPath == null && it.avatarPrompt.isNotBlank() } + created)
            generateMomentMediaFor(created)
        }
        // 视野里有条目但一个角色都没扫出来：给一条反馈（此前是完全静默，用户以为按钮没反应）。
        if (changed == 0) host.reportError(UiStrings.get(S.wx_nearby_scan_empty))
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

    /**
     * 扫描排除名单（V3 §3.3）：用户昵称 / 正文主角 / 现有联系人显示名——这些条目不是附近的人。
     * 挂世界书引用的联系人（即已转正的世界书角色本人）除外：它的条目要继续走 upsert 更新档案，
     * 否则一转正就再也扫不到这个角色。
     */
    private fun excludedNames(data: WechatData, characterName: String): Set<String> = buildSet {
        data.userInfo.nickname.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
        characterName.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
        data.contacts.forEach { contact ->
            if (contact.worldBookRef == null) {
                contact.displayName().trim().takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
    }

    // ------------------------------------------------------------------
    // 心情刷新（V3 §2.1：手动触发 = 强制重刷，忽略刷新段；转正者排除）
    // ------------------------------------------------------------------

    /**
     * 心情刷新（老人：心情 / 近况 / 敲门 / 朋友圈追加）。[force] = 忽略同段比对、强制全量重刷
     * （V3 §2.1：每次点击都真调 AI）。返回 false = 请求失败（调用方据此中止整轮）。
     */
    private suspend fun refreshMoods(force: Boolean = false): Boolean {
        val data = host.data.value
        val sessionId = host.sessionId.value ?: return false
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return false
        }
        val segment = WechatTimeFormat.nearbySegmentKey(data.nowMillis)
        if (segment.isBlank()) return false
        if (!force && data.nearbyRefreshedSegment == segment) return true
        // 转正者退出心情刷新（V3 §4）；强制重刷 = 全量本地人，不只看刷新段。
        val stale = if (force) {
            data.nearbyPeople.filter { it.region.isBlank() && it.promotedContactId == null }
        } else {
            WechatNearbyGenerator.stalePeople(data.nearbyPeople, segment)
        }
        if (stale.isEmpty()) return true
        val settings = host.settingsStore.load()
        // 主动敲门频率来自设置（0~3，0 = 关闭）；读时钳进合法范围（老人敲门规则不变）。
        val knockMax = WechatGreetingOps.clampKnocksPerSegment(settings.knockMaxPerSegment)
        val map = data.map
        val ctx = runCatching {
            host.comms.collectModuleContext(sessionId, data, moduleTaskMaterials(WxModuleTaskKinds.MOOD_REFRESH))
        }.getOrDefault(app.tellev.core.wechat.WxModuleContext())
        val inputs = collectInputs(ctx)
        // V3 §3.4：世界书角色不再实时读条目做 persona，统一走结构化档案（与随机生成同一路径）。
        val prompt = WechatNearbyGenerator.buildMoodRefreshPrompt(
            inputs = inputs,
            stale = stale.map { person ->
                WechatNearbyGenerator.StalePerson(
                    id = person.id,
                    name = person.name,
                    persona = WechatGreetingOps.profileText(person),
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
            return false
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
        return true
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
            userName = data.userInfo.nickname,
            myPlaceName = myPlace?.displayName.orEmpty().ifBlank { map?.myFogRegion.orEmpty() },
            segmentKey = WechatTimeFormat.nearbySegmentKey(data.nowMillis),
        )
    }

    private fun localPlaces(map: app.tellev.core.wechat.WxMapData?) =
        map?.places.orEmpty().filter { it.region.isBlank() }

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

    /** busy 串行闸：进行中再来一次直接忽略（附近页两个按钮共用、生成中禁重复触发）。 */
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

    private fun normalizePersonName(name: String): String = name.trim().replace(Regex("\\s+"), "")

    private fun newId(): String = "wxn-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}"
}