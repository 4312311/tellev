package app.tellev.core.wechat.map

import app.tellev.core.wechat.WxDistrict
import app.tellev.core.wechat.WxFogRegion
import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxPlace
import app.tellev.core.wechat.WxTerrain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 地图引擎（M1）：确定性 / 兜底修正 / MST 连通性 / 河避让（设计纪要 §14）。
 */
class WxMapEngineTest {
    private val engine = WxMapEngineReal()

    private fun map(
        id: String = "session-1",
        places: List<WxPlace> = emptyList(),
        districts: List<WxDistrict> = emptyList(),
        fogRegions: List<WxFogRegion> = emptyList(),
        myPlace: String = "",
        terrain: List<WxTerrain> = emptyList(),
    ) = WxMapData(
        id = id, worldName = "滨江市", places = places, districts = districts,
        fogRegions = fogRegions, myPlace = myPlace, terrain = terrain,
    )

    private fun place(id: String, name: String, x: Float, y: Float, road: String = "", region: String = "") =
        WxPlace(id = id, name = name, type = "other", x = x, y = y, road = road, region = region)

    // ------------------------------------------------------------------
    // 确定性
    // ------------------------------------------------------------------

    @Test fun `layout is deterministic for the same map`() {
        val world = map(
            places = listOf(
                place("p1", "家", 0.2f, 0.3f, road = "人民路"),
                place("p2", "公司", 0.6f, 0.36f, road = "人民路"),
                place("p3", "咖啡店", 0.4f, 0.7f, road = "梧桐街"),
                place("p4", "书店", 0.8f, 0.62f, road = "梧桐街"),
                place("p5", "便利店", 0.5f, 0.5f),
            ),
            districts = listOf(WxDistrict(name = "老城区", places = listOf("家", "咖啡店"))),
            fogRegions = listOf(WxFogRegion(name = "青云宗"), WxFogRegion(name = "樱岛")),
            myPlace = "家",
        )
        val a = engine.layout(world)
        val b = WxMapEngineReal().layout(world)
        assertEquals(a, b)
        assertEquals(5, a.places.size)
    }

    // ------------------------------------------------------------------
    // 兜底修正
    // ------------------------------------------------------------------

    @Test fun `overlapping pins are pushed apart to at least the overlap threshold`() {
        val world = map(
            places = listOf(
                place("p1", "家", 0.3f, 0.3f),
                place("p2", "公司", 0.318f, 0.3f),
                place("p3", "咖啡店", 0.7f, 0.7f),
            ),
        )
        val validation = engine.validate(world)
        assertTrue(validation.errors.any { it.code == WxMapEngineReal.CODE_OVERLAP && it.placeName == "公司" })
        val layout = engine.layout(world)
        assertTrue(layout.corrected)
        assertFalse(layout.wholeFallback)
        val byName = layout.places.associateBy { it.placeName }
        val d = WxMapLayoutMath.dist(byName.getValue("家").x, byName.getValue("家").y, byName.getValue("公司").x, byName.getValue("公司").y)
        assertTrue("actual distance $d", d >= WxMapRules.OVERLAP - 1e-3f)
        // 未涉事的地点不参与推挤：等比铺开后仍落在包围盒的一角（0.88, 0.88），没有被拉变形。
        assertEquals(0.88f, byName.getValue("咖啡店").x, 1e-3f)
        assertEquals(0.88f, byName.getValue("咖啡店").y, 1e-3f)
    }

    @Test fun `crowding push alone does not flag the map as corrected`() {
        // 2026-12-25：距离在 OVERLAP 与 PLACE_GAP 之间是合法坐标，布局松排不算「已修正」，
        // 否则画布上「部分坐标已修正」常驻不灭。
        val world = map(
            places = listOf(
                place("p1", "家", 0.3f, 0.3f),
                place("p2", "公司", 0.36f, 0.3f),
            ),
        )
        assertFalse(engine.validate(world).errors.any { it.code == WxMapEngineReal.CODE_OVERLAP })
        val layout = engine.layout(world)
        assertFalse(layout.corrected)
        assertFalse(layout.wholeFallback)
        val byName = layout.places.associateBy { it.placeName }
        assertTrue(WxMapLayoutMath.dist(byName.getValue("家").x, byName.getValue("家").y, byName.getValue("公司").x, byName.getValue("公司").y) >= WxMapRules.PLACE_GAP - 1e-3f)
    }

