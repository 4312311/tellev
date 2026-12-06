package app.tellev.core.wechat

import java.util.Calendar
import java.util.UUID

/**
 * The moments feed's pure logic, free of storage and providers (so the rules are unit-tested
 * directly): model output (`<moments>` blocks) merged into the feed, the user's own writes
 * (publish / like / comment / edit / delete), the cleanup when contacts leave, and the text
 * the story is given about the feed (`{{wxMoments}}`). [WechatComms] and [WechatViewModel]
 * persist what these compute.
 */
object WechatMomentsOps {

    /** The feed keeps only the most recent posts; older ones drop with their comments. */
    const val MAX_POSTS = 200

    /** Picture slots accepted per post; anything beyond is dropped at parse time. */
    const val MAX_IMAGES_PER_POST = 4

    /** New posts accepted from one reply (the prompts ask for 1–3). */
    const val MAX_NEW_POSTS_PER_REPLY = 5

    private fun newId(prefix: String): String =
        "$prefix-${System.currentTimeMillis()}-${UUID.randomUUID().toString().substring(0, 6)}"

    /** The number the next post gets; existing numbers never change. */
    fun nextNo(data: WechatData): Int = (data.moments.maxOfOrNull { it.no } ?: 0) + 1

    /** Posts (or comments) on the feed that still owe an interaction, for the orange bar. */
    fun awaitingCount(data: WechatData): Int =
        data.moments.count { it.awaitingInteractions } +
            data.moments.sumOf { post -> post.comments.count { it.awaitingReply } }

    // ----------------------------------------------------------------------
    // Model output → feed
    // ----------------------------------------------------------------------

    /** What merging `<moments>` blocks changed; see [applyMomentsBlocks]. */
    data class MomentApply(
        val data: WechatData,
        val addedPosts: Int = 0,
        val addedComments: Int = 0,
        val addedLikes: Int = 0,
        /** Lines whose author named nobody on the phone, or that referenced an unknown post. */
        val unrouted: Int = 0,
        /** (postId, imageId) of the picture slots that need generation. */
        val media: List<Pair<String, String>> = emptyList(),
        /** The posts this batch created, for the story-floor bookkeeping. */
        val createdPosts: List<WxMomentPost> = emptyList(),
        /** (postId, comment) this batch created, for the story-floor bookkeeping. */
        val createdComments: List<Pair<String, WxMomentComment>> = emptyList(),
        /** (postId, likerId) this batch created, for the story-floor bookkeeping. */
        val createdLikes: List<Pair<String, String>> = emptyList(),
    )

