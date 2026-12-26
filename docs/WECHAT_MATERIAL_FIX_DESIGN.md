# 微信请求「材料该带却没带」修复设计（批次 1 任务书）

> 2026-12-27 定稿。对着 `af65e0f` 的代码写，**行号以符号搜索为准**。本文件自包含，执行会话读完直接开工，不用再问口径。
> 背景：上个会话的排查交接（P0 × 6 / P1 × 6 / P2 × 9 + 复核漏 1~5）经逐条对代码核实，全部成立。根因是普通聊天 / 预设模式（强力破限）/ AI 代发 / 模块任务 / 附近聊天各自手拼材料，没有统一的「材料计划」。本文只覆盖批次 1，批次 2 / 3 的口径见 §7。

## 0. 已拍板口径（执行时不要再问）

| # | 口径 |
|---|---|
| 1 | 「去除条目内的脚本」开关**关** → 普通路径（普通模块任务 / 普通聊天）世界书**原文照发**（脚本不执行），不再用这个开关当「采不采」的闸门 |
| 2 | 活动群 / 模块页的**世界书开关关 → 文字楼层和引擎整本都不带**。预设路径：去脚本开 = 文字、关 = 引擎整本，二选一，绝不同时出现 |
| 3 | 批次 2：地图增量仍只读 4 项，页面加提示 |
| 4 | 批次 2：评论回复材料表加 聊天记录 / 同城动态 / 我的身份 |
| 5 | 批次 2：活动群上下文页补「群成员私聊」「同城动态」开关 |
| 6 | 批次 2：代发完全对齐回复路径 |
| 7 | **本批**：提过好友申请还没处理（pending）→ 禁止 AI 再提 `[加好友]` |
| 8 | **本批**：预设视频通话补位置声明 + 【活动信息】 |

## 1. 总模型：世界书三种带法（新增纯函数）

**白话**：世界书进请求只有三条路——不带 / 文字带 / 引擎带。以前每个调用点自己写 `if`，写着写着互相打架；现在统一由一个纯函数判，调用点只消费结果。

```
WxWorldBookRoute（世界书带法枚举）
 ├─ NONE（不带）     ← 材料表不含世界书，或该模块 / 活动群的世界书开关关
 ├─ TEXT（文字带）   ← 「去脚本」开：buildWorldText 剥脚本后当文字垫（普通路径关开关时也走这里，只是不剥）
 └─ ENGINE（引擎带） ← 「去脚本」关 且 走预设引擎路径：整本副本交 PromptEngine 执行脚本
```

放在 `app/src/main/java/app/tellev/core/wechat/WechatModuleTask.kt`（`moduleContextSettings` 之后，和 `moduleTaskMaterials` 做邻居，便于单测）：

```kotlin
/** 世界书进请求的三种带法（2026-12-27）。 */
enum class WxWorldBookRoute { NONE, TEXT, ENGINE }

/**
 * 模块任务的世界书带法：材料表（[moduleTaskMaterials]）不含世界书、或该模块上下文页的
 * 世界书开关关 → NONE；否则「去脚本」开 → TEXT，关 → ENGINE。
 * 普通路径没有引擎：ENGINE 也按文字原文照发（见 collectModuleContext）。
 */
fun moduleWorldBookRoute(kind: String, settings: WechatSettings, cfg: WxModuleContextSettings): WxWorldBookRoute {
    if (WxModuleMaterials.WORLD_BOOK !in moduleTaskMaterials(kind)) return WxWorldBookRoute.NONE
    if (!cfg.worldBook) return WxWorldBookRoute.NONE
    return if (settings.worldBookStripScripts) WxWorldBookRoute.TEXT else WxWorldBookRoute.ENGINE
}

/**
 * 聊天类请求（预设回复 / 代发 / 附近打招呼）的世界书带法：[activityWorldBook] 是活动群
 * 上下文页的世界书开关（null = 非活动群）；关 → NONE（文字和引擎都不带）。
 */
fun chatWorldBookRoute(settings: WechatSettings, activityWorldBook: Boolean?): WxWorldBookRoute {
    if (activityWorldBook == false) return WxWorldBookRoute.NONE
    return if (settings.worldBookStripScripts) WxWorldBookRoute.TEXT else WxWorldBookRoute.ENGINE
}
```