    @Test fun `pins exactly at the overlap threshold are not reported as overlapping`() {
        // 提示词要求点距 ≥ 0.05；0.04/0.03 的 3-4-5 直角三角形理论距离恰好 0.05，
        // float 算出来是 0.04999999——校验必须容差，否则达标坐标被判重叠（2026-12-25 实测）。
        val world = map(
            places = listOf(
                place("p1", "星河雅苑", 0.52f, 0.48f),
                place("p2", "星河社区便利店", 0.48f, 0.45f),
            ),
        )
        val validation = engine.validate(world)
        assertFalse(validation.errors.any { it.code == WxMapEngineReal.CODE_OVERLAP })
        assertFalse(validation.severe)
    }

    @Test fun `out of bounds pins are clamped into the canvas margins`() {
        val world = map(places = listOf(place("p1", "家", 1.4f, 0.5f)))
        assertTrue(engine.validate(world).errors.any { it.code == WxMapEngineReal.CODE_OUT_OF_BOUNDS })
        val layout = engine.layout(world)
        assertTrue(layout.corrected)
        val pin = layout.places.single()
        assertTrue(pin.x >= WxMapRules.MARGIN && pin.x <= 1f - WxMapRules.MARGIN)
        assertTrue(pin.y >= WxMapRules.MARGIN && pin.y <= 1f - WxMapRules.MARGIN)
    }

    @Test fun `missing coordinates are filled with a free spot`() {
        val world = map(
            places = listOf(
                place("p1", "家", 0.25f, 0.25f),
                place("p2", "公司", 0.75f, 0.25f),
                place("p3", "咖啡店", -1f, -1f),
            ),
        )
        val validation = engine.validate(world)
        assertTrue(validation.errors.any { it.code == WxMapEngineReal.CODE_MISSING_COORD && it.placeName == "咖啡店" })
        assertFalse(validation.severe)
        val layout = engine.layout(world)
        assertTrue(layout.corrected)
        assertFalse(layout.wholeFallback)
        assertEquals(3, layout.places.size)
        val filled = layout.places.first { it.placeName == "咖啡店" }
        assertTrue(filled.x >= 0f && filled.x <= 1f && filled.y >= 0f && filled.y <= 1f)
        // 补位点不与已有图钉重叠。
        val others = layout.places.filter { it.placeName != "咖啡店" }
        assertTrue(
            others.all { WxMapLayoutMath.dist(filled.x, filled.y, it.x, it.y) >= WxMapRules.OVERLAP - 1e-3f },
        )
    }

    @Test fun `severely illegal coordinates trigger the whole canvas fallback`() {
        val places = (1..8).map { i ->
            if (i % 2 == 0) WxPlace(id = "p$i", name = "缺坐标$i", x = -1f, y = -1f)
            else place("p$i", "地点$i", 0.2f + i * 0.06f, 0.5f)
        }
        val world = map(places = places)
        val validation = engine.validate(world)
        assertTrue(validation.severe)
        val layout = engine.layout(world)
        assertTrue(layout.wholeFallback)
        assertTrue(layout.corrected)
        assertEquals(places.size, layout.places.size)
        // 自动布局的图钉互不重叠。
        for (a in layout.places.indices) {
            for (b in a + 1 until layout.places.size) {
                val d = WxMapLayoutMath.dist(
                    layout.places[a].x, layout.places[a].y, layout.places[b].x, layout.places[b].y,
                )
                assertTrue("pins $a/$b too close: $d", d >= WxMapRules.OVERLAP - 1e-3f)
            }
        }
    }

    @Test fun `too many local places is severe`() {
        val places = (1..(WxMapRules.MAX_LOCAL_PLACES + 1)).map { i -> place("p$i", "地点$i", 0.1f + i * 0.02f, 0.5f) }
        val validation = engine.validate(map(places = places))
        assertTrue(validation.severe)
        assertTrue(validation.errors.any { it.code == WxMapEngineReal.CODE_TOO_MANY })
        assertTrue(engine.layout(map(places = places)).wholeFallback)
    }

    @Test fun `remote places never enter the main canvas layout`() {
        val world = map(
            places = listOf(
                place("p1", "家", 0.3f, 0.3f),
                place("p2", "远方酒店", 0.5f, 0.5f, region = "樱岛"),
            ),
            fogRegions = listOf(WxFogRegion(name = "樱岛")),
        )
        val layout = engine.layout(world)
        assertEquals(listOf("家"), layout.places.map { it.placeName })
        assertEquals(1, layout.fogAnchors.size)
        assertEquals("樱岛", layout.fogAnchors.first().region)
    }

