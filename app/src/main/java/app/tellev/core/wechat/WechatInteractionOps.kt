package app.tellev.core.wechat

import java.util.Locale

/**
 * 「用户和对端在动态 / 朋友圈里互动过」的只读汇总（2026-12-26）。
 *
 * 聊天回复的上下文此前完全看不到动态与朋友圈：临时会话只有「给第 N 条点过赞」这种编号，
 * 正式私聊 / 群聊什么都没有。这里把**真实发生过的互动**（用户赞 / 评论过对方的帖子，或对方
 * 赞 / 评论过用户的帖子）整理成一小段提示词材料，供私聊 / 临时聊天 / 群聊复用；没互动过的
 * 帖子一律不出现（用户拍板：没互动的不注入）。
 *
 * 点赞不触发任何 AI 请求，但被点赞的人要在自己的生成里「知道」——本函数把这层事实写进
 * 上下文，动态批量回复 / 朋友圈生成互动 / 聊天回复都能读到。
 *
 * 数据源三份：`localFeed`（同城动态）、`moments`（联系人朋友圈 + 我的）、未转正附近人的
 * `person.moments`（转正 / 同名关联后会迁进 `moments`，这里按 id 去重兜底）。
 */
internal object WechatInteractionOps {

    /** 一次注入最多列几条（私聊 / 群聊共用；群聊人多也不无限膨胀）。 */
    const val MAX_ITEMS = 10

    private const val POST_MAX_CHARS = 80
    private const val COMMENT_MAX_CHARS = 60

    /**
     * 互动汇总。空串 = 没有任何互动（调用方不插段）。[header] 是段标题（私聊 / 群聊 / 临时
     * 会话可以各用一句），输出整段（含标题与「只列真实互动」的说明）。
     */
    fun interactedText(
        data: WechatData,
        peerIds: Collection<String>,
        header: String = "你和 TA 在微信里的互动",
        maxItems: Int = MAX_ITEMS,
    ): String {
        val peers = peerIds.filter { it.isNotBlank() && it != WX_ME }.toSet()
        if (peers.isEmpty()) return ""
        val items = mutableListOf<Item>()
        collectFeed(data, peers, items)
        collectMoments(data, data.moments, peers, items)
        collectPersonMoments(data, peers, items)
        val kept = items
            .sortedByDescending { it.atMillis }
            .distinctBy { it.key }
            .take(maxItems.coerceAtLeast(1))
        if (kept.isEmpty()) return ""
        return buildString {
            append("【").append(header).append("】\n")
            append("（只列用户和对方真实发生过的点赞 / 评论；没互动过的动态不要提，也不要编造别的动态。可以自然带到聊天里，不必逐条复述。）\n")
            kept.forEach { item ->
                append("- ").append(item.kind).append("｜").append(item.authorName).append("：")
                    .append(clip(item.text, POST_MAX_CHARS))
                if (item.place.isNotBlank()) append("（").append(item.place).append("）")
                append("｜").append(item.facts.joinToString("；"))
                val at = time(item.atMillis)
                if (at.isNotBlank()) append("（").append(at).append("）")
                append('\n')
            }
        }.trimEnd()
    }

    private fun collectFeed(data: WechatData, peers: Set<String>, out: MutableList<Item>) {
        data.localFeed?.posts.orEmpty().forEach { post ->
            val authorName = WechatLocalFeedOps.authorName(data, post.authorId, post.authorKind)
                ?: return@forEach
            val isMine = post.authorId == WX_ME || post.authorKind == WechatLocalFeedOps.KIND_ME
            val authorIsPeer = !isMine && post.authorId in peers
            val userComments = post.comments.filter { it.authorId == WX_ME }
            val peerComments = post.comments.filter { it.authorId in peers }
            val userLiked = WX_ME in post.likes
            val peerLikes = post.likes.filter { it in peers }
            val facts = when {
                authorIsPeer && (userLiked || userComments.isNotEmpty()) -> buildList {
                    if (userLiked) add("用户赞过这条")
                    userComments.forEach { add("用户评论「${clip(it.text, COMMENT_MAX_CHARS)}」") }
                    val firstUserCommentAt = userComments.minOfOrNull { it.createdAtMillis } ?: Long.MAX_VALUE
                    post.comments
                        .filter { it.authorId == post.authorId && it.fromAi && it.createdAtMillis >= firstUserCommentAt }
                        .forEach { add("${authorName}回复「${clip(it.text, COMMENT_MAX_CHARS)}」") }
                }
                isMine && (peerLikes.isNotEmpty() || peerComments.isNotEmpty()) -> buildList {
                    if (peerLikes.isNotEmpty()) {
                        add(peerLikes.joinToString("、") { nameOf(data, it) } + "赞过这条")
                    }
                    peerComments.forEach { add("${nameOf(data, it.authorId)}评论「${clip(it.text, COMMENT_MAX_CHARS)}」") }
                }
                else -> emptyList()
            }
            if (facts.isEmpty()) return@forEach
            out += Item(
                key = "feed:" + post.id,
                kind = "同城动态",
                authorName = authorName,
                text = post.text,
                place = placeName(data, post.placeName),
                facts = facts,
                atMillis = (post.comments.maxOfOrNull { it.createdAtMillis } ?: 0L)
                    .coerceAtLeast(post.createdAtMillis),
            )
        }
    }