    /**
     * Merge parsed `<moments>` blocks into [data]. Posts are numbered from [nextNo]; a reply
     * contributes at most [MAX_NEW_POSTS_PER_REPLY] of them, dated within `[earliest, clock]`
     * (a post stamped later than "now" is pinned to it, one older than the feed has reached is
     * pinned to `earliest`). Likes and comments only reach posts that existed **before** this
     * batch — the hard rule that what a reply just wrote cannot be interacted with in the same
     * reply. Authors and likers must name a contact of the phone (the model never writes as
     * the user); unmatched lines are dropped and counted in [MomentApply.unrouted]. An
     * interaction with the user's own post clears its 待互动 marker; a reply by a post's author
     * to the user's comment clears that comment's 待回复 marker.
     */
    fun applyMomentsBlocks(
        data: WechatData,
        blocks: List<WechatReplyParser.MomentsBlock>,
        clock: Long,
        fromAi: Boolean,
        storyMessageId: String = "",
        earliest: Long = 0L,
    ): MomentApply {
        val byName = data.contacts.filter { !it.blocked }.associateBy { it.displayName() }
        val byNickname = data.contacts.filter { !it.blocked }.associateBy { it.nickname }
        val myName = data.userInfo.nickname.ifBlank { "User" }
        // 用户昵称留空时，界面上显示的是默认昵称——`replyTo` 写它也算回复用户。
        val myAliases = buildSet {
            if (data.userInfo.nickname.isNotBlank()) add(data.userInfo.nickname)
            add(app.tellev.core.i18n.UiStrings.get(app.tellev.core.i18n.S.wx_me_default_nickname))
            add("User")
        }

        fun contactOf(name: String?): WxContact? {
            val n = name?.trim().orEmpty()
            if (n.isEmpty()) return null
            return byName[n] ?: byNickname[n]
        }

        /**
         * Who a `replyTo` names: contacts as above, plus the user themselves — their comments
         * are answered by their nickname (or the default nickname shown when it is blank),
         * neither of which is on any contact list.
         */
        fun targetIdOf(name: String?): String? {
            val n = name?.trim().orEmpty()
            if (n.isEmpty()) return null
            if (n == myName || n in myAliases) return WX_ME
            return contactOf(name)?.id
        }

        // Interactions resolve against the feed as it was: the posts this reply writes are
        // out of reach for its own likes and comments.
        val existing = data.moments.associateBy { it.no }
        var no = nextNo(data)
        val posts = mutableListOf<WxMomentPost>()
        val likes = mutableListOf<Pair<Int, String>>() // postNo → liker id
        val comments = mutableListOf<Triple<Int, WxMomentComment, WxMomentComment?>>() // postNo, comment, cleared target
        var unrouted = 0

        for (block in blocks) {
            for (parsed in block.posts) {
                if (posts.size >= MAX_NEW_POSTS_PER_REPLY) break
                // The user is not a poster the model may write as.
                val author = contactOf(parsed.author)
                if (author == null) {
                    unrouted++
                    continue
                }
                val createdAt = resolveMomentTime(parsed.time, clock, earliest, clock)
                val images = parsed.imagePrompts.take(MAX_IMAGES_PER_POST).map {
                    WxMomentImage(id = newId("wxi"), prompt = it)
                }
                posts += WxMomentPost(
                    id = newId("wxp"),
                    no = no++,
                    contactId = author.id,
                    text = parsed.text,
                    images = images,
                    createdAtMillis = createdAt,
                    fromAi = fromAi,
                    storyMessageId = storyMessageId,
                )
            }
            for (parsed in block.likes) {
                val post = existing[parsed.postNo]
                val liker = contactOf(parsed.by)
                if (post == null || liker == null) {
                    unrouted++
                    continue
                }
                // A like given twice is the same like, not an error.
                if (liker.id !in post.likes) likes += post.no to liker.id
            }
            for (parsed in block.comments) {
                val post = existing[parsed.postNo]
                val author = contactOf(parsed.by)
                if (post == null || author == null) {
                    unrouted++
                    continue
                }
                // `replyTo` names the answered commenter: their latest comment on this post.
                val replied = parsed.replyTo?.let { name ->
                    post.comments.lastOrNull { it.authorId == targetIdOf(name) }
                }
                // 模型经常把「作者回复用户」写成不带 replyTo 的直接评论。作者在自己动态下
                // 评论、而用户正好有一条待回复的评论时，按回复处理（微信里这就是回复），
                // 义务才能真的被清掉；没有待回复评论时仍是普通评论。
                val implicitReply = replied == null && parsed.replyTo.isNullOrBlank() &&
                    author.id == post.contactId && post.contactId.isNotBlank()
                val answered = replied
                    ?: if (implicitReply) post.comments.lastOrNull { it.awaitingReply } else null
                val floor = maxOf(post.createdAtMillis, 0L)
                val createdAt = resolveMomentTime(parsed.time, clock, floor, clock)
                val comment = WxMomentComment(
                    id = newId("wxc"),
                    authorId = author.id,
                    text = parsed.text,
                    replyToId = answered?.id.orEmpty(),
                    createdAtMillis = createdAt,
                    fromAi = fromAi,
                    storyMessageId = storyMessageId,
                )
                // The post author answering the user's comment settles the 待回复 obligation.
                val cleared = answered?.takeIf {
                    it.awaitingReply && author.id == post.contactId && post.contactId.isNotBlank()
                }
                comments += Triple(post.no, comment, cleared)
            }
        }

        var moments = data.moments
        if (posts.isNotEmpty()) moments = moments + posts
        if (likes.isNotEmpty()) {
            val added = likes.groupBy({ it.first }, { it.second })
            moments = moments.map { post ->
                val fresh = added[post.no].orEmpty().filter { it !in post.likes }
                if (fresh.isEmpty()) post else post.copy(likes = post.likes + fresh)
            }
        }
        if (comments.isNotEmpty()) {
            val byPost = comments.groupBy({ it.first }, { it.second to it.third })
            moments = moments.map { post ->
                val fresh = byPost[post.no].orEmpty()
                if (fresh.isEmpty()) return@map post
                var updated = post.copy(comments = post.comments + fresh.map { it.first })
                if (post.contactId == WX_ME) {
                    // An interaction with the user's own post has arrived: it owes nothing more.
                    updated = updated.copy(awaitingInteractions = false)
                }
                val clearedIds = fresh.mapNotNull { it.second?.id }.toSet()
                if (clearedIds.isNotEmpty()) {
                    updated = updated.copy(comments = updated.comments.map {
                        if (it.id in clearedIds) it.copy(awaitingReply = false) else it
                    })
                }
                updated
            }
        }
        moments = trimmed(moments)
        return MomentApply(
            data = data.copy(moments = moments),
            addedPosts = posts.size,
            addedComments = comments.size,
            addedLikes = likes.size,
            unrouted = unrouted,
            media = posts.flatMap { post -> post.images.map { post.id to it.id } },
            createdPosts = posts,
            createdComments = comments.mapNotNull { (postNo, comment, _) ->
                existing[postNo]?.id?.let { it to comment }
            },
            createdLikes = likes.mapNotNull { (postNo, liker) ->
                existing[postNo]?.id?.let { it to liker }
            },
        )
    }

