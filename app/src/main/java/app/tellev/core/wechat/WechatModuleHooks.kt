package app.tellev.core.wechat

import app.tellev.core.model.WorldBookEntry

/**
 * 契约预埋的钩子桩（设计纪要 §18.5 / §18.6）：WechatComms / WechatStoryBridge 只调这里，
 * 实现由 M4（附近的人）填写。当前全是空实现——不注入任何东西，行为与没有地图功能一致。
 */
internal object WechatModuleHooks {

    /**
     * 微信请求侧（[WechatComms.buildWorldText] 的 `extra`）要强制带上、不看勾选与关键词的
     * 世界书条目 id：转正后挂了 [WxWorldBookRef] 的世界书角色（其条目归 [bookId]）。
     */
    fun forcedWorldEntries(sessionId: String, bookId: String, data: WechatData): Set<String> {
        // M4 填：data.contacts 里 worldBookRef?.bookId == bookId 的联系人 → entryId 集合。
        return emptySet()
    }

    /**
     * 正文侧注入（[WechatStoryBridge.storyWorldBook] 的 entries 追加）：
     *  - 转正世界书角色：其条目强制注入（不看关键词），条目正文经 [worldEntryContent] 实时读；
     *  - 第 1 / 3 类转正档案：以名字 / 别名为 keys 的档案条目（档案就在 data 里，app 合成）。
     * 不写用户的世界书数据本身，条目由 app 合成。
     */
    fun storyArchiveEntries(
        data: WechatData,
        worldEntryContent: suspend (WxWorldBookRef) -> String? = { null },
    ): List<WorldBookEntry> {
        // M4 填：worldBookRef 转正条目（worldEntryContent(ref) 读条目正文）+ nearbyPeople 档案条目。
        return emptyList()
    }
}
