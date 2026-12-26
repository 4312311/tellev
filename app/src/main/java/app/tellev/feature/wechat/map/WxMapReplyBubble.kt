package app.tellev.feature.wechat.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.feature.wechat.Wx

/**
 * 未读回复的漫画对话框（V8 §4A.3）：圆角气泡 + 小尾巴指着头像，里面是回复的前十几个字。
 * [tailDown] = 尾巴贴下缘（气泡在头像上方）；翻转到图钉下方时尾巴贴上缘。
 * [showTail] = 只有第 0 行（最靠近头像）带尾巴，同一摞的续行不带。
 * 外框尺寸（估算宽 × 26dp）由调用方定好，这里在框内居中画——落位由调用方的平移负责。
 */
@Composable
internal fun WxMapReplyBubble(
    text: String,
    tailDown: Boolean,
    showTail: Boolean = true,
    modifier: Modifier = Modifier,
) {
    // DrawScope 里不能取 Composable 色，先 hoist。
    val bubbleBg = Wx.bg2
    val line = Wx.line
    Box(modifier, contentAlignment = Alignment.Center) {
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .widthIn(max = WX_MAP_BUBBLE_MAX_WIDTH_DP.dp)
                    .shadow(1.5.dp, RoundedCornerShape(8.dp))
                    .background(bubbleBg, RoundedCornerShape(8.dp))
                    .border(1.dp, line, RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Text(
                    text,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal,
                    color = Wx.fg0,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showTail) {
                // 小尾巴：6dp 高的小三角，居中贴在气泡下缘 / 上缘。
                Canvas(
                    Modifier
                        .size(10.dp, WX_MAP_BUBBLE_TAIL_DP.dp)
                        .align(if (tailDown) Alignment.BottomCenter else Alignment.TopCenter),
                ) {
                    val cx = size.width / 2f
                    val path = Path().apply {
                        if (tailDown) {
                            moveTo(cx - size.width * 0.5f, 0f)
                            lineTo(cx + size.width * 0.5f, 0f)
                            lineTo(cx, size.height)
                        } else {
                            moveTo(cx - size.width * 0.5f, size.height)
                            lineTo(cx + size.width * 0.5f, size.height)
                            lineTo(cx, 0f)
                        }
                        close()
                    }
                    drawPath(path, bubbleBg)
                    drawPath(
                        path,
                        line,
                        style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
    }
}
