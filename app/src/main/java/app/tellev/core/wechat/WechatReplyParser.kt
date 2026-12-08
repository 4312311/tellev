package app.tellev.core.wechat

import java.util.Calendar

/**
 * Parsers for the phone module's own output formats (original design).
 *
 * Chat replies: the model wraps its output in a `<wechat date="…" chatType="…" chatName="…">`
 * block; each line is one message, `[HH:mm] [类型]发送人: 内容`. Everything outside the block
 * (preambles, closing remarks, inlined `<think>` reasoning) is discarded; a reply without the
 * block still parses line-by-line. Contact generation: `昵称|备注|性别|关系|人设简介` rows
 * separated by pipes. Everything is tolerant: malformed lines are dropped rather than crashing.
 */
object WechatReplyParser {

    /** Tolerated slack when a stamped time is "in the future" relative to the phone clock. */
    private const val FUTURE_SLACK_MS = 2L * 60 * 1000

    /**
     * One message line of a reply. [type] is a `WX_MSG_*` constant; [text] is the text, the voice
     * transcript, the normalized `[image]…[/image]` / `[video]…[/video]` tag, or the reply text
     * of a quote. The payload fields are filled per type: red packet / transfer amount, the
     * greeting / description / street address, the transfer recipient or place name.
     */
    data class ParsedLine(
        val sender: String?,
        val text: String,
        val type: String = WX_MSG_TEXT,
        val time: ParsedTime? = null,
        val amount: String = "",
        val note: String = "",
        val targetName: String = "",
        val quoteSender: String? = null,
        val quoteText: String = "",
    )

    /**
     * Message time from the line prefix. Missing fields are 0: `[HH:mm]` has no date,
     * `[MM-dd HH:mm]` has no year, `[yyyy-MM-dd HH:mm]` is complete.
     */
    data class ParsedTime(
        val year: Int = 0,
        val month: Int = 0,
        val day: Int = 0,
        val hour: Int,
        val minute: Int,
    )

    /**
     * Leading speaker prefix, e.g. `小明: 你好` / `小明：你好`. Brackets are excluded so a
     * malformed time stamp (`[25:00] …`) stays part of the text; the `(?!//)` keeps URLs
     * intact (`https://…` is not a speaker called `https`). Numeric-only candidates are
     * rejected in code (see [splitSenderPrefix]).
     */
    private val SENDER_PREFIX = Regex("""^([^:：\n\[\]【】]{1,24})[:：](?!\s*/)\s*""")

    /** Leading timestamp prefix inside brackets: `[HH:mm]`, `[MM-dd HH:mm]` or `[yyyy-MM-dd HH:mm]`. */
    private val TIME_BRACKETED =
        Regex("""^\[(?:(\d{4})-(\d{1,2})-(\d{1,2})|(\d{1,2})-(\d{1,2}))?\s*(\d{1,2}):(\d{2})\]\s*""")

    /** The same stamps without the brackets the prompt asks for (models drop them at times). */
    private val TIME_BARE_DATED = Regex("""^(\d{1,2})-(\d{1,2})\s+(\d{1,2}):(\d{2})\s+""")
    private val TIME_BARE = Regex("""^(\d{1,2}):(\d{2})\s+""")

    /** Inlined reasoning blocks some models mix into the content field. */
    private val THINK_BLOCK = Regex("""<think(?:ing)?>[\s\S]*?</think(?:ing)?>""", RegexOption.IGNORE_CASE)

    /**
     * The wrapper block the prompt asks for; its content is the whole reply. The opening tag
     * carries `date="yyyy-mm-dd" chatType="私聊|群聊" chatName="…"`: the block then says on its
     * own which conversation and day it belongs to, so replies lifted out of the story chat can
     * be routed too.
     */
    private val WECHAT_BLOCK = Regex("""<wechat\s*([^>]*)>([\s\S]*?)</wechat\s*>""", RegexOption.IGNORE_CASE)

    /** One `name="value"` attribute of the opening tag (straight or curly quotes). */
    private val BLOCK_ATTR = Regex("""(\w+)\s*=\s*["“]([^"”]*)["”]""")

