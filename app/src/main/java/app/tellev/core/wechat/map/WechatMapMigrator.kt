package app.tellev.core.wechat.map

import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WX_MAP_SCHEMA_V2
import app.tellev.core.wechat.WxContactPlaces
import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxPlace

/**
 * 「名称即 ID」迁移器（V2 docs/WECHAT_NEARBY_V2_DESIGN.md §3.2）：把旧档里的地点 id 引用
 * 一次性换算成地点名。解码后跑一次（[app.tellev.core.wechat.WechatStore]），以
 * [WxMapData.mapSchema] 标记保证幂等——标记 >= 当前值直接原样返回。
 *
 * 规则：
 * - 建「旧 id → 地点名」表（旧 manualName 并入 name 并标 [WxPlace.renamedByUser]）。
 * - 所有引用换名：联系人、附近的人、动态、活动、氛围事件、片区、我的位置、保底作息表。
 * - 旧档里 AI 给过坐标（或远方）的地点标已规划；没有坐标也没有来源记录的标待规划。
 * - [WxMapData.lastValidation] 引用旧 id，直接清掉（下次校验重出）。
 *
 * 纯函数，JVM 可测；没有地图的档不用迁移（引用表不存在，旧字段原样保留）。
 */
object WechatMapMigrator {

    /** A→H 契约：入口只有这一个；调用方不需要知道细节。 */
    fun migrate(data: WechatData): WechatData {
        val map = data.map ?: return data
        if (map.mapSchema >= WX_MAP_SCHEMA_V2) return data
        // 旧 id → 最终地点名。manualName 优先（用户改过名）；重名时首个地点赢（与解析去重口径一致）。
        val idToName = LinkedHashMap<String, String>()
        val places = map.places.map { place ->
            val finalName = place.manualName?.takeIf { it.isNotBlank() } ?: place.name
            if (place.id.isNotBlank()) idToName.putIfAbsent(place.id, finalName)
            place.copy(
                name = finalName,
                manualName = null,
                renamedByUser = place.renamedByUser || !place.manualName.isNullOrBlank(),
                planned = place.region.isNotBlank() || (place.x >= 0f && place.y >= 0f),
            )
        }
        val ref: (String) -> String = { old -> idToName[old] ?: old }

        val migratedMap = map.copy(
            places = places,
            districts = map.districts.map { d ->
                d.copy(
                    places = if (d.places.isEmpty()) d.placeIds.map(ref) else d.places,
                    placeIds = emptyList(),
                )
            },
            contactDefaults = map.contactDefaults.mapValues { (_, p) -> p.mapped(ref) },
            myPlace = ref(map.myPlaceId).ifBlank { map.myPlace },
            myPlaceId = "",
            // 校验结果引用旧 id；清掉让下次校验重出。
            lastValidation = null,
            mapSchema = WX_MAP_SCHEMA_V2,
        )
        return data.copy(
            map = migratedMap,
            contacts = data.contacts.map { c ->
                val old = c.placeId ?: return@map c
                c.copy(placeName = ref(old).takeIf { it.isNotBlank() }, placeId = null)
            },
            nearbyPeople = data.nearbyPeople.map { p ->
                p.copy(placeName = ref(p.placeId), placeId = "")
            },
            localFeed = data.localFeed?.let { feed ->
                feed.copy(posts = feed.posts.map { it.copy(placeName = ref(it.placeId), placeId = "") })
            },
            activities = data.activities.map { it.copy(placeName = ref(it.placeId), placeId = "") },
            localEvents = data.localEvents.map { it.copy(placeName = ref(it.placeId), placeId = "") },
        )
    }

    /** 保底作息表的三个槽位都可能是旧 id：逐个过表（本来就是名字的查不到、原样保留）。 */
    private fun WxContactPlaces.mapped(ref: (String) -> String): WxContactPlaces = copy(
        home = home?.takeIf { it.isNotBlank() }?.let(ref),
        work = work?.takeIf { it.isNotBlank() }?.let(ref),
        hangouts = hangouts.map(ref),
    )
}