    // ------------------------------------------------------------------
    // 路网连通性
    // ------------------------------------------------------------------

    @Test fun `main roads follow shared road names without spider links`() {
        val world = map(
            places = listOf(
                place("p1", "家", 0.15f, 0.2f, road = "人民路"),
                place("p2", "公司", 0.45f, 0.25f, road = "人民路"),
                place("p3", "咖啡店", 0.8f, 0.7f, road = "梧桐街"),
                place("p4", "书店", 0.35f, 0.75f, road = "梧桐街"),
                place("p5", "仓库", 0.6f, 0.5f),
                place("p6", "码头", 0.9f, 0.15f),
            ),
        )
        val layout = engine.layout(world)
        val mains = layout.roads.filter { it.kind == WxMapEngineReal.KIND_MAIN }
        assertTrue(mains.any { it.name == "人民路" })
        assertTrue(mains.first { it.name == "人民路" }.points.size >= 2)
        // 连通补路 / Delaunay 支路已删——不再有蜘蛛网。
        assertTrue(layout.roads.none { it.kind == "link" || it.kind == "alley" })
        // 没给片区 → 不画主干道。
        assertTrue(layout.roads.none { it.kind == WxMapEngineReal.KIND_TRUNK })
    }

    @Test fun `single place road gets a short segment through the pin`() {
        val world = map(places = listOf(place("p1", "亭子", 0.5f, 0.5f, road = "无名巷")))
        val layout = engine.layout(world)
        val road = layout.roads.single()
        assertEquals(WxMapEngineReal.KIND_MAIN, road.kind)
        assertEquals(2, road.points.size)
        val mid = WxPoint(
            (road.points[0].x + road.points[1].x) / 2f,
            (road.points[0].y + road.points[1].y) / 2f,
        )
        assertEquals(0.5f, mid.x, 1e-4f)
        assertEquals(0.5f, mid.y, 1e-4f)
    }

    @Test fun `trunk roads connect district centroids at most twice`() {
        val world = map(
            places = listOf(
                place("p1", "家", 0.2f, 0.2f),
                place("p2", "公司", 0.25f, 0.35f),
                place("p3", "咖啡店", 0.7f, 0.65f),
                place("p4", "书店", 0.75f, 0.8f),
            ),
            districts = listOf(
                WxDistrict(name = "老城区", places = listOf("家", "公司")),
                WxDistrict(name = "江畔区", places = listOf("咖啡店", "书店")),
            ),
        )
        val a = engine.layout(world)
        val b = WxMapEngineReal().layout(world)
        assertEquals(a.roads, b.roads)
        val trunks = a.roads.filter { it.kind == WxMapEngineReal.KIND_TRUNK }
        assertTrue(trunks.isNotEmpty())
        assertTrue(trunks.size <= WxMapRules.TRUNK_MAX_COUNT)
        val centers = a.districts.map { WxMapLayoutMath.polygonCentroid(it.polygon) }
        for (t in trunks) {
            // 主干道是平滑曲线（> 2 点），两端落在两个片区质心附近（外延 ≤ 0.08）。
            assertTrue(t.points.size > 2)
            assertTrue(centers.any { WxMapLayoutMath.dist(t.points.first(), it) <= 0.12f })
            assertTrue(centers.any { WxMapLayoutMath.dist(t.points.last(), it) <= 0.12f })
        }
    }

    @Test fun `sixteen pins at the worst case gap end up PLACE_GAP apart inside the margins`() {
        // 16 点、两两距离卡在 0.06 附近的最坏输入（现状没有这个用例，V7 §4.1 先补）。
        val places = mutableListOf<WxPlace>()
        var idx = 0
        for (row in 0 until 4) {
            for (col in 0 until 4) {
                places += place("p${idx}", "地点${idx + 1}", 0.14f + col * 0.06f, 0.14f + row * 0.062f)
                idx++
            }
        }
        val layout = engine.layout(map(places = places))
        assertEquals(16, layout.places.size)
        for (a in layout.places.indices) {
            for (b in a + 1 until layout.places.size) {
                val d = WxMapLayoutMath.dist(
                    layout.places[a].x, layout.places[a].y, layout.places[b].x, layout.places[b].y,
                )
                assertTrue("pins $a/$b too close: $d", d >= WxMapRules.PLACE_GAP - 1e-3f)
            }
        }
        for (p in layout.places) {
            assertTrue(p.x >= WxMapRules.MARGIN - 1e-4f && p.x <= 1f - WxMapRules.MARGIN + 1e-4f)
            assertTrue(p.y >= WxMapRules.MARGIN - 1e-4f && p.y <= 1f - WxMapRules.MARGIN + 1e-4f)
        }
    }

