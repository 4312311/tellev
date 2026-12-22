package app.tellev.feature.wechat.map

import app.tellev.core.wechat.map.WxMapEngine
import app.tellev.core.wechat.map.WxMapEngineReal
import app.tellev.feature.wechat.WxModuleHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 地图模块状态与动作宿主（M1 填充；设计纪要 §1 / §14 / §17.2）。
 * 负责：首次初始化（AI）、反馈重生成的 prompt 与解析、坐标校验调度、改名。
 * 引擎只经 [WxMapEngine] 接口调用（M1 时换 [WxMapEngineReal]，UI 不感知）。
 */
internal class WxMapModule(private val host: WxModuleHost) {

    /** 地图引擎（UI 经此取用，不自己 new）：契约用 Stub，M1 落地 Real。 */
    internal val engine: WxMapEngine = WxMapEngineReal()

    /** 初始化中 / 重生成中的 busy 态（驱动地图页 loading）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
}
