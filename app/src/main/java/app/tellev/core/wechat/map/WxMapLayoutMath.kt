package app.tellev.core.wechat.map

import app.tellev.core.wechat.WxTerrain
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 底图几何算法（设计纪要 §14）：全部纯函数、归一化 0..1 画布空间、无第三方依赖。
 * 随机一律由调用方传入 `Random(wxMapSeed(mapId, 要素序号))`，保证同图两次布局完全一致。
 */
internal object WxMapLayoutMath {

    // ------------------------------------------------------------------
    // 基础度量
    // ------------------------------------------------------------------

    fun dist(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = ax - bx
        val dy = ay - by
        return sqrt(dx * dx + dy * dy)
    }

    fun dist(a: WxPoint, b: WxPoint): Float = dist(a.x, a.y, b.x, b.y)

    /** 画布边距内的合法坐标（§14.2：越界夹回 MARGIN..1-MARGIN）。 */
    fun clampMargin(v: Float): Float = v.coerceIn(WxMapRules.MARGIN, 1f - WxMapRules.MARGIN)

    /**
     * 从 [from] 沿 [angle] 方向（标准化空间弧度）的射线，与边距 [margin] 的内框
     * `[margin, 1-margin]²` 的交点——雾团锚点贴边用，保证落点必在内框边框上。
     * [from] 先钳进内框（留极小余量），从框外 / 边线上出发也有唯一交点。
     */
    fun rayToCanvasBorder(from: WxPoint, angle: Float, margin: Float): WxPoint {
        val lo = margin
        val hi = 1f - margin
        val eps = 1e-4f
        val ox = from.x.coerceIn(lo + eps, hi - eps)
        val oy = from.y.coerceIn(lo + eps, hi - eps)
        val dx = cos(angle)
        val dy = sin(angle)
        var t = Float.MAX_VALUE
        if (dx > 1e-6f) t = minOf(t, (hi - ox) / dx) else if (dx < -1e-6f) t = minOf(t, (lo - ox) / dx)
        if (dy > 1e-6f) t = minOf(t, (hi - oy) / dy) else if (dy < -1e-6f) t = minOf(t, (lo - oy) / dy)
        if (t == Float.MAX_VALUE) return WxPoint(ox, oy)
        return WxPoint(
            (ox + dx * t).coerceIn(lo, hi),
            (oy + dy * t).coerceIn(lo, hi),
        )
    }

