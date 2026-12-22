package app.tellev.core.wechat

/**
 * 位置标签协议的提示词侧（契约桩，M2 填实现；设计纪要 §2 / §18.6 / §18.7）。
 * 正文侧教 AI 输出 `<location>角色=地点</location>`（可多行，换地点时输出；允许嵌在
 * `<game>` 等外层包裹里）。规则追加在 STORY 条目内容末尾而不是只改槽位默认文案——
 * 老用户存了槽位文本也收得到新规则。
 */
internal object WechatLocationPrompt {

    /** 在「正文里的微信」规则条目内容末尾追加 `<location>` 规则行。桩：原样返回。 */
    fun withStoryRule(content: String): String = content
}
