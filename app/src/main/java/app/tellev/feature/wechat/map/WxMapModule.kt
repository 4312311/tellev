package app.tellev.feature.wechat.map

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.model.ChatMessage
import app.tellev.core.model.WorldBookEntry
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxMapValidation
import app.tellev.core.wechat.map.WxMapEngine
import app.tellev.core.wechat.map.WxMapEngineReal
import app.tellev.core.wechat.map.WxMapGenerator
import app.tellev.feature.wechat.WxModuleHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 地图模块状态与动作宿主（M1 实现体；设计纪要 §1 / §14 / §17.2）。
 * 负责：首次初始化（AI）、反馈重生成的 prompt 与解析、坐标校验调度、改名（编辑模型只留改名）。
 * 引擎只经 [WxMapEngine] 接口调用（M3 不感知实现）；AI 调用一律走 [WxModuleHost.comms] 的
 * `runModuleGeneration`。地图 id = sessionId（底图随机种子来源，同会话同图稳定）。
 */
internal class WxMapModule(private val host: WxModuleHost) {

    /** 地图引擎（UI 经此取用，不自己 new）。 */
    internal val engine: WxMapEngine = WxMapEngineReal()

    /** 初始化中 / 重生成中的 busy 态（驱动地图页 loading 与按钮禁用）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** 最近一次校验结果透传（UI 弹「重新生成」层用；存档里也有一份 lastValidation）。 */
    private val _lastValidationText = MutableStateFlow<String?>(null)
    val lastValidationText: StateFlow<String?> = _lastValidationText

    // ------------------------------------------------------------------
    // 初始化
    // ------------------------------------------------------------------

    /** 首次初始化：data.map == null 时调一次 AI 生成世界 / 地点词典并落档；失败回落保底模板。 */
    fun initializeMap() {
        if (_busy.value) return
        val sessionId = host.sessionId.value
        val snapshot = host.data.value
        if (snapshot.map != null) return
        if (sessionId == null || !snapshot.timeSynced) {
            host.reportError(UiStrings.get(S.wx_map_need_story_time))
            return
        }
        _busy.value = true
        host.scope.launch {
            try {
                val input = collectInitInput(sessionId, snapshot)
                val result = host.comms.runModuleGeneration(
                    WxMapGenerator.SYSTEM_PROMPT,
                    WxMapGenerator.buildInitPrompt(input),
                )
                val parsed = if (result.ok) {
                    WxMapGenerator.parseInitReply(result.text, sessionId, snapshot.nowMillis)
                } else {
                    null
                }
                if (parsed == null || parsed.places.isEmpty()) {
                    // 无 provider / 解析失败 / AI 失败 → 报错 + 保底模板（§14.2：兜底只作保底）。
                    host.reportError(
                        UiStrings.get(
                            S.wx_map_init_failed,
                            result.error ?: UiStrings.get(S.wx_map_init_invalid),
                        ),
                    )
                    saveFallbackMap(sessionId, snapshot.nowMillis)
                    return@launch
                }
                val validation = engine.validate(parsed)
                val saved = host.updatePhone {
                    it.copy(map = parsed.copy(id = sessionId, lastValidation = validation))
                }
                if (saved) publishValidation(parsed, validation)
            } finally {
                _busy.value = false
            }
        }
    }

    // ------------------------------------------------------------------
    // 反馈重生成
    // ------------------------------------------------------------------

    /** 反馈重生成：把用户描述的问题交给 AI 重生成对应部分；用户改过的 manualName 保留。 */
    fun regenerateWithFeedback(userText: String) {
        if (_busy.value) return
        if (userText.isBlank()) return
        val snapshot = host.data.value
        val current = snapshot.map
        if (current == null) {
            initializeMap()
            return
        }
        _busy.value = true
        host.scope.launch {
            try {
                val result = host.comms.runModuleGeneration(
                    WxMapGenerator.SYSTEM_PROMPT,
                    WxMapGenerator.buildFeedbackPrompt(WxMapGenerator.mapToJson(current), userText),
                )
                val parsed = if (result.ok) {
                    WxMapGenerator.parseFeedbackReply(result.text, current, snapshot.nowMillis)
                } else {
                    null
                }
                if (parsed == null || parsed.places.isEmpty()) {
                    host.reportError(
                        UiStrings.get(
                            S.wx_map_regen_failed,
                            result.error ?: UiStrings.get(S.wx_map_feedback_invalid),
                        ),
                    )
                    return@launch
                }
                val validation = engine.validate(parsed)
                val saved = host.updatePhone { it.copy(map = parsed.copy(lastValidation = validation)) }
                if (saved) publishValidation(parsed, validation)
            } finally {
                _busy.value = false
            }
        }
    }

