package app.tellev.core.wechat

/**
 * 主动敲门（设计纪要 §8）的契约缝：懒刷新一次调用做三件事（心情近况 + 氛围事件 + 敲门），
 * 请求在 M4 的懒刷新处拼装，敲门的一节由这里出。桩为空实现——M5 填。
 */
internal object WechatNearbyKnock {

    /** 一个敲门事件：某人主动给用户发了临时会话打招呼。 */
    data class KnockEvent(val personId: String, val text: String)

    /**
     * 懒刷新请求里「主动敲门」的一节：资格 = 心情非「戒备 / 烦躁」、未被拒满 3 次、
     * 本刷新段还没敲过；每段最多 1 人（可配 0~3）。桩：空串（不教 AI 敲门）。
     */
    fun promptSection(data: WechatData, segmentKey: String, nowMillis: Long): String = ""

    /** 解析懒刷新回复里的敲门事件。桩：空列表。 */
    fun parseEvents(reply: String): List<KnockEvent> = emptyList()
}
