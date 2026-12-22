package app.tellev.feature.wechat.map

import app.tellev.core.wechat.map.WxMapEngine
import app.tellev.core.wechat.map.WxMapEngineReal
import app.tellev.feature.wechat.WxModuleHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 地图模块状态与动作宿主（M1 填充实现体；设计纪要 §1 / §14 / §17.2）。
 * 负责：首次初始化（AI）、反馈重生成的 prompt 与解析、坐标校验调度、改名（编辑模型只留改名）。
 * 引擎只经 [WxMapEngine] 接口调用（M1 换 [WxMapEngineReal] 的实现体，UI 不感知）。
 * AI 调用一律走 [WxModuleHost.comms] 的 `runModuleGeneration`。
 */
internal class WxMapModule(private val host: WxModuleHost) {

    /** 地图引擎（UI 经此取用，不自己 new）：契约用 Real 空壳，M1 落地实现体。 */
    internal val engine: WxMapEngine = WxMapEngineReal()

    /** 初始化中 / 重生成中的 busy 态（驱动地图页 loading 与按钮禁用）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    /** 最近一次校验结果透传（UI 弹「重新生成」层用；存档里也有一份 lastValidation）。 */
    private val _lastValidationText = MutableStateFlow<String?>(null)
    val lastValidationText: StateFlow<String?> = _lastValidationText

    // ---- 以下为契约函数桩（M1 填实现体；UI 侧按这些签名绑定，不得改签名）----

    /** 首次初始化：data.map == null 时调一次 AI 生成世界 / 地点词典并落档；失败回落保底模板。 */
    fun initializeMap() {
    }

    /** 反馈重生成：把用户描述的问题交给 AI 重生成对应部分；用户改过的 manualName 保留。 */
    fun regenerateWithFeedback(userText: String) {
    }

    /** 改地图名（编辑模型只留改名，其余问题走 [regenerateWithFeedback]）。 */
    fun renameMap(name: String) {
    }

    /** 改地点名：写 [app.tellev.core.wechat.WxPlace.manualName]，AI 重生成不覆盖。 */
    fun renamePlace(placeId: String, name: String) {
    }
}