    @Test fun `uniform spread preserves relative bearings and distance ratios`() {
        val world = map(
            places = listOf(
                place("p1", "甲", 0.20f, 0.20f),
                place("p2", "乙", 0.50f, 0.30f),
                place("p3", "丙", 0.50f, 0.70f),
            ),
        )
        val layout = engine.layout(world)
        val byName = layout.places.associateBy { it.placeName }
        val a = byName.getValue("甲")
        val b = byName.getValue("乙")
        val c = byName.getValue("丙")
        // 方位不变（等比缩放）。
        assertEquals(kotlin.math.atan2(0.10f, 0.30f), kotlin.math.atan2(b.y - a.y, b.x - a.x), 1e-3f)
        // 距离比例不变（不 x/y 各拉各的）。
        val before = WxMapLayoutMath.dist(0.20f, 0.20f, 0.50f, 0.30f) / WxMapLayoutMath.dist(0.20f, 0.20f, 0.50f, 0.70f)
        val after = WxMapLayoutMath.dist(a.x, a.y, b.x, b.y) / WxMapLayoutMath.dist(a.x, a.y, c.x, c.y)
        assertEquals(before, after, 1e-3f)
        // 铺开后两端贴到 0.12 / 0.88（长轴撑满）。
        assertEquals(0.12f, listOf(a.x, a.y, b.x, b.y, c.x, c.y).minOrNull()!!, 1e-3f)
        assertEquals(0.88f, listOf(a.x, a.y, b.x, b.y, c.x, c.y).maxOrNull()!!, 1e-3f)
    }

    // ------------------------------------------------------------------
    // 环境：河 / 公园 / 片区 / 雾团
    // ------------------------------------------------------------------

    @Test fun `river either avoids all pins or is not drawn`() {
        val world = map(
            places = listOf(
                place("p1", "家", 0.3f, 0.3f),
                place("p2", "公司", 0.7f, 0.35f),
                place("p3", "咖啡店", 0.5f, 0.75f),
            ),
        )
        val layout = engine.layout(world)
        val river = layout.river
        if (river != null) {
            assertTrue(river.width >= WxMapRules.RIVER_WIDTH_MIN && river.width <= WxMapRules.RIVER_WIDTH_MAX)
            for (pin in layout.places) {
                val d = WxMapLayoutMath.polylineDist(pin.x, pin.y, river.points)
                assertTrue("river too close to ${pin.placeName}: $d", d >= WxMapRules.RIVER_PLACE_BUFFER - 1e-3f)
            }
        }
    }

    @Test fun `districts only render for ai named districts and cover their places`() {
        val world = map(
            places = listOf(place("p1", "家", 0.3f, 0.3f), place("p2", "公司", 0.4f, 0.4f)),
            districts = listOf(
                WxDistrict(name = "老城区", places = listOf("家", "公司"), side = "城市中心"),
                WxDistrict(name = "", places = listOf("家")),
            ),
        )
        val layout = engine.layout(world)
        assertEquals(listOf("老城区"), layout.districts.map { it.name })
        val shape = layout.districts.single()
        // 质心在覆盖地点之间。
        assertTrue(shape.polygon.minOf { it.x } <= 0.3f + 1e-4f)
        assertTrue(shape.polygon.maxOf { it.x } >= 0.4f - 1e-4f)
    }

    @Test fun `fog anchors spread around my position and clamp to the canvas`() {
        val world = map(
            places = listOf(place("p1", "家", 0.3f, 0.3f)),
            fogRegions = listOf(WxFogRegion(name = "青云宗"), WxFogRegion(name = "魔都"), WxFogRegion(name = "樱岛"), WxFogRegion(name = "海外")),
            myPlace = "家",
        )
        val layout = engine.layout(world)
        assertEquals(4, layout.fogAnchors.size)
        for (anchor in layout.fogAnchors) {
            assertTrue(anchor.cx >= WxMapRules.FOG_EDGE_MARGIN - 1e-4f)
            assertTrue(anchor.cx <= 1f - WxMapRules.FOG_EDGE_MARGIN + 1e-4f)
            assertTrue(anchor.cy >= WxMapRules.FOG_EDGE_MARGIN - 1e-4f)
            assertTrue(isOnFogEdge(anchor))
        }
        // 四个角度均分：不重合。
        assertEquals(4, layout.fogAnchors.map { it.cx to it.cy }.toSet().size)
        // 没有「我」的地点时围绕画布中心。
        val centered = engine.layout(map(fogRegions = listOf(WxFogRegion(name = "远方"))))
        assertNotNull(centered.fogAnchors.single())
        assertTrue(isOnFogEdge(centered.fogAnchors.single()))
    }

