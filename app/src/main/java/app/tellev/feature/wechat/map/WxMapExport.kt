package app.tellev.feature.wechat.map

import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxPlace
import app.tellev.core.wechat.map.WxMapLayout
import app.tellev.core.wechat.map.WxMapRules

/**
 * 地图与地图人物的纯文本导出（2026-12-25）：地图 ⋮ 菜单「复制地图与人物信息」→ 剪贴板，
 * 用户贴给电脑上的 AI 分析坐标 / 心情 / 位置问题。纯函数、JVM 可测；[layout] 传实际画出来的
 * 图钉（含兜底修正后的坐标），没算过传 null 时只给 AI 原始坐标。
 */
internal fun wxMapExportText(
    map: WxMapData,
    layout: WxMapLayout?,
    people: List<WxMapPerson>,
    mePlace: String,
): String = buildString {
    appendLine("【地图】")
    appendLine("世界：${map.worldName}")
    appendLine("风格：${map.style}")
    append("我此刻在：").appendLine(mePlace.ifBlank { map.myPlace.ifBlank { "（未知）" } })
    if (map.myHomes.isNotEmpty()) appendLine("我的住处：${map.myHomes.joinToString("、")}")
    if (map.myFogRegion.isNotBlank()) appendLine("我在远方区域：${map.myFogRegion}")
    if (layout != null) {
        appendLine("布局：corrected=${layout.corrected} wholeFallback=${layout.wholeFallback}")
    }
    map.lastValidation?.let { v ->
        if (v.errors.isNotEmpty()) {
            appendLine("校验：${v.errors.joinToString("；") { "${it.code}@${it.placeName}: ${it.message}" }}")
        }
    }
    appendLine()
    appendLine("【地点】（名｜类型｜AI 坐标 → 画布坐标｜道路｜片区｜描述）")
    val districtOf = HashMap<String, String>()
    for (d in map.districts) for (name in d.places) districtOf.putIfAbsent(name, d.name)
    val drawn = layout?.places?.associateBy { it.placeName }.orEmpty()
    for (p in map.places) {
        appendPlace(p, drawn[p.name]?.let { "${it.x}, ${it.y}" }, districtOf[p.name].orEmpty())
    }
    appendLine()
    appendLine("【远方区域】")
    for (r in map.fogRegions) appendLine("- ${r.name}：${r.description}")
    appendLine()
    appendLine("【人物】（名｜联系人/附近｜性别｜心情｜所在｜状态｜与我的关系｜身份）")
    for (person in people) {
        append("- ").append(person.name)
        append("｜").append(if (person.contactId != null) "联系人" else "附近的人")
        if (person.gender.isNotBlank()) append("｜").append(person.gender) else append("｜性别未知")
        append("｜心情：").append(person.mood ?: "（无）")
        append("｜在：").append(
            when {
                person.placeName.isNotBlank() -> person.placeName
                person.region.isNotBlank() -> "${person.region}（远方）"
                else -> "（不上图）"
            },
        )
        if (person.statusText.isNotBlank()) append("｜").append(person.statusText)
        if (person.relationToMe.isNotBlank()) append("｜关系：").append(person.relationToMe)
        if (person.identity.isNotBlank()) append("｜").append(person.identity)
        appendLine()
    }
    appendLine()
    appendLine("【规则】MARGIN=${WxMapRules.MARGIN} OVERLAP=${WxMapRules.OVERLAP} PLACE_GAP=${WxMapRules.PLACE_GAP}")
}.trimEnd()

private fun StringBuilder.appendPlace(p: WxPlace, drawn: String?, district: String) {
    append("- ").append(p.name)
    append("｜").append(p.type)
    val ai = if (p.x >= 0f && p.y >= 0f) "${p.x}, ${p.y}" else "无"
    append("｜").append(ai)
    if (drawn != null && drawn != ai) append(" → ").append(drawn)
    if (p.road.isNotBlank()) append("｜").append(p.road)
    if (p.region.isNotBlank()) append("｜远方：").append(p.region)
    if (district.isNotBlank()) append("｜片区：").append(district)
    if (!p.planned) append("｜待规划")
    append("｜来源：").append(p.source)
    if (p.description.isNotBlank()) append("｜").append(p.description)
    appendLine()
}
