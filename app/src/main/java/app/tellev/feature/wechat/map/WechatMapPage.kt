package app.tellev.feature.wechat.map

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
 * 地图页（M3 填充 Canvas 绘制 / 图钉 / 雾团 / 底部卡片 / 偶遇流程；设计纪要 §15.1 / §15.2）。
 * 契约阶段：顶栏 + 占位骨架，入口与导航已接线。
 */
@Composable
internal fun WechatMapPage(viewModel: WechatViewModel, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(Wx.bg0)) {
        WxTopBar(
            title = stringResource(R.string.wx_map_title),
            onBack = onBack,
            actions = {
                // M3: 顶栏「附近的人」入口 + 菜单（重新生成 / 告诉 AI 哪里有问题）。
                WxTextButton(text = stringResource(R.string.wx_discover_nearby_entry), onClick = {})
            },
        )
        // M3: Canvas 自绘底图（纸面 / 片区 / 道路 / 河 / 公园）+ 图钉三层 + 雾团。
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.wx_map_pending),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Wx.fg1,
                )
                WxTextButton(
                    text = stringResource(R.string.wx_map_regen),
                    onClick = {},
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}