**通用消费规则**（每个接线点都照这个）：

| 路径 | NONE | TEXT | ENGINE |
|---|---|---|---|
| 普通路径（无引擎） | 文字空 | `buildWorldText` | `buildWorldText`（原文，函数内部已按开关决定剥不剥） |
| 预设路径（有引擎） | 文字空 + 引擎空 | `buildWorldText` 楼层 + 引擎空 | 文字空 + `worldBooksForEngine` |

`buildWorldText`（WechatComms ≈:1492）本身不动：它内部已经按 `worldBookStripScripts` 决定剥不剥，闸门全在调用方。

## 2. 接线点（批次 1-A：P0-1 ~ P0-4）

文件均为 `app/src/main/java/app/tellev/core/wechat/` 与 `app/src/main/java/app/tellev/feature/wechat/`。

### 2.1 `collectModuleContext`（WechatComms ≈:1882-1923）— P0-1

现状 `:1903`：`if (want(WORLD_BOOK) && cfg.worldBook && stripWorld)` → 去脚本关时整段消失，而 `runModuleTaskNormal`（≈:1765）只发 `task.prompt.joined()` 没有引擎兜底。影响地图 / 生成新人 / 心情 / 动态 / 召集 / 评论 / 活动群开场 / 好友判定全部模块任务。

改为：
```kotlin
val cfg = ...（:1892 不动）
val worldRoute = moduleWorldBookRoute(kind, settings, cfg)   // 替换 :1897 的 stripWorld
...
worldBook = if (want(WxModuleMaterials.WORLD_BOOK) &&
    (worldRoute == WxWorldBookRoute.TEXT || (!settings.presetMode && worldRoute == WxWorldBookRoute.ENGINE))
) buildWorldText(sessionId, settings, background) else "",
```
- 删掉 `:1895-1897` 那段「开关关 = 整本书交给预设引擎」的注释和 `stripWorld` 变量，换成：「普通路径没有引擎，去脚本关也原文照发；预设路径 ENGINE 不进 materials（由 buildPresetModeModuleMessages 交引擎），避免双注。」
- `want(WORLD_BOOK)` 保留（route 已含这层判断，留着是双保险，不冲突）。
- **已知残留（接受，不处理）**：预设解析失败回退普通路径时（`runModuleTask` ≈:1761），materials 是按预设口径采的，ENGINE 下没有世界书文字。异常回退路径已有轻提示，注释写明即可。

### 2.2 `buildPresetModeModuleMessages`（WechatComms ≈:1838）— P0-2

现状：`if (settings.worldBookStripScripts) emptyList() else worldBooksForEngine(...)`，不看材料表、不看模块页开关。

改为：
```kotlin
val worldRoute = moduleWorldBookRoute(task.kind, settings, moduleContextSettings(task.kind, settings))
val worldBooks = if (worldRoute == WxWorldBookRoute.ENGINE) worldBooksForEngine(sessionId, settings) else emptyList()
```
效果：VERDICT（材料表只有 ME）、BOOK_SCAN、STORY_BRANCH_SUMMARY、模块页关了世界书的 kind，在预设模式下都不再被塞整本——与「微信世界书设置不参与分支」的承诺对齐。

### 2.3 `presetModeRequest`（WechatComms ≈:1409-1416）— P0-3

现状 `:1413 / :1416` 两条 `if (strip && actWorld)`：活动群关时 `actWorld = false` 走 else 把整本交引擎，与它上一行注释直接矛盾。

改为：
```kotlin
val worldRoute = chatWorldBookRoute(settings, actCfg?.worldBook)
val worldText = if (worldRoute == WxWorldBookRoute.TEXT) {
    buildWorldText(sessionId, settings, background, extraScanText = floors.joinToString("\n") { it.content })
} else ""
val worldBooks = if (worldRoute == WxWorldBookRoute.ENGINE) worldBooksForEngine(sessionId, settings) else emptyList()
```
删 `val actWorld`（:1409）与 `:1411-1412` 注释；`actCharacter`（:1410）保留。KDoc（≈:1346-1348）的分流描述改成引用 `chatWorldBookRoute`。