    @Test fun `fog anchors hug the canvas edge band even when my place is central`() {
        val world = map(
            places = listOf(place("p1", "家", 0.5f, 0.5f)),
            fogRegions = listOf(WxFogRegion(name = "青云宗"), WxFogRegion(name = "魔都"), WxFogRegion(name = "樱岛"), WxFogRegion(name = "海外")),
            myPlace = "家",
        )
        val layout = engine.layout(world)
        // 旧实现半径 0.42 会让锚点落在 (0.08..0.92) 的中部；现在每个锚点都必须贴边。
        for (anchor in layout.fogAnchors) {
            assertTrue("${anchor.region} landed mid-canvas at (${anchor.cx}, ${anchor.cy})", isOnFogEdge(anchor))
        }
    }

    @Test fun `fog anchors stay distinct when my place sits in the outer margin band`() {
        val world = map(
            places = listOf(place("p1", "家", 0.02f, 0.5f)),
            fogRegions = listOf(WxFogRegion(name = "甲"), WxFogRegion(name = "乙"), WxFogRegion(name = "丙"), WxFogRegion(name = "丁")),
            myPlace = "家",
        )
        val layout = engine.layout(world)
        assertEquals(4, layout.fogAnchors.size)
        for (anchor in layout.fogAnchors) assertTrue(isOnFogEdge(anchor))
        // 射线原点被钳进 FOG_ORIGIN_MARGIN 以内，不会四个雾团叠在一条边上。
        assertEquals(4, layout.fogAnchors.map { it.cx to it.cy }.toSet().size)
    }

    private fun isOnFogEdge(anchor: WxFogAnchor): Boolean {
        val m = WxMapRules.FOG_EDGE_MARGIN
        val eps = 1e-3f
        return kotlin.math.abs(anchor.cx - m) < eps || kotlin.math.abs(anchor.cx - (1f - m)) < eps ||
            kotlin.math.abs(anchor.cy - m) < eps || kotlin.math.abs(anchor.cy - (1f - m)) < eps
    }

    @Test fun `fog anchors follow the declared compass directions`() {
        val world = map(
            places = listOf(place("p1", "家", 0.5f, 0.5f)),
            fogRegions = listOf(
                WxFogRegion(name = "樱花渡", direction = "E"),
                WxFogRegion(name = "北境", direction = "N"),
                WxFogRegion(name = "南疆", direction = "S"),
            ),
            myPlace = "家",
        )
        val anchors = engine.layout(world).fogAnchors.associateBy { it.region }
        val m = WxMapRules.FOG_EDGE_MARGIN
        // E 贴右边、N 贴上边、S 贴下边（复制 rayToCanvasBorder 内框）。
        assertEquals(1f - m, anchors.getValue("樱花渡").cx, 1e-3f)
        assertEquals(m, anchors.getValue("北境").cy, 1e-3f)
        assertEquals(1f - m, anchors.getValue("南疆").cy, 1e-3f)
        assertEquals(3, anchors.values.map { it.cx to it.cy }.toSet().size)
    }

    @Test fun `missing fog direction falls back to description then spare compass points`() {
        val world = map(
            places = listOf(place("p1", "家", 0.5f, 0.5f)),
            fogRegions = listOf(
                WxFogRegion(name = "东港", description = "往东出海的港口"),
                WxFogRegion(name = "甲"),
                WxFogRegion(name = "乙"),
            ),
            myPlace = "家",
        )
        val anchors = engine.layout(world).fogAnchors
        val m = WxMapRules.FOG_EDGE_MARGIN
        // description 提取「东」→ 贴右边。
        assertEquals(1f - m, anchors[0].cx, 1e-3f)
        // 剩余两个按空闲方位 N / E→已被占用→S 补，互不重合。
        assertEquals(3, anchors.size)
        assertEquals(3, anchors.map { it.cx to it.cy }.toSet().size)
        for (anchor in anchors) assertTrue(isOnFogEdge(anchor))
    }

