# 微信「位置声明」二期设计（正文此刻已知名单 / 分支位置声明 / 分支落图规则 / 创建提醒）

状态：**设计定稿（2026-12-28），待「开搞」**。
来源：wip16（`2cf50b8` 正文/分支 `<location>` 实时落地图）交付后用户的复盘——正文一楼里江棠明明出场
（说了话、有动作、中途离场），末尾 `<location>` 块却只写了林芝夏和「我」，江棠位置没更新；顺带核出
分支请求根本没被教过 `<location>`。
前序：`WECHAT_MAP_NEARBY_DESIGN.md` §2（位置标签协议）、`WECHAT_LOCATION_TIME_WRITEBACK_DESIGN.md`
（M1 位置回写）、`WECHAT_STORY_BRANCH_DESIGN.md`（剧情分支）。
文中的行号是 2026-12-28 调查时的参考位置，动手前以符号名为准重新定位。

用户取向不变：体验排第一、token 靠后；方案说明按「页面上有什么变化」讲。

## 0. 已拍板（2026-12-28）

| # | 事项 | 结论 |
|---|---|---|
| 1 | 江棠漏行的根因 | **提示词问题**，app 侧「块里没写的人保持原位置」是对的。修提示词：正文尾部补「此刻已知」名单 + 措辞改「出场过就写、写正文结束时位置」 |
| 2 | 各请求位置枚举现状 | 私聊 / 临时聊天 / 群聊 / 活动群 / 陌生人通话的尾部都有「此刻已知」；**正文只有地名词典 + 「我在哪」，分支什么都没有**。本设计补齐正文与分支两处 |
| 3 | 分支时间 | **不独立**，仍用全局微信时间、不推进时钟。独立时钟要给被静音主角的会话单独一套 `nowMillis`，波及作息回落 / 刷新段 / 时间标签，收益低 |
| 4 | 分支位置落图 | **直接写全局地图**，不搞覆盖层。只认「主角（个人分支）/ 群成员（群聊分支）+ 我」的行，其他人的行丢弃（不落、不提示）；只扫锚点之后的自生楼层 |
| 5 | 正文冲回分支位置 | **不处理**。分支本就不该拿主线人物开；真用了就承受位置 / 时间混乱，创建页给明确提醒 |
| 6 | 创建提醒 | 创建分支页材料段之后、「创建并开始」之前一段说明文字，不弹窗、不加开关 |

## 1. 现状

### 1.1 各请求里的位置信息

| 请求 | 地点词典 | 「此刻已知」人物位置 | 代码位置 |
|---|---|---|---|
| 正文（主线） | 有 | **无**（只有「我此刻在：X」一行；联系人档案行只有住处 / 作息等静态属性，无当前位置） | `WechatLocationPrompt.storyTailSection`，由 `WechatStoryBridge.storyWorldBook` 拼进 `tailPrompt` |
| 分支剧情 | **无** | **无** | `StoryBranchController` 的 `GenerationRuntimeResolver` 没传 `extraActiveWorldBooks`，微信书及其 `tailPrompt` 不在分支请求里；`:701` 处 `tailPrompt` 取不到 |
| 联系人私聊 / 临时聊天 / 陌生人通话 | 有 | 对端 + 我 | `singleChatTailSection` |
| 群聊 / 动态创建的活动群 | 有 | 群成员 + 我 | `groupChatTailSection` |

### 1.2 正文提示词为什么漏人

`storyTailSection` 现行措辞：「这次回复里出场的人（说了话、有动作、被「我」见到或提起的联系人）和「我」各写一行，写 TA **此刻**所在的地点」。两个诱因：

- 块在回复末尾，模型按「此刻在场」理解，中途离场的人被筛掉；
- 尾部不给联系人名单，模型要从远在 ↓Char 的世界书大块里自己回忆谁算联系人。

### 1.3 分支落图现状（wip16）

`StoryBranchController` 打开 / 落盘 → `onStoryFloors(baseSessionId, messages)` → `WechatViewModel.onBranchStoryFloors` → `WechatComms.applyBranchStoryLocations` → `WechatLocationOps.applyStoryLocationsTracked(current, messages)`。问题：

- 扫的是**整个分支会话含前缀快照**（从正文复制来的旧楼）。刚建的新分支还没有自生声明时，结果 = 主线在锚点那一楼的状态 → 打开分支地图**倒退**；
- 分支 AI 没收到位置声明规则与词典，写不写 `<location>` 全靠模仿前缀楼层里的格式，换卡 / 预设可能一个块都没有；写了也容易乱起新名。

## 2. 正文尾部：「此刻已知」名单 + 措辞修正（拍板 #1 #2）

### 2.1 改动