### 2.4 `buildPresetModeGreetingMessages`（WechatComms ≈:1270-1272）— 同口径收口

附近打招呼没有活动群，`activityWorldBook = null`：
```kotlin
val worldRoute = chatWorldBookRoute(settings, activityWorldBook = null)
val worldText = if (worldRoute == WxWorldBookRoute.TEXT) buildWorldText(sessionId, settings, background, extraScanText = historyText) else ""
val worldBooks = if (worldRoute == WxWorldBookRoute.ENGINE) worldBooksForEngine(sessionId, settings) else emptyList()
```
行为与现状一致（纯收口），目的是让所有预设路径都走同一个 resolver。

### 2.5 普通聊天 `buildChatPrompt`（WechatComms ≈:1016、:1054）— 不动

已经是「文字 + `actCfg?.worldBook == false` 时空」，符合口径 1 / 2。只需把 `:1015` 注释补一句「普通路径无引擎，去脚本关时原文照发」。

### 2.6 世界书扫描剥脚本（`feature/wechat/nearby/WxNearbyModule.kt` ≈:950-956）— P0-4

现状 `content = shared?.expand(entry.content) ?: entry.content`，EJS 原文直接发；`WechatNearbyScan.withinBudget` 按含脚本的原文长度算预算（纯脚本条目整条占预算）。

改为（顺序与 `buildWorldText` ≈:1503-1504 一致：先剥再宏展开）：
```kotlin
val stripScripts = scanSettings.worldBookStripScripts   // scanSettings 在 :930 已 load
val scanEntries = entries.mapNotNull { entry ->
    val raw = entry.content.trim()
    val stripped = if (stripScripts) WechatPromptKit.stripWorldScripts(raw) else raw
    // 剥空的条目（纯脚本）不进扫描、不占预算。
    if (stripped.isBlank()) return@mapNotNull null
    WechatNearbyScan.ScanEntry(
        entryId = entry.id,
        name = entry.comment.ifBlank { entry.keys.firstOrNull().orEmpty() },
        content = shared?.expand(stripped) ?: stripped,
    )
}
```
**执行时现场核对**：`WechatNearbyScan.withinBudget` / 指纹 / `pendingIds` 的输入都来自 `scanEntries`，过滤掉空条目后它们不进 pending、也不进指纹——确认没有别处按 `views[bookId]` 全量算指纹。副作用已拍板接受：老档重扫会提示「有变化」一次（app 自有存档不做兼容回落）。

## 3. 预设补正文 + 无历史补群背景（批次 1-B：P0-5 / P0-6）

### 3.1 `presetModeHeaderFloors` 加两个参数（WechatPromptKit ≈:2427-2456）

```
presetModeHeaderFloors（预设模式历史头部楼层）
 ├─ data / chat / peerGroupText / memberPrivateText / worldText   ← 现有参数不动
 ├─ storyText（【最近剧情】文本，新增）            ← 空 = 不垫；有则垫在最前（世界书楼层之前）
 └─ withHistoryHead（是否插「历史从这开始」说明行，新增，默认 true）  ← floors 为空时传 false
```

改为：
```kotlin
fun presetModeHeaderFloors(
    data: WechatData,
    chat: WxChat,
    peerGroupText: String,
    memberPrivateText: String = "",
    worldText: String = "",
    storyText: String = "",
    withHistoryHead: Boolean = true,
): List<ChatMessage> {
    val out = mutableListOf<ChatMessage>()
    if (storyText.isNotBlank()) {
        out += ChatMessage(id = "wxp-story", role = MessageRole.System, name = "", content = "【最近剧情】\n$storyText", createdAtMillis = 0L)
    }
    if (worldText.isNotBlank()) out += presetModeWorldFloor(worldText)
    ...（wxp-bg 不动）
    if (!withHistoryHead) return out
    ...（wxp-head 不动）
}
```
楼层顺序定为：`wxp-story` → `wxp-world` → `wxp-bg` →（活动 / 互动楼层插在 bg 后，`presetBackgroundInsertAt` 找的是 `wxp-bg`，story 在它前面不受影响）→ `wxp-head` → 历史。

