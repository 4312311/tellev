package app.tellev.core.wechat.map

import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WxMapData

/**
 * 地图相关的档内操作（纯函数，JVM 可测；V2 docs/WECHAT_NEARBY_V2_DESIGN.md §3.3）。
 */
object WechatMapOps {

    /**
     * 改地点名 = 级联：地点名 + 同一次落盘里所有引用（联系人、附近的人、动态、活动、
     * 氛围事件、片区、保底作息表、我的位置）一起换名。改完不会出现引用断掉的状态。
     * [oldName] 不存在时返回 null（调用方原样落盘）。
     */
    fun renamePlaceCascade(data: WechatData, oldName: String, newName: String): WechatData? {
        if (oldName.isBlank() || newName.isBlank() || oldName == newName) return null
        val map = data.map ?: return null
        if (map.places.none { it.name == oldName }) return null
        return data.copy(
            map = map.copy(
                places = map.places.map { p -> if (p.name == oldName) p.copy(name = newName, renamedByUser = true) else p },
                districts = map.districts.map { d -> d.copy(places = d.places.map { it.ref(oldName, newName) }) },
                contactDefaults = map.contactDefaults.mapValues { (_, v) -> v.copy(
                    home = v.home.refOrNull(oldName, newName),
                    work = v.work.refOrNull(oldName, newName),
                    hangouts = v.hangouts.map { it.ref(oldName, newName) },
                ) },
                myPlace = map.myPlace.ref(oldName, newName),
            ),
            contacts = data.contacts.map { c ->
                if (c.placeName == oldName) c.copy(placeName = newName) else c
            },
            nearbyPeople = data.nearbyPeople.map { p ->
                if (p.placeName == oldName) p.copy(placeName = newName) else p
            },
            localFeed = data.localFeed?.let { f ->
                f.copy(posts = f.posts.map { it.copy(placeName = it.placeName.ref(oldName, newName)) })
            },
            activities = data.activities.map { a -> a.copy(placeName = a.placeName.ref(oldName, newName)) },
            localEvents = data.localEvents.map { e -> e.copy(placeName = e.placeName.ref(oldName, newName)) },
        )
    }

    /** 引用换名：等于 [oldName] 才换，其余原样。 */
    private fun String.ref(oldName: String, newName: String): String = if (this == oldName) newName else this

    /** 可空版引用换名：null 原样返回。 */
    private fun String?.refOrNull(oldName: String, newName: String): String? =
        this?.let { if (it == oldName) newName else it }
}