`WechatLocationPrompt.storyTailSection` 签名改为接收 `WechatData`（调用方 `WechatStoryBridge.storyWorldBook` 已持有 `data`）：

- 规则段措辞改为：
  - 「这轮里**任何时段出场过**的人都要写——说了话、有动作、被「我」见到或提起，**包括中途离场 / 睡着的人**；地点写 TA 在这段正文**结束时**所在的地方。」
  - 「每次回复必带，一次都不能漏；没出场的人才不写。」（与时间标签提醒同级强度）
  - 「没换地点也要写：下面「此刻已知」里有 TA，就照抄那个地点；挪了才换成词典里的别的地点。」
- 新增「此刻已知」名单（与 `groupChatTailSection` 同一取法）：
  - 范围 = 未拉黑的正式联系人（`data.contacts` 过滤 `blocked`）+ 「我」；附近陌生人**不列**（正文规则只认联系人名单，陌生人位置由其模块管）。
  - 联系人位置走 `WechatRoutine.effectivePlace(data, contact, data.nowMillis)`（有档案读档案、无档案回落作息；远方只挂区域时写区域名）；「我」= `map.myPlace`，空则 `map.myFogRegion`。
  - 一人一行「X在「Y」」，未知写「X的位置未知」；名字用 `contactPromptName(contact)`，保证与解析端 `resolveWho` 的匹配口径一致。
  - 名单放在规则段之后、地点词典之前。
- 地点词典 `placeDictionary` 不动；`NEW_PLACE_RULE` 不动。

### 2.2 不改什么

- TIME_TAG 槽位默认文本不动（老用户固化了旧文本），仍走请求组装时追加。
- `WechatLocationOps` 解析端不动：块里没写的人 = 保持原位置。
- 私聊 / 群聊 / 通话三处尾部不动。

### 2.3 页面效果

正文模型每轮都能看到「谁算联系人、TA 现在在哪」，`<location>` 块漏行和名字对不上（「位置声明里没对上的名字」横幅）两类情况同步减少；地图上人物位置随正文更新更完整。

## 3. 分支请求：补位置声明尾部（拍板 #2 #4）

### 3.1 改动

`WechatLocationPrompt` 新增 `branchTailSection(data, meta, timeTag)`：

- 位置声明段（只教分支该写的范围）：
  - 个人分支：「每次回复最后必须带 `<location>` 块，块内只写两行：「{主角名}=地点」「我=地点」」。
  - 群聊分支：「块内写群成员里这轮出场 / 挪了地方的人，以及「我」」。
  - 「此刻已知」名单：个人分支 = 主角 + 我；群聊分支 = 群成员 + 我（取法同 `groupChatTailSection`）。
  - 接地点词典。
- 其后拼 `WechatStoryBridge.ANCIENT_TIME_NOTE` + `WechatPromptSlot.TIME_TAG` 文本（`wechatSettings().promptText(TIME_TAG)`，空则 `TIME_TAG_REMINDER`），时间标签仍是最后一句。分支楼层此前从未被要求写 `<CurrentDateTime>`，这里一并补上。

`StoryBranchController` 生成请求处（约 `:697-703`）：

```kotlin
tailPrompt = branchTail ?: result.tailPrompt,   // 原来是 books.firstNotNullOfOrNull { it.tailPrompt } ?: result.tailPrompt
tailContextPrompt = books.firstNotNullOfOrNull { it.tailContextPrompt },
```

`branchTail` 在请求组装前用 `wechatData()` / `wechatSettings()` + `promptMeta` 算出；`data.map == null` 或词典为空时只拼时间部分。**不**给分支的 resolver 接 `extraActiveWorldBooks`——微信聊天 / 朋友圈大块继续不进分支，隔离不变。

### 3.2 页面效果

分支里 AI 每轮都写 `<location>`（主角 + 我）和时间标签，不再看运气；新地名照旧进「规划新地点」列表。

## 4. 分支落图规则（拍板 #4）

### 4.1 改动

`WechatLocationOps` 新增带白名单的解析入口：

```kotlin
fun applyBranchLocationsTracked(
    data: WechatData,
    messages: List<ChatMessage>,          // 调用方传 branchFloorsAfterAnchor()
    allowedContactIds: Set<String>,       // 个人分支 = {主角联系人 id}；群聊分支 = memberIds 里的联系人 id
    allowedNearbyIds: Set<String>,        // 同上，附近的人 id
): StoryLocationResult
```