### 3.2 `presetModeRequest` 接线（WechatComms ≈:1417-1428）

现状：`baseFloors = if (floors.isEmpty()) worldFloors else presetModeHeaderFloors(...)` → 无历史时「TA 参加的群聊记录 / 群成员与你的私聊记录」整块丢（普通模式 `buildChatSystemPrompt` 不依赖历史，有背景就带）。

改为：
```kotlin
val memberPrivate = ...（:1423 不动）
// 【最近剧情】（2026-12-27 拍板）：预设模式此前完全不带正文；与普通模式同一份 buildStoryContext，
// 同受「携带剧情上下文」总开关、层数 / 过滤、活动群 story 开关约束。
val storyText = if (settings.includeStoryContext && actCfg?.story != false) buildStoryContext(sessionId, settings) else ""
// 历史为空时「历史从这开始」说明行不插，但正文 / 世界书 / 背景块仍要垫——群背景取决于别的会话，
// 不依赖本窗口有没有历史（普通模式就是有背景就带）。
val baseFloors = WechatPromptKit.presetModeHeaderFloors(
    data, chat, settings.peerGroupText(data, chat), memberPrivate,
    worldText = worldText,
    storyText = storyText,
    withHistoryHead = floors.isNotEmpty(),
)
```
删 `worldFloors`（:1417）和 `:1421` 那句「历史为空时说明行本来就不插，但世界书楼层仍要垫上」。`buildStoryContext` 是 private suspend（≈:1601），同类内直接调。

覆盖面：预设私聊 / 群聊 / 活动群 / 视频通话 / AI 代发都经 `presetModeRequest`，自动全覆盖。**附近打招呼**（`buildPresetModeGreetingMessages`）不补——普通模式也不带，是设计。

**边界（保持现状，别误伤）**：预设模式下 `buildWorldText → worldBookView`（≈:1533）在关键词模式下仍读正文楼层做条目筛选——正文文本不进请求、但影响选哪些条目。这是既有口径，不动。

### 3.3 说明页撤「预设不带正文」（`feature/wechat/WxContextInfoPage.kt`）

行为修了，之前为掩盖问题写的「不携带」文案要同步撤掉：

- `:353` `storyCarried = includeStoryContext && !presetMode && (actCfg?.story != false)` → 去掉 `&& !presetMode`
- `:354-358` storyOffRes 三态里删 `settings.presetMode -> R.string.wx_ctxinfo_story_off_preset` 这一支
- `:454-455`（`wxCallContextInfoSections`）同款：storyCarried 去 `!presetMode`，`storyOffRes = wx_ctxinfo_story_off_preset` 整行删
- `:289-351` 附近分支里按 `settings.presetMode` 分正文文案的地方**不动**（附近本来就不带）
- i18n：删 key `wx_ctxinfo_story_off_preset`（`_i18n/wechat.tsv` ≈:1279 附近 + `_i18n/translations.tsv`），跑 `python tools/i18n_consolidate.py`。删前 `grep` 确认 main 里只剩这两处引用。

## 4. 附近通话三缺 + 漏 2 + 决策 7 / 8（批次 1-C）

### 4.1 档案与敲门原因统一（同一根因：三处硬编码 `WechatGreetingOps.profileText`）

| 位置 | 现状 | 改为 |
|---|---|---|
| WechatComms ≈:1025（`buildChatPrompt` 通话框架） | `profileText = WechatGreetingOps.profileText(person)`，无 knockReason | `profileText = nearbyProfileText(data, person)`；加 `knockReason = NearbyChatStore.view(data, chat.id)?.knockReason.orEmpty()` |
| WechatComms ≈:1164（预设通话 headNote） | 同上 | 同上 |
| WechatComms ≈:757（`NearbyRoundStrategy` 预设尾注框架） | `profileText = WechatGreetingOps.profileText(person)` | `profileText = profileText`（用 `:739` 已算好的 `nearbyProfileText` 结果） |

