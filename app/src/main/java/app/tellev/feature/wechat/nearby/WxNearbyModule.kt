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
        rescanWorldBooks(force = false)
        if (localPoolEmpty()) {
            generateBatch(WechatNearbyGenerator.FIRST_BATCH_MIN..WechatNearbyGenerator.FIRST_BATCH_MAX)
        }
        refreshMoods()
    }

    /** 换一批：未互动者刷掉，按世界观 + 当前地点 + 最近剧情临时生成 4~6 人。 */
    fun refreshBatch() = launchBusy {
        if (!requireSession()) return@launchBusy
        val data = host.data.value
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return@launchBusy
        }
        host.updatePhone { current -> dropStrangers(current) }
        generateBatch(WechatNearbyGenerator.REFRESH_MIN..WechatNearbyGenerator.REFRESH_MAX)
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
        generateBatch(count.coerceIn(1, WechatNearbyGenerator.USER_CREATE_MAX)..count.coerceIn(1, WechatNearbyGenerator.USER_CREATE_MAX), directive = prompt, persisted = true)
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
            host.updatePhone { current ->
                current.copy(
                    nearbyPeople = current.nearbyPeople.filterNot { it.id == personId },
                    greetingChats = current.greetingChats.filterNot { it.personId == personId },
                )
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
    // 批量生成
    // ------------------------------------------------------------------

    /**
     * 生成一批附近的人并落盘，随后按需补头像。
     * [range] 随机取人数；[persisted] = 第 3 类（创建即持久，换一批不刷）；
     * [directive] = 用户点题（仅第 3 类）。
     */
    private suspend fun generateBatch(range: IntRange, directive: String = "", persisted: Boolean = false) {
        val data = host.data.value
        val map = data.map ?: run {
            host.reportError(UiStrings.get(S.wx_nearby_error_no_map))
            return
        }
        val inputs = collectInputs()
        val segment = WechatTimeFormat.nearbySegmentKey(data.nowMillis)
        val existingNames = data.contacts.map { it.displayName() } + data.nearbyPeople.map { it.name }
        val prompt = WechatNearbyGenerator.buildBatchPrompt(
            inputs = inputs,
            count = range.random(),
            existingNames = existingNames.toSet(),
            placeNames = localPlaces(map).associate { it.id to it.displayName },
            directive = directive,
        )
        val reply = host.comms.runModuleGeneration(prompt, WechatNearbyGenerator.USER_TURN)
        if (!reply.ok) {
            host.reportError(reply.error)
            return
        }
        val parsed = WechatNearbyGenerator.parsePeople(
            reply = reply.text,
            existingNames = existingNames.toSet(),
            validPlaceIds = localPlaces(map).map { it.id }.toSet(),
            validRegions = map.fogRegions.map { it.name }.toSet(),
            // 只有第 3 类可以指定进远方雾团（第 1 类只出在本地主城，§3）。
            allowRegion = persisted,
        )
        if (parsed.people.isEmpty()) {
            host.reportError(UiStrings.get(S.wx_nearby_error_parse))
            return
        }
        val now = data.nowMillis
        val people = parsed.people.map { draft ->
            WxNearbyPerson(
                id = newId(),
                name = draft.name,
                source = if (persisted) "user" else "generated",
                region = draft.region,
                placeId = draft.placeId,
                profile = draft.profile,
                avatarPrompt = draft.avatarPrompt,
                mood = draft.mood,
                statusText = draft.statusText,
                recentNotes = draft.recentNotes,
                persisted = persisted,
                moodSegment = segment,
                createdAtMillis = now,
            )
        }
        host.updatePhone { it.copy(nearbyPeople = it.nearbyPeople + people) }
        generateAvatars(people)
    }

    /** 附近池是否为空：没有「未互动且不持久」的本地人（都是熟面孔 / 已转正就再生成一批）。 */
    private fun localPoolEmpty(): Boolean {
        val data = host.data.value
        return data.nearbyPeople.none { it.region.isBlank() && !it.interacted && !it.persisted }
    }

    /** 换一批时刷掉的人：本地、未互动且不持久（第 1 类陌生人）。 */
    private fun dropStrangers(current: WechatData): WechatData {
        val dropped = current.nearbyPeople
            .filter { it.region.isBlank() && !it.interacted && !it.persisted }
            .map { it.id }
            .toSet()
        if (dropped.isEmpty()) return current
        return current.copy(
            nearbyPeople = current.nearbyPeople.filterNot { it.id in dropped },
            greetingChats = current.greetingChats.filterNot { it.personId in dropped },
        )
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
                        content = entry.content,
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

    /** 全局勾选与会话覆盖的世界书 id 合并去重（勾选 UI 的两处来源）。 */
    private suspend fun selectedWorldBookIds(data: WechatData): List<String> =
        (host.settingsStore.load().worldBookIds + (data.sessionSettings?.worldBookIds ?: emptyList())).distinct()

    // ------------------------------------------------------------------
    // 心情懒刷新（§4：4 段固定，一次调用全量不分批）
    // ------------------------------------------------------------------

    private suspend fun refreshMoods() {
        val data = host.data.value
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_nearby_error_time))
            return
        }
        val segment = WechatTimeFormat.nearbySegmentKey(data.nowMillis)
        if (segment.isBlank() || data.nearbyRefreshedSegment == segment) return
        // 主动敲门频率来自设置（0~3，0 = 关闭）；读时钳进合法范围。
        val knockMax = WechatGreetingOps.clampKnocksPerSegment(host.settingsStore.load().knockMaxPerSegment)
        val stale = WechatNearbyGenerator.stalePeople(data.nearbyPeople, segment)
        val map = data.map
        val inputs = collectInputs()
        val prompt = WechatNearbyGenerator.buildMoodRefreshPrompt(
            inputs = inputs,
            stale = stale.map { person ->
                WechatNearbyGenerator.StalePerson(
                    id = person.id,
                    name = person.name,
                    persona = WechatNearbyGenerator.personaText(person, worldEntryContent(person.worldBookRef)),
                    placeName = map?.places?.firstOrNull { it.id == person.placeId }?.displayName.orEmpty(),
                    interacted = person.interacted,
                )
            },
            // 敲门一节（M5 填；桩返回空串照常拼接——一次调用做三件事的第三件）。
            extraSections = WechatNearbyKnock.promptSection(data, segment, data.nowMillis, knockMax),
        )
        val reply = host.comms.runModuleGeneration(prompt, WechatNearbyGenerator.USER_TURN)
        if (!reply.ok) {
            host.reportError(reply.error)
            return
        }
        val parsed = WechatNearbyGenerator.parseMoodRefresh(
            reply = reply.text,
            personIds = stale.map { it.id }.toSet(),
            validPlaceIds = map?.places.orEmpty().map { it.id }.toSet(),
            segment = segment,
        )
        val knockEvents = WechatNearbyKnock.parseEvents(reply.text, host.data.value)
        host.updatePhone { current ->
            var updated = WechatNearbyGenerator.applyMoodRefresh(current, parsed.updates, parsed.events, segment)
            updated = WechatGreetingOps.applyKnockEvents(updated, knockEvents, segment, current.nowMillis, knockMax)
            updated
        }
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

    /** 生成 / 刷新共用的背景材料：角色卡 + 勾选世界书、最近剧情、地点词典、我的身份。 */
    private suspend fun collectInputs(): WechatNearbyGenerator.Inputs {
        val data = host.data.value
        val sessionId = host.sessionId.value
        val map = data.map

        // 角色卡背景（贴合故事的那张卡）。
        var world = ""
        runCatching {
            val session = sessionId?.let { host.dataStore.readChatSession(it) }
            val card = session?.characterId?.let { id -> runCatching { host.dataStore.readCharacter(id) }.getOrNull() }
            if (card != null) {
                world += "主角设定角色：${card.name}\n"
                if (card.description.isNotBlank()) world += card.description.take(600) + "\n"
                if (card.scenario.isNotBlank()) world += "场景：" + card.scenario.take(200) + "\n"
            }
        }

        // 勾选世界书的条目背景（截断，识别「世界观里有什么人」够用）。
        var budget = 4000
        for (bookId in selectedWorldBookIds(data).take(4)) {
            val book = runCatching { host.dataStore.readWorldBook(bookId) }.getOrNull() ?: continue
            for (entry in book.entries) {
                if (budget <= 0) break
                if (entry.content.isBlank()) continue
                world += "- " + entry.content.take(WechatNearbyGenerator.WORLD_ENTRY_CHARS) + "\n"
                budget -= WechatNearbyGenerator.WORLD_ENTRY_CHARS
            }
            if (budget <= 0) break
        }

        // 最近剧情摘要（正文楼层；预设 squash 时这层内容也已折好，读到的就是现成正文）。
        val story = sessionId?.let { id ->
            runCatching {
                val settings = host.settingsStore.load()
                val session = host.dataStore.readChatSession(id)
                WechatPromptKit.storyLines(
                    session.messages,
                    settings.storyContextFloors,
                    settings.storyContextFilter,
                    WechatPromptKit.parseStoryFilterTags(settings.storyContextFilterTags),
                ).joinToString("\n")
            }.getOrDefault("")
        }.orEmpty()

        val myPlace = map?.places?.firstOrNull { it.id == map.myPlaceId }
        return WechatNearbyGenerator.Inputs(
            worldBackground = world.trim(),
            storySummary = story.take(WechatNearbyGenerator.STORY_CHARS),
            placeDigest = localPlaces(map).joinToString("\n") { place ->
                val desc = place.description.takeIf { it.isNotBlank() }?.let { " ${it.take(40)}" }.orEmpty()
                "- ${place.id}：${place.displayName}（${place.type}）$desc"
            },
            myIdentity = buildString {
                if (data.userInfo.nickname.isNotBlank()) append(data.userInfo.nickname)
                if (data.userInfo.description.isNotBlank()) append("\n").append(data.userInfo.description)
            }.trim(),
            myPlaceName = myPlace?.displayName.orEmpty().ifBlank { map?.myFogRegion.orEmpty() },
            segmentKey = WechatTimeFormat.nearbySegmentKey(data.nowMillis),
        )
    }

    private fun localPlaces(map: app.tellev.core.wechat.WxMapData?) =
        map?.places.orEmpty().filter { it.region.isBlank() }

    private suspend fun worldEntryContent(ref: WxWorldBookRef?): String? {
        if (ref == null || ref.bookId.isBlank() || ref.entryId.isBlank()) return null
        return runCatching {
            host.dataStore.readWorldBook(ref.bookId).entries.firstOrNull { it.id == ref.entryId }?.content
        }.getOrNull()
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