- 复用 `locationBlocks` / `parseSettings` / `resolveWho`，解析成功后按 `StoryWho` 过滤：`Me` 恒认；`Contact` 需 `id in allowedContactIds`；`Nearby` 需 `id in allowedNearbyIds`。不在名单内的行**直接跳过**：不落档、不建词典条目、不记 `unresolved`。
- 名字对不上任何人（`resolveWho` 返回 null）仍记 `unresolved`，每会话每名提示一次（抓主角名写错）。
- 落档逻辑与 `applyLocationTextTracked` 相同（联系人写 place 字段、有附近档案的写档案、「我」写 map.myPlace / myFogRegion、生地名 `planned=false` 追加 + `discoverDot`）。实现上把 `applyLocationTextTracked` 抽成接受 `(StorySetting) -> Boolean` 过滤器的内部函数，两处共用，不复制落档代码。

`StoryBranchController.applyStoryFloorsToMap`（约 `:327`）：`onStoryFloors(base, session)` 改传整个 session（或 `branchFloorsAfterAnchor()` + 白名单），白名单由 `meta` 推导：

- `WX_BRANCH_PROTAGONIST_CONTACT`：`allowedContactIds = {meta.protagonistId}`；
- `WX_BRANCH_PROTAGONIST_NEARBY`：`allowedNearbyIds = {meta.protagonistId}`；若已转正（`promotedContactId`）同时放行对应联系人 id；
- `WX_BRANCH_PROTAGONIST_GROUP`：群 `memberIds` 经 `data.groupMember` 解析，联系人进 `allowedContactIds`、附近的人进 `allowedNearbyIds`。

`WechatComms.applyBranchStoryLocations` / `WechatViewModel.onBranchStoryFloors` 签名跟着改；`WechatViewModel` 里「手机绑定的正文会话 ≠ 分支 baseSessionId 则不落」的守卫保留。

### 4.2 两处入口的行为

| 入口 | 行为 |
|---|---|
| 打开分支窗口（`load()`） | 只按自生楼层落图。刚建的分支没有自生声明 → 地图**不变**（不再倒退到锚点） |
| 生成 / 编辑 / 删除 / 合并 / 撤销后落盘（`persist()`） | 重扫自生楼层，后面的覆盖前面；主角 / 群成员 / 我更新到全局地图 |

关掉分支窗口不恢复主线位置；正文下一轮 `syncWithStory` 全量重扫会按正文最新声明覆盖——**这是接受的**（拍板 #5）。

### 4.3 页面效果

分支里主角搬家，地图和附近页立刻跟着动；分支里提到的其他人（既非主角也非群成员）不搬；刚开分支地图不再「回到过去」。

## 5. 创建分支页提醒（拍板 #5 #6）

`WxStoryBranchPages.kt` 创建页「带入材料」段之后、「创建并开始」按钮之前，加一段说明文字（`WxSectionTitle` 下方的普通文本行，样式沿用页内 hint 文案）。

新增 i18n key（`_i18n/wechat.tsv`，`python3 tools/i18n_consolidate.py` 生成四语言）：

| key | 简体 |
|---|---|
| `wx_branch_create_location_hint` | 分支是另一条剧情线，建议只给与主线当前剧情不相干的人（如附近陌生人）开。分支里的位置会直接更新到地图；若拿主线人物开支线，TA 的位置与时间可能与主线冲突，融入正文前请自行留意。 |

英 / 日 / 韩按同义翻译，页内位置与段落数四语言一致。

## 6. 测试

`WechatLocationOpsTest` 新增 / 调整：

- 个人分支：主角行 + 我 落档；同块里另一联系人的行不落、不进 `unresolved`；
- 主角名写错 → 进 `unresolvedNames`；
- 群聊分支：群成员（联系人与附近人各一）落档，非成员 D 丢弃；
- 只传自生楼层时前缀里的旧声明不被重扫（空自生楼层 → 返回原 data）；
- 已转正的附近主角（`promotedContactId`）写档案不写联系人 place 字段。

`WechatLocationPrompt` 相关测试（如有）补：正文尾部含「此刻已知」每个未拉黑联系人一行、拉黑的不出；分支尾部个人 / 群聊两种文本与时间标签顺序。

`StoryBranchController` 无 JVM 单测（Compose / 数据层重），模拟器验：开分支 → 发一轮 → 地图主角位置变化；关闭窗口地图保持；新建分支未生成时打开地图不变。

## 7. 提交拆分

1. `feat(wechat): 正文位置声明补「此刻已知」名单 + 出场即写措辞`（§2）
2. `feat(wechat): 分支请求补位置声明尾部 + 分支落图只认主角/群成员/我 + 创建页提醒`（§3-§5，含 i18n）

## 8. 明确不做

- 分支独立时钟（拍板 #3）。
- 分支位置覆盖层 / 关窗口恢复主线位置（被拍板 #4 否决）。
- 分支位置回写正文楼层（`mergeFloorLocationBlock`，被拍板 #5 否决）。
- 私聊 / 群聊 / 通话尾部的位置段改动。
- 附近陌生人进正文「此刻已知」名单。