`nearbyProfileText`（≈:901）是 private suspend，两个宿主函数都是 suspend，直接调。效果：世界书来源的角色通话拿到条目原文（和文字附近聊天一致），主动敲门原因不再丢。

### 4.2 位置声明回落（WechatPromptKit ≈:1857-1862）

现状 `peerPlace = data.contact(chat.contactId)?.placeName.orEmpty()` → 陌生人恒「位置未知」，与同请求里框架自带的【你此刻的位置】矛盾。

改为与 `chatLocationSection`（WechatComms ≈:934）同款回落：
```kotlin
peerPlace = data.contact(chat.contactId)?.placeName.orEmpty()
    .ifBlank { data.nearbyPeople.firstOrNull { it.id == chat.contactId }?.placeName.orEmpty() },
```

### 4.3 决策 7：pending 期间禁止再提 `[加好友]`（WechatGreetingOps ≈:968-972）

```kotlin
val view = NearbyChatStore.view(data, person.id)
val canAskFriend = person.promotedContactId == null &&
    view?.friendRequestSettled != true &&
    view?.pendingFriendRequest != true
if (!canAskFriend) {
    append("\n输出要求里的 [加好友] 你已经提过申请")
    append(if (view?.friendRequestSettled == true) "且有了结果" else "、对方还没处理")
    append("，不要再提。")
}
```
现场核对 `pendingFriendRequest` 的类型与默认值（`WechatModels.kt` ≈:417）。这句是代码侧中文常量，不进 tsv。

### 4.4 决策 8：预设通话补位置 + 活动信息

`WechatPromptKit.presetModeCallTail`（≈:2480-2506）加两个参数，追加顺序与 `presetModeTail`（≈:2534-2536）一致——优先级声明之后，活动在前位置在后：
```kotlin
fun presetModeCallTail(..., headNote: String = "",
    locationSection: String = "",     // 窗口位置声明段（同 presetModeTail）
    activitySection: String = "",     // 活动群【活动信息】段（同 presetModeTail）
): String = ... + "\n\n" + PRESET_MODE_PRIORITY +
    (if (activitySection.isBlank()) "" else "\n\n" + activitySection) +
    (if (locationSection.isBlank()) "" else "\n\n" + locationSection)
```
`buildPresetModeMessages`（WechatComms ≈:1139-1172）：把 `activitySection` 的计算（:1142）挪到 `if` 之前两分支共用，callTail 调用处补 `locationSection = chatLocationSection(data, chat), activitySection = activitySection`。

## 5. 测试（与实现同批提交）

| 测试文件 | 用例 |
|---|---|
| `WechatModuleTaskTest.kt` | `moduleWorldBookRoute`：含世界书的 kind × cfg.worldBook × strip 开关 → NONE / TEXT / ENGINE 全组合；VERDICT / BOOK_SCAN / STORY_BRANCH_SUMMARY 恒 NONE；`chatWorldBookRoute`：actWorld null / true / false × strip |
| `WechatPresetModeTest.kt` | `presetModeHeaderFloors`：story 楼层在 world 前、world 在 bg 前；`withHistoryHead = false` 无 `wxp-head`；全空返回空表 |
| `WechatVideoCallPromptTest.kt` | `presetModeCallTail` 带 location / activity 时两者在 `PRESET_MODE_PRIORITY` 之后、活动在前位置在后 |
| `WechatGreetingOpsTest.kt` | pending 申请 → 抑制句含「还没处理」；settled → 原句 |
| `WechatNearbyScanTest.kt` 或抽成可测纯函数 | 剥空条目被过滤 |

Comms 层组装函数（`presetModeRequest` / `collectModuleContext` 等）挂在宿主上没有单测，本批不补宿主级测试，靠上面的纯函数表驱动断言兜底。

全量 `:app:testDebugUnitTest`（环境变量见 §9）。已知 flaky：`CreationViewModelPersistenceTest` / `ChatSessionManagementTest`，单独重跑即过。

