package app.tellev.feature.wechat.nearby

import app.tellev.feature.wechat.WxModuleHost
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 附近的人模块状态与动作宿主（M4 填充实现体；设计纪要 §3 / §4 / §17.2）。
 * 负责：三类来源的生成（首批 6~8 / 换一批 4~6 / 用户创建）、世界书全量扫描、
 * 心情懒刷新（4 段，一次调用全量含氛围事件与主动敲门——敲门一节走 WechatNearbyKnock）、
 * 档案合成与注入回填（WechatModuleHooks）。AI 调用走 [WxModuleHost.comms] 的
 * `runModuleGeneration`。
 */
internal class WxNearbyModule(private val host: WxModuleHost) {

    /** 刷新 / 生成中的 busy 态（附近页细进度提示；不阻塞浏览已有人）。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    // ---- 以下为契约函数桩（M4 填实现体；UI 侧按这些签名绑定，不得改签名）----

    /** 打开附近的人：首次生成一批（6~8 人）+ 过期者懒刷新；已初始化则只懒刷新。 */
    fun openNearby() {
    }

    /** 换一批：未互动者刷掉，按世界观 + 当前地点 + 最近剧情临时生成 4~6 人。 */
    fun refreshBatch() {
    }

    /** 用户创建（第 3 类）：按提示词生成指定人数，创建即持久。 */
    fun createNearby(prompt: String, count: Int) {
    }

    /** 手动重新扫描世界书（找第 2 类角色；条目数变化时也自动扫）。 */
    fun rescanWorldBooks() {
    }

    /** 删除一个附近的人：打招呼记录 / 档案 / 印象一起清（已转正的走联系人删除，不经这里）。 */
    fun deleteNearbyPerson(personId: String) {
    }

    /** 进附近的人页：未读清零（照 markMomentsSeen）。 */
    fun markNearbySeen() {
    }
}
