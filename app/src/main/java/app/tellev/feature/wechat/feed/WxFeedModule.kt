package app.tellev.feature.wechat.feed

import app.tellev.core.i18n.S
import app.tellev.core.i18n.UiStrings
import app.tellev.core.wechat.WX_ME
import app.tellev.core.wechat.WX_MSG_VIDEO
import app.tellev.core.wechat.WechatActivityOps
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WechatLocalFeedOps
import app.tellev.core.wechat.WechatNearbyGenerator
import app.tellev.core.wechat.WechatRoutine
import app.tellev.core.wechat.WechatPromptKit
import app.tellev.core.wechat.WechatTimeFormat
import app.tellev.core.wechat.normalizeTier
import app.tellev.core.wechat.WxActivity
import app.tellev.core.wechat.WxContact
import app.tellev.core.wechat.WxFeedPost
import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxNearbyPerson
import app.tellev.feature.wechat.WxModuleHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.tellev.core.wechat.WechatGreetingOps

/**
 * 同城动态与活动模块宿主（M6；设计纪要 §7 / §9 / §16 / §17.2）。
 * 负责：动态墙的手动刷新与配图补全（AI 出 3~6 条 + 可顺带发起活动）、用户发帖 / 点赞 / 评论、
 * 作者回复评论（一次调用 1~2 条 + 互动建档）、活动的发布 / 召集 / 建群 / 到点「去现场」
 * 与状态流转。AI 调用一律走 [WxModuleHost.comms] 的 `runModuleGeneration`；提示词、解析
 * 与落库变换都在 core/wechat 的纯函数里（[WechatLocalFeedOps] / [WechatActivityOps]）。
 */
internal class WxFeedModule(private val host: WxModuleHost) {

    /** 一次生成 / 召集 / 建群进行中（防重入；UI 按它禁按钮、显细进度条）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** 一次性提示（已建群、好友占位说明等）；UI 弹层确认后 [clearNotice]。 */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice

    /** 配图生成过一次但失败的帖 id（本次会话内不再反复重试，避免每次刷新都撞生图引擎）。 */
    private val failedImagePosts = mutableSetOf<String>()

    /** 后台配图任务（同一时间只跑一条，新帖进来时在循环里补上）。 */
    private var imageJob: Job? = null

    /** 用户点掉一次性提示。 */
    fun clearNotice() { _notice.value = null }

    /**
     * 动态上对「已是好友 / 已转正」的作者点「发消息」的占位入口（M6 不跳私聊，
     * 私聊入口在聊天列表；提示一句让用户知道去哪找）。
     */
    fun requestOpenChat() {
        _notice.value = UiStrings.get(S.wx_feed_friend_notice)
    }

    // ------------------------------------------------------------------
    // 动态墙
    // ------------------------------------------------------------------

    /**
     * 进动态 tab：只做本地的活动状态流转（open→live→ended），**不发任何请求**——
     * 不自动生成动态、不自动补配图，动态墙与配图一律由用户点「刷新」手动触发
     * （与附近页同一约定：页面零自动请求）。
     */
    fun openFeed() {
        tickActivities()
    }

    /** 手动刷新（下拉 / 点「刷新」）：无条件再生成一批。 */
    fun refreshFeed() = launchBusy {
        if (!requireSession()) return@launchBusy
        tickActivities()
        generateFeed()
        ensureFeedImages()
        // 刷新得到响应：点亮底部「发现」红点（点开发现 tab 清除）。
        if (!host.data.value.discoverDot) {
            host.updatePhone { it.copy(discoverDot = true) }
        }
    }

    /** 用户发帖（authorKind="me"，直接落档不调 AI）。 */
    fun userPost(text: String, placeName: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        host.scope.launch {
            host.updatePhone {
                WechatLocalFeedOps.withUserPost(it, trimmed, placeName, it.nowMillis)
            }
        }
    }

    /** 点赞开关（「me」进出 likes）。 */
    fun toggleLike(postId: String) {
        host.scope.launch {
            host.updatePhone { WechatLocalFeedOps.withToggledLike(it, postId) }
        }
    }

