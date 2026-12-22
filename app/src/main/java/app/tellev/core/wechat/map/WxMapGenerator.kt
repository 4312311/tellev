package app.tellev.core.wechat.map

import app.tellev.core.wechat.WxContactPlaces
import app.tellev.core.wechat.WxDistrict
import app.tellev.core.wechat.WxFogRegion
import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxPlace
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * 地图初始化 / 反馈重生成的 prompt 构建与回复解析（设计纪要 §1 / §14 / §18.7）。
 * 纯函数 + JVM 可测：输入是采集好的文本快照（[WxMapInitInput]），AI 调用由模块侧走
 * `runModuleGeneration`。解析宽容：字段缺省给默认、坐标非法置 -1（视为缺坐标，交给引擎补位）。
 */
internal object WxMapGenerator {

    /** 初始化输入快照（模块侧采集；生成器只吃字符串，不碰宿主）。 */
    data class WxMapInitInput(
        val characterBackground: String = "",
        val worldBookEntries: List<String> = emptyList(),
        val storySample: String = "",
        val contacts: List<String> = emptyList(),
        val momentLocations: List<String> = emptyList(),
        val userInfo: String = "",
        val existingFogRegions: List<String> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 模块请求的系统提示词（一次声明角色与输出纪律；user turn 携带全部输入与 schema）。 */
    const val SYSTEM_PROMPT =
        "你是微信「地图」功能的世界观地理编辑。你的任务是把用户给到的世界观材料整理成一份结构化的" +
            "地点词典 JSON，供程序在画布上自绘平面示意图。只输出一个 JSON 对象，不要输出解释、" +
            "markdown 之外的任何文字，不要编造材料里不存在的世界观设定。"

    // ------------------------------------------------------------------
    // 初始化
    // ------------------------------------------------------------------

    /** 组装初始化 prompt：世界观 + 世界书地名条目 + 正文采样 + 联系人 + 已有信息 → JSON 要求。 */
    fun buildInitPrompt(input: WxMapInitInput): String = buildString {
        appendLine("【任务】为微信地图初始化「世界 / 城市名 + 地点词典」。地点词典是程序自绘底图的数据真相：")
        appendLine("本地地点要给归一化坐标，同名道路的地点要写同一个 road 名，片区名必须基于世界观。")
        appendLine()
        if (input.characterBackground.isNotBlank()) {
            appendLine("【世界观（角色卡）】")
            appendLine(input.characterBackground)
            appendLine()
        }
        if (input.worldBookEntries.isNotEmpty()) {
            appendLine("【世界书里的地名 / 场所条目】")
            input.worldBookEntries.forEach { appendLine("- $it") }
            appendLine()
        }
        if (input.storySample.isNotBlank()) {
            appendLine("【正文采样（开场 + 最近楼层 + 地名命中层）】")
            appendLine(input.storySample)
            appendLine()
        }
        if (input.contacts.isNotEmpty()) {
            appendLine("【微信联系人（含 id，contactDefaults 用这里的 id）】")
            input.contacts.forEach { appendLine("- $it") }
            appendLine()
        }
        if (input.momentLocations.isNotEmpty()) {
            appendLine("【朋友圈出现过的定位】${input.momentLocations.joinToString("、")}")
            appendLine()
        }
        if (input.userInfo.isNotBlank()) {
            appendLine("【我的身份】${input.userInfo}")
            appendLine()
        }
        if (input.existingFogRegions.isNotEmpty()) {
            appendLine("【已有远方区域（沿用，不另起名）】${input.existingFogRegions.joinToString("、")}")
            appendLine()
        }
        appendLine("【输出】只输出一个 JSON 对象：")
        appendLine("""{
  "worldName": "世界/城市名",
  "style": "一句话风格",
  "places": [
    {"id":"p1","name":"地点名","type":"home|work|school|cafe|park|hospital|shop|road|other","x":0.2,"y":0.7,"road":"所在道路名，可为空串","region":"","description":"一句话描述"}
  ],
  "districts": [
    {"name":"片区名（基于世界观）","side":"方位一句话，如「城市南侧」","placeIds":["p1"]}
  ],
  "fogRegions": [
    {"name":"远方区域名（别的城市/仙城/秘境）","description":"一句话描述"}
  ],
  "contactDefaults": [
    {"contactId":"联系人 id","home":"家地点名","work":"工作/学校地点名","hangouts":["常去地点名"]}
  ],
  "myPlaceId": "我默认所在本地地点的 id",
  "myFogRegion": "我在远方时的区域名，通常留空串"
}""")
        appendLine()
        appendLine("【硬性规则】")
        appendLine("1. 本地地点（region 为空串）最多 16 个；每个本地地点必须给 x/y ∈ 0..1 的归一化坐标，")
        appendLine("   两两点距 ≥ 0.05，不许重叠、不许越界、不许缺坐标；家/公司/咖啡店这类日常地点分散排布。")
        appendLine("2. 远方区域单独列在 fogRegions；远方地点的 region 填对应区域名、坐标可填 -1，不占 16 个名额、不进主图。")
        appendLine("3. 同一条道路上的地点写同一个 road 名（如「滨江路」），每条路至少 2 个地点才连得成路。")
        appendLine("4. districts 的 placeIds 引用本地地点 id；AI 给不出片区名就给空数组，不要通用名兜底。")
        appendLine("5. contactDefaults 的 home/work/hangouts 引用地点名；myPlaceId 必须是某个本地地点的 id。")
    }

    /** 解析初始化回复；JSON 无法解析返回 null（调用方落保底模板）。 */
    fun parseInitReply(text: String, mapId: String, nowMillis: Long = 0L): WxMapData? {
        val root = parseJsonBody(text) ?: return null
        val places = parsePlaces(root["places"] as? JsonArray)
        val fogRegions = parseFogRegions(root["fogRegions"] as? JsonArray)
        return WxMapData(
            id = mapId,
            worldName = root.str("worldName"),
            style = root.str("style"),
            places = places,
            districts = parseDistricts(root["districts"] as? JsonArray),
            fogRegions = fogRegions,
            contactDefaults = parseContactDefaults(root["contactDefaults"]),
            myPlaceId = root.str("myPlaceId"),
            myFogRegion = root.str("myFogRegion"),
            createdAtMillis = nowMillis,
            updatedAtMillis = nowMillis,
        )
    }

    // ------------------------------------------------------------------
    // 反馈重生成
    // ------------------------------------------------------------------

    /** 组装反馈重生成 prompt：只重生成用户指出有问题的部分，其余原样保留，返回完整 JSON。 */
    fun buildFeedbackPrompt(currentMapJson: String, userText: String): String = buildString {
        appendLine("【任务】用户对现有微信地图反馈了问题，请只修正被指出的问题，重新输出完整地图 JSON。")
        appendLine()
        appendLine("【当前地图 JSON】")
        appendLine(currentMapJson)
        appendLine()
        appendLine("【用户反馈】")
        appendLine(userText.trim())
        appendLine()
        appendLine("【要求】")
        appendLine("1. 只改与反馈相关的字段（地点坐标 / 增删地点 / 道路 / 片区 / 远方区域）；其余地点与片区原样保留。")
        appendLine("2. 修坐标时同样遵守：本地地点 ≤ 16 个、坐标 0..1、两两点距 ≥ 0.05、不许越界。")
        appendLine("3. 输出和初始化完全相同结构的完整 JSON（places / districts / fogRegions / contactDefaults / myPlaceId / myFogRegion / worldName / style），")
        appendLine("   不要输出 diff、不要输出解释。")
        appendLine("4. 地点 id 尽量沿用原 JSON 的 id；用户没提到的地点名一字不改。")
    }

    /** 解析反馈重生成回复：按名字把旧的 manualName（用户改名）迁移到新地点。 */
    fun parseFeedbackReply(text: String, current: WxMapData, nowMillis: Long = 0L): WxMapData? {
        val parsed = parseInitReply(text, current.id, nowMillis) ?: return null
        val manualByName = current.places.mapNotNull { p -> p.manualName?.let { p.name.trim() to it } }.toMap()
        val merged = parsed.copy(
            id = current.id,
            worldName = parsed.worldName.ifBlank { current.worldName },
            style = parsed.style.ifBlank { current.style },
            places = parsed.places.map { place -> place.copy(manualName = manualByName[place.name.trim()]) },
        )
        return merged
    }

    /** 当前地图序列化成 JSON（反馈 prompt 的输入）。 */
    fun mapToJson(map: WxMapData): String = json.encodeToString(WxMapData.serializer(), map)

    // ------------------------------------------------------------------
    // 保底模板（初始化失败 / 没配 API 时的现代都市）
    // ------------------------------------------------------------------

    fun fallbackMap(mapId: String, nowMillis: Long = 0L): WxMapData = WxMapData(
        id = mapId,
        worldName = "现代都市",
        style = "现代都市：写字楼、地铁与街角咖啡",
        places = listOf(
            WxPlace(id = "p-home", name = "家", type = "home", x = 0.28f, y = 0.34f, road = "人民路", description = "我住的地方", source = "fallback"),
            WxPlace(id = "p-work", name = "公司", type = "work", x = 0.66f, y = 0.28f, road = "人民路", description = "上班的写字楼", source = "fallback"),
            WxPlace(id = "p-cafe", name = "咖啡店", type = "cafe", x = 0.45f, y = 0.64f, road = "梧桐街", description = "街角的咖啡店", source = "fallback"),
            WxPlace(id = "p-park", name = "街心公园", type = "park", x = 0.76f, y = 0.68f, road = "", description = "散步的好地方", source = "fallback"),
        ),
        myPlaceId = "p-home",
        createdAtMillis = nowMillis,
        updatedAtMillis = nowMillis,
    )

    // ------------------------------------------------------------------
    // 解析内部
    // ------------------------------------------------------------------

    /** 剥 ```json 围栏 / 前后杂文，取出 JSON 对象文本；无效返回 null。 */
    private fun parseJsonBody(text: String): JsonObject? {
        val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE).find(text)
        val body = fenced?.groupValues?.get(1) ?: text
        val start = body.indexOf('{')
        val end = body.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            json.parseToJsonElement(body.substring(start, end + 1)).jsonObject
        }.getOrNull()
    }

    private fun parsePlaces(array: JsonArray?): List<WxPlace> {
        if (array == null) return emptyList()
        val out = mutableListOf<WxPlace>()
        val seenNames = HashSet<String>()
        for ((index, element) in array.withIndex()) {
            val obj = element as? JsonObject ?: continue
            val name = obj.str("name").trim()
            if (name.isEmpty() || !seenNames.add(name)) continue
            out += WxPlace(
                id = obj.str("id").trim().ifBlank { "p${index + 1}" },
                name = name,
                type = normalizeType(obj.str("type")),
                x = obj.coord("x"),
                y = obj.coord("y"),
                road = obj.str("road").trim(),
                region = obj.str("region").trim(),
                description = obj.str("description").trim(),
                source = "ai",
            )
        }
        return out
    }

    private fun parseDistricts(array: JsonArray?): List<WxDistrict> {
        if (array == null) return emptyList()
        val out = mutableListOf<WxDistrict>()
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val name = obj.str("name").trim()
            if (name.isEmpty()) continue
            out += WxDistrict(
                name = name,
                placeIds = (obj["placeIds"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty(),
                side = obj.str("side").trim(),
            )
        }
        return out.distinctBy { it.name }
    }

    private fun parseFogRegions(array: JsonArray?): List<WxFogRegion> {
        if (array == null) return emptyList()
        val out = mutableListOf<WxFogRegion>()
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val name = obj.str("name").trim()
            if (name.isEmpty()) continue
            out += WxFogRegion(name = name, description = obj.str("description").trim())
        }
        return out.distinctBy { it.name }
    }

    /** contactDefaults 兼容两种形态：数组 [{contactId, home, work, hangouts}] 或对象 {contactId: {...}}。 */
    private fun parseContactDefaults(element: JsonElement?): Map<String, WxContactPlaces> {
        val out = mutableMapOf<String, WxContactPlaces>()
        when (element) {
            is JsonArray -> for (item in element) {
                val obj = item as? JsonObject ?: continue
                val id = obj.str("contactId").trim().ifBlank { obj.str("id").trim() }
                if (id.isEmpty()) continue
                out[id] = WxContactPlaces(
                    home = obj.str("home").trim().ifEmpty { null },
                    work = obj.str("work").trim().ifEmpty { null },
                    hangouts = (obj["hangouts"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
                        ?.filter { it.isNotEmpty() }
                        .orEmpty(),
                )
            }
            is JsonObject -> for ((id, value) in element) {
                val obj = value as? JsonObject ?: continue
                out[id] = WxContactPlaces(
                    home = obj.str("home").trim().ifEmpty { null },
                    work = obj.str("work").trim().ifEmpty { null },
                    hangouts = (obj["hangouts"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
                        ?.filter { it.isNotEmpty() }
                        .orEmpty(),
                )
            }
            else -> Unit
        }
        return out
    }

    private fun normalizeType(raw: String): String = when (raw.trim().lowercase()) {
        "home", "work", "school", "cafe", "park", "hospital", "shop", "road" -> raw.trim().lowercase()
        else -> "other"
    }

    private fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.content?.trim().orEmpty()

    /** 坐标宽容解析：数字且在 0..1 才收，否则 -1（= 缺坐标，交引擎补位）。 */
    private fun JsonObject.coord(key: String): Float {
        val primitive = this[key] as? JsonPrimitive ?: return -1f
        val value = primitive.content.toFloatOrNull() ?: return -1f
        return if (value >= 0f && value <= 1f) value else -1f
    }
}
