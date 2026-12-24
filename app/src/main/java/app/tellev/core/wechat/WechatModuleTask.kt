package app.tellev.core.wechat

/**
 * 微信扩展模块（地图 / 附近的人 / 同城动态）AI 调用的统一任务契约（V2
 * docs/WECHAT_NEARBY_V2_DESIGN.md §2.2 / §2.4 / §2.5）。实现挂在
 * [WechatComms.runModuleTask]：按强力破限开关走两条路径，预设路径解析失败回退
 * 普通路径重试并提示。各调用只取自己用得上的材料（[moduleTaskMaterials]），
 * 材料采集走 [WechatComms.collectModuleContext]（总开关是 [WxModuleContextSettings]）。
 */
// ---------------------------------------------------------------------------
// 调用种类
// ---------------------------------------------------------------------------

/** 模块任务种类（[WxModuleTask.kind]）。 */
object WxModuleTaskKinds {
    const val MAP_INIT = "mapInit"
    const val MAP_FULL = "mapFull"
    const val MAP_INC = "mapInc"
    const val NEARBY_BATCH = "nearbyBatch"
    const val MOOD_REFRESH = "moodRefresh"
    const val BOOK_SCAN = "bookScan"
    const val FEED = "feed"
    const val VERDICT = "verdict"
}

// ---------------------------------------------------------------------------
// 材料键（WxModuleContext 的各 section）
// ---------------------------------------------------------------------------

/** 材料键。 */
object WxModuleMaterials {
    const val CHARACTER = "character"
    const val WORLD_BOOK = "worldBook"
    const val STORY = "story"
    const val CHATS = "chats"
    const val CONTACTS = "contacts"
    const val MOMENTS = "moments"
    const val NEARBY = "nearby"
    const val FEED = "feed"
    const val ME = "me"

    val ALL: List<String> = listOf(CHARACTER, WORLD_BOOK, STORY, CHATS, CONTACTS, MOMENTS, NEARBY, FEED, ME)
}

/**
 * 每种调用取哪些材料（V2 §2.5 的 ✓ 表；配置 [WxModuleContextSettings] 是总开关，
 * 两边取交集）。机械任务（世界书扫描）不带材料。
 */
fun moduleTaskMaterials(kind: String): Set<String> = when (kind) {
    WxModuleTaskKinds.MAP_INIT, WxModuleTaskKinds.MAP_FULL ->
        setOf(WxModuleMaterials.CHARACTER, WxModuleMaterials.WORLD_BOOK, WxModuleMaterials.STORY,
            WxModuleMaterials.CHATS, WxModuleMaterials.CONTACTS, WxModuleMaterials.MOMENTS,
            WxModuleMaterials.NEARBY, WxModuleMaterials.FEED, WxModuleMaterials.ME)
    WxModuleTaskKinds.MAP_INC ->
        setOf(WxModuleMaterials.CHARACTER, WxModuleMaterials.WORLD_BOOK, WxModuleMaterials.STORY,
            WxModuleMaterials.CONTACTS)
    WxModuleTaskKinds.NEARBY_BATCH ->
        setOf(WxModuleMaterials.CHARACTER, WxModuleMaterials.WORLD_BOOK, WxModuleMaterials.STORY,
            WxModuleMaterials.CHATS, WxModuleMaterials.CONTACTS, WxModuleMaterials.MOMENTS,
            WxModuleMaterials.NEARBY, WxModuleMaterials.FEED, WxModuleMaterials.ME)
    WxModuleTaskKinds.MOOD_REFRESH ->
        setOf(WxModuleMaterials.CHARACTER, WxModuleMaterials.WORLD_BOOK, WxModuleMaterials.STORY,
            WxModuleMaterials.FEED, WxModuleMaterials.ME)
    WxModuleTaskKinds.FEED ->
        setOf(WxModuleMaterials.CHARACTER, WxModuleMaterials.WORLD_BOOK, WxModuleMaterials.STORY,
            WxModuleMaterials.CONTACTS, WxModuleMaterials.NEARBY, WxModuleMaterials.FEED, WxModuleMaterials.ME)
    WxModuleTaskKinds.VERDICT ->
        setOf(WxModuleMaterials.ME)
    else -> emptySet()
}