    /** 点到线段的最小距。 */
    fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 <= 1e-12f) return dist(px, py, ax, ay)
        var t = ((px - ax) * dx + (py - ay) * dy) / len2
        t = t.coerceIn(0f, 1f)
        return dist(px, py, ax + dx * t, ay + dy * t)
    }

    /** 点到折线的最小距。 */
    fun polylineDist(px: Float, py: Float, points: List<WxPoint>): Float {
        if (points.isEmpty()) return Float.MAX_VALUE
        if (points.size == 1) return dist(px, py, points[0].x, points[0].y)
        var best = Float.MAX_VALUE
        for (i in 0 until points.size - 1) {
            val d = segDist(px, py, points[i].x, points[i].y, points[i + 1].x, points[i + 1].y)
            if (d < best) best = d
        }
        return best
    }

    // ------------------------------------------------------------------
    // 同名成路：主方向排序 + Catmull-Rom 过点样条
    // ------------------------------------------------------------------

    /**
     * 主方向排序（§14.3 ①）：x 方差 ≥ y 方差按 x 排，否则按 y 排——主轴近似，
     * 让同一条路的地点沿走向依次过点。
     */
    fun <T> sortByPrincipalAxis(items: List<T>, coord: (T) -> WxPoint): List<T> {
        if (items.size < 2) return items
        var sx = 0f
        var sy = 0f
        for (item in items) {
            sx += coord(item).x
            sy += coord(item).y
        }
        val mx = sx / items.size
        val my = sy / items.size
        var vx = 0f
        var vy = 0f
        for (item in items) {
            val dx = coord(item).x - mx
            val dy = coord(item).y - my
            vx += dx * dx
            vy += dy * dy
        }
        return if (vx >= vy) items.sortedBy { coord(it).x } else items.sortedBy { coord(it).y }
    }

    /**
     * Catmull-Rom 平滑曲线过所有节点（§14.3 ①）：输出含全部原始节点（图钉精确落在路上），
     * 两端沿端段方向各外延 [extend]（ROAD_EXTEND）。单点 / 两点退化为直线段。
     */
    fun catmullRom(points: List<WxPoint>, extend: Float, samplesPerSegment: Int = 8): List<WxPoint> {
        if (points.size < 2) return points.toList()
        val first = points.first()
        val last = points.last()
        val headDx = points[1].x - first.x
        val headDy = points[1].y - first.y
        val headLen = sqrt(headDx * headDx + headDy * headDy).coerceAtLeast(1e-6f)
        val tailDx = last.x - points[points.size - 2].x
        val tailDy = last.y - points[points.size - 2].y
        val tailLen = sqrt(tailDx * tailDx + tailDy * tailDy).coerceAtLeast(1e-6f)
        val knots = listOf(
            WxPoint(first.x - headDx / headLen * extend, first.y - headDy / headLen * extend),
        ) + points + listOf(
            WxPoint(last.x + tailDx / tailLen * extend, last.y + tailDy / tailLen * extend),
        )
        val out = mutableListOf(points.first())
        for (i in 0 until knots.size - 1) {
            val a = knots[(i - 1).coerceAtLeast(0)]
            val b = knots[i]
            val c = knots[i + 1]
            val d = knots[(i + 2).coerceAtMost(knots.size - 1)]
            for (s in 1..samplesPerSegment) {
                out += catmullRomPoint(a, b, c, d, s.toFloat() / samplesPerSegment)
            }
        }
        return out
    }

    private fun catmullRomPoint(p0: WxPoint, p1: WxPoint, p2: WxPoint, p3: WxPoint, t: Float): WxPoint {
        val t2 = t * t
        val t3 = t2 * t
        val x = 0.5f * ((2f * p1.x) + (-p0.x + p2.x) * t + (2f * p0.x - 5f * p1.x + 4f * p2.x - p3.x) * t2 + (-p0.x + 3f * p1.x - 3f * p2.x + p3.x) * t3)
        val y = 0.5f * ((2f * p1.y) + (-p0.y + p2.y) * t + (2f * p0.y - 5f * p1.y + 4f * p2.y - p3.y) * t2 + (-p0.y + 3f * p1.y - 3f * p2.y + p3.y) * t3)
        return WxPoint(x, y)
    }

    // ------------------------------------------------------------------
    // 连通补路：Kruskal 最小生成树（同名路视为已连通块）
    // ------------------------------------------------------------------

    /**
     * Kruskal 最小生成树补边（§14.3 ②）：[alreadyLinked] 给出已在同一连通块（同名主路）
     * 的节点对，跳过它们；返回把所有块 / 孤立点连成一片的边（按最近点距）。
     */
    fun kruskalLinks(
        n: Int,
        distance: (Int, Int) -> Float,
        alreadyLinked: (Int, Int) -> Boolean,
    ): List<Pair<Int, Int>> {
        if (n < 2) return emptyList()
        data class Edge(val i: Int, val j: Int, val d: Float)
        val edges = ArrayList<Edge>(n * (n - 1) / 2)
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (!alreadyLinked(i, j)) edges += Edge(i, j, distance(i, j))
            }
        }
        edges.sortWith(compareBy({ it.d }, { it.i }, { it.j }))
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var root = x
            while (parent[root] != root) root = parent[root]
            var cur = x
            while (parent[cur] != cur) {
                val next = parent[cur]
                parent[cur] = root
                cur = next
            }
            return root
        }
        val out = mutableListOf<Pair<Int, Int>>()
        for (edge in edges) {
            val ri = find(edge.i)
            val rj = find(edge.j)
            if (ri != rj) {
                parent[ri] = rj
                out += edge.i to edge.j
            }
        }
        return out
    }

    // ------------------------------------------------------------------
    // 兜底布局：种子网格 + 抖动 / 空白补位
    // ------------------------------------------------------------------

    /** 确定性自动布局（整图兜底，§14.2）：网格排开 + 种子抖动，互不重叠。 */
    fun autoLayout(count: Int, seed: Int): List<WxPoint> {
        if (count <= 0) return emptyList()
        val rnd = Random(seed)
        val cols = ceil(sqrt(count.toDouble())).toInt().coerceAtLeast(1)
        val rows = ((count + cols - 1) / cols).coerceAtLeast(1)
        val out = mutableListOf<WxPoint>()
        for (i in 0 until count) {
            val col = i % cols
            val row = i / cols
            val x = if (cols == 1) 0.5f else lerp(0.16f, 0.84f, col.toFloat() / (cols - 1))
            val y = if (rows == 1) 0.5f else lerp(0.16f, 0.84f, row.toFloat() / (rows - 1))
            out += WxPoint(
                (x + (rnd.nextFloat() - 0.5f) * 0.06f).coerceIn(0.05f, 0.95f),
                (y + (rnd.nextFloat() - 0.5f) * 0.06f).coerceIn(0.05f, 0.95f),
            )
        }
        return out
    }

    /**
     * 在 [occupied] 的空白处找一个补位点（缺坐标局部兜底）：按固定扫描次序取第一个
     * 距所有已有点 ≥ [minDist] 的候选格；都不够远就取最优点再按 [rnd] 微抖。
     */
    fun findFreeSpot(occupied: List<WxPoint>, rnd: Random, minDist: Float): WxPoint {
        var best = WxPoint(0.5f, 0.5f)
        var bestD = -1f
        for (r in 0 until 9) {
            for (c in 0 until 9) {
                val x = lerp(0.08f, 0.92f, c / 8f)
                val y = lerp(0.08f, 0.92f, r / 8f)
                val d = occupied.minOfOrNull { dist(x, y, it.x, it.y) } ?: Float.MAX_VALUE
                if (d >= minDist) return WxPoint(x, y)
                if (d > bestD) {
                    bestD = d
                    best = WxPoint(x, y)
                }
            }
        }
        return WxPoint(
            (best.x + (rnd.nextFloat() - 0.5f) * 0.1f).coerceIn(0.05f, 0.95f),
            (best.y + (rnd.nextFloat() - 0.5f) * 0.1f).coerceIn(0.05f, 0.95f),
        )
    }

    // ------------------------------------------------------------------
    // 环境：河 / 片区外形
    // ------------------------------------------------------------------

    /** 河候选（§14.4）：横向 / 纵向 / 斜向的贝塞尔带中心线，形状由 [seed] 决定；合法性由调用方按图钉避让过滤。 */
    fun riverCandidates(seed: Int): List<List<WxPoint>> {
        val rnd = Random(seed)
        val out = mutableListOf<List<WxPoint>>()
        for (v in floatArrayOf(0.16f, 0.3f, 0.44f, 0.58f, 0.72f, 0.86f)) {
            val bend1 = (rnd.nextFloat() - 0.5f) * 0.22f
            val bend2 = (rnd.nextFloat() - 0.5f) * 0.22f
            val drift = (rnd.nextFloat() - 0.5f) * 0.12f
            // 横向：自左向右的浅弯带。
            out += cubicBezier(
                WxPoint(-0.06f, v),
                WxPoint(0.33f, v + bend1),
                WxPoint(0.66f, v + bend2),
                WxPoint(1.06f, v + drift),
            )
            // 纵向：自上向下的浅弯带。
            out += cubicBezier(
                WxPoint(v, -0.06f),
                WxPoint(v + bend1, 0.33f),
                WxPoint(v + bend2, 0.66f),
                WxPoint(v + drift, 1.06f),
            )
        }
        // 斜向：两个对角方向各三条。
        for (k in 0 until 3) {
            val off = (rnd.nextFloat() - 0.5f) * 0.3f
            val bend = (rnd.nextFloat() - 0.5f) * 0.18f
            out += cubicBezier(
                WxPoint(-0.06f, 0.15f + off),
                WxPoint(0.35f, 0.4f + off + bend),
                WxPoint(0.65f, 0.6f + off + bend),
                WxPoint(1.06f, 0.85f + off),
            )
            out += cubicBezier(
                WxPoint(-0.06f, 0.85f + off),
                WxPoint(0.35f, 0.6f + off + bend),
                WxPoint(0.65f, 0.4f + off + bend),
                WxPoint(1.06f, 0.15f + off),
            )
        }
        return out
    }

    private fun cubicBezier(p0: WxPoint, p1: WxPoint, p2: WxPoint, p3: WxPoint, samples: Int = 32): List<WxPoint> {
        val out = mutableListOf<WxPoint>()
        for (i in 0..samples) {
            val t = i.toFloat() / samples
            val mt = 1f - t
            val w0 = mt * mt * mt
            val w1 = 3f * mt * mt * t
            val w2 = 3f * mt * t * t
            val w3 = t * t * t
            out += WxPoint(p0.x * w0 + p1.x * w1 + p2.x * w2 + p3.x * w3, p0.y * w0 + p1.y * w1 + p2.y * w2 + p3.y * w3)
        }
        return out
    }

    /** 圆角矩形多边形（片区外形，§14.4：道路围出的空块）。 */
    fun roundedRect(cx: Float, cy: Float, halfW: Float, halfH: Float, corner: Float): List<WxPoint> {
        val r = corner.coerceAtMost(minOf(halfW, halfH)).coerceAtLeast(0.01f)
        return listOf(
            WxPoint(cx - halfW + r, cy - halfH),
            WxPoint(cx + halfW - r, cy - halfH),
            WxPoint(cx + halfW, cy - halfH + r),
            WxPoint(cx + halfW, cy + halfH - r),
            WxPoint(cx + halfW - r, cy + halfH),
            WxPoint(cx - halfW + r, cy + halfH),
            WxPoint(cx - halfW, cy + halfH - r),
            WxPoint(cx - halfW, cy - halfH + r),
        )
    }

    // ------------------------------------------------------------------
    // 等比铺开（V7 §4.1）
    // ------------------------------------------------------------------

    /**
     * 等比铺开：把点集包围盒**按同一个比例**缩放后居中塞进 `[lo, hi]`（V7 §4.1，不变形）。
     * 空集返回空；单点 / 零跨度 → 落到区间中心。长轴决定倍率，短轴跟随同一个倍率。
     */
    fun uniformSpread(
        points: List<WxPoint>,
        lo: Float = WxMapRules.SPREAD_MIN,
        hi: Float = WxMapRules.SPREAD_MAX,
    ): List<WxPoint> {
        if (points.isEmpty()) return emptyList()
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val span = maxOf(maxX - minX, maxY - minY)
        val middle = (lo + hi) / 2f
        if (span < 1e-5f) return points.map { WxPoint(middle, middle) }
        val scale = (hi - lo) / span
        val midX = (minX + maxX) / 2f
        val midY = (minY + maxY) / 2f
        return points.map { p ->
            WxPoint(middle + (p.x - midX) * scale, middle + (p.y - midY) * scale)
        }
    }

    /** 多边形质心（点列平均）：片区落位 / 主干道端点共用。 */
    fun polygonCentroid(points: List<WxPoint>): WxPoint {
        if (points.isEmpty()) return WxPoint(0.5f, 0.5f)
        return WxPoint(points.map { it.x }.average().toFloat(), points.map { it.y }.average().toFloat())
    }

    // ------------------------------------------------------------------
    // 地理要素：地貌（V7 §4.4）/ 占地（V7 §4.5）/ 距离（V7 §4.6）
    // ------------------------------------------------------------------

    /** 地貌靠的主轴：斜方向归到上下边（NE/NW → N，SE/SW → S）。 */
    fun terrainAxis(side: String): String = when (WxMapDirection.normalize(side, allowCenter = false)) {
        WxMapDirection.N, WxMapDirection.NE, WxMapDirection.NW -> WxMapDirection.N
        WxMapDirection.S, WxMapDirection.SE, WxMapDirection.SW -> WxMapDirection.S
        WxMapDirection.W -> WxMapDirection.W
        else -> WxMapDirection.E
    }

    /**
     * 地貌几何（V7 §4.4）：按 type + side 生成可直接绘制的形状；会碰到图钉包围盒（0.04 缓冲）
     * 就返回 null（跳过这条地貌，不报错）。
     * - sea：沿海岸带多边形（外缘贴边、内缘随种子起伏），深度目标 0.10~0.18，放不下时取可用的最浅（≥ 0.06）；
     * - river：横穿画布的贝塞尔带中心线，宽 0.03~0.05；
     * - mountain：靠边 3~5 个三角山脊的折线（只画线）；
     * - forest：靠边的一小片树点阵。
     * [width] 语义按类型：sea = 带宽，river = 河宽，forest = 树点半径，mountain = 0。
     */
    fun terrainShape(terrain: WxTerrain, pins: List<WxPoint>, seed: Int): WxTerrainShape? {
        val side = terrain.side.ifBlank { defaultTerrainSide(terrain.type) }
        val rnd = Random(seed)
        return when (terrain.type) {
            "sea" -> seaShape(side, pins, rnd)
            "river" -> riverShape(side, pins, rnd)
            "mountain" -> mountainShape(side, pins, rnd)
            "forest" -> forestShape(side, pins, rnd)
            else -> null
        }
    }

    private fun defaultTerrainSide(type: String): String = when (type) {
        "river", "mountain" -> WxMapDirection.N
        "forest" -> WxMapDirection.W
        else -> WxMapDirection.E
    }

    /** 该侧从画布边缘到图钉包围盒之间可用多深（已扣 0.04 缓冲）；无图钉按整条画布算。 */
    private fun bandAvailable(axis: String, pins: List<WxPoint>): Float {
        if (pins.isEmpty()) return 1f
        val buffer = WxMapRules.TERRAIN_PLACE_BUFFER
        return when (axis) {
            WxMapDirection.N -> pins.minOf { it.y } - buffer
            WxMapDirection.S -> 1f - pins.maxOf { it.y } - buffer
            WxMapDirection.W -> pins.minOf { it.x } - buffer
            else -> 1f - pins.maxOf { it.x } - buffer
        }
    }

    private fun seaShape(side: String, pins: List<WxPoint>, rnd: Random): WxTerrainShape? {
        val axis = terrainAxis(side)
        val depth = minOf(0.10f + rnd.nextFloat() * 0.08f, bandAvailable(axis, pins))
        if (depth < 0.06f) return null
        val samples = 9
        val inner = ArrayList<WxPoint>(samples + 1)
        for (i in 0..samples) {
            val t = lerp(-0.02f, 1.02f, i.toFloat() / samples)
            val wobble = (rnd.nextFloat() - 0.5f) * 0.02f
            inner += when (axis) {
                WxMapDirection.N -> WxPoint(t, depth + wobble)
                WxMapDirection.S -> WxPoint(t, 1f - depth - wobble)
                WxMapDirection.W -> WxPoint(depth + wobble, t)
                else -> WxPoint(1f - depth - wobble, t)
            }
        }
        val corners = when (axis) {
            WxMapDirection.N -> listOf(WxPoint(1.02f, -0.02f), WxPoint(-0.02f, -0.02f))
            WxMapDirection.S -> listOf(WxPoint(-0.02f, 1.02f), WxPoint(1.02f, 1.02f))
            WxMapDirection.W -> listOf(WxPoint(-0.02f, -0.02f), WxPoint(-0.02f, 1.02f))
            else -> listOf(WxPoint(1.02f, 1.02f), WxPoint(1.02f, -0.02f))
        }
        return WxTerrainShape("sea", axis, inner + corners, width = depth)
    }

    private fun riverShape(side: String, pins: List<WxPoint>, rnd: Random): WxTerrainShape? {
        val axis = terrainAxis(side)
        val width = 0.03f + rnd.nextFloat() * 0.02f
        val vertical = axis == WxMapDirection.N || axis == WxMapDirection.S
        // 河道默认靠中带（0.35~0.65），被图钉挡住时再左右挪两档。
        val lane = 0.35f + rnd.nextFloat() * 0.30f
        val bend1 = (rnd.nextFloat() - 0.5f) * 0.22f
        val bend2 = (rnd.nextFloat() - 0.5f) * 0.22f
        val jitter = rnd.nextFloat() * (2f * Math.PI).toFloat()
        for (attempt in 0 until 3) {
            val off = if (attempt == 0) 0f else kotlin.math.cos(jitter + attempt * 2.1f) * 0.10f
            val points = if (vertical) {
                cubicBezier(
                    WxPoint(lane + off, -0.06f),
                    WxPoint(lane + off + bend1, 0.33f),
                    WxPoint(lane + off + bend2, 0.66f),
                    WxPoint(lane + off + (bend1 - bend2) * 0.5f, 1.06f),
                )
            } else {
                cubicBezier(
                    WxPoint(-0.06f, lane + off),
                    WxPoint(0.33f, lane + off + bend1),
                    WxPoint(0.66f, lane + off + bend2),
                    WxPoint(1.06f, lane + off + (bend1 - bend2) * 0.5f),
                )
            }
            val clear = pins.all {
                polylineDist(it.x, it.y, points) >= WxMapRules.TERRAIN_PLACE_BUFFER + width / 2f
            }
            if (clear) return WxTerrainShape("river", axis, points, width)
        }
        return null
    }

    private fun mountainShape(side: String, pins: List<WxPoint>, rnd: Random): WxTerrainShape? {
        val axis = terrainAxis(side)
        val peaks = 3 + rnd.nextInt(3)
        val depth = 0.02f + rnd.nextFloat() * 0.03f
        val points = ArrayList<WxPoint>(peaks * 2 + 1)
        for (k in 0..peaks * 2) {
            val t = lerp(-0.02f, 1.02f, k.toFloat() / (peaks * 2))
            val rise = if (k % 2 == 0) 0f else depth * (0.7f + rnd.nextFloat() * 0.7f)
            val base = 0.02f
            points += when (axis) {
                WxMapDirection.N -> WxPoint(t, base + rise)
                WxMapDirection.S -> WxPoint(t, 1f - base - rise)
                WxMapDirection.W -> WxPoint(base + rise, t)
                else -> WxPoint(1f - base - rise, t)
            }
        }
        if (pins.any { polylineDist(it.x, it.y, points) < WxMapRules.TERRAIN_PLACE_BUFFER }) return null
        return WxTerrainShape("mountain", axis, points, width = 0f)
    }

    private fun forestShape(side: String, pins: List<WxPoint>, rnd: Random): WxTerrainShape? {
        val axis = terrainAxis(side)
        val dots = ArrayList<WxPoint>(10)
        for (k in 0 until 10) {
            val t = lerp(0.05f, 0.95f, k / 9f)
            val inset = 0.03f + rnd.nextFloat() * 0.10f
            val dot = when (axis) {
                WxMapDirection.N -> WxPoint(t, inset)
                WxMapDirection.S -> WxPoint(t, 1f - inset)
                WxMapDirection.W -> WxPoint(inset, t)
                else -> WxPoint(1f - inset, t)
            }
            if (pins.all { dist(it, dot) >= WxMapRules.TERRAIN_PLACE_BUFFER + 0.01f }) dots += dot
        }
        if (dots.size < 3) return null
        return WxTerrainShape("forest", axis, dots, width = 0.008f)
    }

    private val YARD_TYPES = setOf("apartment", "house", "courtyard", "inn", "hotel", "school", "temple")
    private val BLOCK_TYPES = setOf("market", "hospital", "station", "sect", "arena", "work", "cinema", "gym", "yamen")

    /** 占地几何（V7 §4.5）：size + type → 半宽半高；上限 = 最近邻图钉距离 × 0.42。 */
    fun footprint(placeName: String, type: String, size: String, center: WxPoint, nearest: Float): WxFootprint {
        val base = when (WxMapPlaceSizes.of(size, type)) {
            WxMapPlaceSizes.S -> WxMapRules.FOOTPRINT_S
            WxMapPlaceSizes.L -> WxMapRules.FOOTPRINT_L
            else -> WxMapRules.FOOTPRINT_M
        }
        val cap = nearest * WxMapRules.FOOTPRINT_NEIGHBOR_CAP
        val half = minOf(base, cap).coerceAtLeast(0.008f)
        val normType = WxMapPlaceTypes.normalize(type)
        val (rawW, rawH, shape) = when {
            normType == "park" -> Triple(half, half, WxFootprint.SHAPE_BLOB)
            normType in YARD_TYPES -> Triple(half, half * 0.82f, WxFootprint.SHAPE_YARD)
            normType in BLOCK_TYPES -> Triple(half * 1.15f, half * 0.9f, WxFootprint.SHAPE_BLOCK)
            else -> Triple(half * 0.72f, half * 0.72f, WxFootprint.SHAPE_DOT)
        }
        // 形状的横纵比例算完后统一再按上限收一次：任何一边都不许超过「最近邻 × 0.42」。
        val maxDim = maxOf(rawW, rawH)
        val k = if (maxDim > cap) cap / maxDim else 1f
        return WxFootprint(placeName, center, rawW * k, rawH * k, shape)
    }

    // ------------------------------------------------------------------
    // 地块内容（V8 §4.2）：楼体 / 树点 / 操场
    // ------------------------------------------------------------------

    /** 楼体全部轴对齐矩形（不旋转）；L / U 形 = 若干同厚度矩形的拼合。 */
    private fun block(cx: Float, cy: Float, halfW: Float, halfH: Float, lift: Int) = WxBlock(cx, cy, halfW, halfH, lift)

    /** 地块矩形向内缩 12% 的可用半宽 / 半高（楼位与树点都撒在这个范围里，楼不许越出地块）。 */
    private fun insetHalf(half: Float): Float = half * 0.88f

    /**
     * 地块内容（V8 §4.2）：按类型组查楼型表——
     * 园林无楼撒树点；板楼群平行长条错落；宅院回字 / 主侧栋；学府工整板楼（L 级带操场）；
     * 大楼单栋（L 级 L / U 形）；小铺一栋紧凑矩形。随机源 `Random(seed * 31 + placeName.hashCode())`，
     * 同图两次 layout 完全一致。
     */
    fun parcels(
        footprints: List<WxFootprint>,
        typeOf: (String) -> String,
        sizeOf: (String) -> String,
        seed: Int,
    ): List<WxParcel> = footprints.map { fp ->
        val rnd = Random(seed * 31 + fp.placeName.hashCode())
        val normType = WxMapPlaceTypes.normalize(typeOf(fp.placeName))
        val size = WxMapPlaceSizes.of(sizeOf(fp.placeName), typeOf(fp.placeName))
        val hw = fp.halfW
        val hh = fp.halfH
        val cx = fp.center.x
        val cy = fp.center.y
        val blocks = ArrayList<WxBlock>()
        val trees = ArrayList<WxPoint>()
        var track = false
        when (normType) {
            // 园林：无楼；树点 3~6 颗撒在地块内。
            "park", "square" -> {
                val count = 3 + rnd.nextInt(4)
                repeat(count) {
                    trees += WxPoint(
                        cx + (rnd.nextFloat() * 2f - 1f) * insetHalf(hw) * 0.8f,
                        cy + (rnd.nextFloat() * 2f - 1f) * insetHalf(hh) * 0.8f,
                    )
                }
            }
            // 板楼群：S 1 / M 2 / L 3~4 栋平行长条，错落排开；lift 2。
            "apartment", "inn", "sect", "hospital" -> {
                val count = when (size) {
                    WxMapPlaceSizes.S -> 1
                    WxMapPlaceSizes.L -> 3 + rnd.nextInt(2)
                    else -> 2
                }
                val slabW = hw * 0.8f
                val slabH = hh / count * 0.35f
                for (k in 0 until count) {
                    val rowCy = cy - insetHalf(hh) + 2f * insetHalf(hh) * (k + 0.5f) / count
                    val stagger = if (k % 2 == 0) -0.06f else 0.06f
                    blocks += block(cx + stagger * hw, rowCy, slabW, slabH, lift = 2)
                }
            }
            // 宅院：house 主栋 + 一角小栋；courtyard 四条围回字；temple 主栋 + 两侧栋。
            "house" -> {
                blocks += block(cx - hw * 0.1f, cy - hh * 0.1f, hw * 0.55f, hh * 0.5f, lift = 1)
                blocks += block(cx + hw * 0.45f, cy + hh * 0.45f, hw * 0.2f, hh * 0.18f, lift = 1)
            }
            "courtyard" -> {
                blocks += block(cx, cy - hh * 0.45f, hw * 0.6f, hh * 0.2f, lift = 1)
                blocks += block(cx, cy + hh * 0.45f, hw * 0.6f, hh * 0.2f, lift = 1)
                blocks += block(cx - hw * 0.45f, cy, hw * 0.2f, hh * 0.45f, lift = 1)
                blocks += block(cx + hw * 0.45f, cy, hw * 0.2f, hh * 0.45f, lift = 1)
            }
            "temple" -> {
                blocks += block(cx, cy, hw * 0.5f, hh * 0.55f, lift = 2)
                blocks += block(cx - hw * 0.55f, cy + hh * 0.2f, hw * 0.2f, hh * 0.35f, lift = 2)
                blocks += block(cx + hw * 0.55f, cy + hh * 0.2f, hw * 0.2f, hh * 0.35f, lift = 2)
            }
            // 学府：2~3 栋工整板楼；size L 时带操场。
            "school" -> {
                if (size == WxMapPlaceSizes.L) track = true
                val count = 2 + rnd.nextInt(2)
                val slabW = hw * 0.8f
                val slabH = hh / count * 0.35f
                for (k in 0 until count) {
                    val rowCy = cy - insetHalf(hh) + 2f * insetHalf(hh) * (k + 0.5f) / count
                    blocks += block(cx, rowCy, slabW, slabH, lift = 2)
                }
            }
            // 大楼：占地块 70% 的单栋；L 级 L 形（2 矩形）或 U 形（3 矩形）；lift 3。
            "work", "market", "station", "cinema", "gym", "hotel", "yamen", "arena" -> {
                if (size == WxMapPlaceSizes.L) {
                    if (rnd.nextBoolean()) {
                        // L 形：左塔 + 右下翼。
                        blocks += block(cx - hw * 0.2f, cy - hh * 0.15f, hw * 0.4f, hh * 0.55f, lift = 3)
                        blocks += block(cx + hw * 0.2f, cy + hh * 0.2f, hw * 0.4f, hh * 0.2f, lift = 3)
                    } else {
                        // U 形：左翼 + 右翼 + 底横。
                        blocks += block(cx - hw * 0.25f, cy - hh * 0.15f, hw * 0.2f, hh * 0.55f, lift = 3)
                        blocks += block(cx + hw * 0.25f, cy - hh * 0.15f, hw * 0.2f, hh * 0.55f, lift = 3)
                        blocks += block(cx, cy + hh * 0.45f, hw * 0.7f, hh * 0.15f, lift = 3)
                    }
                } else {
                    blocks += block(cx, cy, hw * 0.7f, hh * 0.7f, lift = 3)
                }
            }
            // 小铺（及未知）：1 栋紧凑矩形；lift 1。
            else -> blocks += block(cx, cy, hw * 0.5f, hh * 0.5f, lift = 1)
        }
        WxParcel(placeName = fp.placeName, blocks = blocks, trees = trees, track = track)
    }

    // ------------------------------------------------------------------
    // 郊区外延路（V8 §4B.6）
    // ------------------------------------------------------------------

    /**
     * 郊区外延路（V8 §4B.6）：对每条 main / trunk 路的两端，只有「端点离内容区边缘 < 0.15、
     * 且端点切向朝那个边缘」的才延长——从端点沿切向最多 0.30，终点夹在世界矩形 [-m, 1+m] 内；
     * 长度 < 0.05 不要。无随机，确定性；单地点的短路口方向乱、不外延。
     */
    fun feeders(roads: List<WxRoadPath>): List<WxRoadPath> {
        val m = WxMapRules.WORLD_MARGIN
        val out = mutableListOf<WxRoadPath>()
        for (road in roads) {
            if (road.kind != WxMapEngineReal.KIND_MAIN && road.kind != WxMapEngineReal.KIND_TRUNK) continue
            val pts = road.points
            if (pts.size < 2) continue
            val ends = listOf(pts.first() to pts[1], pts.last() to pts[pts.size - 2])
            for ((end, inner) in ends) {
                // 端点切向（从内侧指向端点）。
                val tx = end.x - inner.x
                val ty = end.y - inner.y
                val len = sqrt(tx * tx + ty * ty)
                if (len < 1e-5f) continue
                val ux = tx / len
                val uy = ty / len
                // 离得最近的边缘（< 0.15 才考虑）。
                val left = end.x
                val right = 1f - end.x
                val top = end.y
                val bottom = 1f - end.y
                val near = minOf(left, right, top, bottom)
                if (near >= WxMapRules.FEEDER_EDGE_NEAR) continue
                val (ex, ey) = when (near) {
                    left -> -1f to 0f
                    right -> 1f to 0f
                    top -> 0f to -1f
                    else -> 0f to 1f
                }
                // 切向确实朝那条边缘（夹角 60° 以内才外延，横着走的路不拐出去）。
                if (ux * ex + uy * ey < 0.5f) continue
                val stop = WxPoint(
                    (end.x + ux * WxMapRules.FEEDER_MAX_LENGTH).coerceIn(-m, 1f + m),
                    (end.y + uy * WxMapRules.FEEDER_MAX_LENGTH).coerceIn(-m, 1f + m),
                )
                if (dist(end, stop) < WxMapRules.FEEDER_MIN_LENGTH) continue
                out += WxRoadPath("", listOf(end, stop), WxMapEngineReal.KIND_FEEDER)
            }
        }
        return out
    }

    /** 两地点的真实距离（米）：归一化欧氏距离 × scale 的米/单位（V7 §4.6，示意图）。 */
    fun normDistanceMeters(a: WxPoint, b: WxPoint, scale: String): Float =
        dist(a, b) * WxMapScale.metersPerUnit(scale)

    /** 步行分钟（4.5 km/h = 75 米/分钟，向上取整；至少 1 分钟）。 */
    fun walkingMinutes(meters: Float): Int = ceil(meters / 75f).toInt().coerceAtLeast(1)

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
