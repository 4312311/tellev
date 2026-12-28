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
 *
 * 2026-12-27 二次重做后口径（对照用户参考图）：弯曲只保留**大半径低斜率弧**，
 * 局部斜率处处 ≤ ~6°，任意一栋楼宽度上的路接近直线；长干道吸附正交轴。
 */
class WxMapCityMathTest {

    // ------------------------------------------------------------------
    // warpAmt / warp
    // ------------------------------------------------------------------

    @Test fun `city core has no extra warp scale-up and stays locally straight`() {
        // 陆地：x ∈ [60, 1500]、y ∈ [0.2H, 0.8H]。向内缩 27% 的矩形里肌理波强度 = 0。
        // 2026-12-27 二次重做：大弧全域同一条（城芯位移也有几十像素），不再乘强度——
        // 判据从「位移小」改为「局部斜率小」：一栋楼宽度（12px 采样）上的倾斜 ≤ ~5°。
        val h = WxMapWorld.H
        val cx = WxMapWorld.W / 2f
        val cy = h / 2f
        assertEquals(0f, WxMapCityMath.warpAmt(cx, cy), 1e-4f)
        assertEquals(0f, WxMapCityMath.warpAmt(500f, h * 0.42f), 1e-4f)
        val p0 = WxMapCityMath.warp(WxPoint(cx, cy))
        val ex = WxMapCityMath.warp(WxPoint(cx + 12f, cy))
        val ey = WxMapCityMath.warp(WxPoint(cx, cy + 12f))
        assertTrue(abs(ex.y - p0.y) / 12f < 0.09f)
        assertTrue(abs(ey.x - p0.x) / 12f < 0.105f)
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

    @Test fun `a core line stays straight while the outskirts arc gently over long runs`() {
        val h = WxMapWorld.H
        // 城芯横线（x 470~1090，强度 0）：读起来是直线，只剩肌理波的几像素。
        val coreYs = (0..20).map { WxMapCityMath.warp(WxPoint(470f + it * 31f, h * 0.45f)).y }
        assertTrue(coreYs.max() - coreYs.min() < 12f)
        // 郊外竖线（画布左侧，强度 1）：整条长路读成一段大弧——沿长距离累计偏移 > 40px（局部仍很平）。
        val outXs = (0..24).map { WxMapCityMath.warp(WxPoint(40f, it * 100f)).x }
        assertTrue(outXs.max() - outXs.min() > 40f)
    }

    @Test fun `local slope of the warp stays gentle everywhere`() {
        // 参考图的核心口径：任意一栋楼宽度（几十像素）上，路 / 地块的走向接近直线。
        // 局部斜率 = 位移对坐标的偏导，处处 dy/dx ≤ ~3.5°、dx/dy ≤ ~4.5°
        //（旧版高频短波 + 强度梯度叠加时可达 ~20°，楼会被剪成斜四边形）。
        val w = WxMapWorld.W
        val h = WxMapWorld.H
        var x = 0f
        while (x < w) {
            var y = 0f
            while (y < h) {
                val p0 = WxMapCityMath.warp(WxPoint(x, y))
                val ex = WxMapCityMath.warp(WxPoint(x + 12f, y))
                val ey = WxMapCityMath.warp(WxPoint(x, y + 12f))
                val dyDx = abs(ex.y - p0.y) / 12f
                val dxDy = abs(ey.x - p0.x) / 12f
                assertTrue("x=$x y=$y dy/dx=$dyDx", dyDx < 0.09f)
                assertTrue("x=$x y=$y dx/dy=$dxDy", dxDy < 0.105f)
                y += 60f
            }
            x += 60f
        }
    }

    @Test fun `major roads run near the orthogonal axes`() {
        // 2026-12-27 二次重做：片区切缝方向吸附 0°/90°（±3° 抖动），弯曲只来自 warp 的大弧（局部 ≤6°）。
        // 主干道整体方向距离最近轴的偏角应 ≤ ~10°（旧版质心连线方向可任意角）。
        val city = buildCity()
        val majors = city.roadSegs.filter { it.major && it.alpha >= 0.4f }
        assertTrue(majors.isNotEmpty())
        for (r in majors) {
            val ang = kotlin.math.atan2((r.b.y - r.a.y).toDouble(), (r.b.x - r.a.x).toDouble())
            val mod = ((ang % (Math.PI / 2)) + Math.PI / 2) % (Math.PI / 2)
            val offDeg = Math.toDegrees(minOf(mod, Math.PI / 2 - mod))
            assertTrue("主干道偏离正交轴 $offDeg°（${r.a}→${r.b}）", offDeg <= 12.0)
        }
    }

    @Test fun `far roads switch to the thin line style before fading out`() {
        // 2026-12-28 A 口径：远端不再靠「调淡白路」（白芯先没、只剩灰框），改为连续过渡成细灰线。
        // 数据层契约：far ∈ [0,1]；far=0 的城里路 alpha 必须是 1（不再有半透明白路）；
        // 必须真的存在「已经换成细灰线、但仍然可见」的远景段，否则这套画法等于没生效。
        val city = buildCity()
        assertTrue(city.roadSegs.isNotEmpty())
        for (r in city.roadSegs) {
            assertTrue("far 越界 ${r.far}", r.far in 0f..1f)
            if (r.far == 0f) assertEquals("城里白路不该再带透明度", 1f, r.alpha, 1e-6f)
        }
        assertTrue(
            "没有任何远景细灰线段，画法切换没生效",
            city.roadSegs.any { it.far > 0.9f && it.alpha > 0.9f },
        )
    }

    @Test fun `layout stays deterministic after the road rework`() {
        val a = WxMapEngineReal().layout(world())
        val b = WxMapEngineReal().layout(world())
        assertEquals(a, b)
    }

    // ------------------------------------------------------------------
    // 楼体不出园区（2026-12-27 江棠宅小楼压路）
    // ------------------------------------------------------------------

    /** 多点斜布的地图：地点分散在陆地各处，换 id（= 换 seed）覆盖不同切分与 warp 位置。 */
    private fun spreadWorld() = WxMapData(
        id = "spread",
        worldName = "星河市",
        places = listOf(
            WxPlace(id = "p1", name = "林芝夏宅", type = "courtyard", x = 0.14f, y = 0.16f, road = "外环"),
            WxPlace(id = "p2", name = "江棠宅", type = "courtyard", x = 0.82f, y = 0.20f, road = "滨江路"),
            WxPlace(id = "p3", name = "镜花公寓", type = "apartment", x = 0.86f, y = 0.55f, road = "滨江路"),
            WxPlace(id = "p4", name = "星河创业大厦", type = "work", x = 0.78f, y = 0.34f, road = "中轴"),
            WxPlace(id = "p5", name = "星河花园小区", type = "apartment", x = 0.22f, y = 0.52f, road = "花园路"),
            WxPlace(id = "p6", name = "星河咖啡店", type = "cafe", x = 0.5f, y = 0.28f, road = "中轴"),
            WxPlace(id = "p7", name = "镜花站", type = "station", x = 0.6f, y = 0.7f, road = "站前街"),
            WxPlace(id = "p8", name = "星河超市", type = "shop", x = 0.35f, y = 0.72f, road = "花园路"),
            WxPlace(id = "p9", name = "镜花商务酒店", type = "hotel", x = 0.66f, y = 0.46f, road = "中轴"),
            WxPlace(id = "p10", name = "星河社区卫生医院", type = "hospital", x = 0.15f, y = 0.4f, road = "外环"),
        ),
        districts = listOf(
            WxDistrict(name = "星河湾", places = listOf("星河花园小区", "星河超市")),
            WxDistrict(name = "镜花道", places = listOf("镜花公寓", "镜花站", "镜花商务酒店")),
        ),
    )

    @Test fun `building boxes never poke outside their park yard`() {
        // 园区轮廓跟着 warp 弯、楼是刚体：贴边模板的小余量会被 warp 差（可达 ~30px）吃掉，
        // 楼压到路上（2026-12-27 江棠宅实测 16.9px 出界）。收敛后四角必须都在园区轮廓里。
        val ids = listOf("spread", "spread-b", "spread-c", "spread-d", "spread-e", "spread-f")
        var checked = 0
        for (id in ids) {
            val city = WxMapEngineReal().layout(spreadWorld().copy(id = id)).city!!
            for (parcel in city.parcels) {
                val props = city.props[parcel.placeName] ?: continue
                for ((bi, b) in props.boxes.withIndex()) {
                    for ((ci, c) in WxMapCityMath.boxCorners(b.u, b.v, b.w, b.d, b.theta).withIndex()) {
                        assertTrue(
                            "seed=$id ${parcel.placeName} 楼#$bi 角#$ci 出界 ($c 不在园区轮廓里)",
                            WxMapCityMath.pointInPoly(c.x, c.y, parcel.polygon),
                        )
                        checked++
                    }
                }
            }
        }
        assertTrue("没有任何楼体被检查到", checked > 40)
    }
}