    /** 用户评论：落档后一次调用让作者回 1~2 条（作者是我 / 联系人时不调）。 */
    fun sendComment(postId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _busy.value) return
        _busy.value = true
        host.scope.launch {
            try {
                val snapshot = host.data.value
                if (!snapshot.timeSynced) {
                    host.reportError(UiStrings.get(S.wx_error_time_not_synced))
                    return@launch
                }
                val post = snapshot.localFeed?.posts?.firstOrNull { it.id == postId } ?: return@launch
                if (!host.updatePhone { WechatLocalFeedOps.withUserComment(it, postId, trimmed, it.nowMillis) }) {
                    return@launch
                }
                if (post.authorId == WX_ME || post.authorKind == WechatLocalFeedOps.KIND_ME) return@launch
                val current = host.data.value
                val updatedPost = current.localFeed?.posts?.firstOrNull { it.id == postId } ?: return@launch
                val author = feedAuthorOf(current, updatedPost) ?: return@launch
                val prompt = WechatLocalFeedOps.buildCommentReplyPrompt(
                    post = updatedPost,
                    author = author,
                    commentText = trimmed,
                    placeName = placeNameOf(current, updatedPost.placeName),
                    myName = current.userInfo.nickname.ifBlank { "User" },
                    dayPart = WechatNearbyGenerator.dayPartLabel(WechatTimeFormat.nearbySegmentKey(current.nowMillis)),
                )
                val reply = host.comms.runModuleGeneration(prompt, WechatLocalFeedOps.COMMENT_REPLY_USER_TURN)
                if (!reply.ok) {
                    host.reportError(reply.error)
                    return@launch
                }
                val replies = WechatLocalFeedOps.parseCommentReplies(reply.text)
                if (replies.isEmpty()) {
                    host.reportError(UiStrings.get(S.wx_error_parse_failed))
                    return@launch
                }
                host.updatePhone { data ->
                    val after = WechatLocalFeedOps.withAuthorReplies(data, postId, replies, data.nowMillis)
                    if (author.kind == WechatLocalFeedOps.KIND_NEARBY) {
                        WechatLocalFeedOps.withFeedChatNote(after, author.id)
                    } else {
                        after
                    }
                }
            } finally {
                _busy.value = false
            }
        }
    }

    // ------------------------------------------------------------------
    // 活动
    // ------------------------------------------------------------------

    /** 用户发布活动（发起人 = 我；时间档位在 core 的 [WechatActivityOps.resolveStartMillis] 解）。 */
    fun publishActivity(title: String, description: String, placeName: String, timeBucket: String, maxPeople: Int) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) {
            host.reportError(UiStrings.get(S.wx_activity_need_title))
            return
        }
        host.scope.launch {
            host.updatePhone { current ->
                WechatActivityOps.withUserActivity(
                    data = current,
                    title = trimmed,
                    description = description,
                    placeName = placeName,
                    startMillis = WechatActivityOps.resolveStartMillis(current.nowMillis, timeBucket),
                    maxPeople = maxPeople,
                    nowMillis = current.nowMillis,
                )
            }
        }
    }

    /** 召集：一次调用让 AI 从附近池 + 好友里挑人报名（发起人与用户占掉自己那份席位）。 */
    fun recruit(activityId: String) {
        if (_busy.value) return
        _busy.value = true
        host.scope.launch {
            try {
                val snapshot = host.data.value
                val activity = snapshot.activities.firstOrNull { it.id == activityId } ?: return@launch
                val candidates = recruitCandidates(snapshot, activity)
                if (candidates.isEmpty()) {
                    host.reportError(UiStrings.get(S.wx_activity_no_candidates))
                    return@launch
                }
                val needed = WechatActivityOps.participantQuota(activity, activity.participantIds.size)
                    .coerceAtLeast(1)
                val prompt = WechatActivityOps.buildRecruitPrompt(
                    activity = activity,
                    placeName = placeNameOf(snapshot, activity.placeName),
                    candidates = candidates,
                    needed = needed,
                    myName = snapshot.userInfo.nickname.ifBlank { "User" },
                    dayPart = WechatNearbyGenerator.dayPartLabel(WechatTimeFormat.nearbySegmentKey(snapshot.nowMillis)),
                )
                val reply = host.comms.runModuleGeneration(prompt, WechatActivityOps.USER_TURN)
                if (!reply.ok) {
                    host.reportError(reply.error)
                    return@launch
                }
                val picked = WechatActivityOps.parseRecruitReply(
                    reply.text,
                    candidates.map { it.id }.toSet(),
                    needed,
                )
                if (picked.isEmpty()) {
                    host.reportError(UiStrings.get(S.wx_error_parse_failed))
                    return@launch
                }
                host.updatePhone { WechatActivityOps.withRecruits(it, activityId, picked) }
            } finally {
                _busy.value = false
            }
        }
    }

    /** 手动勾选参与者（不调 AI）。 */
    fun pickParticipants(activityId: String, participantIds: List<String>) {
        if (participantIds.isEmpty()) return
        host.scope.launch {
            host.updatePhone { WechatActivityOps.withPickedParticipants(it, activityId, participantIds) }
        }
    }

    /** 建活动群：参与者转正成联系人 → 建 WX_CHAT_GROUP → AI 开场消息落群。 */
    fun buildActivityGroup(activityId: String) {
        if (_busy.value) return
        _busy.value = true
        host.scope.launch {
            try {
                val snapshot = host.data.value
                val activity = snapshot.activities.firstOrNull { it.id == activityId } ?: return@launch
                if (activity.groupId.isNotBlank()) return@launch
                val participantPeople = participantsOf(snapshot, activity)
                if (participantPeople.isEmpty()) {
                    host.reportError(UiStrings.get(S.wx_activity_no_candidates))
                    return@launch
                }
                val prompt = WechatActivityOps.buildGroupOpeningPrompt(
                    activity = activity,
                    placeName = placeNameOf(snapshot, activity.placeName),
                    participants = participantPeople.map { it.candidate },
                    myName = snapshot.userInfo.nickname.ifBlank { "User" },
                    dayPart = WechatNearbyGenerator.dayPartLabel(WechatTimeFormat.nearbySegmentKey(snapshot.nowMillis)),
                )
                val reply = host.comms.runModuleGeneration(prompt, WechatActivityOps.USER_TURN)
                val lines = if (reply.ok) WechatActivityOps.parseOpeningLines(reply.text) else emptyList()
                val updated = host.updatePhone {
                    WechatActivityOps.withActivityGroup(it, activityId, lines, it.nowMillis)
                }
                if (updated) _notice.value = UiStrings.get(S.wx_activity_group_done)
            } finally {
                _busy.value = false
            }
        }
    }

    /** 「去现场」（live 时卡片按钮）：生成多角色偶遇开场，回调给 UI 填进正文输入框（M7 接线）。 */
    fun goOnsite(activityId: String, onOpening: (String) -> Unit) {
        if (_busy.value) {
            onOpening("")
            return
        }
        _busy.value = true
        host.scope.launch {
            try {
                val snapshot = host.data.value
                val activity = snapshot.activities.firstOrNull { it.id == activityId } ?: run {
                    onOpening(""); return@launch
                }
                val people = participantsOf(snapshot, activity)
                val prompt = WechatActivityOps.buildEncounterPrompt(
                    activity = activity,
                    placeName = placeNameOf(snapshot, activity.placeName),
                    participants = people.map { it.candidate },
                    myName = snapshot.userInfo.nickname.ifBlank { "User" },
                    myPlaceName = myPlaceNameOf(snapshot),
                    dayPart = WechatNearbyGenerator.dayPartLabel(WechatTimeFormat.nearbySegmentKey(snapshot.nowMillis)),
                )
                val reply = host.comms.runModuleGeneration(prompt, WechatActivityOps.USER_TURN)
                if (!reply.ok) {
                    host.reportError(reply.error)
                    onOpening("")
                    return@launch
                }
                val opening = WechatActivityOps.parseEncounterOpening(reply.text)
                if (opening.isBlank()) host.reportError(UiStrings.get(S.wx_error_parse_failed))
                onOpening(opening)
            } finally {
                _busy.value = false
            }
        }
    }

    /** 手动结束活动（群保留）。 */
    fun endActivity(activityId: String) {
        host.scope.launch {
            host.updatePhone { WechatActivityOps.withEnded(it, activityId) }
        }
    }

    // ------------------------------------------------------------------
    // 输入材料收集
    // ------------------------------------------------------------------

    /** 动态刷新：共享上下文（角色卡 / 会话世界书 / 正文）+ 附近的人与联系人档案 + 氛围事件 + 微信时间。 */
    private suspend fun collectInputs(): WechatLocalFeedOps.FeedInputs {
        val data = host.data.value
        val sessionId = host.sessionId.value
        val map = data.map
        val shared = sessionId?.let {
            runCatching { host.comms.sharedContext(it, data) }.getOrNull()
        } ?: app.tellev.core.wechat.WxSharedContext(userName = data.userInfo.nickname.ifBlank { "User" })

        val segmentKey = WechatTimeFormat.nearbySegmentKey(data.nowMillis)
        val myPlace = map?.places?.firstOrNull { it.name == map.myPlace }
        return WechatLocalFeedOps.FeedInputs(
            worldBackground = shared.characterContext.trim(),
            worldBookText = shared.worldText.trim(),
            storySummary = shared.storyContext.trim(),
            placeDigest = localPlaces(map).joinToString("\n") { place ->
                "- ${place.name}：${place.displayName}（${place.type}）"
            },
            authorsDigest = feedAuthors(data)
                .joinToString("\n") { author ->
                    buildString {
                        append("* ${author.id}｜${author.name}")
                        if (author.placeName.isNotBlank()) append("，此刻在 ${author.placeName}")
                        if (author.statusText.isNotBlank()) append("｜近况：${author.statusText}")
                        if (author.persona.isNotBlank()) append("｜${shared.expand(author.persona).take(120)}")
                    }
                },
            localEvents = data.localEvents.joinToString("\n") { "- ${it.text}" },
            myIdentity = buildString {
                if (data.userInfo.nickname.isNotBlank()) append(data.userInfo.nickname)
                if (data.userInfo.description.isNotBlank()) append("\n").append(shared.expand(data.userInfo.description))
            }.trim(),
            myPlaceName = myPlace?.displayName.orEmpty().ifBlank { map?.myFogRegion.orEmpty() },
            dayPart = WechatNearbyGenerator.dayPartLabel(segmentKey),
        )
    }

    /** 已转正且联系人还在档的附近条目：不再作为独立的附近人参与动态作者/召集（联系人是同一人）。 */
    private fun WxNearbyPerson.hasLinkedContact(data: WechatData): Boolean =
        promotedContactId != null && data.contact(promotedContactId) != null

    /**
     * 此刻在远方雾区的联系人（不在本地主城）：同城动态不发他的帖、同城活动也不请他。
     * 常驻远方区域（[WxContact.placeRegion]）或标签 / 作息解析出远方 region 都算远方；
     * 解析不出位置（无地图数据 / manual 且地点已失效）按本地处理，与原先行为一致。
     */
    private fun WxContact.isAwayFromCity(data: WechatData, nowMillis: Long): Boolean {
        if (placeRegion.isNotBlank()) return true
        return WechatRoutine.effectivePlace(data, contact = this, nowMillis = nowMillis)?.second.orEmpty().isNotBlank()
    }

    /** 可发帖的人：本地的附近的人 + 联系人（都给 id、名字、人设一句话、地点、近况）。 */
    private suspend fun feedAuthors(data: WechatData): List<WechatLocalFeedOps.FeedAuthor> {
        val authors = mutableListOf<WechatLocalFeedOps.FeedAuthor>()
        val map = data.map
        for (person in data.nearbyPeople.filter { it.region.isBlank() && !it.hasLinkedContact(data) }.take(24)) {
            authors += WechatLocalFeedOps.FeedAuthor(
                id = person.id,
                name = person.name,
                kind = WechatLocalFeedOps.KIND_NEARBY,
                persona = WechatGreetingProfile.personaOf(person, host),
                placeName = person.placeName,
                statusText = person.statusText,
            )
        }
        for (contact in data.contacts.filterNot { it.isAwayFromCity(data, data.nowMillis) }.take(16)) {
            authors += WechatLocalFeedOps.FeedAuthor(
                id = contact.id,
                name = contact.displayName(),
                kind = WechatLocalFeedOps.KIND_CONTACT,
                persona = WechatGreetingOps.contactPersonaText(data, contact).ifBlank {
                    WechatGreetingOps.contactRelationText(data, contact)
                }.take(120),
                placeName = WechatRoutine.effectivePlace(data, contact, data.nowMillis)?.first.orEmpty(),
                statusText = "",
            )
        }
        return authors
    }

    /** 动态作者（附近的人或联系人）转成协议里的作者结构；查不到返回 null。 */
    private suspend fun feedAuthorOf(data: WechatData, post: WxFeedPost): WechatLocalFeedOps.FeedAuthor? {
        if (post.authorKind == WechatLocalFeedOps.KIND_CONTACT) {
            val contact = data.contact(post.authorId) ?: return null
            return WechatLocalFeedOps.FeedAuthor(
                id = contact.id,
                name = contact.displayName(),
                kind = WechatLocalFeedOps.KIND_CONTACT,
                persona = WechatGreetingOps.contactPersonaText(data, contact).ifBlank {
                    WechatGreetingOps.contactRelationText(data, contact)
                }.take(120),
            )
        }
        val person = WechatLocalFeedOps.authorPerson(data, post.authorId) ?: return null
        return WechatLocalFeedOps.FeedAuthor(
            id = person.id,
            name = person.name,
            kind = WechatLocalFeedOps.KIND_NEARBY,
            persona = WechatGreetingProfile.personaOf(person, host),
            statusText = person.statusText,
        )
    }

    /** 召集候选：本地附近的人 + 联系人，去掉已是参与者的。 */
    private suspend fun recruitCandidates(data: WechatData, activity: WxActivity): List<WechatActivityOps.Candidate> {
        val map = data.map
        val taken = activity.participantIds.toSet()
        val out = mutableListOf<WechatActivityOps.Candidate>()
        for (person in data.nearbyPeople.filter { it.region.isBlank() && !it.hasLinkedContact(data) }) {
            if (person.id in taken) continue
            out += WechatActivityOps.Candidate(
                id = person.id,
                name = person.name,
                persona = WechatGreetingProfile.personaOf(person, host).take(120),
                placeName = person.placeName,
                mood = person.mood?.mood.orEmpty(),
            )
        }
        for (contact in data.contacts.filterNot { it.isAwayFromCity(data, data.nowMillis) }) {
            if (contact.id in taken) continue
            out += WechatActivityOps.Candidate(
                id = contact.id,
                name = contact.displayName(),
                persona = WechatGreetingOps.contactPersonaText(data, contact).ifBlank {
                    WechatGreetingOps.contactRelationText(data, contact)
                }.take(120),
                placeName = WechatRoutine.effectivePlace(data, contact, data.nowMillis)?.first.orEmpty(),
            )
        }
        return out
    }

    /** 参与者现状（含人设），建群开场 / 去现场共用。 */
    private suspend fun participantsOf(
        data: WechatData,
        activity: WxActivity,
    ): List<ParticipantWithId> {
        val map = data.map
        val out = mutableListOf<ParticipantWithId>()
        for (participantId in activity.participantIds) {
            val person = data.nearbyPeople.firstOrNull { it.id == participantId }
            if (person != null) {
                out += ParticipantWithId(
                    personId = person.id,
                    contactId = person.promotedContactId.orEmpty(),
                    candidate = WechatActivityOps.Candidate(
                        id = person.id,
                        name = person.name,
                        persona = WechatGreetingProfile.personaOf(person, host).take(160),
                        placeName = person.placeName,
                    ),
                )
                continue
            }
            val contact = data.contact(participantId)
            if (contact != null) {
                out += ParticipantWithId(
                    personId = "",
                    contactId = contact.id,
                    candidate = WechatActivityOps.Candidate(
                        id = contact.id,
                        name = contact.displayName(),
                        persona = WechatGreetingOps.contactPersonaText(data, contact).ifBlank {
                            WechatGreetingOps.contactRelationText(data, contact)
                        }.take(160),
                        placeName = WechatRoutine.effectivePlace(data, contact, data.nowMillis)?.first.orEmpty(),
                    ),
                )
            }
        }
        return out
    }

    /** 一个参与者：附近的人 id（可能还没转正）与转正后的联系人 id（建群成员用）。 */
    private data class ParticipantWithId(
        val personId: String,
        val contactId: String,
        val candidate: WechatActivityOps.Candidate,
    )

    // ------------------------------------------------------------------
    // 骨架
    // ------------------------------------------------------------------

    /** 动态刷新落盘：动态 + AI 顺带发起的活动一起写，最后记刷新段。 */
    private suspend fun generateFeed() {
        val data = host.data.value
        if (!data.timeSynced) {
            host.reportError(UiStrings.get(S.wx_error_time_not_synced))
            return
        }
        val map = data.map ?: run {
            host.reportError(UiStrings.get(S.wx_nearby_error_no_map))
            return
        }
        val inputs = collectInputs()
        val authors = feedAuthors(data).associateBy { it.id }
        // 内容版本（提示词设置顶部那一档）决定这批动态是纯文字 / 配图 / 配视频。
        val tier = normalizeTier(host.settingsStore.load().contentTier)
        val prompt = WechatLocalFeedOps.buildFeedPrompt(
            inputs = inputs,
            count = (WechatLocalFeedOps.FEED_MIN..WechatLocalFeedOps.FEED_MAX).random(),
            tier = tier,
        )
        val reply = host.comms.runModuleGeneration(prompt, WechatLocalFeedOps.USER_TURN)
        if (!reply.ok) {
            host.reportError(reply.error)
            return
        }
        val validPlaceNames = localPlaces(map).map { it.name }.toSet()
        val drafts = WechatLocalFeedOps.parseFeedDrafts(reply.text, authors, validPlaceNames, tier)
        val activityDrafts = WechatActivityOps.parseActivityDrafts(
            reply = reply.text,
            authors = authors,
            validPlaceNames = validPlaceNames,
            nowMillis = data.nowMillis,
        )
        if (drafts.isEmpty() && activityDrafts.isEmpty()) {
            host.reportError(UiStrings.get(S.wx_error_parse_failed))
            return
        }
        host.updatePhone { current ->
            val afterFeed = WechatLocalFeedOps.applyFeedRefresh(current, drafts, current.nowMillis)
            WechatActivityOps.withActivityDrafts(afterFeed, activityDrafts)
        }
        ensureFeedImages()
    }

    /**
     * 动态媒体（M6 遗留补齐）：文字先落档出卡片，媒体在后台一条条生成再回填
     * [app.tellev.core.wechat.WxFeedPost.imagePath]（图片走头像出图管线
     * [app.tellev.core.wechat.WechatComms.generateAvatarImage]，视频走共享媒体管线的视频分支
     * [app.tellev.core.wechat.WechatComms.generateFeedVideo]，都不等生成完才刷新）。
     * 没配引擎 / 内容版本是文字版（没有媒体提示词）就什么都不做，UI 保持占位。
     */
    private fun ensureFeedImages() {
        if (imageJob?.isActive == true) return
        val sessionId = host.sessionId.value ?: return
        if (WechatLocalFeedOps.postsAwaitingImage(host.data.value, failedImagePosts).isEmpty()) return
        imageJob = host.scope.launch {
            if (!runCatching { host.comms.imageGenerationReady() }.getOrDefault(false)) return@launch
            // 循环到没有待生成的帖：期间刷新落的新帖也能接上。
            while (true) {
                val post = WechatLocalFeedOps.postsAwaitingImage(host.data.value, failedImagePosts).firstOrNull() ?: break
                if (post.mediaType == WX_MSG_VIDEO) {
                    runCatching { host.comms.generateFeedVideo(post.imagePrompt) }
                        .onSuccess { media ->
                            host.updatePhone { current ->
                                WechatLocalFeedOps.withPostImage(
                                    current,
                                    post.id,
                                    media.relativePath,
                                    media.format,
                                    media.posterPath,
                                )
                            }
                        }
                        .onFailure {
                            // 单条失败跳过不中断整批；本次会话不再重试这条。
                            failedImagePosts += post.id
                        }
                } else {
                    runCatching { host.comms.generateAvatarImage(sessionId, post.id, post.imagePrompt) }
                        .onSuccess { image ->
                            host.updatePhone { current ->
                                WechatLocalFeedOps.withPostImage(current, post.id, image.originalPath)
                            }
                        }
                        .onFailure {
                            failedImagePosts += post.id
                        }
                }
            }
        }
    }

    /** 活动状态流转一遍（open→live→ended；无变化时纯函数自己短路）。 */
    private fun tickActivities() {
        host.scope.launch {
            host.updatePhone { WechatActivityOps.applyStatusFlow(it, it.nowMillis) }
        }
    }

    /** 地点显示名（用户改名优先）。 */
    private fun placeNameOf(data: WechatData, placeName: String): String =
        data.map?.places?.firstOrNull { it.name == placeName }?.displayName.orEmpty()

    /** 「我」此刻所在地点名（偶遇开场交代来处用）。 */
    private fun myPlaceNameOf(data: WechatData): String {
        val map = data.map ?: return ""
        return map.places.firstOrNull { it.name == map.myPlace }?.displayName
            ?.ifBlank { map.myFogRegion } ?: map.myFogRegion
    }

    private fun localPlaces(map: WxMapData?) = map?.places.orEmpty().filter { it.region.isBlank() }

    /** 当前会话选中的世界书：有会话级设置就用它（与聊天 `forSession` 同口径），否则回落全局设置。 */
    private suspend fun selectedWorldBookIds(data: WechatData): List<String> =
        data.sessionSettings?.worldBookIds ?: host.settingsStore.load().worldBookIds

    private fun requireSession(): Boolean {
        if (host.sessionId.value.isNullOrBlank()) {
            host.reportError(UiStrings.get(S.wx_nearby_error_no_session))
            return false
        }
        return true
    }

    /** busy 串行闸：进行中再来一次直接忽略（防连点）。 */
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
}

/**
 * 世界书角色 / 生成档案的人设文本读取（附近的人第 2 类实时读世界书条目，其余用结构化档案）。
 * 放在模块层是因为要碰 [WxModuleHost.dataStore]；core 的纯函数收不进 host。
 */
private object WechatGreetingProfile {

    /** 人设文本：世界书条目正文优先（实时读，条目被改跟着变；宏已展开），否则结构化档案。 */
    suspend fun personaOf(person: WxNearbyPerson, host: WxModuleHost): String {
        val ref = person.worldBookRef
        if (person.source == "worldbook" && ref != null) {
            val entry = runCatching {
                host.dataStore.readWorldBook(ref.bookId).entries.firstOrNull { it.id == ref.entryId }
            }.getOrNull()
            if (entry != null && entry.content.isNotBlank()) {
                val shared = host.sessionId.value?.let {
                    runCatching { host.comms.sharedContext(it, host.data.value) }.getOrNull()
                }
                val content = shared?.expand(entry.content) ?: entry.content
                return content.take(1200)
            }
        }
        return WechatGreetingOps.profileText(person)
    }
}
