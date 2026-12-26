package app.tellev.core.wechat.map

import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxTerrain
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * 九期城市几何算法（2026-12-26 移植自用户认可的 HTML 原型 gemini-code-1798283294215.html，
 * 原型用的就是本 app「复制地图与人物信息」导出的数据）。
 *
 * 思路与七/八期的「点对点连线」完全不同：先把陆地按片区递归斜切成大块，片区内再按地点
 * 权重切成街区——**切缝就是路**，所以路永远只沿街区边走，不会从地块中间穿过去。
 * 楼 2.5D 立在街区多边形的最大内切框里，按类型查楼型模板；切剩的尖角小块变街心绿地，
 * 主干道两侧补行道树，山丘撒树。全部纯函数，随机只来自确定性 LCG，同图两次布局完全一致。
 *
 * 坐标全部是**世界像素**（[WxMapWorld]），渲染层按画布等比映射。
 */
internal object WxMapCityMath {

    // ------------------------------------------------------------------
    // 确定性随机
    // ------------------------------------------------------------------

    /** FNV-1a 32 位哈希（取正数）：地点名 → 稳定的种子 / 朝向 / 变体。 */
    fun hash(text: String): Int {
        var h = -2128831035
        for (c in text) {
            h = h xor c.code
            h *= 16777619
        }
        return h and 0x7fffffff
    }

    /** 线性同余发生器：同种子同序列，用于撒树 / 外围路间距。 */
    private class Lcg(seed: Int) {
        private var s = seed
        fun next(): Float {
            s = 1664525 * s + 1013904223
            return (s.toLong() and 0xffffffffL) / 4294967296f
        }
    }

    // ------------------------------------------------------------------
    // 多边形工具（全部对凸 / 凸化后的多边形工作）
    // ------------------------------------------------------------------

    /** 用半平面 `(p - m)·n ≤ 0` 裁多边形。 */
    fun clipHalfPlane(poly: List<WxPoint>, mx: Float, my: Float, nx: Float, ny: Float): List<WxPoint> {
        if (poly.size < 3) return emptyList()
        val out = ArrayList<WxPoint>(poly.size + 1)
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val da = (a.x - mx) * nx + (a.y - my) * ny
            val db = (b.x - mx) * nx + (b.y - my) * ny
            if (da <= 0f) {
                out += a
                if (db > 0f) {
                    val t = da / (da - db)
                    out += WxPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                }
            } else if (db <= 0f) {
                val t = da / (da - db)
                out += WxPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
        }
        return out
    }

    /** 用过点 m、法向 n 的直线把多边形切成两半；[cut] 是切缝（两个交点），退化时为空。 */
    private class Split(val left: List<WxPoint>, val right: List<WxPoint>, val cut: List<WxPoint>)

    private fun splitByLine(poly: List<WxPoint>, mx: Float, my: Float, nx: Float, ny: Float): Split {
        val left = clipHalfPlane(poly, mx, my, nx, ny)
        val right = clipHalfPlane(poly, mx, my, -nx, -ny)
        val hits = ArrayList<WxPoint>(2)
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val da = (a.x - mx) * nx + (a.y - my) * ny
            val db = (b.x - mx) * nx + (b.y - my) * ny
            if ((da <= 0f && db > 0f) || (da > 0f && db <= 0f)) {
                val t = da / (da - db)
                hits += WxPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
        }
        return Split(left, right, if (hits.size >= 2) listOf(hits[0], hits[1]) else emptyList())
    }

    /** 有向面积（取绝对值）与质心。 */
    private class Centroid(val area: Float, val cx: Float, val cy: Float)

    private fun areaCentroid(poly: List<WxPoint>): Centroid {
        if (poly.size < 3) return Centroid(0f, 0f, 0f)
        var a = 0f
        var cx = 0f
        var cy = 0f
        for (i in poly.indices) {
            val p1 = poly[i]
            val p2 = poly[(i + 1) % poly.size]
            val f = p1.x * p2.y - p2.x * p1.y
            a += f
            cx += (p1.x + p2.x) * f
            cy += (p1.y + p2.y) * f
        }
        a *= 0.5f
        if (abs(a) < 1e-4f) return Centroid(0f, poly[0].x, poly[0].y)
        return Centroid(abs(a), cx / (6f * a), cy / (6f * a))
    }

    /** 多边形最小内角（度）：判断是不是尖角碎块。 */
    private fun minAngleDeg(poly: List<WxPoint>): Float {
        if (poly.size < 3) return 0f
        var minDeg = 180f
        val n = poly.size
        for (i in 0 until n) {
            val prev = poly[(i - 1 + n) % n]
            val curr = poly[i]
            val next = poly[(i + 1) % n]
            val v1x = prev.x - curr.x
            val v1y = prev.y - curr.y
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val l1 = hypot(v1x, v1y).coerceAtLeast(1f)
            val l2 = hypot(v2x, v2y).coerceAtLeast(1f)
            val cosA = ((v1x * v2x + v1y * v2y) / (l1 * l2)).coerceIn(-1f, 1f)
            val deg = acos(cosA) * (180f / Math.PI.toFloat())
            if (deg < minDeg) minDeg = deg
        }
        return minDeg
    }

