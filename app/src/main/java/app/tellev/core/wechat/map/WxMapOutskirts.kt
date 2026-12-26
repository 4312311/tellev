package app.tellev.core.wechat.map

/**
 * 郊区肌理（V8 §4B.5）：世界矩形 [-m, 1+m] 内、内容区 [0,1] 外的装饰格子——
 * 路网外的稀树 / 树丛 / 田块，越靠外越空，最后化进雾里（drawCityBaseMap 的最底层）。
 * 九期起有城市时内容区里陆地外的格子也要（陆地只占居中一块），由 [includeContent] 放出来。
 */
internal enum class WxOutskirtsKind { NONE, TREE, GROVE, FIELD }

internal data class WxOutskirtsCell(
    /** 归一化世界坐标中心。 */
    val cx: Float,
    val cy: Float,
    val kind: WxOutskirtsKind,
    /** 归一化半径（按画布宽换算；FIELD 再 ×3）。 */
    val r: Float,
    /** 离内容区的距离 / m（0 = 贴着内容区，1 = 世界边缘）。 */
    val t: Float,
)

/**
 * 郊区格子（V8 §4B.5）：步长 0.1 扫世界矩形，落在内容区里的跳过。
 * 确定性：格子种类只由 (col, row) 的整数哈希决定，不含 Random、不依赖 map.id。
 * 密度：`density = max(0, 0.6 - 0.9t)`（设计稿的 0.55-0.45t 衰减太缓，外圈面积大、
 * 格子反而更多，「越靠外越空」不成立——实装调陡并已写进 §9 纪事）；
 * u < density×0.22 → 树丛，< density×0.40 → 单树，< density → 田块，否则空。
 * t 按「到内容区的归一化距离」取两轴的最大值（角格 t = 1）。
 */
internal fun wxMapOutskirtsCells(includeContent: Boolean = false): List<WxOutskirtsCell> {
    val m = WxMapRules.WORLD_MARGIN
    val step = 0.1f
    val n = ((1f + 2f * m) / step).toInt()
    val out = mutableListOf<WxOutskirtsCell>()
    for (row in 0 until n) {
        for (col in 0 until n) {
            val cx = -m + (col + 0.5f) * step
            val cy = -m + (row + 0.5f) * step
            // 内容区 [0,1] 内的格子默认不画（城区有自己的底图）；九期起陆地只占居中一块，
            // 传 includeContent = true 把内容区里陆地外的格子也出来（画的时候再按陆地 / 海过滤）。
            val inContent = cx > -1e-4f && cx < 1f + 1e-4f && cy > -1e-4f && cy < 1f + 1e-4f
            if (inContent && !includeContent) continue
            val h = (col * 73856093) xor (row * 19349663)
            val u = ((h ushr 1) % 1000) / 1000f
            val tx = when {
                cx < 0f -> -cx / m
                cx > 1f -> (cx - 1f) / m
                else -> 0f
            }
            val ty = when {
                cy < 0f -> -cy / m
                cy > 1f -> (cy - 1f) / m
                else -> 0f
            }
            val t = maxOf(tx, ty).coerceIn(0f, 1f)
            val density = (0.6f - 0.9f * t).coerceAtLeast(0f)
            val kind = when {
                u < density * 0.22f -> WxOutskirtsKind.GROVE
                u < density * 0.40f -> WxOutskirtsKind.TREE
                u < density -> WxOutskirtsKind.FIELD
                else -> WxOutskirtsKind.NONE
            }
            if (kind == WxOutskirtsKind.NONE) continue
            val r = 0.012f + 0.018f * (((h ushr 10) % 1000) / 1000f)
            // 内容区里的树是近景，半径砍半，和城里的树一个量级。
            out += WxOutskirtsCell(cx, cy, kind, if (inContent) r * 0.5f else r, t)
        }
    }
    return out
}