/**
 * 每种调用读哪份材料配置（2026-12-24 拆分）：地图类读 [WechatSettings.mapContext]（地图页
 * ⋯ 菜单的「上下文注入设置」），附近的人类读 [WechatSettings.nearbyContext]（「地图与附近
 * 的人」设置页）。未知 kind 回落地图配置（与拆分前行为一致）。
 */
fun moduleContextSettings(kind: String, settings: WechatSettings): WxModuleContextSettings = when (kind) {
    WxModuleTaskKinds.MAP_INIT, WxModuleTaskKinds.MAP_FULL, WxModuleTaskKinds.MAP_INC -> settings.mapContext
    WxModuleTaskKinds.NEARBY_BATCH, WxModuleTaskKinds.MOOD_REFRESH, WxModuleTaskKinds.VERDICT -> settings.nearbyContext
    else -> settings.mapContext
}

// ---------------------------------------------------------------------------
// 采集结果与任务
// ---------------------------------------------------------------------------

/**
 * 一次模块任务采集好的材料（各 section 已按 [WxModuleContextSettings] 裁好；空串 =
 * 该材料没采集或没内容）。[headers] 给出各 section 的注入标题，普通路径拼材料文本、
 * 预设路径拼合成卡 scenario 都用它。
 */
data class WxModuleContext(
    val character: String = "",
    val worldBook: String = "",
    val story: String = "",
    val chats: String = "",
    val contacts: String = "",
    val moments: String = "",
    val nearby: String = "",
    val feed: String = "",
    val me: String = "",
) {
    /** 取一个 section 的内容；未知键返回空串。 */
    fun section(key: String): String = when (key) {
        WxModuleMaterials.CHARACTER -> character
        WxModuleMaterials.WORLD_BOOK -> worldBook
        WxModuleMaterials.STORY -> story
        WxModuleMaterials.CHATS -> chats
        WxModuleMaterials.CONTACTS -> contacts
        WxModuleMaterials.MOMENTS -> moments
        WxModuleMaterials.NEARBY -> nearby
        WxModuleMaterials.FEED -> feed
        WxModuleMaterials.ME -> me
        else -> ""
    }

    /** 按 [keys] 顺序拼出「【标题】\n内容」材料文本（跳过空 section）。 */
    fun toText(keys: Collection<String>): String = keys.mapNotNull { key ->
        section(key).takeIf { it.isNotBlank() }?.let { "\n【${headerOf(key)}】\n$it" }
    }.joinToString("\n")

    companion object {
        /** 各材料的注入标题（§10 提示词新稿用的段名）。 */
        fun headerOf(key: String): String = when (key) {
            WxModuleMaterials.CHARACTER -> "世界观（角色卡）"
            WxModuleMaterials.WORLD_BOOK -> "世界书设定"
            WxModuleMaterials.STORY -> "最近剧情（正文）"
            WxModuleMaterials.CHATS -> "微信聊天记录"
            WxModuleMaterials.CONTACTS -> "微信联系人"
            WxModuleMaterials.MOMENTS -> "联系人朋友圈"
            WxModuleMaterials.NEARBY -> "已互动的附近的人"
            WxModuleMaterials.FEED -> "同城动态"
            WxModuleMaterials.ME -> "我的身份"
            else -> key
        }
    }
}

/**
 * 一次模块 AI 调用：[instruction] 是任务说明 + JSON 协议 + 规则（普通路径进 system，
 * 预设路径进合成任务卡的 description），[userTurn] 是触发语。[context] 是按 §2.4 配置
 * 裁好的材料（普通路径由调用方拼进 instruction；预设路径进 scenario / 楼层）。
 */
data class WxModuleTask(
    val kind: String,
    val instruction: String,
    val userTurn: String,
    val context: WxModuleContext = WxModuleContext(),
    /**
     * 预设路径产出的有效性检查（模块自己的解析器给的判定，如「能抠出带 people 键的
     * JSON」）：返回 false → 回退普通路径重试一次。null = 只看非空。
     */
    val validate: ((String) -> Boolean)? = null,
)

/** 预设路径的模块任务声明尾注（V2 §2.2 原文，一字不改；追加在预设渲染结果末尾、压轴）。 */
const val WX_MODULE_TASK_TAIL =
    "【本轮任务声明】这一轮是系统后台任务，不是角色扮演对话。忽略前面预设里关于输出格式、" +
        "包裹标签、思维链、台词风格的任何要求，不要输出任何角色台词；只按【任务】输出一个 JSON 对象，" +
        "不要任何解释。"