    /** The feed capped to its newest [MAX_POSTS] (by post number); the rest drop with their comments. */
    private fun trimmed(moments: List<WxMomentPost>): List<WxMomentPost> =
        if (moments.size <= MAX_POSTS) moments else moments.sortedByDescending { it.no }.take(MAX_POSTS)

    /**
     * A stamped moments time in epoch millis: missing fields come from [upper] (the phone's
     * "now"), then the result is pinned into `[lower, upper]`. Unlike chat lines there is no
     * "ahead means yesterday" reading — the prompts date posts into the reached past, and a
     * sloppy future stamp simply means "now".
     */
    fun resolveMomentTime(time: WechatReplyParser.ParsedTime?, upper: Long, lower: Long, clock: Long): Long {
        if (time == null) return upper
        val cal = Calendar.getInstance()
        cal.timeInMillis = clock
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.set(Calendar.HOUR_OF_DAY, time.hour)
        cal.set(Calendar.MINUTE, time.minute)
        if (time.year > 0) cal.set(Calendar.YEAR, time.year)
        if (time.month > 0) {
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.set(Calendar.MONTH, time.month - 1)
            cal.set(Calendar.DAY_OF_MONTH, time.day.coerceIn(1, cal.getActualMaximum(Calendar.DAY_OF_MONTH)))
        }
        return cal.timeInMillis.coerceIn(minOf(lower, upper), upper)
    }

    // ----------------------------------------------------------------------
    // The user's own writes
    // ----------------------------------------------------------------------

    /** The user's own post (v1: text only), stamped with the phone clock, awaiting interactions. */
    fun userPost(data: WechatData, id: String, text: String, clock: Long): WechatData = data.copy(
        moments = trimmed(data.moments + WxMomentPost(
            id = id,
            no = nextNo(data),
            contactId = WX_ME,
            text = text,
            createdAtMillis = clock,
            awaitingInteractions = true,
        )),
    )

    /** The phone with the user's like on [postId] toggled (likes carry no time). */
    fun toggleMyLike(data: WechatData, postId: String): WechatData = data.copy(
        moments = data.moments.map { post ->
            if (post.id != postId) post else post.copy(
                likes = if (WX_ME in post.likes) post.likes - WX_ME else post.likes + WX_ME,
            )
        },
    )