    // ------------------------------------------------------------------
    // 改名（编辑模型只留改名，其余问题走 regenerateWithFeedback）
    // ------------------------------------------------------------------

    /** 改地图名（写 worldName；地图没有单独的 manualName 字段）。 */
    fun renameMap(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        host.scope.launch {
            host.updatePhone { data ->
                data.map?.let { map -> data.copy(map = map.copy(worldName = trimmed)) } ?: data
            }
        }
    }

    /** 改地点名：写 [WxPlace.manualName]，AI 重生成不覆盖。 */
    fun renamePlace(placeId: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        host.scope.launch {
            host.updatePhone { data ->
                val map = data.map ?: return@updatePhone data
                data.copy(
                    map = map.copy(
                        places = map.places.map { place ->
                            if (place.id == placeId) place.copy(manualName = trimmed) else place
                        },
                    ),
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private suspend fun saveFallbackMap(sessionId: String, nowMillis: Long) {
        val fallback = WxMapGenerator.fallbackMap(sessionId, nowMillis)
        host.updatePhone { it.copy(map = fallback) }
    }

    /** 校验结果落 _lastValidationText（UI 弹层）；不 ok 时横幅提示可再点重新生成。 */
    private fun publishValidation(map: WxMapData, validation: WxMapValidation) {
        _lastValidationText.value = if (validation.ok) {
            null
        } else {
            validation.errors.joinToString("\n") { issue ->
                val place = map.places.firstOrNull { it.id == issue.placeId }?.displayName
                val label = when (issue.code) {
                    WxMapEngineReal.CODE_MISSING_COORD -> UiStrings.get(S.wx_map_issue_missing_coord)
                    WxMapEngineReal.CODE_OUT_OF_BOUNDS -> UiStrings.get(S.wx_map_issue_out_of_bounds)
                    WxMapEngineReal.CODE_OVERLAP -> UiStrings.get(S.wx_map_issue_overlap)
                    WxMapEngineReal.CODE_TOO_MANY -> UiStrings.get(S.wx_map_issue_too_many)
                    else -> issue.message
                }
                buildString {
                    append("・")
                    if (!place.isNullOrBlank()) append(place).append("：")
                    append(label)
                }
            }
        }
        if (!validation.ok) {
            host.reportError(UiStrings.get(S.wx_map_validation_failed, validation.errors.size))
        }
    }

    /** 采集初始化输入（角色卡 / 世界书 / 正文采样 / 联系人 / 朋友圈定位 / 我 / 已有远方区域）。 */
    private suspend fun collectInitInput(sessionId: String, snapshot: WechatData): WxMapGenerator.WxMapInitInput {
        val settings = runCatching { host.settingsStore.load() }.getOrNull()
        // 世界书：会话勾选 + 应用级旧设置合并（§1：两者共用同一份地点词典来源）。
        val bookIds = (snapshot.sessionSettings?.worldBookIds ?: emptyList()) + settings?.worldBookIds.orEmpty()
        val placeEntries = bookIds.distinct()
            .mapNotNull { id -> runCatching { host.dataStore.readWorldBook(id) }.getOrNull() }
            .flatMap { book -> book.entries.filter { it.enabled && looksLikePlaceEntry(it) } }
            .distinctBy { it.id }
            .take(MAX_PLACE_ENTRIES)
        val session = runCatching { host.dataStore.readChatSession(sessionId) }.getOrNull()
        val card = session?.characterId
            ?.let { id -> runCatching { host.dataStore.readCharacter(id) }.getOrNull() }
        val background = buildString {
            if (card != null) {
                append("主角设定角色：${card.name}")
                if (card.description.isNotBlank()) appendLine().append(card.description.take(600))
                if (card.scenario.isNotBlank()) appendLine().append("场景：").append(card.scenario.take(300))
            }
        }
        return WxMapGenerator.WxMapInitInput(
            characterBackground = background,
            worldBookEntries = placeEntries.map { entry -> placeEntryText(entry) },
            storySample = buildStorySample(session?.messages ?: emptyList(), placeEntries),
            contacts = snapshot.contacts.take(MAX_CONTACTS).map { contact ->
                buildString {
                    append(contact.id).append("｜").append(contact.displayName())
                    if (contact.relation.isNotBlank()) append("｜关系：").append(contact.relation.take(80))
                    if (contact.persona.isNotBlank()) append("｜").append(contact.persona.take(160))
                }
            },
            momentLocations = snapshot.moments.mapNotNull { it.location?.takeIf { loc -> loc.isNotBlank() } }
                .distinct()
                .take(MAX_MOMENT_LOCATIONS),
            userInfo = buildString {
                append(snapshot.userInfo.nickname)
                if (snapshot.userInfo.description.isNotBlank()) {
                    append("：").append(snapshot.userInfo.description.take(160))
                }
            },
            existingFogRegions = buildList {
                addAll(snapshot.map?.fogRegions?.map { it.name }.orEmpty())
                addAll(snapshot.nearbyPeople.map { it.region }.filter { it.isNotBlank() })
            }.distinct(),
        )
    }

    /** 正文采样（§1）：开场白 1 层 + 最近 12 层 + 世界书地名词命中层（首尾各带 1 层）。 */
    private fun buildStorySample(messages: List<ChatMessage>, placeEntries: List<WorldBookEntry>): String {
        if (messages.isEmpty()) return ""
        val indexes = sortedSetOf<Int>()
        indexes.add(0)
        for (i in (messages.size - STORY_RECENT_FLOORS).coerceAtLeast(0) until messages.size) indexes.add(i)
        val keywords = placeEntries.flatMap { it.keys + it.secondaryKeys }
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
            .take(MAX_KEYWORDS)
        if (keywords.isNotEmpty()) {
            for (i in messages.indices) {
                val text = messages[i].content
                if (keywords.any { text.contains(it) }) {
                    for (hit in (i - 1).coerceAtLeast(0)..(i + 1).coerceAtMost(messages.size - 1)) indexes.add(hit)
                }
            }
        }
        return indexes.sorted().joinToString("\n") { i ->
            "第${i + 1}层：${messages[i].content.take(STORY_FLOOR_CHARS)}"
        }
    }

    private fun placeEntryText(entry: WorldBookEntry): String = buildString {
        append(entry.comment.ifBlank { entry.keys.joinToString("、") }.ifBlank { "条目 ${entry.id}" })
        append("：")
        append(entry.content.take(PLACE_ENTRY_CHARS))
    }

    /** 地名 / 场所类条目的启发式判定（keys / 标题 / 正文开头命中任一提示词）。 */
    private fun looksLikePlaceEntry(entry: WorldBookEntry): Boolean {
        val text = entry.keys.joinToString(" ") + " " + entry.secondaryKeys.joinToString(" ") + " " +
            entry.comment + " " + entry.content.take(200)
        return placeHints.any { text.contains(it, ignoreCase = true) }
    }

    private val placeHints = listOf(
        "地点", "位置", "场所", "场景", "地图",
        "城", "镇", "村", "街", "路", "区", "广场", "车站",
        "学校", "学院", "大学", "公司", "店", "咖啡", "餐馆", "医院", "公园", "公寓", "家",
        "山", "河", "湖", "海", "岛", "森林", "塔", "楼", "馆", "宗", "门", "派", "秘境",
        "office", "school", "cafe", "park", "city", "town", "street", "shop", "location", "place",
    )

    private companion object {
        const val STORY_RECENT_FLOORS = 12
        const val STORY_FLOOR_CHARS = 400
        const val MAX_PLACE_ENTRIES = 24
        const val PLACE_ENTRY_CHARS = 240
        const val MAX_KEYWORDS = 40
        const val MAX_CONTACTS = 20
        const val MAX_MOMENT_LOCATIONS = 20
    }
}
