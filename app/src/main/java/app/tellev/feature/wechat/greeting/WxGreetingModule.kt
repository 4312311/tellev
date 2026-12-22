package app.tellev.feature.wechat.greeting

import app.tellev.feature.wechat.WxModuleHost

/**
 * 打招呼闭环模块宿主（M5 填充实现体；设计纪要 §5 / §8 / §17.2）。
 * 负责：半临时会话（不进 chats、不挂角标，读 SINGLE 档位文本作底）、加好友裁决
 * （同意 / 婉拒 / 拒绝，解析失败重试一次仍失败按婉拒）、转正建档、印象标签、主动敲门
 * （WechatNearbyKnock 的实现）。AI 调用走 [WxModuleHost.comms] 的 `runModuleGeneration`。
 */
internal class WxGreetingModule(private val host: WxModuleHost) {

    // ---- 以下为契约函数桩（M5 填实现体；UI 侧按这些签名绑定，不得改签名）----

    /** 在临时会话里发一条消息并取回复（文字 / 语音 / 图片都转成对应的流格式）。 */
    fun sendGreetingMessage(personId: String, text: String) {
    }

    /** 发起「加好友」请求（可带验证语），AI 裁决同意 / 婉拒 / 拒绝；同意则转正建档。 */
    fun requestFriend(personId: String, verifyText: String) {
    }

    /** 「AI 帮我想开场白」：读档案 / 心情 / 近况 / 地点生成 2~3 条，回调给出。 */
    fun aiOpeners(personId: String, onLoaded: (List<String>) -> Unit) {
    }
}