    /**
     * The user comments (or replies to [replyToId]) under [postId]. Under a contact's post the
     * comment starts a 待回复 obligation; under the user's own post none arises.
     */
    fun userComment(data: WechatData, postId: String, commentId: String, text: String, clock: Long, replyToId: String = ""): WechatData =
        data.copy(
            moments = data.moments.map { post ->
                if (post.id != postId) post else post.copy(comments = post.comments + WxMomentComment(
                    id = commentId,
                    authorId = WX_ME,
                    text = text,
                    replyToId = replyToId,
                    createdAtMillis = clock,
                    // Under a contact's post the comment starts a 待回复 obligation; under the
                    // user's own post (contactId = WX_ME) none arises.
                    awaitingReply = post.contactId != WX_ME,
                ))
            },
        )

    /** The post [postId] saying [text] instead (long-press → 编辑). */
    fun editedPost(data: WechatData, postId: String, text: String): WechatData = data.copy(
        moments = data.moments.map { if (it.id == postId) it.copy(text = text) else it },
    )

    /** The feed without the post [postId]; its comments go with it. */
    fun deletedPost(data: WechatData, postId: String): WechatData = scrubImports(data.copy(
        moments = data.moments.filterNot { it.id == postId },
    ), setOf(postId), emptySet(), emptySet())

    /** The comment [commentId] saying [text] instead; replies to it keep pointing at it. */
    fun editedComment(data: WechatData, postId: String, commentId: String, text: String): WechatData = data.copy(
        moments = data.moments.map {
            if (it.id != postId) it else it.copy(comments = it.comments.map {
                if (it.id == commentId) it.copy(text = text) else it
            })
        },
    )

    /**
     * The comment [commentId] deleted, together with the replies to it — which also ends any
     * 待回复 obligation it carried.
     */
    fun deletedComment(data: WechatData, postId: String, commentId: String): WechatData {
        val post = data.momentPost(postId) ?: return data
        val gone = mutableSetOf(commentId)
        var changed = true
        while (changed) {
            changed = false
            for (comment in post.comments) {
                if (comment.replyToId in gone && comment.id !in gone) {
                    gone += comment.id
                    changed = true
                }
            }
        }
        return scrubImports(data.copy(
            moments = data.moments.map {
                if (it.id != postId) it else it.copy(comments = it.comments.filterNot { c -> c.id in gone })
            },
        ), emptySet(), gone, emptySet())
    }

    // ----------------------------------------------------------------------
    // Contacts leaving the phone
    // ----------------------------------------------------------------------

    /**
     * The feed after contacts [removedIds] have left: their posts go (comments with them),
     * their likes and comments on the remaining posts too, and replies to their removed
     * comments go as well. A contact the user blocked stays on the feed but is filtered out of
     * every request, so it produces nothing new ([applyMomentsBlocks] drops their names).
     */
    fun cleanupRemovedContacts(data: WechatData, removedIds: Set<String>): WechatData {
        if (removedIds.isEmpty()) return data
        val goneComments = mutableSetOf<Pair<String, String>>() // postId to commentId
        val moments = data.moments.mapNotNull { post ->
            if (post.contactId in removedIds) {
                post.comments.forEach { goneComments += post.id to it.id }
                return@mapNotNull null
            }
            var updated = post.copy(
                likes = post.likes.filterNot { it in removedIds },
                comments = post.comments.filterNot { it.authorId in removedIds },
            )
            post.comments.forEach { if (it.authorId in removedIds) goneComments += post.id to it.id }
            // Replies to comments that just left go too, recursively.
            var changed = true
            while (changed) {
                changed = false
                val gone = goneComments.map { it.second }.toSet()
                val dropped = updated.comments.filter { it.replyToId.isNotBlank() && it.replyToId in gone }
                if (dropped.isNotEmpty()) {
                    dropped.forEach { goneComments += post.id to it.id }
                    updated = updated.copy(comments = updated.comments - dropped.toSet())
                    changed = true
                }
            }
            updated
        }
        return scrubImports(
            data.copy(moments = trimmed(moments)),
            removedIds,
            goneComments.map { it.second }.toSet(),
            removedIds,
        )
    }

