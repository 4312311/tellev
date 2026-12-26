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
                val w = size.width
                val h = size.height
                // 根部：把头像中心夹进气泡边的内缩框，再从根部朝头像伸 7dp。
                val t = Offset(tailTarget.x.dp.toPx(), tailTarget.y.dp.toPx())
                val root = Offset(
                    t.x.coerceIn(12.dp.toPx(), (w - 12.dp.toPx()).coerceAtLeast(12.dp.toPx())),
                    t.y.coerceIn(8.dp.toPx(), (h - 8.dp.toPx()).coerceAtLeast(8.dp.toPx())),
                )
                val dx = t.x - root.x
                val dy = t.y - root.y
                val len = hypot(dx, dy)
                if (len > 1f) {
                    val ux = dx / len
                    val uy = dy / len
                    val reach = minOf(7.dp.toPx(), len * 0.45f)
                    val tip = Offset(root.x + ux * reach, root.y + uy * reach)
                    // 根部向气泡内缩 1.5dp，让尾巴和气泡之间不露缝。
                    val baseC = Offset(root.x - ux * 1.5.dp.toPx(), root.y - uy * 1.5.dp.toPx())
                    val half = 4.5.dp.toPx()
                    val px = -uy * half
                    val py = ux * half
                    val path = Path().apply {
                        moveTo(baseC.x + px, baseC.y + py)
                        lineTo(tip.x, tip.y)
                        lineTo(baseC.x - px, baseC.y - py)
                        close()
                    }
                    drawPath(path, bubbleBg)
                }
            }
        }
    }
}