    private fun collectMoments(
        data: WechatData,
        posts: List<WxMomentPost>,
        peers: Set<String>,
        out: MutableList<Item>,
    ) {
        posts.forEach { post ->
            val isMine = post.contactId.isBlank() || post.contactId == WX_ME || post.contactId == WX_MOMENT_ME
            val authorIsPeer = !isMine && post.contactId in peers
            val authorName = if (isMine) data.momentPromptName(WX_ME) else nameOf(data, post.contactId)
            val userComments = post.comments.filter { it.authorId == WX_ME || it.authorId == WX_MOMENT_ME }
            val peerComments = post.comments.filter { it.authorId in peers }
            val userLiked = WX_ME in post.likes || WX_MOMENT_ME in post.likes
            val peerLikes = post.likes.filter { it in peers }
            val facts = when {
                authorIsPeer && (userLiked || userComments.isNotEmpty()) -> buildList {
                    if (userLiked) add("用户赞过这条")
                    userComments.forEach { add("用户评论「${clip(it.text, COMMENT_MAX_CHARS)}」") }
                    val firstUserCommentAt = userComments.minOfOrNull { it.createdAtMillis } ?: Long.MAX_VALUE
                    post.comments
                        .filter { it.authorId == post.contactId && it.fromAi && it.createdAtMillis >= firstUserCommentAt }
                        .forEach { add("${authorName}回复「${clip(it.text, COMMENT_MAX_CHARS)}」") }
                }
                isMine && (peerLikes.isNotEmpty() || peerComments.isNotEmpty()) -> buildList {
                    if (peerLikes.isNotEmpty()) {
                        add(peerLikes.joinToString("、") { nameOf(data, it) } + "赞过这条")
                    }
                    peerComments.forEach { add("${nameOf(data, it.authorId)}评论「${clip(it.text, COMMENT_MAX_CHARS)}」") }
                }
                else -> emptyList()
            }
            if (facts.isEmpty()) return@forEach
            out += Item(
                key = "moment:" + post.id,
                kind = "朋友圈",
                authorName = authorName,
                text = post.text,
                place = post.location.orEmpty(),
                facts = facts,
                atMillis = (post.comments.maxOfOrNull { it.createdAtMillis } ?: 0L)
                    .coerceAtLeast(post.createdAtMillis),
            )
        }
    }

    /** 未转正附近人的朋友圈还在 `person.moments` 里（转正 / 同名关联后才迁进主流）。 */
    private fun collectPersonMoments(data: WechatData, peers: Set<String>, out: MutableList<Item>) {
        data.nearbyPeople.filter { it.id in peers }.forEach { person ->
            person.moments.forEach { post ->
                val userComments = post.comments.filter { it.authorId == WX_ME || it.authorId == WX_MOMENT_ME }
                val userLiked = WX_ME in post.likes || WX_MOMENT_ME in post.likes
                if (!userLiked && userComments.isEmpty()) return@forEach
                val facts = buildList {
                    if (userLiked) add("用户赞过这条")
                    userComments.forEach { add("用户评论「${clip(it.text, COMMENT_MAX_CHARS)}」") }
                    val firstUserCommentAt = userComments.minOfOrNull { it.createdAtMillis } ?: Long.MAX_VALUE
                    post.comments
                        .filter { it.authorId == person.id && it.fromAi && it.createdAtMillis >= firstUserCommentAt }
                        .forEach { add("${person.name}回复「${clip(it.text, COMMENT_MAX_CHARS)}」") }
                }
                out += Item(
                    key = "moment:" + post.id,
                    kind = "朋友圈",
                    authorName = person.name,
                    text = post.text,
                    place = post.location.orEmpty(),
                    facts = facts,
                    atMillis = (post.comments.maxOfOrNull { it.createdAtMillis } ?: 0L)
                        .coerceAtLeast(post.createdAtMillis),
                )
            }
        }
    }

    private fun nameOf(data: WechatData, id: String): String = when {
        id == WX_ME || id == WX_MOMENT_ME || id.isBlank() -> data.momentPromptName(WX_ME)
        else -> data.contact(id)?.displayName()
            ?: data.nearbyPeople.firstOrNull { it.id == id }?.name
            ?: data.momentPromptName(id)
    }

    private fun placeName(data: WechatData, raw: String): String =
        raw.takeIf { it.isNotBlank() }
            ?.let { name -> data.map?.places?.firstOrNull { it.name == name }?.displayName ?: name }
            ?: ""

    private fun time(millis: Long): String =
        WechatTimeFormat.fullDateTime(millis, Locale.CHINA)

    private fun clip(text: String, max: Int): String {
        val oneLine = text.trim().replace('\n', ' ')
        return if (oneLine.length <= max) oneLine else oneLine.take(max) + "…"
    }

    private data class Item(
        val key: String,
        val kind: String,
        val authorName: String,
        val text: String,
        val place: String,
        val facts: List<String>,
        val atMillis: Long,
    )
}