package app.tellev.feature.wechat.nearby

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import app.tellev.feature.wechat.WxTextButton
import app.tellev.feature.wechat.WxTopBar

/**
 * 附近的人页（M4 填充列表 / 两段 tab / 主动敲门置顶区 / 用户创建入口；设计纪要 §15.4）。
 * 契约阶段：顶栏 + 占位骨架，入口与导航已接线。
 */
@Composable
internal fun WechatNearbyPage(viewModel: WechatViewModel, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Wx.bg0)) {
        WxTopBar(
            title = stringResource(R.string.wx_nearby_title),
            onBack = onBack,
            actions = {
                // M4: 「换一批」按钮。
                WxTextButton(text = stringResource(R.string.wx_nearby_refresh_batch), onClick = {})
            },
        )
        // M4: 「附近的人 | 附近动态」两段 tab + 人员卡片列表。
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.wx_nearby_pending),
                style = MaterialTheme.typography.bodyMedium,
                color = Wx.fg1,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