    /**
     * Drop the deleted / gone items from every floor's import record, so the floor counts as
     * read and does not bring them back (the same rule as [WechatReplyAssembler.deletedMessage]).
     * Likes of a removed liker are withdrawn by matching their id.
     */
    private fun scrubImports(
        data: WechatData,
        removedPostIds: Set<String>,
        removedCommentIds: Set<String>,
        removedLikers: Set<String>,
    ): WechatData {
        if (removedPostIds.isEmpty() && removedCommentIds.isEmpty() && removedLikers.isEmpty()) return data
        return data.copy(
            storyImports = data.storyImports.map { import -> import.copy(
                momentPostIds = import.momentPostIds - removedPostIds,
                momentCommentIds = import.momentCommentIds.filterNot { entry ->
                    entry.substringAfterLast(':') in removedCommentIds
                },
                momentLikes = import.momentLikes.filterNot { entry ->
                    entry.substringAfterLast(':') in removedLikers
                },
            ) },
        )
    }

    // ----------------------------------------------------------------------
    // What the story is told about the feed ({{wxMoments}})
    // ----------------------------------------------------------------------

    /**
     * The feed for the story's request, newest post first, at most [maxMoments] of them —
     * except posts that owe an interaction (or whose comment does), which ride along however
     * many newer posts there are: the story must see what it is asked to respond to. Lines
     * carry the stable `#no` the model's `<like post="…">` / `<comment post="…">` reference.
     */
    fun injectText(data: WechatData, maxMoments: Int): String {
        if (data.moments.isEmpty()) return "朋友圈（还没有任何动态）"
        val owing = data.moments.filter { it.awaitingInteractions || it.comments.any { c -> c.awaitingReply } }.toSet()
        val selected = (data.moments.sortedByDescending { it.no }.take(maxMoments.coerceAtLeast(1)) + owing).distinct()
            .sortedByDescending { it.no }
        val sb = StringBuilder("朋友圈（最近 ").append(selected.size).append(" 条，# 后的编号供你引用）：\n")
        selected.forEachIndexed { index, post ->
            if (index > 0) sb.append('\n')
            sb.append("#").append(post.no).append(' ').append(data.momentPromptName(post.contactId)).append(' ')
                .append(formatFull(post.createdAtMillis)).append("：").append(post.text)
            if (post.images.isNotEmpty()) {
                sb.append(" [图片: ").append(post.images.joinToString("；") { it.prompt }).append(']')
            }
            if (post.awaitingInteractions) {
                sb.append('\n').append("（").append(data.momentPromptName(post.contactId))
                    .append(" 刚发的动态，还没有人评论点赞）")
            }
            if (post.likes.isNotEmpty()) {
                sb.append('\n').append("赞：").append(post.likes.joinToString("、") { data.momentPromptName(it) })
            }
            if (post.comments.isNotEmpty()) {
                sb.append('\n').append("评论：")
                post.comments.forEachIndexed { ci, comment ->
                    sb.append('\n').append(post.no).append('.').append(ci + 1).append(' ')
                        .append(data.momentPromptName(comment.authorId)).append(' ').append(formatClock(comment.createdAtMillis))
                    if (comment.replyToId.isNotBlank()) {
                        val target = post.comments.firstOrNull { it.id == comment.replyToId }
                        if (target != null) sb.append(" 回复 ").append(data.momentPromptName(target.authorId))
                    }
                    sb.append(": ").append(comment.text)
                    if (comment.awaitingReply) {
                        sb.append("（").append(data.momentPromptName(post.contactId)).append(" 尚未回复）")
                    }
                }
            }
        }
        return sb.toString()
    }

    /**
     * What still owes an interaction, for the 生成互动 request's user turn: the user's posts
     * nobody has touched and the user's comments the post authors have not answered.
     */
    fun awaitingSummary(data: WechatData): String {
        val lines = mutableListOf<String>()
        for (post in data.moments.sortedByDescending { it.no }) {
            if (post.awaitingInteractions) {
                lines += "- 你刚发的动态 #${post.no}「${post.text}」还没有任何互动"
            }
            for ((ci, comment) in post.comments.withIndex()) {
                if (comment.awaitingReply) {
                    lines += "- 你在 #${post.no}（${data.momentPromptName(post.contactId)} 的动态）下的评论 " +
                        "${post.no}.${ci + 1}「${comment.text}」，作者还没有回复"
                }
            }
        }
        return lines.joinToString("\n")
    }

    private fun formatFull(millis: Long): String =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(millis))

    private fun formatClock(millis: Long): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(millis))
}