    /** The block's `date="yyyy-mm-dd"`. */
    private val BLOCK_DATE = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""")

    /**
     * Message type tag in front of the sender: `[文本]江棠: 在吗`. English image/video tags are
     * not type tags — at the start of a line they are the prompt tag itself (no sender).
     */
    private val TYPE_TAG = Regex(
        """^\[(文本|text|语音|voice|图片|照片|视频|红包|hongbao|redpacket|转账|transfer|定位|位置|location|引用|quote)\]""",
        RegexOption.IGNORE_CASE,
    )

    /** Type-tag spellings folded onto the `WX_MSG_*` constants. */
    private val TYPE_ALIASES = mapOf(
        "文本" to WX_MSG_TEXT, "text" to WX_MSG_TEXT,
        "语音" to WX_MSG_VOICE, "voice" to WX_MSG_VOICE,
        "图片" to WX_MSG_IMAGE, "照片" to WX_MSG_IMAGE,
        "视频" to WX_MSG_VIDEO,
        "红包" to WX_MSG_REDPACKET, "hongbao" to WX_MSG_REDPACKET, "redpacket" to WX_MSG_REDPACKET,
        "转账" to WX_MSG_TRANSFER, "transfer" to WX_MSG_TRANSFER,
        "定位" to WX_MSG_LOCATION, "位置" to WX_MSG_LOCATION, "location" to WX_MSG_LOCATION,
        "引用" to WX_MSG_QUOTE, "quote" to WX_MSG_QUOTE,
    )

    /** The first number of an amount (`66.66元`, `¥500`). */
    private val AMOUNT = Regex("""\d+(?:\.\d{1,2})?""")

    /** Closing tag of any paired media notation, e.g. `[/img]`. */
    private val ANY_CLOSE_TAG = Regex("""\[/[^\]\s]+\]\s*$""")

    /**
     * Opening media markers at the start of a line body: the app's own tags plus the Chinese
     * notation image-gen world books ask for (`[图片]（中文描述）（英文提示词）`).
     */
    private val MEDIA_HEAD = Regex("""^\[(image|img|photo|图片|照片|video|视频)\]""", RegexOption.IGNORE_CASE)

    /**
     * Inner text of the last top-level parenthesised group of the Chinese notation, which is
     * where image-gen world books put the English prompt. Depth-matched so a prompt that itself
     * contains brackets (`(man offscreen)`) is kept whole.
     */
    private fun lastParenGroup(body: String): String? {
        val close = body.lastOrNull() ?: return null
        if (close != '）' && close != ')') return null
        var depth = 0
        for (i in body.indices.reversed()) {
            when (body[i]) {
                '）', ')' -> depth++
                '（', '(' -> {
                    depth--
                    if (depth == 0) return body.substring(i + 1, body.length - 1).trim()
                }
            }
        }
        return null
    }

    /** The `<wechat>` block of a reply: its body and what the opening tag declares. */
    data class ReplyBlock(
        val body: String,
        /** `date="yyyy-mm-dd"` of the tag (time of day 0); null when absent or not a date. */
        val date: ParsedTime?,
        /** [WX_CHAT_SINGLE] / [WX_CHAT_GROUP] read from `chatType`; null when absent. */
        val chatType: String?,
        /** `chatName` of the tag (the peer or the group); null when absent. */
        val chatName: String?,
    )

    // ----------------------------------------------------------------------
    // Moments blocks: <post> / <like> / <comment> lines of a <moments> block
    // ----------------------------------------------------------------------

    /**
     * One `<post id="7" author="…" time="…" images="a|b">text</post>` line of a moments block.
     * [id] is the declared number of a new post; blank when the model left it off (the assembler
     * then numbers the post by its position among the batch).
     */
    data class ParsedMomentPost(
        val id: String,
        val author: String,
        val text: String,
        val time: ParsedTime?,
        /** English image prompts; more than four are dropped by the assembler. */
        val imagePrompts: List<String>,
    )

    /** One `<like post="4" by="…"/>` line; [post] is the referenced post's number as written. */
    data class ParsedMomentLike(val post: String, val by: String)

    /**
     * One `<comment id="7.1" post="7" by="…" time="…" replyTo="7.1">text</comment>` line.
     * [id] is the declared comment number (`动态号.序号`); [replyTo] the answered comment's
     * number (blank = a direct comment on the post). Both are kept as written — the assembler
     * assigns the real numbers and keeps the written ones as aliases.
     */
    data class ParsedMomentComment(
        val id: String,
        val post: String,
        val by: String,
        val text: String,
        val time: ParsedTime?,
        val replyTo: String,
    )

    /** One `<moments>` block: everything the model wrote into it, in order. */
    data class MomentsBlock(
        val posts: List<ParsedMomentPost>,
        val likes: List<ParsedMomentLike>,
        val comments: List<ParsedMomentComment>,
    )

    private val MOMENTS_BLOCK = Regex("""<moments\s*>([\s\S]*?)</moments\s*>""", RegexOption.IGNORE_CASE)
    private val MOMENT_POST = Regex("""<post\s*([^>]*)>([\s\S]*?)</post\s*>""", RegexOption.IGNORE_CASE)
    private val MOMENT_LIKE = Regex("""<like\s+([^>]*?)/?\s*>\s*(?:</like\s*>)?""", RegexOption.IGNORE_CASE)
    private val MOMENT_COMMENT = Regex("""<comment\s*([^>]*)>([\s\S]*?)</comment\s*>""", RegexOption.IGNORE_CASE)

    /** `HH:mm` (same day) or `yyyy-MM-dd HH:mm` (also `/`); null when neither. */
    private fun momentTime(raw: String?): ParsedTime? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val dated = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})[ T]+(\d{1,2}):(\d{2})""").find(text)
        if (dated != null) {
            return parsedTime(
                dated.groupValues[1].toInt(), dated.groupValues[2].toInt(), dated.groupValues[3].toInt(),
                dated.groupValues[4].toInt(), dated.groupValues[5].toInt(),
            )
        }
        val bare = Regex("""(\d{1,2}):(\d{2})""").find(text) ?: return null
        return parsedTime(0, 0, 0, bare.groupValues[1].toInt(), bare.groupValues[2].toInt())
    }

    /** Every `<moments>` block of a text, in order (phone requests and story floors share it). */
    fun extractMomentsBlocks(reply: String): List<MomentsBlock> {
        val withoutThink = THINK_BLOCK.replace(reply, " ")
        return MOMENTS_BLOCK.findAll(withoutThink).map { match ->
            val body = CURRENT_TIME_TAG.replace(match.groupValues[1], " ")
            val posts = mutableListOf<ParsedMomentPost>()
            val likes = mutableListOf<ParsedMomentLike>()
            val comments = mutableListOf<ParsedMomentComment>()
            for (post in MOMENT_POST.findAll(body)) {
                val attrs = blockAttrs(post.groupValues[1])
                val text = post.groupValues[2].trim()
                val author = attrs["author"]?.trim().orEmpty()
                if (author.isEmpty() || text.isEmpty()) continue
                val images = attrs["images"]?.split('|', '｜')
                    ?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                posts += ParsedMomentPost(
                    attrs["id"].orEmpty().trim().removePrefix("#"),
                    author, text, momentTime(attrs["time"]), images,
                )
            }
            for (like in MOMENT_LIKE.findAll(body)) {
                val attrs = blockAttrs(like.groupValues[1])
                val post = attrs["post"]?.trim()?.removePrefix("#").orEmpty()
                val by = attrs["by"]?.trim().orEmpty()
                if (post.isEmpty() || by.isEmpty()) continue
                likes += ParsedMomentLike(post, by)
            }
            for (comment in MOMENT_COMMENT.findAll(body)) {
                val attrs = blockAttrs(comment.groupValues[1])
                val post = attrs["post"]?.trim()?.removePrefix("#").orEmpty()
                val by = attrs["by"]?.trim().orEmpty()
                val text = comment.groupValues[2].trim()
                if (post.isEmpty() || by.isEmpty() || text.isEmpty()) continue
                comments += ParsedMomentComment(
                    attrs["id"].orEmpty().trim().removePrefix("#"),
                    post, by, text, momentTime(attrs["time"]),
                    attrs["replyto"].orEmpty().trim().removePrefix("#"),
                )
            }
            MomentsBlock(posts, likes, comments)
        }.toList()
    }

    /** `name="value"` attributes of one moments line's opening tag (keys lower-cased). */
    private fun blockAttrs(raw: String): Map<String, String> =
        BLOCK_ATTR.findAll(raw).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }

    /**
     * Reduce a raw model reply to its first `<wechat>` block: strip inlined thinking, read the
     * opening tag's attributes and keep the block's body (or the whole text when there is no
     * block). A story floor can hold several blocks — [extractReplyBlocks] reads them all.
     */
    fun extractReplyBlock(reply: String): ReplyBlock {
        val withoutThink = THINK_BLOCK.replace(reply, " ")
        val match = WECHAT_BLOCK.find(withoutThink)
            ?: return ReplyBlock(withoutThink.trim(), null, null, null)
        return toReplyBlock(match)
    }

    /** Every `<wechat>` block of a text, in order (a story floor may talk to several windows). */
    fun extractReplyBlocks(reply: String): List<ReplyBlock> =
        WECHAT_BLOCK.findAll(THINK_BLOCK.replace(reply, " ")).map { toReplyBlock(it) }.toList()

    /** An opening `<wechat …>` / `<moments>` tag (its name captured). */
    private val PHONE_BLOCK_OPEN = Regex("""<(wechat|moments)\b[^>]*>""", RegexOption.IGNORE_CASE)

    /**
     * Char ranges of a floor that the phone owns: the bodies of every closed `<wechat …>` /
     * `<moments>` block, plus a trailing open block without its close tag yet (a reply still
     * streaming, or a model that forgot the closer) — everything from that tag to the end.
     * Media tags inside these ranges belong to the phone: the story's media pipeline must not
     * generate them (the phone imports the block and generates there), while the occurrence
     * numbering still comes from the unmasked scan, so callers skip matches by position.
     */
    fun phoneBlockRanges(reply: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        for (match in WECHAT_BLOCK.findAll(reply)) match.groups[2]?.let { ranges += it.range }
        for (match in MOMENTS_BLOCK.findAll(reply)) match.groups[1]?.let { ranges += it.range }
        // Only the last open tag can be unclosed — earlier ones are inside blocks covered above.
        val lastOpen = PHONE_BLOCK_OPEN.findAll(reply).lastOrNull()
        if (lastOpen != null) {
            val name = lastOpen.groupValues[1].lowercase()
            val close = if (name == "moments") "</moments" else "</wechat"
            if (reply.indexOf(close, lastOpen.range.last, ignoreCase = true) < 0) {
                ranges += lastOpen.range.last + 1 until reply.length
            }
        }
        return ranges
    }

    private fun toReplyBlock(match: MatchResult): ReplyBlock {
        val attrs = BLOCK_ATTR.findAll(match.groupValues[1])
            .associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }
        val date = attrs["date"]?.let { BLOCK_DATE.find(it) }?.let { m ->
            parsedTime(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), 0, 0)
        }
        val chatType = attrs["chattype"]?.let { value ->
            when {
                value.contains('群') || value.equals("group", ignoreCase = true) -> WX_CHAT_GROUP
                value.contains('私') || value.contains('单') || value.equals("single", ignoreCase = true) -> WX_CHAT_SINGLE
                else -> null
            }
        }
        return ReplyBlock(match.groupValues[2].trim(), date, chatType, attrs["chatname"])
    }

    /** The message lines of a reply: its `<wechat>` block body, or the whole text. */
    fun extractReplyBody(reply: String): String = extractReplyBlock(reply).body

    /**
     * Split a model reply into message lines. Blank lines, markdown fences and pure-decoration
     * lines are dropped. Every line is `[date time] [类型]发送人: 内容` (see [parseMessageLine]);
     * a time of day inherits the date of the block's opening tag. The older line forms (no type
     * tag, `[image]…[/image]` prompt lines without a sender) still parse.
     */
    fun parseLines(reply: String): List<ParsedLine> = parseBlock(extractReplyBlock(reply))

    /** The message lines of one already extracted block. */
    fun parseBlock(block: ReplyBlock): List<ParsedLine> {
        // The reply's "time when over" line is read by [extractCurrentTime], never a message.
        val body = CURRENT_TIME_TAG.replace(block.body, " ")
        if (body.isBlank()) return emptyList()
        val out = mutableListOf<ParsedLine>()
        for (raw in body.lines()) {
            var line = raw.trim()
            if (line.isEmpty()) continue
            if (line.length >= 2 && (line.startsWith("```") || line.startsWith("---"))) continue
            // Strip wrapping markdown bold/quotes the model may add.
            line = line.trim('*', '"', '“', '”', '`').trim()
            if (line.isEmpty()) continue
            val stamped = splitTimePrefix(line)
            var time = stamped.first
            line = stamped.second.trim()
            if (line.isEmpty()) continue
            val blockDate = block.date
            if (time != null && blockDate != null && time.year == 0 && time.month == 0) {
                time = ParsedTime(blockDate.year, blockDate.month, blockDate.day, time.hour, time.minute)
            }
            parseMessageLine(line, time)?.let(out::add)
        }
        return out
    }

    /**
     * `<CurrentDateTime>2026-12-05 23:20:30</CurrentDateTime>`: a time a reply says it is over.
     * Accepted with `/` or `-` in the date, with or without seconds, tag name case-insensitive
     * (`current_time` / `currenttime` spellings too).
     */
    private val CURRENT_TIME_TAG = Regex(
        """<\s*(?:CurrentDateTime|current_time|currenttime)\s*>\s*(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})[ T]+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*<\s*/\s*\w+\s*>""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * A text without its `<wechat>` / `<moments>` blocks and time tags, for showing a story
     * floor to the model as plain story: the phone's own chat records and feed already hold
     * what those blocks said.
     */
    fun stripWechat(text: String): String =
        CURRENT_TIME_TAG.replace(MOMENTS_BLOCK.replace(WECHAT_BLOCK.replace(text, ""), ""), "")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()

    /** The first instant of 2001: a date before it is a slip of the pen, not a time to keep. */
    private const val MIN_PLAUSIBLE_TIME = 978307200000L

    /**
     * The time a reply names as "now" once it is over ([CURRENT_TIME_TAG]), in epoch millis on
     * the phone's calendar. A reply may carry several tags; the newest valid one wins — a
     * malformed or implausible tag never shadows a good one. Null when no tag parses into a
     * real date.
     */
    fun extractCurrentTime(reply: String): Long? =
        CURRENT_TIME_TAG.findAll(THINK_BLOCK.replace(reply, " "))
            .map { m ->
                runCatching {
                    Calendar.getInstance().apply {
                        isLenient = false
                        clear()
                        set(
                            m.groupValues[1].toInt(), m.groupValues[2].toInt() - 1, m.groupValues[3].toInt(),
                            m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toIntOrNull() ?: 0,
                        )
                    }.timeInMillis
                }.getOrNull()
            }
            .filterNotNull()
            .filter { it >= MIN_PLAUSIBLE_TIME }
            .maxOrNull()

    /**
     * The newest complete time a floor's `<wechat>` / `<moments>` blocks carry, in epoch millis.
     * Complete means a calendar date and a time of day: a wechat line's own date, else its
     * block's `date` plus the line's time of day; a moments line's full `time`, else its time
     * of day on the date of the floor's wechat blocks. A wechat block without `date`, a moments
     * line that has no date to borrow, and lines without a time (they take the floor's time
     * when imported) contribute nothing. Null when the blocks hold no complete time.
     *
     * A floor is dated by the newest of this and its time tags
     * ([WechatReplyAssembler.scanStoryTime]): a floor whose tag is missing or stale is still
     * dated by what its messages say.
     */
    fun latestBlockTime(reply: String): Long? {
        val text = THINK_BLOCK.replace(reply, " ")
        var latest: Long? = null
        var sharedDate: ParsedTime? = null
        fun offer(time: ParsedTime?) {
            if (time == null || time.year <= 0) return
            val millis = runCatching {
                Calendar.getInstance().apply {
                    isLenient = false
                    clear()
                    set(time.year, time.month - 1, time.day, time.hour, time.minute, 0)
                }.timeInMillis
            }.getOrNull() ?: return
            if (millis >= MIN_PLAUSIBLE_TIME && (latest == null || millis > latest!!)) latest = millis
        }
        for (block in extractReplyBlocks(text)) {
            // The date every line of the block is read on; a block without one dates nothing.
            val date = block.date ?: continue
            if (sharedDate == null) sharedDate = date
            for (line in parseBlock(block)) {
                val time = line.time ?: continue
                offer(
                    if (time.month > 0) time.copy(year = if (time.year > 0) time.year else date.year)
                    else ParsedTime(date.year, date.month, date.day, time.hour, time.minute),
                )
            }
        }
        // A moments time of day alone has no date: the floor's wechat blocks lend theirs (a
        // full time needs no lender).
        for (moments in extractMomentsBlocks(text)) {
            for (post in moments.posts) offer(withDate(post.time, sharedDate))
            for (comment in moments.comments) offer(withDate(comment.time, sharedDate))
        }
        return latest
    }

    /**
     * A moments time on [date] when it carries no date of its own; null when it has neither
     * ([date] null = the floor's wechat blocks lend none).
     */
    private fun withDate(time: ParsedTime?, date: ParsedTime?): ParsedTime? {
        if (time == null) return null
        if (time.year > 0 && time.month > 0) return time
        if (date == null) return null
        return ParsedTime(date.year, date.month, date.day, time.hour, time.minute)
    }

    /**
     * One body line (time stamp already removed) as a message.
     *
     * With a type tag the rest is `发送人: 内容` and the content is read per type:
     *  - 文本: the text; `[图片]` / `[视频]`: the image prompt (the app form `[image]…[/image]`,
     *    plain, or the image-gen world books' `（中文）（英文）` whose last group is the prompt);
     *  - 语音: what was said; 红包 / 转账: `金额元|留言`, a transfer to someone else in a group
     *    `收款人|金额元|说明`; 定位: `地点|地址`; 引用: `对方的名字: 原话|回复`.
     * Without a type tag the line is the older form: a text line with an optional sender, or an
     * English `[image]` / `[video]` prompt line that has no sender of its own.
     */
    private fun parseMessageLine(line: String, time: ParsedTime?): ParsedLine? {
        val tagMatch = TYPE_TAG.find(line)
        if (tagMatch != null) {
            val type = TYPE_ALIASES[tagMatch.groupValues[1].lowercase()] ?: WX_MSG_TEXT
            val split = splitSenderPrefix(line.substring(tagMatch.range.last + 1).trim())
            // `[图片]（中文）（英文）` with no sender is the world books' notation: a prompt only.
            if (split.first == null && (type == WX_MSG_IMAGE || type == WX_MSG_VIDEO)) {
                return ParsedLine(null, normalizeMediaLine(line), type, time)
            }
            val content = split.second.trim()
            if (content.isEmpty()) return null
            // A matching closing tag (`[/语音]`) is accepted and dropped; media keep theirs.
            val body = if (type == WX_MSG_IMAGE || type == WX_MSG_VIDEO) content else content.replace(ANY_CLOSE_TAG, "").trim()
            if (body.isEmpty()) return null
            return buildTyped(type, split.first, body, time)
        }
        // Older form: an English prompt tag opens the line and has no sender prefix.
        if (MEDIA_HEAD.containsMatchIn(line)) {
            val type = if (line.startsWith("[video]", ignoreCase = true)) WX_MSG_VIDEO else WX_MSG_IMAGE
            return ParsedLine(null, normalizeMediaLine(line), type, time)
        }
        val split = splitSenderPrefix(line)
        val content = normalizeMediaLine(split.second)
        if (content.isEmpty()) return null
        return ParsedLine(split.first, content, WX_MSG_TEXT, time)
    }

    /** Content of a typed line, read per message type. */
    private fun buildTyped(type: String, sender: String?, content: String, time: ParsedTime?): ParsedLine? {
        val parts = content.split('|', '｜').map { it.trim() }
        return when (type) {
            WX_MSG_IMAGE, WX_MSG_VIDEO -> {
                val open = if (type == WX_MSG_VIDEO) "[video]" else "[image]"
                val close = if (type == WX_MSG_VIDEO) "[/video]" else "[/image]"
                val prompt = when {
                    // Already the app form, or the world books' `[图片]…` / `[img]…[/img]` notation.
                    MEDIA_HEAD.containsMatchIn(content) -> normalizeMediaLine(content)
                    // `（中文描述）（英文提示词）`: the last parenthesised group is the prompt.
                    content.startsWith("（") || content.startsWith("(") -> open + (lastParenGroup(content) ?: content) + close
                    else -> open + content + close
                }
                ParsedLine(sender, prompt, type, time)
            }
            WX_MSG_VOICE -> ParsedLine(sender, content, type, time)
            WX_MSG_REDPACKET -> {
                // `金额元|留言`; a line with no number in front is a greeting only.
                val amount = amountOf(parts.getOrNull(0))
                ParsedLine(
                    sender, "", type, time,
                    amount = amount,
                    note = (if (amount.isEmpty() && parts.size == 1) parts else parts.drop(1)).joinToString("|").trim(),
                )
            }
            WX_MSG_TRANSFER -> {
                // `收款人|金额元|说明` (a transfer to someone else) or `金额元|说明`.
                val toSomeone = parts.size >= 2 && amountOf(parts[0]).isEmpty() && amountOf(parts[1]).isNotEmpty()
                if (toSomeone) {
                    ParsedLine(
                        sender, "", type, time,
                        amount = amountOf(parts[1]),
                        note = parts.drop(2).joinToString("|").trim(),
                        targetName = parts[0],
                    )
                } else {
                    val amount = amountOf(parts.getOrNull(0))
                    ParsedLine(
                        sender, "", type, time,
                        amount = amount,
                        note = (if (amount.isEmpty() && parts.size == 1) parts else parts.drop(1)).joinToString("|").trim(),
                    )
                }
            }
            WX_MSG_LOCATION -> ParsedLine(
                sender, "", type, time,
                targetName = parts.getOrNull(0).orEmpty(),
                note = parts.drop(1).joinToString("|").trim(),
            )
            WX_MSG_QUOTE -> {
                val bar = content.indexOfFirst { it == '|' || it == '｜' }
                val quoted = splitSenderPrefix((if (bar >= 0) content.substring(0, bar) else "").trim())
                val replyText = (if (bar >= 0) content.substring(bar + 1) else content).trim()
                ParsedLine(
                    sender, replyText, type, time,
                    quoteSender = quoted.first,
                    quoteText = quoted.second.trim(),
                )
            }
            else -> ParsedLine(sender, normalizeMediaLine(content), WX_MSG_TEXT, time)
        }
    }

    /** `66.66元` / `¥500` → "66.66" / "500"; blank when there is no number. */
    private fun amountOf(raw: String?): String = raw?.let { AMOUNT.find(it)?.value }.orEmpty()

    /** Split an optional leading `名字: ` off [line]; the name is null when there is none. */
    private fun splitSenderPrefix(line: String): Pair<String?, String> {
        val m = SENDER_PREFIX.find(line) ?: return null to line
        val name = m.groupValues[1].trim()
        // `12: 30` style fragments and bare numbers are text, not speakers.
        if (name.isEmpty() || name.all { it.isDigit() }) return null to line
        return name to line.substring(m.range.last + 1).trim()
    }

    /**
     * Split an optional leading time stamp off [line]. The stamp is null and the line is left
     * untouched when there is none or when it is not a real time (`[25:00]`).
     */
    private fun splitTimePrefix(line: String): Pair<ParsedTime?, String> {
        TIME_BRACKETED.find(line)?.let { m ->
            val time = parsedTime(
                year = m.groupValues[1].toIntOrNull() ?: 0,
                month = m.groupValues[2].toIntOrNull() ?: m.groupValues[4].toIntOrNull() ?: 0,
                day = m.groupValues[3].toIntOrNull() ?: m.groupValues[5].toIntOrNull() ?: 0,
                hour = m.groupValues[6].toInt(),
                minute = m.groupValues[7].toInt(),
            )
            // An impossible date keeps the time of day; an impossible time is no stamp at all.
            val hour = m.groupValues[6].toInt()
            val minute = m.groupValues[7].toInt()
            val stamp = time ?: if (hour in 0..23 && minute in 0..59) ParsedTime(hour = hour, minute = minute) else null
            return stamp to if (stamp == null) line else line.substring(m.range.last + 1)
        }
        TIME_BARE_DATED.find(line)?.let { m ->
            return parsedTime(0, m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt()) to
                line.substring(m.range.last + 1)
        }
        TIME_BARE.find(line)?.let { m ->
            return parsedTime(0, 0, 0, m.groupValues[1].toInt(), m.groupValues[2].toInt()) to
                line.substring(m.range.last + 1)
        }
        return null to line
    }

    /** [month]/[day] are 0 when the stamp carried no date; null when a field is not a real time. */
    private fun parsedTime(year: Int, month: Int, day: Int, hour: Int, minute: Int): ParsedTime? {
        if (hour !in 0..23 || minute !in 0..59) return null
        val noDate = month == 0 && day == 0
        if (!noDate && (month !in 1..12 || day !in 1..31)) return null
        return ParsedTime(year, month, day, hour, minute)
    }

    /**
     * Fold the media notations into the app's own `[image]提示词[/image]` / `[video]…[/video]`
     * tag, the only form the shared generation pipeline scans:
     *  - already in app form → unchanged (tags lower-cased);
     *  - `[图片]（中文描述）（英文提示词）` / `[视频]（…）（…）` → the last parenthesised group
     *    is the prompt (image-gen world books put the English prompt there);
     *  - `[image]prompt` / `[img]prompt[/img]` (other opening word or no close tag) → the
     *    remaining text is the prompt.
     * Anything without a usable prompt is returned unchanged and becomes a text bubble.
     */
    fun normalizeMediaLine(line: String): String {
        val head = MEDIA_HEAD.find(line) ?: return line
        val word = head.groupValues[1].lowercase()
        val isVideo = word == "video" || word == "视频"
        val open = if (isVideo) "[video]" else "[image]"
        val close = if (isVideo) "[/video]" else "[/image]"
        val body = line.substring(head.range.last + 1).trim()
        val prompt = when {
            word == "图片" || word == "照片" || word == "视频" -> lastParenGroup(body) ?: body
            else -> body.replace(ANY_CLOSE_TAG, "")
        }.trim()
        if (prompt.isEmpty()) return line
        return open + prompt + close
    }

    /**
     * Turn a parsed `[date time]` prefix into epoch millis on the phone clock. Missing fields
     * come from [now]; a stamped time in the future (beyond [FUTURE_SLACK_MS]) means the model
     * meant the previous day (`HH:mm`) or the previous year (`MM-dd HH:mm`); the result never
     * precedes [prev] (the message before it in the same reply), so one reply stays monotonic.
     */
    fun resolveMessageTime(time: ParsedTime?, now: Long, prev: Long): Long {
        if (time == null) return maxOf(now, prev)
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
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
        var result = cal.timeInMillis
        if (result > now + FUTURE_SLACK_MS) {
            when {
                // A time of day that is still ahead of us belongs to yesterday.
                time.year == 0 && time.month == 0 -> {
                    cal.add(Calendar.DAY_OF_YEAR, -1)
                    result = cal.timeInMillis
                }
                // A month-day that is still ahead of us belongs to last year.
                time.year == 0 -> {
                    cal.add(Calendar.YEAR, -1)
                    result = cal.timeInMillis
                }
                // A full date in the future: the model guessed wrong, pin it to now.
                else -> result = now
            }
        }
        // One reply never goes backwards (a stamp earlier than the line before it is a slip).
        if (result < prev) result = prev
        return result
    }

    data class ParsedContact(
        val nickname: String,
        val remark: String,
        val gender: String,
        val relation: String,
        val persona: String,
    )

    /**
     * Parse the AI contact generation reply: one `昵称|备注|性别|关系|人设` row per line
     * (full-width ｜ also accepted; missing trailing fields default to empty). Rows without a
     * nickname are dropped.
     */
    fun parseContacts(reply: String): List<ParsedContact> {
        val out = mutableListOf<ParsedContact>()
        for (raw in reply.lines()) {
            val line = raw.trim().trim('*', '`').trim()
            if (line.isEmpty()) continue
            if (line.contains("【") || line.startsWith("#") || line.startsWith("```")) continue
            // Drop lines the parser cannot read (often the model's preamble sentence).
            if (!line.contains('|') && !line.contains('｜')) continue
            val fields = line.split('|', '｜').map { it.trim() }
            val nickname = fields.getOrNull(0).orEmpty()
            if (nickname.isEmpty()) continue
            out += ParsedContact(
                nickname = nickname,
                remark = fields.getOrNull(1).orEmpty().removeOptionalMarker(),
                gender = normalizeGender(fields.getOrNull(2).orEmpty()),
                relation = fields.getOrNull(3).orEmpty().removeOptionalMarker(),
                persona = fields.getOrNull(4).orEmpty().removeOptionalMarker(),
            )
        }
        return out.distinctBy { it.nickname }
    }

    private fun normalizeGender(value: String): String {
        val v = value.trim().lowercase()
        return when {
            v.startsWith("男") || v == "male" || v == "m" -> WX_GENDER_MALE
            v.startsWith("女") || v == "female" || v == "f" -> WX_GENDER_FEMALE
            else -> WX_GENDER_UNKNOWN
        }
    }
}

/** Marker suffixes like （无） / (none) become blank fields. */
private fun String.removeOptionalMarker(): String {
    val t = trim()
    if (t.isEmpty()) return ""
    val stripped = t.removeSurrounding("（", "）").removeSurrounding("(", ")").trim()
    return when (stripped.lowercase()) {
        "", "无", "没有", "暂无", "none", "null", "-", "—" -> ""
        else -> stripped
    }
}
