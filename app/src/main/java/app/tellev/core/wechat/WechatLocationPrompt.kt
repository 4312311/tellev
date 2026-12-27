package app.tellev.core.wechat

/**
 * 位置标签协议的提示词侧（M2；设计纪要 docs/WECHAT_MAP_NEARBY_DESIGN.md §2 / §18.6 / §18.7）。
 *
 * 2026-12-24 改版：规则段从「正文里的微信」世界书条目末尾 / STORY 槽位默认文本里撤出
 * （老用户存了槽位文本收不到、条目又离生成点太远正文常忽略），改为**请求组装时拼接**
 * 的尾部段落——与时间标签同一注入点（ChatCompletionEvents.withTailPrompt，所有脚本之后、
 * 全请求最末），全体用户生效。措辞只此一份：[storyTailSection] 给正文尾部，
 * [singleChatTailSection] 给微信私聊系统提示词末尾，[groupChatTailSection] 给群聊系统提示词末尾，
 * 三处共用 [placeDictionary]。
 */
internal object WechatLocationPrompt {

    /** 新地名的口径（两处共用）：照抄词典优先，真新地点才允许起新名，且写法要稳定。 */
    private const val NEW_PLACE_RULE =
        "人物去了词典里没有的新地方时可以写一个新地名——新名要具体（带主体，如「江棠家」而不是「家」），" +
            "此后每轮沿用同一写法，app 会把它记进地图的待规划列表。"

    /**
     * 地点词典（【地点词典】段）。名字全部来自已解析的 [WxMapData]：本城地点 + 各远方区域
     * 及其下辖地点；待规划的生地名也列（正是 AI 自己起过的名字，给出来才能保持写法一致）。
     * 一场空（既无地点也无区域）返回 null——没有词典就不教位置声明。
     */
    fun placeDictionary(map: WxMapData): String? {
        val local = map.places.filter { it.region.isBlank() && it.name.isNotBlank() }.map { it.name }
        val regionLines = map.fogRegions.mapNotNull { region ->
            val names = map.places.filter { it.region == region.name && it.name.isNotBlank() }.map { it.name }
            if (names.isEmpty()) null else "远方区域「${region.name}」：${names.joinToString("、")}"
        }
        if (local.isEmpty() && regionLines.isEmpty()) return null
        return buildString {
            append("【地点词典】地点必须一字不差照抄下面的名字，不要换说法（「江棠家」不要写成「XX 的公寓」）。")
            append(NEW_PLACE_RULE)
            append('\n')
            if (local.isNotEmpty()) append("本地：${local.joinToString("、")}\n")
            regionLines.forEach { append(it).append('\n') }
        }.trimEnd()
    }

    /**
     * 正文侧尾部位置声明段（WechatStoryBridge 拼进尾部）。[map] 为 null 或词典为空返回
     * null：正文不教 `<location>`（微信聊天侧与解析端照常工作，只是不主动教）。
     * [myPlace] 非空时顺带告知「我」此刻在哪（地图 myPlace），模型安排碰面 / 远近有据可依。
     */
    fun storyTailSection(map: WxMapData?, myPlace: String = ""): String? {
        val dictionary = map?.let { placeDictionary(it) } ?: return null
        return buildString {
            appendLine("【位置声明】每次回复都要带一个 <location>…</location> 块" +
                "（它不是微信块，与 <wechat> / <moments> 平级，放在正文里；嵌在 <game> 等外层包裹标签里也照常有效）：")
            appendLine("块内每行「角色=地点」，这次回复里出场的人（说了话、有动作、被「我」见到或提起的联系人）和「我」各写一行，" +
                "写 TA 此刻所在的地点——没换地点也要写；没出场的人不写。角色用联系人名单里的昵称，" +
                "用户本人写「我」；人物去了远处别的城市写成「地点@区域」（如 老家@江城），app 会把 TA 归进那个远方区域。")
            append(dictionary)
            if (myPlace.isNotBlank()) append("\n「我」此刻在：$myPlace")
        }.trimEnd()
    }

