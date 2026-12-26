package app.tellev.feature.wechat.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.feature.wechat.Wx
import kotlin.math.hypot

/** 尾巴三顶点（屏幕 px）：尖端 + 根部两侧。 */
internal data class WxMapReplyTail(val tip: Offset, val baseA: Offset, val baseB: Offset)

/**
 * 尾巴几何（2026-12-26 重做）：从气泡中心朝头像打线，取它与气泡边框（内缩 [inset]）的交点作根部，
 * 再向头像方向凸出 [reach]（最多到 62% 的距离，不越过头像圆心），两侧各 [baseHalf] 宽。
 * 根部贴在**边**上而不是被夹进气泡里——否则白尾巴会整条藏在白底后面（用户「没看到凸起」的根因）。
 * 纯函数，便于单测。
 */
internal fun wxMapReplyTailGeometry(
    width: Float,
    height: Float,
    targetX: Float,
    targetY: Float,
    inset: Float,
    reach: Float,
    baseHalf: Float,
    baseInset: Float,
): WxMapReplyTail? {
    if (width <= 2f || height <= 2f) return null
    val cx = width / 2f
    val cy = height / 2f
    val dx = targetX - cx
    val dy = targetY - cy
    val len = hypot(dx, dy)
    if (len < 1f) return null
    val tx = if (kotlin.math.abs(dx) > 0.01f) {
        (if (dx > 0f) width / 2f - inset else -(width / 2f - inset)) / dx
    } else {
        Float.MAX_VALUE
    }
    val ty = if (kotlin.math.abs(dy) > 0.01f) {
        (if (dy > 0f) height / 2f - inset else -(height / 2f - inset)) / dy
    } else {
        Float.MAX_VALUE
    }
    val s = minOf(tx, ty)
    if (s !in 0f..1f) return null
    val root = Offset(cx + dx * s, cy + dy * s)
    val ux = dx / len
    val uy = dy / len
    val reachOut = minOf(reach, len * 0.62f)
    val tip = Offset(root.x + ux * reachOut, root.y + uy * reachOut)
    val base = Offset(root.x - ux * baseInset, root.y - uy * baseInset)
    val px = -uy * baseHalf
    val py = ux * baseHalf
    return WxMapReplyTail(tip, Offset(base.x + px, base.y + py), Offset(base.x - px, base.y - py))
}

/**
 * 未读回复气泡（2026-12-26 用户拍板）：
 * **纯白底**（暗色模式也一样，白气泡像漫画提示最清楚）+ 深色文字 + 右上角未读红点；
 * 预览 10 字（见 [WX_MAP_REPLY_PREVIEW_CHARS]）。[tailTarget] = 发送人头像中心相对气泡左上角的位置（dp），
 * 给了就从气泡边画一条指向它的小尾巴（只给第 0 行 / 最靠近头像的那条）。
 * 外框尺寸（宽 × 26dp）由调用方按实测文本宽度定好，落位由调用方的平移负责。
 */
@Composable
internal fun WxMapReplyBubble(
    text: String,
    tailTarget: Offset? = null,
    modifier: Modifier = Modifier,
) {
    // DrawScope 里不能取 Composable 色，先 hoist。
    val bubbleBg = Color.White
    val ink = Color(0xFF1A1A1A)
    val red = Wx.red
    val shape = RoundedCornerShape(8.dp)
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .shadow(1.5.dp, shape, clip = false)
                .background(bubbleBg, shape)
                // 白纸面也是近白色：半像素淡描边把气泡边勾出来，不然像浮字。
                .border(0.5.dp, Color(0x1F000000), shape)
                .padding(horizontal = WX_MAP_BUBBLE_PAD_X_DP.dp, vertical = 5.dp),
        ) {
            Text(
                text,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Normal,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 右上角未读红点（白底细环托出来）。
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 3.dp)
                    .size(7.dp)
                    .background(red, CircleShape)
                    .border(1.dp, bubbleBg, CircleShape),
            )
        }
        if (tailTarget != null) {
            Canvas(Modifier.matchParentSize()) {
                val pxPerDp = density
                val tail = wxMapReplyTailGeometry(
                    width = size.width,
                    height = size.height,
                    targetX = tailTarget.x * pxPerDp,
                    targetY = tailTarget.y * pxPerDp,
                    inset = 1.dp.toPx(),
                    reach = 10.dp.toPx(),
                    baseHalf = 5.dp.toPx(),
                    baseInset = 1.8.dp.toPx(),
                ) ?: return@Canvas
                val path = Path().apply {
                    moveTo(tail.baseA.x, tail.baseA.y)
                    lineTo(tail.tip.x, tail.tip.y)
                    lineTo(tail.baseB.x, tail.baseB.y)
                    close()
                }
                drawPath(path, bubbleBg)
                // 白尾巴在浅纸面上会糊：半像素淡描边勾出来。
                drawPath(path, Color(0x1F000000), style = androidx.compose.ui.graphics.drawscope.Stroke(0.8f))
            }
        }
    }
}