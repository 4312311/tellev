package app.tellev.core.wechat.map

import app.tellev.core.wechat.WxDistrict
import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxPlace
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 十期几何：弯曲强度随位置连续衰减（城芯路直楼正、郊外保留手绘弯），街区朝向对齐正交轴——
 * 城芯路网读起来是方格路网，郊区 / 山边还是蜿蜒小路。
 */
class WxMapCityMathTest {

    // ------------------------------------------------------------------
    // warpAmt / warp
    // ------------------------------------------------------------------

    @Test fun `warp is identity in the city core`() {
        // 陆地：x ∈ [60, 1500]、y ∈ [0.2H, 0.8H]。向内缩 27% 的矩形里强度 = 0，只剩小波 30% 的抖动。
        val h = WxMapWorld.H
        val cx = WxMapWorld.W / 2f
        val cy = h / 2f
        assertEquals(0f, WxMapCityMath.warpAmt(cx, cy), 1e-4f)
        assertEquals(0f, WxMapCityMath.warpAmt(500f, h * 0.42f), 1e-4f)
        // 城芯里 warp 后的偏移很小（读起来是直路，不超 ~14px）。
        val p = WxMapCityMath.warp(WxPoint(cx, cy))
        assertTrue(hypot(p.x - cx, p.y - cy) < 14f)
    }

    @Test fun `warp grows to full amplitude outside the land`() {
        val h = WxMapWorld.H
        assertEquals(1f, WxMapCityMath.warpAmt(10f, 10f), 1e-4f)
        assertEquals(1f, WxMapCityMath.warpAmt(WxMapWorld.W - 10f, h - 10f), 1e-4f)
        // 陆地边缘也接近满幅弯（郊区 / 海边小路还是手绘感的曲线）。
        assertTrue(WxMapCityMath.warpAmt(60f, h * 0.2f) > 0.85f)
    }

    @Test fun `warp intensity is continuous across the core boundary`() {
        // 过渡带相邻两点的强度差很小：城区-郊区交界不会几何错位。
        val h = WxMapWorld.H
        var prev = WxMapCityMath.warpAmt(900f, h * 0.5f)
        for (i in 1..40) {
            val cur = WxMapCityMath.warpAmt(900f + i * 8f, h * 0.5f)
            assertTrue(abs(cur - prev) < 0.05f)
            prev = cur
        }
    }

    // ------------------------------------------------------------------
    // 生成层：城芯路网方正（街区朝向正交 + 街区切缝近轴对齐）
    // ------------------------------------------------------------------

    private fun world() = WxMapData(
        id = "city-grid",
        worldName = "神都洛阳",
        places = listOf(
            WxPlace(id = "p1", name = "宫城", type = "yamen", x = 0.42f, y = 0.34f, road = "天街"),
            WxPlace(id = "p2", name = "南市", type = "market", x = 0.5f, y = 0.52f, road = "天街"),
            WxPlace(id = "p3", name = "裴宅", type = "courtyard", x = 0.58f, y = 0.44f, road = "崇贤街"),
            WxPlace(id = "p4", name = "客栈", type = "inn", x = 0.46f, y = 0.46f, road = "崇贤街"),
            WxPlace(id = "p5", name = "书院", type = "school", x = 0.54f, y = 0.36f, road = "宣风坊"),
        ),
        districts = listOf(WxDistrict(name = "皇城", places = listOf("宫城", "南市"))),
    )

    private fun buildCity() = WxMapEngineReal().layout(world()).city!!

    @Test fun `core parcels align to orthogonal axes`() {
        val city = buildCity()
        assertTrue(city.parcels.isNotEmpty())
        // 街区朝向只取 0° / 90° 两档（±4° 手绘抖动）：城芯读起来是方格路网。
        for (blk in city.parcels) {
            val t = blk.theta
            val mod = ((t % (Math.PI / 2)) + Math.PI / 2) % (Math.PI / 2)
            val offAxis = minOf(mod, (Math.PI / 2).toFloat() - mod)
            assertTrue("theta=$t 偏离正交轴 $offAxis", offAxis <= 0.07f)
        }
    }

    @Test fun `a line across the core stays near straight while the outskirts stay winding`() {
        val h = WxMapWorld.H
        // 城芯横线（x 430~1010，强度 0）：warp 后 y 的波动 ≤ ±14px（只剩小波 30%）。
        val coreYs = (0..20).map { WxMapCityMath.warp(WxPoint(430f + it * 29f, h * 0.45f)).y }
        assertTrue(coreYs.max() - coreYs.min() < 28f)
        // 郊外线（画布左上角，强度 1）：更长的线弯得多得多。
        val outYs = (0..30).map { WxMapCityMath.warp(WxPoint(30f + it * 29f, 40f)).y }
        assertTrue(outYs.max() - outYs.min() > 40f)
    }

    @Test fun `layout stays deterministic after the road rework`() {
        val a = WxMapEngineReal().layout(world())
        val b = WxMapEngineReal().layout(world())
        assertEquals(a, b)
    }
}