    @Test fun `same direction fog regions are spread inside the band instead of overlapping`() {
        val world = map(
            places = listOf(place("p1", "家", 0.5f, 0.5f)),
            fogRegions = listOf(WxFogRegion(name = "甲", direction = "N"), WxFogRegion(name = "乙", direction = "N")),
            myPlace = "家",
        )
        val anchors = engine.layout(world).fogAnchors
        assertEquals(2, anchors.size)
        assertEquals(2, anchors.map { it.cx to it.cy }.toSet().size)
        // 两条射线都在上边带上（±15° 只是沿上边错开）。
        val m = WxMapRules.FOG_EDGE_MARGIN
        for (anchor in anchors) assertEquals(m, anchor.cy, 1e-3f)
        assertTrue(kotlin.math.abs(anchors[0].cx - anchors[1].cx) > 0.05f)
    }

    @Test fun `terrain shapes keep clear of the pins`() {
        val world = map(
            places = listOf(place("p1", "家", 0.5f, 0.5f)),
            terrain = listOf(WxTerrain("sea", "E"), WxTerrain("forest", "W")),
        )
        val layout = engine.layout(world)
        assertEquals(setOf("sea", "forest"), layout.terrain.map { it.type }.toSet())
        for (shape in layout.terrain) {
            for (pin in layout.places) {
                val d = if (shape.type == "sea") {
                    WxMapLayoutMath.polylineDist(pin.x, pin.y, shape.points)
                } else {
                    shape.points.minOf { WxMapLayoutMath.dist(pin.x, pin.y, it.x, it.y) } - shape.width
                }
                assertTrue("${shape.type} touches ${pin.placeName}: $d", d >= WxMapRules.TERRAIN_PLACE_BUFFER - 1e-3f)
            }
        }
        // 放不下（图钉贴该边，缓冲吃满）→ 跳过这条地貌而不是报错。
        val noRoom = WxMapLayoutMath.terrainShape(WxTerrain("sea", "E"), listOf(WxPoint(0.98f, 0.5f)), 7)
        assertNull(noRoom)
    }

    @Test fun `footprints are sized by the table and capped by the nearest neighbour`() {
        val world = map(
            places = listOf(
                WxPlace(name = "滨江广场", type = "park", size = "L", x = 0.30f, y = 0.30f),
                WxPlace(name = "滨江便利店", type = "shop", size = "S", x = 0.34f, y = 0.30f),
                WxPlace(name = "星河公寓", type = "apartment", size = "M", x = 0.80f, y = 0.80f),
            ),
        )
        val layout = engine.layout(world)
        assertEquals(3, layout.footprints.size)
        for (fp in layout.footprints) {
            val center = layout.places.first { it.placeName == fp.placeName }
            val nearest = layout.places.filter { it.placeName != fp.placeName }
                .minOf { WxMapLayoutMath.dist(center.x, center.y, it.x, it.y) }
            val cap = nearest * WxMapRules.FOOTPRINT_NEIGHBOR_CAP
            assertTrue("${fp.placeName} halfW ${fp.halfW} > cap $cap", fp.halfW <= cap + 1e-3f)
            assertTrue("${fp.placeName} halfH ${fp.halfH} > cap $cap", fp.halfH <= cap + 1e-3f)
            assertTrue(maxOf(fp.halfW, fp.halfH) >= 0.008f)
        }
        // 形状：公园圆斑 / 小店方点 / 公寓院块。
        assertEquals(WxFootprint.SHAPE_BLOB, layout.footprints.first { it.placeName == "滨江广场" }.shape)
        assertEquals(WxFootprint.SHAPE_DOT, layout.footprints.first { it.placeName == "滨江便利店" }.shape)
        assertEquals(WxFootprint.SHAPE_YARD, layout.footprints.first { it.placeName == "星河公寓" }.shape)
        // V8 §3.3：相距很远的地点吃满尺寸表（不受邻居 cap）：S/M/L × 形状系数。
        val far = map(
            places = listOf(
                WxPlace(name = "小店", type = "shop", size = "S", x = 0.2f, y = 0.2f),
                WxPlace(name = "公寓", type = "apartment", size = "M", x = 0.5f, y = 0.5f),
                WxPlace(name = "广场", type = "park", size = "L", x = 0.8f, y = 0.8f),
            ),
        )
        val farFootprints = engine.layout(far).footprints.associateBy { it.placeName }
        assertEquals(WxMapRules.FOOTPRINT_S * 0.72f, farFootprints.getValue("小店").halfW, 1e-4f)
        assertEquals(WxMapRules.FOOTPRINT_M, farFootprints.getValue("公寓").halfW, 1e-4f)
        assertEquals(WxMapRules.FOOTPRINT_L, farFootprints.getValue("广场").halfW, 1e-4f)
    }

