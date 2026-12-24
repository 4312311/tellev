package app.tellev.feature.wechat.greeting

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.model.WorldBook
import app.tellev.core.wechat.NearbyChatStore
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WechatGreetingOps
import app.tellev.core.wechat.WechatNearbyKnock
import app.tellev.core.wechat.WechatPromptSlot
import app.tellev.core.wechat.WxModuleGeneration
import app.tellev.core.wechat.WechatReplyParser
import app.tellev.core.wechat.WxModuleTask
import app.tellev.core.wechat.WxModuleTaskKinds
import app.tellev.core.wechat.WxNearbyPerson
import app.tellev.core.wechat.moduleTaskMaterials
import app.tellev.core.wechat.promptText
import app.tellev.core.wechat.slotTier
import app.tellev.core.wechat.WechatTimeFormat
import app.tellev.core.wechat.WX_ME
import app.tellev.core.wechat.WX_MSG_IMAGE
import app.tellev.core.wechat.WX_MSG_REDPACKET
import app.tellev.core.wechat.WX_MSG_TEXT
import app.tellev.core.wechat.WX_MSG_TRANSFER
import app.tellev.core.wechat.WX_MSG_VIDEO
import app.tellev.core.wechat.WX_MSG_VOICE
import app.tellev.core.wechat.WxMessage
import app.tellev.core.wechat.WxChat
import app.tellev.core.wechat.WX_CHAT_SINGLE
import app.tellev.feature.wechat.WxModuleHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 打招呼闭环模块（M5；设计纪要 §5 / §8 / §16 / §17.2）。
 * 负责：临时会话（进 chats、`nearbyPersonId` 标记；不挂主列表角标，读 SINGLE 档位文本作底）、加好友裁决
 * （同意 / 婉拒 / 拒绝，解析失败重试一次仍失败按婉拒）、转正建档、印象标签、主动敲门
 * （[WechatNearbyKnock] 的实现）。AI 调用一律走 [WxModuleHost.comms] 的 `runModuleGeneration`；
 * 落库变换与解析都是 [WechatGreetingOps] 的纯函数，本类只串流程与报错。
 */
internal class WxGreetingModule(private val host: WxModuleHost) {

    /** 一次生成 / 裁决进行中（防重入；UI 按它禁用发送按钮）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** 最近一次被拒的说明（输入栏上方的说明行；空 = 没有被拒中）。 */
    private val _friendDenied = MutableStateFlow<String?>(null)
    val friendDenied: StateFlow<String?> = _friendDenied

    /** 一次性提示（已加为好友等）；UI 弹层确认后 [clearNotice]。 */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice

    /** 用户点掉一次性提示。 */
    fun clearNotice() { _notice.value = null }

    /**
     * 进 / 停留在某人的打招呼会话 → 敲门徽章熄灭、已有消息全部算已读（回复按钮数字角标清零）。
     * 会话开着时每来一条新消息都会再调一次，保证生成中的回复落下时直接读掉。
     */
    fun markKnockSeen(personId: String) {
        val chat = NearbyChatStore.view(host.data.value, personId) ?: return
        if (chat.knockSeen && chat.readMessageCount == chat.messages.size) return
        host.scope.launch {
            host.updatePhone { data ->
                val current = NearbyChatStore.view(data, personId) ?: return@updatePhone data
                NearbyChatStore.put(
                    data,
                    current.copy(knockSeen = true, readMessageCount = current.messages.size),
                )
            }
        }
    }

    // ----------------------------------------------------------------------
    // 临时会话
    // ----------------------------------------------------------------------

