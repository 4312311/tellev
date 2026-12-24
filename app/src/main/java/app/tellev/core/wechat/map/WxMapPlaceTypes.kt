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

    /** 归一化：合法类型原样（小写）；home 兼容成 house（建筑形态）、road 归 other；其余未知一律 other。 */
    fun normalize(raw: String): String {
        val t = raw.trim().lowercase()
        return when {
            t in ALL -> t
            t == "home" -> "house"
            else -> OTHER
        }
    }
}