## 6. 提交拆分

1. `fix(wechat): 世界书统一 resolver——普通模块漏注 / 预设无视开关 / 活动群写反 / 扫描剥脚本`（§2 + 路由测试）
2. `feat(wechat): 预设模式补最近剧情与无历史群背景`（§3，含 i18n 删 key）
3. `fix(wechat): 陌生人通话档案 / 敲门原因 / 位置统一 + pending 好友申请抑制 + 预设通话补位置活动`（§4）

任务做完 → 测试过 → 直接 commit，只提交本任务的文件；push 要用户开口。

## 7. 批次 2 / 3 待办（口径已定，本批不做）

- **代发对齐**（口径 6）：`buildProxySendSystemPrompt`（WechatPromptKit ≈:1875）加 `activityInfoText` / `locationSection` 参数；`composeForMe`（WechatComms ≈:2198-2227）算 actCfg 并按它裁 worldBook / story / character、拼动态 / 我；`presetModeProxyTail`（≈:2543）加 `WECHAT_WORLD_LINE` 开头 + `activitySection`，`buildPresetModeComposeMessages`（≈:1235）传入。
- **页面口径**（3 / 4 / 5）：地图页加「增量只读 角色卡 / 世界书 / 正文 / 联系人」提示；`moduleTaskMaterials(FEED_INTERACTIONS)` 加 CHATS / FEED / ME 并确认 `WechatLocalFeedOps` ≈:436 的 `toText` keys 同步；活动群页（`WechatNearbyPage.kt` ≈:787 / 813）includeKeys 在 **UI 层**加 CHATS / FEED——**不要改** `moduleTaskMaterials(ACTIVITY_GROUP_OPENING)`（那会让开场请求真的去采材料），编辑器标注「只作用于活动群聊天回复」。
- **关键词扫描**：代发（≈:2201）/ 朋友圈 `runMomentsRequest`（≈:2530）/ 关系分析 `relationshipMaterial`（≈:3000）先算历史再传 `extraScanText`；预设图片规则（`buildPresetModeMessages` ≈:1138）传 `latestText`（漏 4）。
- **文案**：模块页各 hint 补「还受『剧情上下文 → 携带剧情上下文』总开关控制」（漏 1；`collectModuleContext` ≈:1900 `storyAllowed`）。
- **P2 单点**：关系分析 `groupChatsText` 时间窗无效（漏 3①）；朋友圈互动事实范围与联系人地点；NEARBY 槽宏改走 `greetingMacros`；`WechatNearbyKnock.myRecentActions` 加 `nowMillis`；偶遇【在场的人】补发起人（`WxFeedModule.participantsOf`）；分支页 branchContext 承诺接上或删；`WxModuleTask.context` 死字段；`WechatNearbyGenerator.Inputs.placeDigest` / `WechatGreetingOps.settingsJailbreakIfPresent` 死代码。
- **互动事实三档开关**（私聊 / 群聊 / 附近，默认全开，放注入量设置页）：按原设计执行，三处修正——档位跟**所在会话类型**走不跟模式走（代发在私聊 = 私聊档）；联系人通话随私聊 / 群聊档、陌生人通话 = 附近档；预设代发经 `presetModeRequest` 自动门控要写明。排在批次 1 之后（和 `presetModeRequest` 同一片代码，串行做）。

## 8. 禁动与注意

- **不动的设计**：附近普通模式不带正文 / 世界书；附近打招呼预设路径不补正文；朋友圈不走预设；活动群开场字段范围；分支不读微信世界书；预设模式下世界书关键词扫描读正文。
- `collectModuleContext` 回退缺口（§2.1）接受，不处理。
- 行号以符号搜索为准；`git status` 先看，工作区有别的会话未提交改动时只提交自己的文件；i18n 源是 `_i18n/*.tsv`，不要手改生成文件。

## 9. 环境

```bash
export JAVA_HOME=F:/ai/tellev/dev-env/jdk/jdk-17.0.13+11
export GRADLE_USER_HOME=F:/ai/tellev/dev-env/gradle-home
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=F:/ai/tellev/tmp"
./gradlew.bat :app:testDebugUnitTest
```

