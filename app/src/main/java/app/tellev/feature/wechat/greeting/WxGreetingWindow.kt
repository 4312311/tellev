package app.tellev.feature.wechat.greeting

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
import app.tellev.feature.wechat.WxTopBar

/**
 * 打招呼临时会话窗口（M5 填充实现体；设计纪要 §5 / §15.4）。
 * 由附近的人页（M4）在 WxSlideOver 里推入；半临时会话——不进主聊天列表、不挂未读角标、
 * 无朋友圈 / 红包 / 转账 / 语音视频通话 / 通讯录功能。消息类型支持 文字 / 语音（TTS）/ 图片。
 */
@Composable
internal fun WxGreetingWindow(
    viewModel: WechatViewModel,
    personId: String,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Wx.bg0)) {
        WxTopBar(title = stringResource(R.string.wx_hi_title), onBack = onBack)
        // M5: 消息列表 + 输入栏（文字 / 语音 / 图片）+「加好友」按钮 + AI 开场白辅助。
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.wx_hi_pending),
                style = MaterialTheme.typography.bodyMedium,
                color = Wx.fg1,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
