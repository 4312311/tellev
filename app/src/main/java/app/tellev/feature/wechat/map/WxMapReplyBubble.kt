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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.feature.wechat.Wx
import kotlin.math.hypot

/**
 * 未读回复的漫画对话框（九期二期重做，对照原型 drawSpeechBubble）：
 * 11dp 圆角白气泡 + 右上角红点（未读）+ 一行预览文字；
 * [tailTarget] = 发送人头像中心相对气泡左上角的位置（dp），给了就画一条从气泡边指向它的小尾巴——
 * 尾巴根部落在气泡边离头像最近的点上，尖端朝头像；同一摞里只有第 0 行（最靠近头像）带尾巴。
 * 外框尺寸（宽 × 26dp）由调用方按实测文本宽度定好，这里在框内画——落位由调用方的平移负责。
 */
@Composable
internal fun WxMapReplyBubble(
    text: String,
    tailTarget: Offset? = null,
    modifier: Modifier = Modifier,
) {
    // DrawScope 里不能取 Composable 色，先 hoist。
    val bubbleBg = Wx.bg2
    val ink = Wx.fg0
    val red = Wx.red
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .shadow(6.dp, RoundedCornerShape(11.dp), clip = false)
                .background(bubbleBg, RoundedCornerShape(11.dp))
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
            // 右上角未读红点（白色细环托出来）。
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
                run {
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
}