并行会话半成品卡编译时，从自己 HEAD 起 worktree 只拷自己的文件跑 `--tests`；Kotlin daemon 偶发 `Daemon compilation failed: null` 单独重跑。

## 10. 执行决策（执行会话现场拍板，按 §0 授权自行决定）

| # | 决策 | 理由 |
|---|---|---|
| 1 | §2.6 剥空条目同时作用于两个脏检查（`worldbookUnchanged` / `refreshWorldbookDirty`，WxNearbyModule）：视野指纹改用 `WechatNearbyScan.viewEntryIds(entries, stripScripts)`（与 `scanEntriesOf` 同口径），不是按 §2.6 原文的「确认没有别处按 views 全量算指纹」直接放行——两处脏检查**确实**按 `views[bookId]` 全量条目 id 算指纹（WxNearbyModule ≈:888 / :905），只改扫描侧会让纯脚本条目永远出现在脏检查指纹里、落档指纹里却没有 → 红点常亮、按钮常闪。剥离实现抽成 `WechatNearbyScan.scanEntriesOf` / `viewEntryIds` 两个纯函数（可单测）。 | 指纹两侧必须对同一批条目算；副作用（改去脚本开关 / 老档首次重扫提示「有变化」一次）已被 §0 / §2.6 接受 |
| 2 | commit 1（§2）里 `presetModeRequest` 的 `worldFloors` 暂留（世界书楼层回退路径仍要用），到 §3 改 `baseFloors` 时才删——三个 commit 各自要能独立编译，不能跨 commit 引用未提交的改动。 | §6 拆分要求 |
| 3 | §3.3 顺带把 `wxCommonContextInfoSections` 的默认参数 `storyCarried` 从 `!settings.presetMode` 改成 `true`：核实主代码只有聊天 / 通话两处调用不传它，且两处这次都改为显式传值（朋友圈处本就显式传 `includeStoryContext`），留着 `!presetMode` 默认值成了没有任何消费者的误导性兜底。 | 复核铁律：文案要对着组装代码；两处消费方都显式传值后默认值已无意义 |
| 4 | §4.3 抑制句按三种情形分文案：settled →「且有了结果」、pending →「、对方还没处理」、`promotedContactId != null`（转正 / 已是好友）→「且对方已是你的好友」——设计稿的两分支在转正情形会误说「对方还没处理」。 | 转正后 view 查不到（转正清 nearbyPersonId），只看 view 会落到错误分支 |
| 5 | `WechatPromptKit.PRESET_MODE_PRIORITY` 从 private 放宽到 internal：§5 要求通话尾注测试断言「location / activity 在优先级声明之后」，测试需要引用这个常量。 | 测试可见性；主代码无行为变化 |
| 6 | 测试 `WechatGreetingOpsTest` 的 `nearbyChat` fixture helper 补拷 `pendingFriendRequest`（此前漏了，pending 用例必须借它过）——生产写入走 `NearbyChatStore.put`（`toMeta()` 全量拷），fixture 是旧字段清单的化石。 | fixture 与生产映射对齐 |
| 7 | **复核修正（打包前自查出的真 bug）**：§4.1 补的 `knockReason = NearbyChatStore.view(data, chat.id)` 键用错了——`view` 按 personId 查，临时会话的 `chat.id` 在 id 撞车时是 `wxc-xxxx`（`NearbyChatStore.newChatId`），按 chat.id 查会落空、敲门原因静默丢失。改为新增 `WechatComms.nearbyKnockReason(data, chat)`，按 `chat.nearbyPersonId`（与 `temporaryPeer` 同键）查。复核还确认：`collectModuleContext` 全部调用方都传 `moduleTaskMaterials(kind)` 无缩小子集；`worldBooksForEngine` 三处调用全部已走 route；`activityInfoSection` 对非群聊返回空串，通话尾注传它不会污染私聊。 | knockReason 功能形同虚设；其余疑点核实无恙 |
