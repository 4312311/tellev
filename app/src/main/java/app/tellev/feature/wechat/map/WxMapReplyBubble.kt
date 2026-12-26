package app.tellev.feature.wechat.map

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.feature.wechat.Wx

/**
 * 未读回复气泡（2026-12-26 用户拍板改版）：
 * **纯白底**（暗色模式也一样，白气泡像漫画提示最清楚）+ 深色文字 + 右上角未读红点；
 * 去掉九期二期的漫画小尾巴（不再指向发送人头像），也不再跟主题底色走。
 * 外框尺寸（宽 × 26dp）由调用方按实测文本宽度定好，落位由调用方的平移负责。
 */
@Composable
internal fun WxMapReplyBubble(
    text: String,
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
    }
}