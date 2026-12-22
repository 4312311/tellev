package app.tellev.feature.wechat.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.tellev.R
import app.tellev.feature.wechat.Wx
import app.tellev.feature.wechat.WechatViewModel

/**
 * 附近的人页的第二段 tab「附近动态」（M6 填充实现体；设计纪要 §7 / §9）。
 * 动态墙（BBS / 微博感）：AI 发小动态、用户发帖、点赞评论与 AI 回复、动态上直接打招呼；
 * 活动的发布 / 报名 / 活动群 / 到点「去现场」也在这个模块。
 */
@Composable
internal fun WxLocalFeedTab(viewModel: WechatViewModel) {
    Box(Modifier.fillMaxSize().background(Wx.bg0), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.wx_feed_pending),
            style = MaterialTheme.typography.bodyMedium,
            color = Wx.fg1,
            modifier = Modifier.padding(16.dp),
        )
    }
}