    /**
     * 在临时会话里发一条消息并取回复（文字 / 语音 / 图片 / 视频都走正式聊天同一套解析与落库）。
     * 忙态 / 计时 / 停止复用宿主的回复管线（chat id = 临时会话 id），发送即自动回复。
     */
    fun sendGreetingMessage(personId: String, text: String, type: String = WX_MSG_TEXT) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val snapshot = host.data.value
        val person = snapshot.nearbyPeople.firstOrNull { it.id == personId } ?: return
        if (person.promotedContactId != null) return
        if (NearbyChatStore.view(snapshot, personId)?.ended == true) return
        if (!snapshot.timeSynced) {
            host.reportError(UiStrings.get(S.wx_error_time_not_synced))
            return
        }
        // 同一聊天仍在生成时直接放弃（与正式聊天同一条忙态）。
        val startedAt = host.beginReplyRound(personId) ?: return
        val userMessage = WechatGreetingOps.greetingMessage(
            personId, senderIsMe = true, text = trimmed, type = type, nowMillis = snapshot.nowMillis,
        )
        runGreetingRound(personId, startedAt, userMessage, trimmed)
    }

    /**
     * 没有新消息的一轮：用户刚在会话里发了红包 / 转账 / 语音等（由正式窗口落地），
     * 点「生成回复」让陌生人接一轮——历史里已有动作消息，这里只补触发语境。
     */
    fun generateGreetingReply(personId: String) {
        val snapshot = host.data.value
        val person = snapshot.nearbyPeople.firstOrNull { it.id == personId } ?: return
        if (person.promotedContactId != null) return
        val chat = NearbyChatStore.view(snapshot, personId)
        if (chat?.ended == true) return
        if (!snapshot.timeSynced) {
            host.reportError(UiStrings.get(S.wx_error_time_not_synced))
            return
        }
        val lastMine = chat?.messages?.lastOrNull { it.senderId == WX_ME }
        val turnText = when (lastMine?.type) {
            WX_MSG_TEXT -> lastMine.text
            WX_MSG_VOICE -> "（我发了一条语音）"
            WX_MSG_REDPACKET -> "（我发了一个红包）"
            WX_MSG_TRANSFER -> "（我发了一笔转账）"
            WX_MSG_IMAGE -> "（我发了一张图片）"
            WX_MSG_VIDEO -> "（我发了一段视频）"
            null -> "（继续聊）"
            else -> "（我发了一条消息）"
        }
        val startedAt = host.beginReplyRound(personId) ?: return
        runGreetingRound(personId, startedAt, null, turnText)
    }

    /** 跑一轮打招呼生成（可选先落一条用户消息）；忙态 / 计时 / 停止在 finally 统一收尾。 */
    private fun runGreetingRound(
        personId: String,
        startedAt: Long,
        userMessage: WxMessage?,
        userTurnText: String,
    ) {
        _busy.value = true
        val job = host.scope.launch {
            var success = false
            try {
                val person = host.data.value.nearbyPeople.firstOrNull { it.id == personId } ?: return@launch
                val now = host.data.value.nowMillis
                val segmentKey = WechatTimeFormat.nearbySegmentKey(now)
                if (userMessage != null) {
                    if (!host.updatePhone { WechatGreetingOps.withUserGreetingMessage(it, personId, userMessage, segmentKey) }) {
                        return@launch
                    }
                    // 用户重新开口 = 被拒说明行翻篇。
                    _friendDenied.value = null
                }
                val current = host.data.value
                val chat = NearbyChatStore.view(current, personId)
                val sessionId = host.sessionId.value
                val settings = host.settingsStore.load()
                val mediaTier = settings.slotTier(WechatPromptSlot.SINGLE)
                val profileText = profileTextOf(current, person)
                val history = WechatGreetingOps.nearbyHistoryText(
                    current, NearbyChatStore.chat(current, personId), person.name,
                    settings.historyMessageLimit, mediaTier, settings.effectiveMediaPromptFullCount,
                )
                val userTurn = WechatGreetingOps.greetingUserTurn(userTurnText, current.userInfo.nickname.ifBlank { "User" }, person.name)
                // 预设模式走聊天预设路径同款构造（V2 §2.2：character=档案、persona=我、楼层=打招呼记录、
                // 尾注=SINGLE 槽文本 + 陌生人框架）；普通模式走 buildGreetingPrompt 拼接。
                val generated = if (sessionId != null && settings.presetMode) {
                    runPresetGreeting(
                        sessionId, settings, current, person, now, profileText, history, userTurn,
                        mediaTier, topicCards = settings.chatTopicCards,
                    )
                } else {
                    val prompt = WechatGreetingOps.buildGreetingPrompt(
                        settingsSingleText = settings.promptText(WechatPromptSlot.SINGLE),
                        person = person,
                        profileText = profileText,
                        placeName = placeNameOf(current, person),
                        data = current,
                        nowMillis = now,
                        historyText = history,
                        knockReason = chat?.knockReason.orEmpty(),
                        mediaTier = mediaTier,
                        topicCards = settings.chatTopicCards,
                    )
                    host.comms.runModuleGeneration(prompt, userTurn)
                }
                if (!generated.ok) {
                    host.reportError(generated.error)
                    return@launch
                }
                // 话题卡：回复顺带 3 条下一句（开关关着 = 清空）。
                host.publishChatTopics(
                    personId,
                    if (settings.chatTopicCards) WechatReplyParser.extractTopicCards(generated.text) else emptyList(),
                )
                val turn = WechatGreetingOps.parseGreetingTurn(
                    generated.text,
                    chat = current.chats.firstOrNull { it.nearbyPersonId == personId }
                        ?: WxChat(id = personId, type = WX_CHAT_SINGLE, contactId = personId, nearbyPersonId = personId),
                    data = current,
                    personId = personId,
                    nowMillis = now,
                    mediaTier = mediaTier,
                )
                if (turn.messages.isEmpty()) {
                    host.reportError(UiStrings.get(S.wx_error_parse_failed))
                    return@launch
                }
                host.updatePhone { WechatGreetingOps.applyGreetingTurn(it, personId, turn, segmentKey) }
                // 档位允许的图片 / 视频：落地后在后台按同一条媒体管线生成（聊天统一后零新增代码）。
                val media = turn.messages.filter { it.type == WX_MSG_IMAGE || it.type == WX_MSG_VIDEO }
                val chatId = NearbyChatStore.chat(host.data.value, personId)?.id ?: personId
                if (media.isNotEmpty() && sessionId != null) {
                    // 文字先落地、图在后台填（与正式聊天同一口径）：生图不扣住这一轮的忙态 / 计时。
                    host.scope.launch { host.comms.startMedia(sessionId, chatId, media) }
                }
                success = true
            } finally {
                _busy.value = false
                host.endReplyRound(personId, startedAt, success)
            }
        }
        host.trackReplyJob(personId, job)
    }

    /** 打招呼临时会话的预设路径（V2 §2.2）：尾注 = SINGLE 槽文本 + 陌生人框架。 */
    private suspend fun runPresetGreeting(
        sessionId: String,
        settings: app.tellev.core.wechat.WechatSettings,
        data: WechatData,
        person: WxNearbyPerson,
        nowMillis: Long,
        profileText: String,
        historyText: String,
        userTurn: String,
        mediaTier: String? = null,
        topicCards: Boolean = false,
    ): WxModuleGeneration {
        val tail = WechatGreetingOps.greetingFrameText(
            person = person,
            profileText = WechatGreetingOps.profileText(person),
            placeName = placeNameOf(data, person),
            data = data,
            nowMillis = nowMillis,
            knockReason = NearbyChatStore.view(data, person.id)?.knockReason.orEmpty(),
            mediaTier = mediaTier,
        ).let { frame ->
            val slot = app.tellev.core.wechat.WechatPromptKit.expandMacros(
                settings.promptText(WechatPromptSlot.SINGLE),
                mapOf(
                    "user" to data.userInfo.nickname.ifBlank { "User" },
                    "chatName" to person.name,
                    "chatType" to "私聊",
                ),
            )
            val topicRule = if (topicCards) {
                app.tellev.core.wechat.WechatPromptKit.expandMacros(
                    app.tellev.core.wechat.WechatPromptKit.TOPIC_CARDS_RULE,
                    app.tellev.core.wechat.WechatPromptKit.buildChatMacros(data, data.chats.firstOrNull { it.nearbyPersonId == person.id } ?: WxChat(id = person.id, type = WX_CHAT_SINGLE, contactId = person.id, nearbyPersonId = person.id), nowMillis),
                )
            } else ""
            listOf(slot, frame, topicRule).filter { it.isNotBlank() }.joinToString("\n\n")
        }
        return host.comms.runPresetGreeting(
            sessionId = sessionId,
            data = data,
            person = person,
            nowMillis = nowMillis,
            characterText = profileText,
            historyText = historyText,
            userTurn = userTurn,
            tailText = tail,
        )
    }

    // ----------------------------------------------------------------------
    // 加好友裁决
    // ----------------------------------------------------------------------

    /** 发起「加好友」请求（可带验证语），AI 裁决同意 / 婉拒 / 拒绝；同意则转正建档。 */
    fun requestFriend(personId: String, verifyText: String) {
        if (_busy.value) return
        _busy.value = true
        host.scope.launch {
            try {
                val snapshot = host.data.value
                if (!snapshot.timeSynced) {
                    host.reportError(UiStrings.get(S.wx_error_time_not_synced))
                    return@launch
                }
                val person = snapshot.nearbyPeople.firstOrNull { it.id == personId }
                if (person == null || person.promotedContactId != null) return@launch
                val segmentKey = WechatTimeFormat.nearbySegmentKey(snapshot.nowMillis)
                if (!WechatGreetingOps.canRequestAgain(person, segmentKey)) {
                    host.reportError(
                        if (person.rejectedCount >= WechatGreetingOps.MAX_REJECTS) {
                            UiStrings.get(S.wx_hi_reject_max_note)
                        } else {
                            UiStrings.get(S.wx_hi_reject_cool_note)
                        },
                    )
                    return@launch
                }
                val sessionId = host.sessionId.value
                val settings = host.settingsStore.load()
                val mediaTier = settings.slotTier(WechatPromptSlot.SINGLE)
                val prompt = WechatGreetingOps.buildFriendRequestPrompt(
                    person = person,
                    profileText = profileTextOf(snapshot, person),
                    verifyText = verifyText,
                    placeName = placeNameOf(snapshot, person),
                    data = snapshot,
                    nowMillis = snapshot.nowMillis,
                    historyText = WechatGreetingOps.nearbyHistoryText(
                        snapshot, NearbyChatStore.chat(snapshot, personId), person.name,
                        settings.historyMessageLimit, mediaTier, settings.effectiveMediaPromptFullCount,
                    ),
                    jailbreakText = settings.promptText(WechatPromptSlot.JAILBREAK),
                )
                val userTurn = WechatGreetingOps.friendRequestUserTurn(
                    verifyText, snapshot.userInfo.nickname.ifBlank { "User" }, person.name,
                )
                // V2 §2.2：裁决走通用 runModuleTask（kind=verdict，跟随强力破限开关）。
                val ctx = sessionId?.let {
                    runCatching {
                        host.comms.collectModuleContext(it, snapshot, moduleTaskMaterials(WxModuleTaskKinds.VERDICT))
                    }.getOrNull()
                } ?: app.tellev.core.wechat.WxModuleContext()
                val task = WxModuleTask(
                    kind = WxModuleTaskKinds.VERDICT,
                    instruction = prompt,
                    userTurn = userTurn,
                    context = ctx,
                    validate = { WechatGreetingOps.parseFriendVerdict(it) != null },
                )
                var lastReply = ""
                val outcome = WechatGreetingOps.friendVerdictWithRetry { attempt ->
                    // 原样重发同一请求（纪要 §16）。
                    val generated = if (sessionId != null) {
                        host.comms.runModuleTask(sessionId, snapshot, task)
                    } else {
                        host.comms.runModuleGeneration(prompt, userTurn)
                    }
                    if (generated.ok) lastReply = generated.text
                    WechatGreetingOps.VerdictAttempt(
                        if (generated.ok) generated.text else null,
                        generated.error,
                    )
                }
                if (outcome.verdict == null) {
                    // 仍失败：按婉拒兜底并提示，不吞掉。
                    host.updatePhone {
                        WechatGreetingOps.withFriendReject(it, personId, segmentKey)
                    }
                    host.reportError(outcome.lastError ?: UiStrings.get(S.wx_error_parse_failed))
                    _friendDenied.value = UiStrings.get(S.wx_hi_rejected_note)
                    return@launch
                }
                // 请求本身计入（无论结果）；同意的转正在 applyFriendAgree 里一起做。
                host.updatePhone { WechatGreetingOps.withFriendRequestCounted(it, personId) }
                when (val verdict = outcome.verdict!!) {
                    is WechatGreetingOps.FriendVerdict.Agree -> applyFriendAgree(personId, lastReply, verdict.reason)
                    is WechatGreetingOps.FriendVerdict.PoliteReject -> applyFriendReject(personId, segmentKey, verdict.reason)
                    is WechatGreetingOps.FriendVerdict.Reject -> applyFriendReject(personId, segmentKey, verdict.reason)
                }
            } finally {
                _busy.value = false
            }
        }
    }

    /** 同意：可能附带的一句回复照常解析进临时会话，然后整段转正。 */
    private suspend fun applyFriendAgree(personId: String, reply: String, reason: String) {
        val snapshot = host.data.value
        val turn = WechatGreetingOps.parseGreetingTurn(
            reply,
            chat = snapshot.chats.firstOrNull { it.nearbyPersonId == personId }
                ?: WxChat(id = personId, type = WX_CHAT_SINGLE, contactId = personId, nearbyPersonId = personId),
            data = snapshot,
            personId = personId,
            nowMillis = snapshot.nowMillis,
            mediaTier = host.settingsStore.load().slotTier(WechatPromptSlot.SINGLE),
        )
        val segmentKey = WechatTimeFormat.nearbySegmentKey(snapshot.nowMillis)
        host.updatePhone { data ->
            val afterTurn = WechatGreetingOps.applyGreetingTurn(data, personId, turn, segmentKey)
            WechatGreetingOps.promoteToContact(afterTurn, personId, snapshot.nowMillis)
        }
        _friendDenied.value = null
        _notice.value = if (reason.isBlank()) {
            UiStrings.get(S.wx_hi_promoted_text_no_reason)
        } else {
            UiStrings.get(S.wx_hi_promoted_text, reason)
        }
    }

    /** 婉拒 / 拒绝：理由落进打招呼会话、计数与冷却记档、person 保留。 */
    private suspend fun applyFriendReject(personId: String, segmentKey: String, reason: String) {
        host.updatePhone { data ->
            val counted = WechatGreetingOps.withFriendReject(data, personId, segmentKey)
            WechatGreetingOps.withRejectMessage(counted, personId, reason, data.nowMillis)
        }
        _friendDenied.value = reason.ifBlank { UiStrings.get(S.wx_hi_rejected_note) }
        // 「通过 / 拒绝都要有通知」：拒绝也弹一次结果层，不只留一行灰字。
        _notice.value = if (reason.isBlank()) {
            UiStrings.get(S.wx_hi_reject_notice_no_reason)
        } else {
            UiStrings.get(S.wx_hi_reject_notice, reason)
        }
    }

    /** AI 主动加好友：用户同意 → 原地转正（与用户发起后同意同一条路径）。 */
    fun acceptIncomingFriendRequest(personId: String) {
        host.scope.launch {
            val now = host.data.value.nowMillis
            host.updatePhone { data ->
                val chat = NearbyChatStore.view(data, personId)
                val cleared = if (chat == null) data else NearbyChatStore.put(
                    data,
                    chat.copy(
                        pendingFriendRequest = false,
                        friendRequestReason = "",
                        friendRequestSettled = true,
                    ),
                )
                WechatGreetingOps.promoteToContact(cleared, personId, now)
            }
            _notice.value = UiStrings.get(S.wx_hi_promoted_text_no_reason)
        }
    }

    /** AI 主动加好友：用户婉拒 → 清挂起并标记已处理（之后对方不再提）。 */
    fun rejectIncomingFriendRequest(personId: String) {
        host.scope.launch {
            host.updatePhone { data ->
                val chat = NearbyChatStore.view(data, personId) ?: return@updatePhone data
                NearbyChatStore.put(
                    data,
                    chat.copy(
                        pendingFriendRequest = false,
                        friendRequestReason = "",
                        friendRequestSettled = true,
                    ),
                )
            }
            _friendDenied.value = UiStrings.get(S.wx_hi_incoming_declined_note)
        }
    }

    // ----------------------------------------------------------------------
    // AI 开场白
    // ----------------------------------------------------------------------

    /** 「AI 帮我想开场白」：读档案 / 心情 / 近况 / 地点生成 2~3 条，回调给出（失败给空表并报错）。 */
    fun aiOpeners(personId: String, onLoaded: (List<String>) -> Unit) {
        if (_busy.value) {
            onLoaded(emptyList())
            return
        }
        _busy.value = true
        host.scope.launch {
            try {
                val snapshot = host.data.value
                if (!snapshot.timeSynced) {
                    host.reportError(UiStrings.get(S.wx_error_time_not_synced))
                    onLoaded(emptyList())
                    return@launch
                }
                val person = snapshot.nearbyPeople.firstOrNull { it.id == personId }
                if (person == null) {
                    onLoaded(emptyList())
                    return@launch
                }
                val prompt = WechatGreetingOps.buildOpenerPrompt(
                    person = person,
                    profileText = profileTextOf(snapshot, person),
                    placeName = placeNameOf(snapshot, person),
                    data = snapshot,
                    nowMillis = snapshot.nowMillis,
                )
                // V2 §2.2：开场白走通用 runModuleTask（kind=opener，跟随强力破限开关）。
                val sessionId = host.sessionId.value
                val ctx = sessionId?.let {
                    runCatching {
                        host.comms.collectModuleContext(it, snapshot, moduleTaskMaterials(WxModuleTaskKinds.OPENER))
                    }.getOrNull()
                } ?: app.tellev.core.wechat.WxModuleContext()
                val generated = if (sessionId != null) {
                    host.comms.runModuleTask(
                        sessionId, snapshot,
                        WxModuleTask(
                            kind = WxModuleTaskKinds.OPENER,
                            instruction = prompt,
                            userTurn = WechatGreetingOps.OPENER_USER_TURN,
                            context = ctx,
                            validate = { WechatGreetingOps.parseOpeners(it).isNotEmpty() },
                        ),
                    )
                } else {
                    host.comms.runModuleGeneration(prompt, WechatGreetingOps.OPENER_USER_TURN)
                }
                if (!generated.ok) {
                    host.reportError(generated.error)
                    onLoaded(emptyList())
                    return@launch
                }
                val openers = WechatGreetingOps.parseOpeners(generated.text)
                if (openers.isEmpty()) host.reportError(UiStrings.get(S.wx_error_parse_failed))
                onLoaded(openers.take(3))
            } finally {
                _busy.value = false
            }
        }
    }

    // ----------------------------------------------------------------------
    // 档案与位置
    // ----------------------------------------------------------------------

    /**
     * 档案文本：世界书角色实时读条目内容（条目被改跟着变）；其余用生成时就落好的结构化档案，
     * 不让 AI 现编。
     */
    private suspend fun profileTextOf(data: WechatData, person: app.tellev.core.wechat.WxNearbyPerson): String {
        val ref = person.worldBookRef
        if (person.source == "worldbook" && ref != null) {
            val book: WorldBook? = runCatching { host.dataStore.readWorldBook(ref.bookId) }.getOrNull()
            val entry = book?.entries?.firstOrNull { it.id == ref.entryId }
            if (entry != null && entry.content.isNotBlank()) return entry.content
        }
        return WechatGreetingOps.profileText(person)
    }

    /** 对方此刻所在地点的显示名（用户改名优先；没有位置时为空）。 */
    private fun placeNameOf(data: WechatData, person: app.tellev.core.wechat.WxNearbyPerson): String =
        person.placeName
}
