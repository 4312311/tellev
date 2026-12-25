package app.tellev.core.wechat.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 地点类型体系（V6 docs/WECHAT_NEARBY_V6_DESIGN.md §1.2 / §2）：
 * DETACHED 独栋形态、labelOf 的「独栋住宅」改名与既有注记。
 */
class WxMapPlaceTypesTest {

    @Test fun `detached covers only single-household forms`() {
        // 独栋 = house / courtyard / cave；公寓 / 客栈 / 宗门 / 酒店是多家混住，不在其中。
        assertEquals(setOf("house", "courtyard", "cave"), WxMapPlaceTypes.DETACHED)
        assertFalse("apartment" in WxMapPlaceTypes.DETACHED)
        assertFalse("inn" in WxMapPlaceTypes.DETACHED)
        assertFalse("sect" in WxMapPlaceTypes.DETACHED)
        assertFalse("hotel" in WxMapPlaceTypes.DETACHED)
        // 独栋都在住宅类白名单里（能当住处的形态）。
        assertTrue(WxMapPlaceTypes.DETACHED.all { it in WxMapPlaceTypes.RESIDENTIAL })
    }

    @Test fun `house label is renamed to detached house`() {
        // V6 §1.2 / §2.4：「住宅」→「独栋住宅」。
        assertEquals("独栋住宅", WxMapPlaceTypes.labelOf("house"))
        assertEquals("独栋住宅", WxMapPlaceTypes.labelOf("home"))
        // 其它注记不变。
        assertEquals("公寓楼", WxMapPlaceTypes.labelOf("apartment"))
        assertEquals("宅院", WxMapPlaceTypes.labelOf("courtyard"))
        assertEquals("洞府", WxMapPlaceTypes.labelOf("cave"))
    }
}
