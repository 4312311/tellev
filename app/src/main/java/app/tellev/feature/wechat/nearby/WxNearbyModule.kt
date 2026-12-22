package app.tellev.feature.wechat.nearby

import app.tellev.feature.wechat.WxModuleHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 附近的人模块状态与动作宿主（M4 填充；设计纪要 §3 / §4 / §17.2）。
 * 负责：三类来源的生成（首批 6~8 / 换一批 4~6 / 用户创建）、世界书全量扫描、
 * 心情懒刷新（4 段，一次调用全量含氛围事件与主动敲门）、档案合成与注入回填。
 */
internal class WxNearbyModule(private val host: WxModuleHost) {

    /** 刷新 / 生成中的 busy 态（附近页细进度提示）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
}
