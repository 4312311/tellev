package app.tellev.feature.wechat.map

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.tellev.core.wechat.map.WxBlock
import app.tellev.core.wechat.map.WxFootprint
import app.tellev.core.wechat.map.WxMapLayout
import app.tellev.feature.wechat.WxMapBaseColors

/**
 * 地块与楼体绘制（V8 §4.3）：占地底 → 全部投影 → 全部立面 → 全部屋顶 → 树点 / 操场，
 * 三遍画避免后画的楼把先画的楼的屋顶盖住。画布在缩放层里，[scale] 只用来让
 * 立面厚度和投影保持**恒定屏幕 dp**（偏移量 = n.dp.toPx() × scale）。
 * [wxMapShowsBuildings] 为 false（缩放 < 1.5×）时只画地块底 + 树点 / 操场，不画楼。
 */
internal fun DrawScope.drawParcels(layout: WxMapLayout, base: WxMapBaseColors, scale: Float) {
    val showBuildings = wxMapShowsBuildings(scale)
    // ① 地块底：parcelFill + parcelLine 1dp 描边（公园 BLOB 仍 park + parkTree）。
    for (fp in layout.footprints) {
        val cx = fp.center.x * size.width
        val cy = fp.center.y * size.height
        val hw = (fp.halfW * size.width).coerceAtLeast(1.dp.toPx())
        val hh = (fp.halfH * size.height).coerceAtLeast(1.dp.toPx())
        if (fp.shape == WxFootprint.SHAPE_BLOB) {
            drawCircle(base.park, hw, Offset(cx, cy))
            drawCircle(base.parkTree, hw, Offset(cx, cy), style = Stroke(1.dp.toPx()))
        } else {
            val topLeft = Offset(cx - hw, cy - hh)
            val box = Size(hw * 2f, hh * 2f)
            drawRoundRect(base.parcelFill, topLeft = topLeft, size = box, cornerRadius = CornerRadius(2.dp.toPx()))
            drawRoundRect(
                base.parcelLine,
                topLeft = topLeft,
                size = box,
                cornerRadius = CornerRadius(2.dp.toPx()),
                style = Stroke(1.dp.toPx()),
            )
        }
    }
    if (showBuildings) {
        // ② 全部楼的投影：右下偏移 (+3dp, +4dp) × scale，恒定屏幕 dp。
        for (parcel in layout.parcels) {
            for (b in parcel.blocks) {
                drawRoundRect(
                    base.shadow,
                    topLeft = Offset(
                        (b.cx - b.halfW) * size.width + 3.dp.toPx() * scale,
                        (b.cy - b.halfH) * size.height + 4.dp.toPx() * scale,
                    ),
                    size = Size(b.halfW * 2f * size.width, b.halfH * 2f * size.height),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
            }
        }
        // ③ 全部楼的立面：wall，原位。
        for (parcel in layout.parcels) {
            for (b in parcel.blocks) {
                drawRoundRect(
                    base.wall,
                    topLeft = Offset((b.cx - b.halfW) * size.width, (b.cy - b.halfH) * size.height),
                    size = Size(b.halfW * 2f * size.width, b.halfH * 2f * size.height),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
            }
        }
        // ④ 全部楼的屋顶：roof，向上偏移 liftDp × scale（lift 1/2/3 → 3/5/7dp），parcelLine 描边。
        for (parcel in layout.parcels) {
            for (b in parcel.blocks) {
                val liftDp = wxMapBlockLiftDp(b)
                drawRoundRect(
                    base.roof,
                    topLeft = Offset(
                        (b.cx - b.halfW) * size.width,
                        (b.cy - b.halfH) * size.height - liftDp.toPx() * scale,
                    ),
                    size = Size(b.halfW * 2f * size.width, b.halfH * 2f * size.height),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
                drawRoundRect(
                    base.parcelLine,
                    topLeft = Offset(
                        (b.cx - b.halfW) * size.width,
                        (b.cy - b.halfH) * size.height - liftDp.toPx() * scale,
                    ),
                    size = Size(b.halfW * 2f * size.width, b.halfH * 2f * size.height),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                    style = Stroke(1.dp.toPx()),
                )
            }
        }
    }
    // ⑤ 树点（公园 BLOB）与学校操场。
    for ((parcel, fp) in layout.parcels.asSequence().mapNotNull { p ->
        layout.footprints.firstOrNull { it.placeName == p.placeName }?.let { p to it }
    }) {
        for (tree in parcel.trees) {
            drawCircle(base.parkTree, 2.dp.toPx(), Offset(tree.x * size.width, tree.y * size.height))
        }
        if (parcel.track) {
            val cx = fp.center.x * size.width
            val cy = fp.center.y * size.height
            val hw = fp.halfW * size.width
            val hh = fp.halfH * size.height
            // 操场：地块一角的小椭圆轮廓，不填充。
            drawOval(
                base.parcelLine,
                topLeft = Offset(cx + hw * 0.15f, cy - hh * 0.75f),
                size = Size(hw * 0.7f, hh * 0.5f),
                style = Stroke(1.5.dp.toPx()),
            )
        }
    }
    // 公园 BLOB 的四颗固定树点（V8 §3.4：钉在地点脚下，不引入随机）。
    for (fp in layout.footprints) {
        if (fp.shape != WxFootprint.SHAPE_BLOB) continue
        val cx = fp.center.x * size.width
        val cy = fp.center.y * size.height
        val rr = fp.halfW * size.width * 0.5f
        for (i in 0 until 4) {
            val angle = i * 1.7f
            drawCircle(
                base.parkTree,
                2.dp.toPx(),
                Offset(cx + rr * kotlin.math.cos(angle), cy + rr * kotlin.math.sin(angle)),
            )
        }
    }
}

/** 楼体立面厚度（dp）：lift 1/2/3 → 3/5/7dp（V8 §4.3）。 */
internal fun wxMapBlockLiftDp(block: WxBlock): androidx.compose.ui.unit.Dp = when (block.lift) {
    3 -> 7.dp
    2 -> 5.dp
    else -> 3.dp
}