    @Test fun `parcels are deterministic for the same map`() {
        val world = map(
            places = listOf(
                WxPlace(name = "公园", type = "park", size = "L", x = 0.2f, y = 0.3f),
                WxPlace(name = "便利店", type = "shop", size = "S", x = 0.5f, y = 0.5f),
                WxPlace(name = "公寓", type = "apartment", size = "M", x = 0.7f, y = 0.2f),
                WxPlace(name = "学校", type = "school", size = "L", x = 0.3f, y = 0.8f),
                WxPlace(name = "写字楼", type = "work", size = "M", x = 0.8f, y = 0.6f),
            ),
        )
        val a = engine.layout(world)
        val b = WxMapEngineReal().layout(world)
        assertEquals(a.parcels, b.parcels)
    }

    @Test fun `building blocks stay inside their footprint`() {
        val world = map(
            places = listOf(
                WxPlace(name = "公寓", type = "apartment", size = "L", x = 0.2f, y = 0.3f),
                WxPlace(name = "宅院", type = "courtyard", size = "M", x = 0.5f, y = 0.2f),
                WxPlace(name = "写字楼", type = "work", size = "L", x = 0.8f, y = 0.4f),
                WxPlace(name = "学校", type = "school", size = "L", x = 0.3f, y = 0.8f),
                WxPlace(name = "便利店", type = "shop", size = "S", x = 0.6f, y = 0.6f),
                WxPlace(name = "寺庙", type = "temple", size = "M", x = 0.15f, y = 0.65f),
                WxPlace(name = "独栋", type = "house", size = "M", x = 0.7f, y = 0.85f),
            ),
        )
        val layout = engine.layout(world)
        val fpByName = layout.footprints.associateBy { it.placeName }
        assertTrue(layout.parcels.isNotEmpty())
        for (parcel in layout.parcels) {
            val fp = fpByName.getValue(parcel.placeName)
            for (b in parcel.blocks) {
                assertTrue("${parcel.placeName} block overflows x", b.cx - b.halfW >= fp.center.x - fp.halfW - 1e-5f)
                assertTrue("${parcel.placeName} block overflows x", b.cx + b.halfW <= fp.center.x + fp.halfW + 1e-5f)
                assertTrue("${parcel.placeName} block overflows y", b.cy - b.halfH >= fp.center.y - fp.halfH - 1e-5f)
                assertTrue("${parcel.placeName} block overflows y", b.cy + b.halfH <= fp.center.y + fp.halfH + 1e-5f)
            }
        }
    }

    @Test fun `park parcels have trees and no blocks, shops have one small block, big venues have one tall block`() {
        val world = map(
            places = listOf(
                WxPlace(name = "公园", type = "park", size = "L", x = 0.2f, y = 0.3f),
                WxPlace(name = "便利店", type = "shop", size = "S", x = 0.5f, y = 0.5f),
                WxPlace(name = "商场", type = "market", size = "M", x = 0.8f, y = 0.3f),
                WxPlace(name = "公寓", type = "apartment", size = "M", x = 0.5f, y = 0.75f),
                WxPlace(name = "学校", type = "school", size = "L", x = 0.2f, y = 0.8f),
            ),
        )
        val parcels = engine.layout(world).parcels.associateBy { it.placeName }
        val park = parcels.getValue("公园")
        assertTrue(park.blocks.isEmpty())
        assertTrue("trees ${park.trees.size}", park.trees.size in 3..6)
        val shop = parcels.getValue("便利店")
        assertEquals(1, shop.blocks.size)
        assertEquals(1, shop.blocks.single().lift)
        // 大楼（M 级）：一栋 lift 3 的主楼。
        val market = parcels.getValue("商场")
        assertEquals(1, market.blocks.size)
        assertEquals(3, market.blocks.single().lift)
        // 板楼群（M 级）：2 栋平行长条 lift 2。
        val apartment = parcels.getValue("公寓")
        assertEquals(2, apartment.blocks.size)
        assertTrue(apartment.blocks.all { it.lift == 2 })
        // 学校 L 级：带操场 + 2~3 栋工整板楼。
        val school = parcels.getValue("学校")
        assertTrue(school.track)
        assertTrue("school blocks ${school.blocks.size}", school.blocks.size in 2..3)
    }