    /**
     * 微信单聊系统提示词末尾的位置声明段（每轮必带）：正式私聊（普通模式 buildChatSystemPrompt /
     * 预设模式 presetModeTail）与临时会话（附近陌生人，两种模式）都拼它——2026-12-25 之前只有
     * 普通模式私聊拼了，预设模式与临时会话从没收到过这个要求。
     * [peerName] 是窗口对方的显示名；[peerPlace] 对方上一轮已知的位置（空 = 未知）；
     * [myPlace] 「我」此刻的位置（空 = 未知）。[map] 为 null 或词典为空返回 null（不教）。
     * 群聊走 [groupChatTailSection]。
     */
    fun singleChatTailSection(peerName: String, map: WxMapData?, peerPlace: String = "", myPlace: String = ""): String? {
        val dictionary = map?.let { placeDictionary(it) } ?: return null
        if (peerName.isBlank()) return null
        return buildString {
            appendLine("【位置声明】这次回复的最后必须带一个 <location>…</location> 块：块内每行一个「$peerName=地点」，" +
                "地点就是对方此刻所在的地方。app 用它更新对方在地图上的位置；这个块是给 app 读的，不会显示成聊天消息，" +
                "写在所有 <wechat> 块的后面。")
            appendLine("此刻已知：" + knownPlaceLine("我", myPlace) + "；" + knownPlaceLine(peerName, peerPlace) +
                "。对方这轮没挪地方就照抄上面的地点，挪了才换成词典里的别的地点。")
            append(dictionary)
        }.trimEnd()
    }

    /**
     * 微信群聊系统提示词末尾的位置声明段（2026-12-25，M3）：允许块内多行，只写这轮发言 /
     * 被点名的成员与挪了地方的人。「此刻已知」名单 = 群成员（联系人 / 附近的人原 id 经
     * [WechatData.groupMember] 解析，blocked 跳过），「我」单列。没地图 / 没词典 → null。
     */
    fun groupChatTailSection(data: WechatData, chat: WxChat, map: WxMapData?): String? {
        val dictionary = map?.let { placeDictionary(it) } ?: return null
        if (chat.type != WX_CHAT_GROUP) return null
        val myPlace = map.myPlace.ifBlank { map.myFogRegion }
        val known = buildList {
            add(knownPlaceLine("我", myPlace))
            for (id in chat.memberIds) {
                val member = data.groupMember(id)?.takeIf { !it.blocked } ?: continue
                // 2026-12-28 单源：联系人走 effectivePlace（有档案读档案 / 无档案回落作息）；
                // 附近人成员读档案（作息回落 + 存档地点 + 远方区域）。
                val place = if (data.contact(id) != null) {
                    WechatRoutine.effectivePlace(data, member, data.nowMillis)
                        ?.let { p -> p.first.ifBlank { p.second } }
                        .orEmpty()
                } else {
                    data.nearbyPeople.firstOrNull { it.id == id }?.let { person ->
                        WechatRoutine.effectiveNearby(data, person, data.nowMillis)?.first
                            ?: person.placeName.ifBlank { person.region }
                    }.orEmpty()
                }
                add(knownPlaceLine("「${contactPromptName(member)}」", place, quoted = true))
            }
        }.joinToString("；")
        return buildString {
            appendLine("【位置声明】这次回复的最后必须带一个 <location>…</location> 块，写在所有 <wechat> 块的后面：")
            appendLine("块内一行一个「名字=地点」，只写这次回复里发言或被点名的成员，以及挪了地方的人。")
            appendLine("此刻已知：$known。")
            appendLine("没挪地方就照抄上面的地点，挪了才换成词典里的别的地点。")
            append(dictionary)
        }.trimEnd()
    }

    private fun knownPlaceLine(who: String, place: String, quoted: Boolean = false): String {
        val gap = if (quoted) "" else " "
        return if (place.isBlank()) "$who${gap}的位置未知" else "$who${gap}在「$place」"
    }
}
