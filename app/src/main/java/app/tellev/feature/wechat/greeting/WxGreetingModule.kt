package app.tellev.feature.wechat.greeting

import app.tellev.feature.wechat.WxModuleHost

/**
 * 打招呼闭环模块宿主（M5 填充；设计纪要 §5 / §8 / §17.2）。
 * 负责：半临时会话（不进 chats、不挂角标，读 SINGLE 档位文本作底）、加好友裁决
 * （同意 / 婉拒 / 拒绝，解析失败重试一次仍失败按婉拒）、转正建档、印象标签、主动敲门。
 */
internal class WxGreetingModule(private val host: WxModuleHost)