    @Test fun `feeders point outward and stay inside the world`() {
        val m = WxMapRules.WORLD_MARGIN
        // 端点贴左边缘（0.04 < 0.15）且切向朝左 → 外延一条 feeder，方向与切向一致。
        val outward = listOf(
            WxRoadPath("人民路", listOf(WxPoint(0.1f, 0.3f), WxPoint(0.04f, 0.32f)), WxMapEngineReal.KIND_MAIN),
        )
        val feeders = WxMapLayoutMath.feeders(outward)
        assertEquals(1, feeders.size)
        val f = feeders.single()
        assertEquals(WxMapEngineReal.KIND_FEEDER, f.kind)
        // 起点 = 路的贴边端点。
        assertEquals(0.04f, f.points.first().x, 1e-4f)
        assertEquals(0.32f, f.points.first().y, 1e-4f)
        // 终点在世界矩形 [-m, 1+m] 内、方向与切向同向、长度够长。
        val stop = f.points.last()
        assertTrue(stop.x >= -m - 1e-4f && stop.x <= 1f + m + 1e-4f)
        assertTrue(stop.y >= -m - 1e-4f && stop.y <= 1f + m + 1e-4f)
        assertTrue(stop.x < 0.04f)
        assertTrue(WxMapLayoutMath.dist(f.points.first(), stop) >= WxMapRules.FEEDER_MIN_LENGTH)
        // 端点离内容区边缘 ≥ 0.15 → 没有 feeder。
        val inland = listOf(
            WxRoadPath("梧桐街", listOf(WxPoint(0.3f, 0.4f), WxPoint(0.5f, 0.6f)), WxMapEngineReal.KIND_MAIN),
        )
        assertTrue(WxMapLayoutMath.feeders(inland).isEmpty())
        // 贴着边缘但切向横着走（不朝边缘）→ 也不外延。
        val alongEdge = listOf(
            WxRoadPath("滨河路", listOf(WxPoint(0.1f, 0.5f), WxPoint(0.09f, 0.4f)), WxMapEngineReal.KIND_MAIN),
        )
        assertTrue(WxMapLayoutMath.feeders(alongEdge).isEmpty())
    }

    @Test fun `layout feeders stay inside the world rect`() {
        val world = map(
            places = listOf(
                place("p1", "家", 0.12f, 0.2f, road = "人民路"),
                place("p2", "公司", 0.4f, 0.25f, road = "人民路"),
            ),
        )
        val layout = engine.layout(world)
        val m = WxMapRules.WORLD_MARGIN
        for (feeder in layout.feeders) {
            assertEquals(WxMapEngineReal.KIND_FEEDER, feeder.kind)
            for (p in feeder.points) {
                assertTrue("${p.x},${p.y} outside world", p.x >= -m - 1e-4f && p.x <= 1f + m + 1e-4f)
                assertTrue("${p.x},${p.y} outside world", p.y >= -m - 1e-4f && p.y <= 1f + m + 1e-4f)
            }
        }
    }

    @Test fun `distance conversion follows the four scale tiers and walking speed`() {
        val a = WxPoint(0f, 0f)
        val b = WxPoint(0.5f, 0f)
        assertEquals(300f, WxMapLayoutMath.normDistanceMeters(a, b, "neighborhood"), 1e-3f)
        assertEquals(1250f, WxMapLayoutMath.normDistanceMeters(a, b, "district"), 1e-3f)
        assertEquals(5000f, WxMapLayoutMath.normDistanceMeters(a, b, "city"), 1e-3f)
        assertEquals(20000f, WxMapLayoutMath.normDistanceMeters(a, b, "region"), 1e-3f)
        // 4.5 km/h = 75 米/分钟，向上取整、至少 1 分钟。
        assertEquals(4, WxMapLayoutMath.walkingMinutes(300f))
        assertEquals(1, WxMapLayoutMath.walkingMinutes(10f))
        assertEquals(17, WxMapLayoutMath.walkingMinutes(1250f))
    }

    @Test fun `empty map lays out to a blank canvas without crashing`() {
        val layout = engine.layout(map())
        assertTrue(layout.places.isEmpty())
        assertTrue(layout.roads.isEmpty())
        assertTrue(layout.districts.isEmpty())
        assertTrue(engine.validate(map()).ok)
    }
}
