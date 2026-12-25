package app.tellev.core.wechat.map

/**
 * 地点类型体系（V3）：type 只描述**建筑形态**，「谁住这」走 contactDefaults.home /
 * [app.tellev.core.wechat.WxMapData.myHomes]。四组类型并存、由 AI 按世界观自选
 * （现代 / 古代 / 修仙 / 混搭），未知一律 `other`（地图上画成色点）。
 */
object WxMapPlaceTypes {

    /** 各世界观都常见的场所。 */
    val COMMON: Set<String> = setOf("park", "square", "market", "school", "restaurant", "shop", "temple")

    /** 现代都市专有。 */
    val MODERN: Set<String> = setOf(
        "apartment", "house", "work", "cafe", "bar", "hospital", "cinema", "gym", "station", "hotel",
    )

    /** 古代（含修仙世界的凡俗城镇）。 */
    val ANCIENT: Set<String> = setOf("courtyard", "inn", "teahouse", "yamen", "clinic", "stage")

    /** 修仙专有。 */
    val CULTIVATION: Set<String> = setOf("sect", "cave", "alchemy", "arena", "pavilion", "spring")

    /** 全部合法类型（不含 `other`）。 */
    val ALL: Set<String> = COMMON + MODERN + ANCIENT + CULTIVATION

    const val OTHER = "other"

    /**
     * 「住宅类」白名单（V4 docs/WECHAT_NEARBY_V4_DESIGN.md §4）：陌生人三档作息的家从这些
     * 形态里选；hotel 兜底（客栈/旅馆也算住处）。type 只描述形态，住客关系仍由引用表达。
     */
    val RESIDENTIAL: Set<String> = setOf("apartment", "house", "courtyard", "inn", "sect", "cave", "hotel")

    /**
     * 独栋形态（V6 docs/WECHAT_NEARBY_V6_DESIGN.md §1.2）：只住一户人家——同住的人彼此必须有
     * 关系。apartment / inn / sect / hotel 是多家混住，不在此列。
     */
    val DETACHED: Set<String> = setOf("house", "courtyard", "cave")

    /** 归一化：合法类型原样（小写）；home 兼容成 house（建筑形态）、road 归 other；其余未知一律 other。 */
    fun normalize(raw: String): String {
        val t = raw.trim().lowercase()
        return when {
            t in ALL -> t
            t == "home" -> "house"
            else -> OTHER
        }
    }

    /** 类型 → 中文短标签（地点词典注记用：生成 / 刷新提示词只给地名时 AI 猜不出哪处能住）；未知返回空串。 */
    fun labelOf(type: String): String = when (normalize(type)) {
        "park" -> "公园"
        "square" -> "广场"
        "market" -> "商场"
        "school" -> "学校"
        "restaurant" -> "餐厅"
        "shop" -> "商店"
        "temple" -> "寺庙"
        "apartment" -> "公寓楼"
        "house" -> "独栋住宅"
        "work" -> "写字楼"
        "cafe" -> "咖啡店"
        "bar" -> "酒吧"
        "hospital" -> "医院"
        "cinema" -> "影院"
        "gym" -> "健身房"
        "station" -> "车站"
        "hotel" -> "酒店旅馆"
        "courtyard" -> "宅院"
        "inn" -> "客栈"
        "teahouse" -> "茶楼"
        "yamen" -> "衙门"
        "clinic" -> "医馆"
        "stage" -> "戏台"
        "sect" -> "宗门"
        "cave" -> "洞府"
        "alchemy" -> "炼丹房"
        "arena" -> "演武场"
        "pavilion" -> "楼阁"
        "spring" -> "灵泉"
        else -> ""
    }

    /** 「名字（类型标签）」注记行：无名标签的原样返回名字（地点词典 / 作息协议的注记格式）。 */
    fun annotate(name: String, type: String): String =
        labelOf(type).takeIf { it.isNotBlank() }?.let { "$name（$it）" } ?: name
}