    /** 点在多边形内（射线法）。 */
    fun pointInPoly(px: Float, py: Float, poly: List<WxPoint>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val xi = poly[i].x
            val yi = poly[i].y
            val xj = poly[j].x
            val yj = poly[j].y
            if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi + 1e-9f) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** 多边形整体内缩 [dist]（逐边半平面裁剪）；缩没了就按质心等比缩 0.72 保底。 */
    private fun insetPoly(poly: List<WxPoint>, dist: Float): List<WxPoint> {
        if (poly.size < 3) return emptyList()
        var signedArea = 0f
        for (i in poly.indices) {
            val p1 = poly[i]
            val p2 = poly[(i + 1) % poly.size]
            signedArea += p1.x * p2.y - p2.x * p1.y
        }
        val sign = if (signedArea >= 0f) 1f else -1f
        var res = poly
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < 1f) continue
            val outNx = sign * (dy / len)
            val outNy = sign * (-dx / len)
            res = clipHalfPlane(res, a.x - outNx * dist, a.y - outNy * dist, outNx, outNy)
            if (res.size < 3) break
        }
        if (res.size < 3) {
            val c = areaCentroid(poly)
            return poly.map { WxPoint(c.cx + (it.x - c.cx) * 0.72f, c.cy + (it.y - c.cy) * 0.72f) }
        }
        return res
    }

    /** 世界 → 街区局部坐标（转正）。 */
    fun toLocal(p: WxPoint, theta: Float): WxPoint {
        val c = cos(theta)
        val s = sin(theta)
        return WxPoint(p.x * c + p.y * s, -p.x * s + p.y * c)
    }

    /** 街区局部坐标 → 世界。 */
    fun fromLocal(p: WxPoint, theta: Float): WxPoint {
        val c = cos(theta)
        val s = sin(theta)
        return WxPoint(p.x * c - p.y * s, p.x * s + p.y * c)
    }

    /** 全局手绘微弯：所有直线都微微弯，不再是尺子画的。 */
    fun warp(p: WxPoint): WxPoint = WxPoint(
        p.x + sin(p.y * 0.0027f + 0.35f) * 40f + cos(p.x * 0.0014f) * 12f,
        p.y + cos(p.x * 0.0024f - 0.25f) * 30f + sin(p.y * 0.0015f) * 10f,
    )

    /** 在任意凸多边形内求最大的安全对齐矩形（二分缩放，极端地块有保底尺寸）。 */
    private fun inscribedBox(poly: List<WxPoint>, theta: Float): WxInscribedBox {
        val localPoly = poly.map { toLocal(it, theta) }
        val c = areaCentroid(localPoly)
        var minU = Float.MAX_VALUE
        var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE
        var maxV = -Float.MAX_VALUE
        for (p in localPoly) {
            minU = min(minU, p.x)
            maxU = max(maxU, p.x)
            minV = min(minV, p.y)
            maxV = max(maxV, p.y)
        }
        val baseW = max(58f, (maxU - minU) * 0.90f)
        val baseD = max(52f, (maxV - minV) * 0.90f)
        var lo = 0.32f
        var hi = 1f
        repeat(12) {
            val mid = (lo + hi) * 0.5f
            val hw = baseW * mid * 0.5f
            val hd = baseD * mid * 0.5f
            val ok = pointInPoly(c.cx - hw, c.cy - hd, localPoly) &&
                pointInPoly(c.cx + hw, c.cy - hd, localPoly) &&
                pointInPoly(c.cx + hw, c.cy + hd, localPoly) &&
                pointInPoly(c.cx - hw, c.cy + hd, localPoly)
            if (ok) lo = mid else hi = mid
        }
        return WxInscribedBox(c.cx, c.cy, max(62f, baseW * lo), max(56f, baseD * lo))
    }

    // ------------------------------------------------------------------
    // 地形：参数化海岸线 + 山丘绿坡
    // ------------------------------------------------------------------

    /** 地形评估器：海（按方位）与山丘（按方位锚点）。 */
    private class Terrain(val seaSide: String?, val hillBlobs: List<WxHillBlob>) {
        /** 海岸线坐标：E / W 返回 x（[t] = y），S / N 返回 y（[t] = x）。 */
        fun coastCoord(t: Float): Float {
            val w = WxMapWorld.W
            val h = WxMapWorld.H
            return when (seaSide) {
                "E" -> {
                    val k = t / h
                    val bay = sin(k * Math.PI.toFloat() * 1.12f + 0.12f) * 108f
                    val southPort = if (k > 0.72f) ((k - 0.72f) / 0.28f).pow(1.45f) * 165f else 0f
                    w * 0.805f - bay + southPort + 16f * cos(k * Math.PI.toFloat() * 2.8f)
                }
                "W" -> {
                    val k = t / h
                    w * 0.195f + sin(k * Math.PI.toFloat() * 1.15f) * 95f
                }
                "S" -> {
                    val k = t / w
                    h * 0.81f - sin(k * Math.PI.toFloat() * 1.1f) * 90f
                }
                "N" -> {
                    val k = t / w
                    h * 0.19f + sin(k * Math.PI.toFloat() * 1.1f) * 90f
                }
                else -> Float.MAX_VALUE
            }
        }

        /** 点到滨海大道的带符号距离：≤ 0 在陆地侧，> 0 在海侧。 */
        fun seaSignedDist(x: Float, y: Float): Float = when (seaSide) {
            "E" -> x - (coastCoord(y) - 34f)
            "W" -> (coastCoord(y) + 34f) - x
            "S" -> y - (coastCoord(x) - 34f)
            "N" -> (coastCoord(x) + 34f) - y
            else -> -999f
        }

        /** 线段裁到海岸线以内；整段在海里返回 null。 */
        fun clipSegToCoast(a: WxPoint, b: WxPoint): Pair<WxPoint, WxPoint>? {
            if (seaSide == null) return a to b
            val da = seaSignedDist(a.x, a.y)
            val db = seaSignedDist(b.x, b.y)
            if (da > 0f && db > 0f) return null
            if (da <= 0f && db <= 0f) return a to b
            var lo = 0f
            var hi = 1f
            repeat(10) {
                val mid = (lo + hi) * 0.5f
                val dm = seaSignedDist(a.x + (b.x - a.x) * mid, a.y + (b.y - a.y) * mid)
                if ((da <= 0f && dm <= 0f) || (da > 0f && dm > 0f)) lo = mid else hi = mid
            }
            val t = (lo + hi) * 0.5f
            val pt = WxPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            return if (da <= 0f) a to pt else pt to b
        }

        /** 山丘强度 0..1（离坡心越近越强）。 */
        fun hillStrength(wx: Float, wy: Float): Float {
            var maxS = 0f
            for (b in hillBlobs) {
                val d = hypot((wx - b.x) / b.rx, (wy - b.y) / b.ry)
                val s = max(0f, 1f - d)
                if (s > maxS) maxS = s
            }
            return maxS
        }
    }

    private fun Float.pow(p: Float): Float = Math.pow(this.toDouble(), p.toDouble()).toFloat()

    /** 山丘锚点：方位 → 坡心（画布比例）+ 半径（世界像素）+ 主 / 次。 */
    private class HillAnchor(val xf: Float, val yf: Float, val rx: Float, val ry: Float, val main: Boolean)

    private val HILL_ANCHORS: Map<String, List<HillAnchor>> = mapOf(
        "NW" to listOf(HillAnchor(0.138f, 0.128f, 270f, 170f, true), HillAnchor(0.349f, 0.092f, 280f, 145f, true), HillAnchor(0.090f, 0.241f, 175f, 150f, false)),
        "N" to listOf(HillAnchor(0.333f, 0.089f, 320f, 150f, true), HillAnchor(0.551f, 0.095f, 240f, 130f, false)),
        "NE" to listOf(HillAnchor(0.654f, 0.119f, 260f, 165f, true), HillAnchor(0.487f, 0.089f, 220f, 135f, false)),
        "W" to listOf(HillAnchor(0.099f, 0.387f, 190f, 280f, true), HillAnchor(0.112f, 0.625f, 180f, 220f, false)),
        "SW" to listOf(HillAnchor(0.135f, 0.857f, 265f, 175f, true), HillAnchor(0.308f, 0.905f, 230f, 140f, false)),
        "S" to listOf(HillAnchor(0.410f, 0.911f, 340f, 150f, true)),
        "SE" to listOf(HillAnchor(0.679f, 0.863f, 260f, 170f, true)),
        "E" to listOf(HillAnchor(0.782f, 0.464f, 190f, 280f, true)),
    )

    /** 从 AI 给的地貌（sea 一条、mountain / forest 若干）建地形评估器。 */
    private fun buildTerrain(terrain: List<WxTerrain>): Terrain {
        val sea = terrain.firstOrNull { it.type == "sea" }
        val seaSide = sea?.side?.uppercase()?.takeIf { it in setOf("E", "W", "S", "N") }
        val blobs = ArrayList<WxHillBlob>()
        for (t in terrain) {
            if (t.type != "mountain" && t.type != "forest") continue
            val anchors = HILL_ANCHORS[t.side.uppercase()] ?: HILL_ANCHORS.values.first()
            for (a in anchors) {
                blobs += WxHillBlob(a.xf * WxMapWorld.W, a.yf * WxMapWorld.H, a.rx, a.ry, a.main)
            }
        }
        return Terrain(seaSide, blobs)
    }

    /**
     * 陆地多边形：内容区居中的一大块（高 [LAND_HEIGHT] × 世界高，两侧留 60px），
     * 陆地外到世界边缘全是郊区肌理；有海时靠海那侧退到海岸线以内。
     * 陆地不占满内容区是刻意的：画布是竖长条（2.2:1），AI 坐标又常集中在下半，
     * 整块当陆地会把城摊得又稀又偏——缩成居中一块，城市密度才接近原型。
     */
    private fun landPolygon(seaSide: String?): List<WxPoint> {
        val w = WxMapWorld.W
        val h = WxMapWorld.H
        val l = 60f
        val r = w - 60f
        val t = (h - h * LAND_HEIGHT) / 2f
        val b = h - t
        val mid = h * 0.5f
        return when (seaSide) {
            "E" -> listOf(WxPoint(l, t), WxPoint(1190f, t), WxPoint(1125f, mid), WxPoint(1300f, b), WxPoint(l, b))
            "W" -> listOf(WxPoint(w - 1190f, t), WxPoint(r, t), WxPoint(r, b), WxPoint(w - 1300f, b), WxPoint(w - 1125f, mid))
            "S" -> listOf(WxPoint(l, t), WxPoint(r, t), WxPoint(r, t + (b - t) * 0.76f), WxPoint(l, t + (b - t) * 0.76f))
            "N" -> listOf(WxPoint(l, t + (b - t) * 0.24f), WxPoint(r, t + (b - t) * 0.24f), WxPoint(r, b), WxPoint(l, b))
            else -> listOf(WxPoint(l, t), WxPoint(r, t), WxPoint(r, b), WxPoint(l, b))
        }
    }

    /** 陆地高度占世界高的比例。 */
    private const val LAND_HEIGHT = 0.60f

    /** 海岸线采样（每 22px 一个点，世界像素），渲染画海面 / 滨海大道用。 */
    fun coastSamples(side: String): List<WxPoint> {
        val terrain = Terrain(side, emptyList())
        val vertical = side == "E" || side == "W"
        val out = ArrayList<WxPoint>()
        val len = if (vertical) WxMapWorld.H else WxMapWorld.W
        var t = -120f
        while (t <= len + 120f) {
            val c = terrain.coastCoord(t)
            out += if (vertical) WxPoint(c, t) else WxPoint(t, c)
            t += 22f
        }
        return out
    }

    // ------------------------------------------------------------------
    // 布局输入
    // ------------------------------------------------------------------

    /** 一个进入城市布局的地点：AI 坐标已映射到世界像素。 */
    private class Item(
        val name: String,
        val type: String,
        val size: String,
        val road: String,
        val district: String,
        val tx: Float,
        val ty: Float,
        val w: Float,
        val hash: Int,
    )

    private class Group(val name: String, val idx: Int, val places: MutableList<Item>) {
        var cx = 0f
        var cy = 0f
        var totalW = 0f
        var hash = 0
        fun recalc() {
            cx = places.map { it.tx }.average().toFloat()
            cy = places.map { it.ty }.average().toFloat()
            totalW = places.map { it.w }.sum()
            hash = hash(name)
        }
    }

    private class Region(val group: Group, val poly: List<WxPoint>) {
        var theta = 0f
    }

    private class RawSeg(val a: WxPoint, val b: WxPoint, val outer: Boolean)

    private class Block(
        val item: Item,
        val theta: Float,
        val box: WxInscribedBox,
        val poly: List<WxPoint>,
        val cx: Float,
        val cy: Float,
    )

    /**
     * 建城。[pins] = 校验 / 推开后的图钉（归一化），只用来决定地点的相对方位与排序——
     * 最终位置由切分决定（街区中心），AI 坐标不直接落图。
     */
    fun build(map: WxMapData, pins: List<WxPlacedPin>): WxMapCity {
        val terrain = buildTerrain(map.terrain)
        val landPoly = landPolygon(terrain.seaSide)
        val sizeWeight = mapOf(WxMapPlaceSizes.L to 2.2f, WxMapPlaceSizes.M to 1.45f, WxMapPlaceSizes.S to 1f)
        val districtOf = HashMap<String, String>()
        for (d in map.districts) for (name in d.places) districtOf.putIfAbsent(name, d.name)

        // 图钉（归一化）→ 陆地内缩 125px 的框里（保序，不变形）。
        val boxLeft = (landPoly.minOf { it.x } + 125f)
        val boxRight = (landPoly.maxOf { it.x } - 125f)
        val boxTop = (landPoly.minOf { it.y } + 125f)
        val boxBottom = (landPoly.maxOf { it.y } - 125f)
        val items = pins.mapNotNull { pin ->
            val place = map.places.firstOrNull { it.name == pin.placeName } ?: return@mapNotNull null
            val size = WxMapPlaceSizes.of(place.size, place.type)
            Item(
                name = place.name,
                type = WxMapPlaceTypes.normalize(place.type),
                size = size,
                road = place.road,
                district = districtOf[place.name].orEmpty(),
                tx = boxLeft + pin.x.coerceIn(0f, 1f) * (boxRight - boxLeft),
                ty = boxTop + pin.y.coerceIn(0f, 1f) * (boxBottom - boxTop),
                w = sizeWeight[size] ?: 1.4f,
                hash = hash(place.name),
            )
        }

        // 片区分组：AI 给了名字的按名字；没分片的归匿名组（不出标签）。
        val groups = ArrayList<Group>()
        val unnamed = Group("", Int.MAX_VALUE, mutableListOf())
        for (d in map.districts) {
            val members = items.filter { it.district == d.name && d.name.isNotBlank() }
            if (members.isEmpty()) continue
            groups += Group(d.name, groups.size, members.toMutableList())
        }
        unnamed.places += items.filter { it.district.isBlank() || groups.none { g -> g.name == it.district } }
        if (unnamed.places.isNotEmpty()) groups += unnamed
        groups.forEach { it.recalc() }
        // 片区过多（> 5）时合并最近的两个，防止切得太碎。
        while (groups.size > 5) {
            var bestI = 0
            var bestJ = 1
            var bestD = Float.MAX_VALUE
            for (i in groups.indices) for (j in i + 1 until groups.size) {
                val d = hypot(groups[i].cx - groups[j].cx, groups[i].cy - groups[j].cy)
                if (d < bestD) {
                    bestD = d
                    bestI = i
                    bestJ = j
                }
            }
            groups[bestI].places += groups[bestJ].places
            groups[bestI].recalc()
            groups.removeAt(bestJ)
        }

        val regions = ArrayList<Region>()
        val districtShapes = ArrayList<WxDistrictShape>()
        val arterialSegs = ArrayList<RawSeg>()
        val localSegs = ArrayList<RawSeg>()
        val blocks = ArrayList<Block>()
        val pocketCandidates = ArrayList<List<WxPoint>>()

        // ① 片区：沿两组质心连线法向斜切陆地，递归分完。
        fun splitDistricts(poly: List<WxPoint>, list: List<Group>) {
            if (list.isEmpty()) return
            if (list.size == 1) {
                regions += Region(list[0], poly)
                if (list[0].name.isNotBlank()) districtShapes += WxDistrictShape(list[0].name, toNorm(poly))
                return
            }
            var a = list[0]
            var b = list[1]
            var maxD = -1f
            for (i in list.indices) for (j in i + 1 until list.size) {
                val d = hypot(list[i].cx - list[j].cx, list[i].cy - list[j].cy)
                if (d > maxD) {
                    maxD = d
                    a = list[i]
                    b = list[j]
                }
            }
            var nx = b.cx - a.cx
            var ny = b.cy - a.cy
            val len = hypot(nx, ny).coerceAtLeast(1f)
            nx /= len
            ny /= len
            val sorted = list.sortedBy { it.cx * nx + it.cy * ny }
            val midIdx = maxOf(1, sorted.size / 2)
            val leftList = sorted.subList(0, midIdx)
            val rightList = sorted.subList(midIdx, sorted.size)
            fun avgOf(arr: List<Group>): WxPoint {
                val tw = arr.sumOf { it.totalW.toDouble() }.toFloat()
                return WxPoint(
                    arr.sumOf { (it.cx * it.totalW).toDouble() }.toFloat() / tw,
                    arr.sumOf { (it.cy * it.totalW).toDouble() }.toFloat() / tw,
                )
            }
            val cL = avgOf(leftList)
            val cR = avgOf(rightList)
            val leftW = leftList.sumOf { it.totalW.toDouble() }.toFloat()
            val rightW = rightList.sumOf { it.totalW.toDouble() }.toFloat()
            val ratio = (leftW / (leftW + rightW).coerceAtLeast(1e-6f)).coerceIn(0.38f, 0.62f)
            val mx = cL.x + (cR.x - cL.x) * ratio
            val my = cL.y + (cR.y - cL.y) * ratio
            var fnx = cR.x - cL.x
            var fny = cR.y - cL.y
            val flen = hypot(fnx, fny).coerceAtLeast(1f)
            fnx /= flen
            fny /= flen
            val sp = splitByLine(poly, mx, my, fnx, fny)
            if (sp.cut.isEmpty() || sp.left.size < 3 || sp.right.size < 3) {
                // 切不动（地块太扁）：两边的片区共用这块地，至少保证每个地点都有街区。
                for (g in list) {
                    regions += Region(g, poly)
                    if (g.name.isNotBlank()) districtShapes += WxDistrictShape(g.name, toNorm(poly))
                }
                return
            }
            arterialSegs += RawSeg(sp.cut[0], sp.cut[1], false)
            splitDistricts(sp.left, leftList)
            splitDistricts(sp.right, rightList)
        }
        splitDistricts(landPoly, groups)

        // ② 每个片区一个温和的朝向（相邻片区差 10°~22°），街区在局部坐标里切。
        val anglePalette = floatArrayOf(-0.44f, -0.22f, -0.60f, -0.10f, -0.34f)
        regions.sortBy { it.group.idx }
        regions.forEachIndexed { i, r -> r.theta = anglePalette[i % anglePalette.size] }

        fun registerParcel(localPoly: List<WxPoint>, item: Item, theta: Float) {
            val worldPoly = localPoly.map { fromLocal(it, theta) }
            val inset = insetPoly(worldPoly, 12f)
            val box = inscribedBox(inset, theta)
            val warped = inset.map(::warp)
            val center = warp(fromLocal(WxPoint(box.uC, box.vC), theta))
            blocks += Block(item, theta, box, warped, center.x, center.y)
        }

        // ③ 片区内：先按地点外围留白切出核心区，核心区按权重递归切成街区；外围稀疏切格子。
        for (r in regions) {
            val theta = r.theta
            val localPlaces = r.group.places.map { it to toLocal(WxPoint(it.tx, it.ty), theta) }
            var minU = Float.MAX_VALUE
            var maxU = -Float.MAX_VALUE
            var minV = Float.MAX_VALUE
            var maxV = -Float.MAX_VALUE
            for ((p, lp) in localPlaces) {
                val pad = if (p.size == WxMapPlaceSizes.L) 132f else 102f
                minU = min(minU, lp.x - pad)
                maxU = max(maxU, lp.x + pad)
                minV = min(minV, lp.y - pad)
                maxV = max(maxV, lp.y + pad)
            }
            var core = r.poly.map { toLocal(it, theta) }
            val suburbs = ArrayList<List<WxPoint>>()

            // 沿 u（或 v）方向把核心区外的一侧切出去当郊区。
            fun sliceMargin(coord: Float, isU: Boolean, keepLess: Boolean) {
                val nx = if (isU) (if (keepLess) 1f else -1f) else 0f
                val ny = if (isU) 0f else (if (keepLess) 1f else -1f)
                val sp = splitByLine(core, if (isU) coord else 0f, if (isU) 0f else coord, nx, ny)
                if (sp.left.size >= 3 && sp.right.size >= 3 && sp.cut.isNotEmpty()) {
                    core = sp.left
                    suburbs += sp.right
                    localSegs += RawSeg(fromLocal(sp.cut[0], theta), fromLocal(sp.cut[1], theta), false)
                }
            }
            sliceMargin(minU, true, false)
            sliceMargin(maxU, true, true)
            sliceMargin(minV, false, false)
            sliceMargin(maxV, false, true)

            fun splitCore(lPoly: List<WxPoint>, list: List<Pair<Item, WxPoint>>) {
                if (list.isEmpty()) return
                if (list.size == 1) {
                    val p = list[0].first
                    val worldPoly = lPoly.map { fromLocal(it, theta) }
                    val area = areaCentroid(worldPoly).area
                    if (p.size == WxMapPlaceSizes.S && area > 25000f) {
                        // 小店分到大地块：切一半给自己，另一半留给街心绿地。
                        var u0 = Float.MAX_VALUE
                        var u1 = -Float.MAX_VALUE
                        var v0 = Float.MAX_VALUE
                        var v1 = -Float.MAX_VALUE
                        for (pt in lPoly) {
                            u0 = min(u0, pt.x)
                            u1 = max(u1, pt.x)
                            v0 = min(v0, pt.y)
                            v1 = max(v1, pt.y)
                        }
                        val splitU = (u1 - u0) >= (v1 - v0)
                        val cutVal = if (splitU) u0 + (u1 - u0) * 0.48f else v0 + (v1 - v0) * 0.48f
                        val res = splitByLine(
                            lPoly,
                            if (splitU) cutVal else 0f,
                            if (splitU) 0f else cutVal,
                            if (splitU) 1f else 0f,
                            if (splitU) 0f else 1f,
                        )
                        if (res.cut.isNotEmpty() && res.left.size >= 3 && res.right.size >= 3) {
                            localSegs += RawSeg(fromLocal(res.cut[0], theta), fromLocal(res.cut[1], theta), false)
                            val pickLeft = p.hash % 2 == 0
                            registerParcel(if (pickLeft) res.left else res.right, p, theta)
                            pocketCandidates += (if (pickLeft) res.right else res.left).map { fromLocal(it, theta) }
                            return
                        }
                    }
                    registerParcel(lPoly, p, theta)
                    return
                }
                var u0 = Float.MAX_VALUE
                var u1 = -Float.MAX_VALUE
                var v0 = Float.MAX_VALUE
                var v1 = -Float.MAX_VALUE
                for (pt in lPoly) {
                    u0 = min(u0, pt.x)
                    u1 = max(u1, pt.x)
                    v0 = min(v0, pt.y)
                    v1 = max(v1, pt.y)
                }
                val spreadU = list.maxOf { it.second.x } - list.minOf { it.second.x }
                val spreadV = list.maxOf { it.second.y } - list.minOf { it.second.y }
                val splitU = ((u1 - u0) * 1.05f + spreadU * 0.4f) >= ((v1 - v0) + spreadV * 0.4f)
                val sorted = if (splitU) list.sortedBy { it.second.x } else list.sortedBy { it.second.y }
                val totalW = sorted.sumOf { it.first.w.toDouble() }.toFloat()
                var acc = 0f
                var splitIdx = 1
                for (i in 0 until sorted.size - 1) {
                    acc += sorted[i].first.w
                    splitIdx = i + 1
                    if (acc >= totalW * 0.44f) break
                }
                val leftItems = sorted.subList(0, splitIdx)
                val rightItems = sorted.subList(splitIdx, sorted.size)
                val leftW = leftItems.sumOf { it.first.w.toDouble() }.toFloat()
                val ratio = (leftW / totalW).coerceIn(0.35f, 0.65f)
                val cutVal = if (splitU) u0 + (u1 - u0) * ratio else v0 + (v1 - v0) * ratio
                val res = splitByLine(
                    lPoly,
                    if (splitU) cutVal else 0f,
                    if (splitU) 0f else cutVal,
                    if (splitU) 1f else 0f,
                    if (splitU) 0f else 1f,
                )
                if (res.cut.isNotEmpty() && res.left.size >= 3 && res.right.size >= 3) {
                    localSegs += RawSeg(fromLocal(res.cut[0], theta), fromLocal(res.cut[1], theta), false)
                    splitCore(res.left, leftItems)
                    splitCore(res.right, rightItems)
                } else {
                    for (it in list) registerParcel(lPoly, it.first, theta)
                }
            }
            splitCore(core, localPlaces)

            // ④ 外围：尖角小块 → 街心绿地候选；大块 → 稀疏格子路（越远越淡）。
            val rngS = Lcg(r.group.hash)
            for (sp in suburbs) {
                val wSp = sp.map { fromLocal(it, theta) }
                val info = areaCentroid(wSp)
                if (info.area in 3500f..24000f && minAngleDeg(wSp) < 62f) {
                    pocketCandidates += wSp
                }
                var u0 = Float.MAX_VALUE
                var u1 = -Float.MAX_VALUE
                var v0 = Float.MAX_VALUE
                var v1 = -Float.MAX_VALUE
                for (pt in sp) {
                    u0 = min(u0, pt.x)
                    u1 = max(u1, pt.x)
                    v0 = min(v0, pt.y)
                    v1 = max(v1, pt.y)
                }
                if (u1 - u0 > 200f) {
                    var u = u0 + 175f
                    while (u < u1 - 95f) {
                        val res = splitByLine(sp, u, 0f, 1f, 0f)
                        if (res.cut.isNotEmpty()) localSegs += RawSeg(fromLocal(res.cut[0], theta), fromLocal(res.cut[1], theta), true)
                        u += 185f + rngS.next() * 55f
                    }
                }
                if (v1 - v0 > 200f) {
                    var v = v0 + 175f
                    while (v < v1 - 95f) {
                        val res = splitByLine(sp, 0f, v, 0f, 1f)
                        if (res.cut.isNotEmpty()) localSegs += RawSeg(fromLocal(res.cut[0], theta), fromLocal(res.cut[1], theta), true)
                        v += 185f + rngS.next() * 55f
                    }
                }
            }
        }

        // ⑤ 兜底：没分到街区的地点（片区切退化等）在原地给一块小街区。
        val placed = blocks.map { it.item.name }.toSet()
        for (item in items) {
            if (item.name in placed) continue
            val half = 90f
            val poly = listOf(
                WxPoint(item.tx - half, item.ty - half),
                WxPoint(item.tx + half, item.ty - half),
                WxPoint(item.tx + half, item.ty + half),
                WxPoint(item.tx - half, item.ty + half),
            )
            val center = warp(WxPoint(item.tx, item.ty))
            blocks += Block(
                item, 0f,
                WxInscribedBox(item.tx, item.ty, half * 1.4f, half * 1.3f),
                poly.map(::warp), center.x, center.y,
            )
        }

        fun distToNearestPlace(wx: Float, wy: Float): Float {
            var minD = Float.MAX_VALUE
            for (b in blocks) {
                val d = hypot(wx - b.cx, wy - b.cy)
                if (d < minD) minD = d
            }
            return minD
        }

        // ⑥ 街心绿地：离地点够近、不在海里、面积够大的尖角块。
        val pocketParks = ArrayList<List<WxPoint>>()
        val trees = ArrayList<WxTree>()
        for (cp in pocketCandidates) {
            val inset = insetPoly(cp, 13f)
            if (inset.size < 3) continue
            val wPoly = inset.map(::warp)
            val info = areaCentroid(wPoly)
            if (terrain.seaSignedDist(info.cx, info.cy) > -18f) continue
            if (distToNearestPlace(info.cx, info.cy) > 250f) continue
            if (info.area < 1800f) continue
            pocketParks += wPoly
            val rngP = Lcg(hash(cp.joinToString(",") { "${it.x},${it.y}" }))
            val tCount = if (info.area > 9000f) 3 else 2
            for (i in 0 until tCount) {
                val vtx = wPoly[i % wPoly.size]
                val tx = info.cx + (vtx.x - info.cx) * (0.28f + rngP.next() * 0.25f)
                val ty = info.cy + (vtx.y - info.cy) * (0.28f + rngP.next() * 0.25f)
                trees += WxTree(tx, ty, 6.5f + rngP.next() * 2.5f, (rngP.next() * 3f).toInt())
            }
        }

        // ⑦ 路段：切成 ≤48px 小段，warp 后裁到海岸线内，按离地点远近 / 山丘强度渐隐。
        fun renderSegments(raw: List<RawSeg>, major: Boolean): List<WxRoadSeg> {
            val out = ArrayList<WxRoadSeg>()
            for (seg in raw) {
                val len = hypot(seg.b.x - seg.a.x, seg.b.y - seg.a.y)
                val steps = max(3, kotlin.math.ceil(len / 48f).toInt())
                for (i in 0 until steps) {
                    val t0 = i.toFloat() / steps
                    val t1 = (i + 1).toFloat() / steps
                    val p0 = warp(WxPoint(seg.a.x + (seg.b.x - seg.a.x) * t0, seg.a.y + (seg.b.y - seg.a.y) * t0))
                    val p1 = warp(WxPoint(seg.a.x + (seg.b.x - seg.a.x) * t1, seg.a.y + (seg.b.y - seg.a.y) * t1))
                    val clipped = terrain.clipSegToCoast(p0, p1) ?: continue
                    val mx = (clipped.first.x + clipped.second.x) * 0.5f
                    val my = (clipped.first.y + clipped.second.y) * 0.5f
                    val hStr = terrain.hillStrength(mx, my)
                    val nearD = distToNearestPlace(mx, my)
                    val fadeStart = if (major) 260f else 195f
                    var alpha = if (nearD < fadeStart) 1f else max(0f, 1f - (nearD - fadeStart) / 340f)
                    if (hStr > 0.22f) alpha *= max(0f, 1f - (hStr - 0.22f) * 1.9f)
                    if (seg.outer) alpha *= 0.68f
                    if (alpha < 0.04f) continue
                    out += WxRoadSeg(clipped.first, clipped.second, major, alpha)
                }
            }
            return out
        }
        val minorRoads = renderSegments(localSegs, false)
        val majorRoads = renderSegments(arterialSegs, true)

        // ⑧ 主干道两侧补行道树（不盖楼、不扎堆）。
        val rngStreet = Lcg(202611)
        var i = 0
        while (i < majorRoads.size) {
            val r = majorRoads[i]
            i += 2
            if (r.alpha < 0.68f) continue
            val dx = r.b.x - r.a.x
            val dy = r.b.y - r.a.y
            val len = hypot(dx, dy).coerceAtLeast(1f)
            val nx = -dy / len
            val ny = dx / len
            val side = if (i % 4 == 0) 1f else -1f
            val tx = (r.a.x + r.b.x) * 0.5f + nx * 16.5f * side
            val ty = (r.a.y + r.b.y) * 0.5f + ny * 16.5f * side
            if (terrain.seaSignedDist(tx, ty) > -18f) continue
            if (blocks.any { pointInPoly(tx, ty, it.poly) }) continue
            if (trees.any { hypot(it.x - tx, it.y - ty) < 34f }) continue
            trees += WxTree(tx, ty, 5.5f + rngStreet.next() * 2.2f, (rngStreet.next() * 3f).toInt())
        }

        // ⑨ 路名：每个路名只标一次，贴在该路某个街区最靠上的那条边。
        val roadLabels = ArrayList<WxRoadLabel>()
        val seenRoads = HashSet<String>()
        for (blk in blocks) {
            val rn = blk.item.road
            if (rn.isBlank() || !seenRoads.add(rn)) continue
            var bestEdge: Pair<WxPoint, WxPoint>? = null
            var bestY = Float.MAX_VALUE
            for (k in blk.poly.indices) {
                val a = blk.poly[k]
                val b = blk.poly[(k + 1) % blk.poly.size]
                if (hypot(a.x - b.x, a.y - b.y) < 55f) continue
                val my = (a.y + b.y) * 0.5f
                if (my < bestY) {
                    bestY = my
                    bestEdge = a to b
                }
            }
            bestEdge?.let { (a, b) ->
                val mx = (a.x + b.x) * 0.5f
                val my = (a.y + b.y) * 0.5f - 9f
                var ang = atan2(b.y - a.y, b.x - a.x)
                if (ang > Math.PI.toFloat() / 2f) ang -= Math.PI.toFloat()
                if (ang < -Math.PI.toFloat() / 2f) ang += Math.PI.toFloat()
                if (terrain.seaSignedDist(mx, my) < -26f) roadLabels += WxRoadLabel(rn, mx, my, ang)
            }
        }

        // ⑩ 山丘稀疏点缀树。
        val rngHill = Lcg(889911)
        for (b in terrain.hillBlobs) {
            val count = if (b.main) 11 else 6
            repeat(count) {
                val ang = rngHill.next() * Math.PI.toFloat() * 2f
                val rad = sqrt(rngHill.next()) * min(b.rx, b.ry) * 0.85f
                val tx = b.x + cos(ang) * rad
                val ty = b.y + sin(ang) * rad
                if (terrain.seaSignedDist(tx, ty) < -45f && distToNearestPlace(tx, ty) > 105f) {
                    trees += WxTree(tx, ty, 7f + rngHill.next() * 4.5f, (rngHill.next() * 3f).toInt())
                }
            }
        }

        // ⑪ 每个街区的楼体 / 树 / 贴地装饰。
        val props = LinkedHashMap<String, WxPlaceProps>()
        for (blk in blocks) props[blk.item.name] = placeProps(blk)

        val parcels = blocks.map { WxParcelBlock(it.item.name, it.item.type, it.poly, it.theta, it.box, it.cx, it.cy) }
        return WxMapCity(
            landPoly = landPoly,
            sea = terrain.seaSide?.let { WxSeaShape(it, coastSamples(it)) },
            hills = terrain.hillBlobs,
            parcels = parcels,
            roadSegs = minorRoads + majorRoads,
            coastRoad = terrain.seaSide?.let { side ->
                // 滨海大道 = 海岸线向陆地侧平行 34px。
                val off = when (side) {
                    "E" -> -34f
                    "W" -> 34f
                    "S" -> -34f
                    else -> 34f
                }
                coastSamples(side).map { p ->
                    if (side == "E" || side == "W") WxPoint(p.x + off, p.y) else WxPoint(p.x, p.y + off)
                }
            },
            pocketParks = pocketParks,
            trees = trees,
            props = props,
            roadLabels = roadLabels,
            districts = districtShapes,
        )
    }

    /** 世界像素多边形 → 归一化多边形。 */
    private fun toNorm(poly: List<WxPoint>): List<WxPoint> =
        poly.map { WxPoint(it.x / WxMapWorld.W, it.y / WxMapWorld.H) }

    // ------------------------------------------------------------------
    // 楼型模板：类型 → 楼体 / 树 / 贴地装饰（局部坐标，按内切框尺寸铺）
    // ------------------------------------------------------------------

    private val VILLA_ACCENT = WxBoxAccent(0xFFF2E2CC, 0xFFDEC4A2, 0xFFC5A57E)
    private val HOSPITAL_ACCENT = WxBoxAccent(0xFFFAFBFD, 0xFFE4EBF2, 0xFFCAD5E2)
    private val BAR_ACCENT = WxBoxAccent(0xFFDFC8BC, 0xFFBE9E90, 0xFF9F7E72)
    private val CINEMA_ACCENT = WxBoxAccent(0xFFDDD7EC, 0xFFBDB4D4, 0xFF9E94B8)

    private fun placeProps(blk: Block): WxPlaceProps {
        val p = blk.item
        val rng = Lcg(p.hash)
        val variant = p.hash % 3
        val theta = blk.theta
        val box = blk.box
        val uC = box.uC
        val vC = box.vC
        val uAvail = box.w
        val vAvail = box.d
        val wideU = uAvail >= vAvail
        val boxes = ArrayList<WxBoxProp>()
        val trees = ArrayList<WxTree>()
        val decals = ArrayList<WxGroundDecal>()

        /** 在内切框里按归一化偏移摆一栋楼（宽 / 深按框的比例，有上下限）。 */
        fun addBox(du: Float, dv: Float, wFrac: Float, dFrac: Float, h: Float, style: String = WxBoxProp.STYLE_NORMAL, roof: String? = null, accent: WxBoxAccent? = null) {
            val w = max(18f, min(wFrac * uAvail, 94f))
            val d = max(16f, min(dFrac * vAvail, 64f))
            val u = uC + du * uAvail
            val v = vC + dv * vAvail
            val pt = warp(fromLocal(WxPoint(u, v), theta))
            boxes += WxBoxProp(u, v, w, d, h, theta, baseY = pt.y + d * 0.35f, style = style, roof = roof, accent = accent)
        }

        fun addTree(du: Float, dv: Float, r: Float) {
            val pt = warp(fromLocal(WxPoint(uC + du * uAvail, vC + dv * vAvail), theta))
            trees += WxTree(pt.x, pt.y, r, (rng.next() * 3f).toInt())
        }

        when (p.type) {
            "apartment", "inn", "hotel" -> {
                if (p.size == WxMapPlaceSizes.L || min(uAvail, vAvail) > 132f) {
                    if (wideU) {
                        addBox(-0.24f, -0.25f, 0.38f, 0.22f, 30f)
                        addBox(0.22f, -0.25f, 0.40f, 0.22f, 34f)
                        addBox(-0.24f, 0.24f, 0.38f, 0.22f, 28f)
                        addBox(0.22f, 0.24f, 0.36f, 0.22f, 26f)
                        addTree(0f, 0f, 8.5f)
                        addTree(-0.42f, 0f, 7.5f)
                        addTree(0.42f, 0f, 7.5f)
                    } else {
                        addBox(-0.24f, -0.26f, 0.28f, 0.36f, 30f)
                        addBox(0.24f, -0.24f, 0.28f, 0.38f, 34f)
                        addBox(-0.24f, 0.25f, 0.28f, 0.34f, 28f)
                        addBox(0.24f, 0.24f, 0.28f, 0.34f, 26f)
                        addTree(0f, 0f, 8.5f)
                        addTree(0f, -0.40f, 7.5f)
                        addTree(0f, 0.40f, 7.5f)
                    }
                } else if (variant == 0 || wideU) {
                    addBox(-0.20f, -0.24f, 0.42f, 0.24f, 26f)
                    addBox(0.24f, -0.24f, 0.32f, 0.24f, 28f)
                    addBox(-0.08f, 0.22f, 0.56f, 0.24f, 24f)
                    addTree(0.34f, 0.22f, 7f)
                    addTree(-0.38f, 0f, 7f)
                } else {
                    addBox(-0.24f, -0.18f, 0.28f, 0.46f, 26f)
                    addBox(0.22f, -0.24f, 0.38f, 0.24f, 28f)
                    addBox(0.22f, 0.22f, 0.38f, 0.24f, 24f)
                    addTree(0f, 0.04f, 7.5f)
                    addTree(-0.24f, 0.34f, 7f)
                }
            }
            "house", "courtyard", "cave", "sect" -> {
                addBox(-0.06f, -0.10f, 0.46f, 0.30f, 20f, WxBoxProp.STYLE_VILLA)
                addBox(0.26f, 0.22f, 0.26f, 0.22f, 14f, WxBoxProp.STYLE_VILLA)
                addTree(-0.38f, -0.34f, 8f)
                addTree(0.36f, -0.32f, 8f)
                addTree(-0.36f, 0.30f, 8.5f)
                addTree(0.04f, 0.34f, 7f)
            }
            "park", "square", "spring", "pavilion" -> {
                decals += WxGroundDecal(WxGroundDecal.PARK_POND, uC, vC, theta = theta, ru = uAvail * 0.42f, rv = vAvail * 0.40f)
                addBox(0.18f, -0.16f, 0.14f, 0.14f, 11f, WxBoxProp.STYLE_VILLA)
                for ((su, sv, sr) in listOf(
                    Triple(-0.36f, -0.32f, 10f), Triple(-0.10f, -0.38f, 9f), Triple(0.32f, -0.34f, 10.5f), Triple(0.40f, 0f, 9f),
                    Triple(-0.38f, 0.18f, 10f), Triple(-0.14f, 0.34f, 9f), Triple(0.26f, 0.32f, 10f), Triple(0.38f, 0.22f, 8.5f),
                )) addTree(su, sv, sr)
            }
            "school" -> {
                if (wideU) {
                    decals += WxGroundDecal(WxGroundDecal.TRACK, uC - uAvail * 0.22f, vC + vAvail * 0.04f, uAvail * 0.44f, vAvail * 0.62f, theta)
                    addBox(0.24f, -0.24f, 0.42f, 0.22f, 26f)
                    addBox(0.34f, 0.18f, 0.20f, 0.42f, 22f)
                    addTree(0.04f, 0.32f, 7.5f)
                    addTree(-0.42f, -0.34f, 7.5f)
                } else {
                    decals += WxGroundDecal(WxGroundDecal.TRACK, uC, vC + vAvail * 0.22f, uAvail * 0.68f, vAvail * 0.42f, theta)
                    addBox(-0.04f, -0.28f, 0.56f, 0.20f, 26f)
                    addBox(0.28f, -0.04f, 0.22f, 0.36f, 22f)
                    addTree(-0.34f, -0.02f, 7.5f)
                    addTree(0.34f, 0.34f, 7.5f)
                }
            }
            "hospital", "clinic" -> {
                addBox(0f, -0.14f, 0.64f, 0.24f, 34f, roof = WxBoxProp.ROOF_HOSPITAL, accent = HOSPITAL_ACCENT)
                addBox(-0.26f, 0.18f, 0.22f, 0.36f, 25f, accent = HOSPITAL_ACCENT)
                addBox(0.26f, 0.18f, 0.22f, 0.36f, 25f, accent = HOSPITAL_ACCENT)
                addTree(-0.42f, -0.32f, 7.5f)
                addTree(0.42f, -0.32f, 7.5f)
                addTree(0f, 0.36f, 7f)
            }
            "work", "yamen" -> {
                decals += WxGroundDecal(WxGroundDecal.OPEN_PLAZA, uC, vC, uAvail * 0.88f, vAvail * 0.84f, theta)
                addBox(-0.16f, -0.10f, 0.32f, 0.28f, 56f, WxBoxProp.STYLE_GLASS)
                addBox(0.20f, 0.12f, 0.28f, 0.26f, 42f, WxBoxProp.STYLE_GLASS)
                addTree(-0.38f, 0.28f, 7.5f)
                addTree(0.38f, -0.28f, 7.5f)
            }
            "market" -> {
                decals += WxGroundDecal(WxGroundDecal.OPEN_PLAZA, uC, vC, uAvail * 0.92f, vAvail * 0.88f, theta)
                if (wideU) {
                    decals += WxGroundDecal(WxGroundDecal.PARKING, uC - uAvail * 0.25f, vC + vAvail * 0.18f, uAvail * 0.36f, vAvail * 0.38f, theta)
                    addBox(0.10f, -0.22f, 0.56f, 0.26f, 26f, roof = WxBoxProp.ROOF_SKYLIGHT)
                    addBox(0.30f, 0.18f, 0.24f, 0.40f, 22f)
                } else {
                    decals += WxGroundDecal(WxGroundDecal.PARKING, uC - uAvail * 0.18f, vC + vAvail * 0.24f, uAvail * 0.44f, vAvail * 0.32f, theta)
                    addBox(0.04f, -0.24f, 0.56f, 0.24f, 26f, roof = WxBoxProp.ROOF_SKYLIGHT)
                    addBox(0.24f, 0.16f, 0.24f, 0.42f, 22f)
                }
                addTree(-0.42f, -0.28f, 8f)
                addTree(0.42f, 0.34f, 7.5f)
            }
            "station" -> {
                decals += WxGroundDecal(WxGroundDecal.STATION_RAILS, uC, vC + 16f, theta = theta, len = uAvail * 0.96f)
                addBox(0f, -0.12f, 0.56f, 0.24f, 22f, WxBoxProp.STYLE_GLASS, roof = WxBoxProp.ROOF_SKYLIGHT)
                addTree(-0.38f, 0.32f, 7f)
                addTree(0.38f, 0.32f, 7f)
            }
            "cafe", "teahouse", "restaurant" -> {
                decals += WxGroundDecal(WxGroundDecal.OPEN_PLAZA, uC, vC, min(82f, uAvail * 0.85f), min(72f, vAvail * 0.82f), theta)
                decals += WxGroundDecal(WxGroundDecal.CAFE_TABLES, uC, vC + 20f, theta = theta)
                addBox(0f, -0.08f, 0.46f, 0.30f, 18f, roof = WxBoxProp.ROOF_AWNING, accent = VILLA_ACCENT)
                addTree(-0.32f, 0.16f, 7f)
            }
            "shop", "alchemy" -> {
                decals += WxGroundDecal(WxGroundDecal.OPEN_PLAZA, uC, vC, min(84f, uAvail * 0.85f), min(72f, vAvail * 0.82f), theta)
                addBox(0f, -0.06f, 0.48f, 0.32f, 18f, roof = WxBoxProp.ROOF_AWNING)
                addTree(0.32f, 0.18f, 7f)
            }
            "bar", "stage" -> {
                decals += WxGroundDecal(WxGroundDecal.OPEN_PLAZA, uC, vC, min(78f, uAvail * 0.85f), min(68f, vAvail * 0.82f), theta)
                addBox(0f, -0.06f, 0.46f, 0.30f, 20f, accent = BAR_ACCENT)
                addTree(-0.32f, 0.18f, 6.5f)
                addTree(0.32f, -0.18f, 6.5f)
            }
            "cinema", "gym", "arena" -> {
                decals += WxGroundDecal(WxGroundDecal.OPEN_PLAZA, uC, vC, uAvail * 0.86f, vAvail * 0.82f, theta)
                addBox(-0.10f, -0.10f, 0.46f, 0.32f, 28f, accent = CINEMA_ACCENT)
                addBox(0.24f, 0.14f, 0.24f, 0.26f, 18f, WxBoxProp.STYLE_GLASS)
                addTree(-0.36f, 0.28f, 7f)
            }
            // 寺庙 / 衙门等其它：一栋紧凑主楼 + 两棵树。
            else -> {
                addBox(0f, -0.06f, 0.48f, 0.32f, 20f)
                addTree(-0.36f, 0.22f, 7f)
                addTree(0.36f, 0.22f, 7f)
            }
        }
        return WxPlaceProps(boxes, trees, decals)
    }
}
