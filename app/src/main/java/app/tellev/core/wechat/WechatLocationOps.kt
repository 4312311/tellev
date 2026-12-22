package app.tellev.core.wechat

/**
 * 位置标签协议的解析与落档（契约桩，M2 整文件重写；设计纪要 §2 / §18.5）。
 * 两条入口都被契约预埋进 WechatComms：
 *  - [applyStoryLocations]：正文楼层同步（syncWithStory）时，扫楼层文本里的
 *    `<location>角色=地点</location>`（可嵌在 `<game>` 等包裹标签内），更新角色与「我」的位置、
 *    把生地名增量追加进地点词典（AI 返回「新增/已存在」，app 只按名字精确匹配）。
 *  - [applyReplyLocations]：微信回复 / 朋友圈生成后，从回复的 `[定位]` 行与朋友圈
 *    `location="…"` 属性更新位置。
 * 解析严格校验：烂格式丢弃，不污染词典；没声明就保持原位置或按作息表回落。
 */
internal object WechatLocationOps {

    /** 正文楼层同步时的位置解析钩子。桩：原样返回。 */
    fun applyStoryLocations(data: WechatData, messages: List<app.tellev.core.model.ChatMessage>): WechatData =
        data

    /** 微信回复落地时的位置解析钩子（[lines] 为该窗口解析出的消息行）。桩：原样返回。 */
    fun applyReplyLocations(data: WechatData, chatId: String, lines: List<WechatReplyParser.ParsedLine>): WechatData =
        data
}
