# 微信「地图 / 附近的人」三期设计（交互重构 / 扫描改造 / 朋友圈统一）

状态：**已实装（2026-12-23，提交 `3c7c7d0` / `99a071c`，交付 `tellev-1.7.1.16-8.apk` 待真机验证），实装纪事见 §11**。
前两期纪要：`WECHAT_MAP_NEARBY_DESIGN.md` §19（一期）、`WECHAT_NEARBY_V2_DESIGN.md` §14（二期）。
本文自包含，动手以本文为准；与二期冲突处本文覆盖。
> **历史设计快照**：材料表 / 默认值 / 范围规则的**现状**以 `docs/WECHAT_MODULE.md` §11.1 的接口范围表为准（2026-12-24 复核后多处已修订：联系人朋友圈材料已删、聊天记录默认关、心情刷新范围含转正联系人等）。本文只保留设计理由与决策过程。

来源：二期交付（tellev-1.7.1.16-7.apk）后用户实测反馈的对齐讨论。
核心取向（用户拍板）：**token 消耗永远靠后，用户体验排第一**；页面零自动刷新，一切由用户手动触发。

## 0. 已拍板

| # | 事项 | 结论 |
|---|---|---|
| 1 | 附近的人页 | 零自动刷新；两个按钮：「刷新随机陌生人」（含保留筛选）+「刷新世界书陌生人」（含变化闪烁）；下拉手势取消 |
| 2 | 刷新随机陌生人 | 必生成一批新的（换一批语义）；水位线概念作废 |
| 3 | 心情刷新 | 手动触发=强制重刷（忽略刷新段）；每次点击都真调 AI |
| 4 | 新人敲门 | 并入批量生成请求（`knocks` 字段），AI 按来意挑、上限 2、无打分门槛 |
| 5 | 刷新时序 | 有老人：心情刷新先（秒上屏）→ 生成后；空池：只发生成请求一次 |
| 6 | 世界书扫描 | 视野跟随微信世界书模式；「有效条目集合指纹」触发按钮闪烁；协议升级为「更新已有 + 新增新增」；档案 v2 固化，格式与随机生成统一 |
| 7 | 转正者 | 入口「发消息」；删除提示去通讯录；统计剔除；退出心情刷新与陌生人朋友圈追加 |
| 8 | 朋友圈页面 | 联系人/陌生人统一为一个页面（以附近的人版样式为准）；滑返手势；修顶栏遮挡；图角标简介按钮一致化 |
| 9 | 档案面板 | 删除 recentNotes 展示；隐藏层 + 敲门原因调试期全放开（不做加好友门槛） |
| 10 | 同城动态 | 下拉刷新（真实 AI、禁重复触发）；进 tab 本段没刷过自动刷一次（维持） |
| 11 | 地图 | 维持现状（进页只初始化地图，不碰陌生人） |

## 1. 附近的人页交互

### 1.1 进页行为

`WxNearbyModule.openNearby()` 精简为：

1. 数据整理（`normalizeWorldBookNames` 等，纯本地）
2. 计算世界书指纹（§3.2），与 `worldBookScans` 里记录比对 → 更新模块状态 `worldbookDirty: StateFlow<Boolean>`（只算不发请求）
3. **删除**：自动重扫、自动首批、自动心情刷新

空态（`data.nearbyPeople` 无本地人）：页面显示引导文案「点上方按钮生成附近的人」，两个按钮照常可点。

### 1.2 按钮①「刷新随机陌生人」

文案 i18n：`wx_nearby_refresh_random`（刷新随机陌生人）。

点击流程（与现有换一批确认层衔接）：

```
弹确认层（现有 nearbyRefreshCandidates 逻辑不变：排除世界书角色/用户创建/已转正/互动过/有标签）
  ├─ 空池（无任何本地陌生人）→ 不弹层，直接走生成（首次，见 1.4）
  └─ 有可刷名单 → 用户勾选（勾=刷掉）→ 确认
落库时序（§2.3）：
  ① 心情刷新请求（老人：心情/近况/敲门/朋友圈追加）→ 返回即落库上屏
  ② 批量生成请求（新人 + 内嵌敲门，§2.2）→ 返回后：删勾掉的人（连打招呼记录）
     → 自动打「保留」标签（未勾选且原本无互动无标签的）→ 新人落库 → 头像/配图后台生成
任一请求失败：失败步骤的改动不落盘（心情刷新失败则整轮中止报错；生成失败则已落的心情保留、
不删人不加人——沿用「先生成后删/失败不动」的口径，但顺序改为先刷心情后生成，
生成失败时已上屏的心情刷新保留是可接受的，删人发生在生成成功之后，规则不变）
```

与二期差异：按钮从「换一批」升级为「一次点全做」（原换一批只生成+删）；水位线概念作废。

### 1.3 按钮②「刷新世界书陌生人」

文案 i18n：`wx_nearby_refresh_worldbook`（刷新世界书陌生人）。点击 → 按 §3 协议扫描。
`worldbookDirty == true` 时按钮闪烁（无限呼吸透明度动画），点过之后（无论扫描结果如何）闪烁清除。

### 1.4 首次空池生成

只发**一次**生成请求：新人（含初始心情、朋友圈 4~6 条、内嵌敲门）一次全齐；不弹确认层。
生成中转圈；失败报错保持空态。

### 1.5 busy 态

两个按钮共用一个 busy 流（生成中均禁点）；下拉手势不存在于本页。

## 2. 刷新随机陌生人：协议与流程

### 2.1 心情刷新（老人）

沿用二期协议（`buildMoodRefreshPrompt`：place/post/knocks 字段 + 【我最近的动作】+ 敲门节）。
改动：手动触发时**忽略刷新段比对**（`stalePeople` 全量本地人，不只 moodSegment 过期者）。
转正者排除（§4）。

### 2.2 批量生成（新人）协议扩展

在二期 §10.5 协议之上追加两个点（其余原文不动）：

**① knocks 字段**（输出协议顶层追加，与心情刷新同格式）：

```
只输出 JSON：{"people":[{…}],"knocks":[{"name","reason","text"}]}
knocks：这批新人里会主动向用户（{{user}}）打招呼的人。按来意挑：sales / recruit / dating 的人
最可能、公众人物几乎不会；最多 2 人；reason 是真实动机（不直接说破），text 用她的说话习惯写。
```

- 落档复用心情刷新同一套纯函数（`applyKnockEvents` 泛化为按 name 匹配本批新人）：建 `WxGreetingChat`（首条消息=text）、`knockReason=reason`、`greetedMe=true`、`nearbyUnread` 计数、「TA 想认识你」置顶区生效（现有 UI 自动生效）
- 心情刷新里的老人敲门（3 分门槛 + `knockMaxPerSegment` 上限）不变

**② declare 可选字段**（moments 条目内追加，§5.5 简介按钮一致化）：

```
moments 条目对象追加可选字段 declare（这张配图的中文一句话图注，像发帖人写的；可空）
```

解析：`MomentDraft`/`WxMomentImage.declare` 落值，空则空。

**③ 提示词材料追加「同一地点已有谁」**（`buildBatchPrompt`）：

```
【同一地点已有谁】（新人不要扎堆：每个地点已有的人如下）
- 猫咖啡：林夏、小美
- （无人的地点不列）
```

「我现在在哪」段已有，不动。

### 2.3 串行与上屏

两个请求串行、**分步落库**：心情刷新先返回先上屏；生成后到再上屏新人。UI 一个转圈覆盖全程，
结束（或失败中止）才恢复按钮。生成中禁重复触发。

## 3. 世界书扫描改造

### 3.1 视野跟随微信世界书模式

- 全量注入（`worldBookAlwaysInject=true`）：视野 = 该书全部非空条目（现状）
- 触发模式（`=false`）：视野 = `WechatPromptKit.keyedWorldEntries(book.entries, excluded, extra, entrySearchText=正文扫描文本)` 命中的条目——与聊天请求 `buildWorldText` 同一套判定、同一份正文楼层、同一个 `worldInfoSettings.scanDepth`
- 微信侧手动勾选/排除条目（`worldBookExtraEntries`/`ExcludedEntries`）计入视野

### 3.2 指纹与闪烁

- `WxWorldBookScan` 加字段 `fingerprint: String = ""`（@Serializable 默认空，旧档兼容；R8 blanket keep 已覆盖）
- 指纹 = 该书视野条目 id 集合的稳定哈希（排序后 join + hash）；多本书各算各的，记在各书的 scan 里
- 进页比对：当前指纹 ≠ 已存指纹（或没扫过）→ `worldbookDirty=true` → 按钮②闪烁
- 正文缓慢增长导致的命中变化**不自动触发**（进页会重算，算出来变了也会闪——因为指纹是按当前正文算的；这正是期望行为：提示用户可刷，是否刷由用户决定）

### 3.3 协议：「更新已有 + 新增新增」

请求上下文（维持不变的部分）：条目清单（`entryId｜名字｜正文`，只送视野内条目）。
新增材料段：

```
【已有的世界书角色】（这些是从本书早期版本提取的角色，请按现在的条目内容更新他们的档案；
条目已删除或不再符合角色标准的，在 removed 里列出 id）
- entryId｜名字
【输出】只输出一个 JSON 对象：
{"characters":[{"entryId","name","profile":{…v2 全字段…},"avatarPrompt","gender","moments":[…4~6 条同批量生成协议…]}],
 "removed":["entryId"]}
```

（世界书角色以前不出朋友圈；三期统一为也带 4~6 条，展示一致。）

- 落档：按 `entryId` upsert——已存在的更新 `profile`/`avatarPrompt`/`gender`/`moments`（**保留**互动状态/心情/knockReason/tags/impressions 等运行时字段）；新增的建人；`removed` 里且在档的删除（连打招呼记录）
- **同名条目去重**：解析后先按 name 去重（保留首个 entryId），避免一人多条目建两个人
- **排除名单**：名字与用户昵称、正文角色卡名、现有联系人显示名相同的 → 丢弃不建（修「把 user 提取出来」bug）；提示词加一句「用户/主角的设定条目不是附近的人，不要选」

### 3.4 档案固化

- 世界书角色落完整 v2 结构化档案（`WxNearbyPerson.profile` 填满），`worldBookRef` 保留作关联但**不再实时读条目内容做 persona**——`personaText`/`profileText` 统一走结构化档案（与随机生成同一代码路径）
- 重扫时档案整体更新（见 3.3 upsert）
- 扫出的角色带 `avatarPrompt` → 走现有 `generateAvatarImage` 后台补头像（与批量生成同管线）

## 4. 转正者行为

1. 列表卡片 / 个人卡 / 长按菜单主入口：`promotedContactId != null` → 「发消息」直接开聊天窗（现有 `openChatFor`）；不显示「打招呼」
2. 长按「删除」→ 提示「已是好友，请到通讯录删除」（i18n `wx_nearby_delete_is_contact`），不执行删除；「拉黑」对转正者隐藏
3. 顶部性别统计与人数统计剔除转正者
4. `stalePeople` 排除 `promotedContactId != null`；心情刷新的 post 追加同样跳过转正者
5. 朋友圈入口跳统一页面读主流（§5.1），`person.moments` 转正后恒空（现有迁入逻辑保留）

## 5. 朋友圈

### 5.1 统一页面

以**附近的人版样式为准**重构 `WxPersonMomentsPage` 为唯一的朋友圈个人页：

- 参数：`personId`（陌生人，读 `person.moments`，`canLike=true`、`canComment=false`）或 `contactId`（联系人，读 `data.moments.filter{it.contactId}`，完整互动——点赞/评论/回复走现有主流 API）
- 承载：`WxSlideOver`（自带滑返手势，解决「只能点返回按钮」）；附近页两个入口（个人卡 + 长按菜单）与联系人资料页 cell 都开它；转正者入口数据源自动落主流
- 现有根层状态位（`WechatScreen` 的资料页朋友圈入口）指向此页面，不再有第二套页面

### 5.2 布局 bug

单条帖子时正文被顶栏遮住：内容列补顶栏高度 offset（与主朋友圈页同款 padding 处理）。

### 5.3 图角标简介按钮一致化（用户实测发现）

根因：右下角「简述」角标 `WxDeclareChip` 只在 `image.declare` 非空时显示（`WxKit.kt` `WxMediaSlot`）；
陌生人配图的 declare 恒空（生成协议原来没有 declare 字段）→ 角标不出现。

修法：
1. `WxDeclareChip` 显示条件放宽为 `declare.isNotBlank() || prompt.isNotBlank()`；简述板里 declare 空就只显示提示词段（现有板内结构已支持）
2. 生成协议补 `declare` 可选字段（§2.2 ②），AI 给了就落 `WxMomentImage.declare`，与主流图完全一致
3. 心情刷新追加的 post 同协议（post 对象同样可带 declare）

### 5.4 复核结论（无需改）

- 陌生人配图的重试已接通（`retryPersonMomentMedia`）、pending/error 状态共用 `MomentImageGrid` ✓
- 陌生人朋友圈与主流同结构（`WxMomentPost`/`WxMomentImage`）✓，只是存放位置不同

### 5.5 主朋友圈定位强提醒

`location` 在槽位提示词里是「可选」导致 AI 常不写；槽位文本用户已保存、改内置无效。
改在**请求组装处**追加一行（`WechatPromptKit` 组装朋友圈请求的规则尾部）：

```
动态请尽量带上 location 定位属性（多数动态都有定位），从「微信联系人」的常在地点或动态语境里选地名。
```

## 6. 档案面板

1. **删除 recentNotes（最近小动态）展示**（数据保留，心情刷新/敲门提示词仍用）；列表卡片的 statusText（此刻在干什么）保留不动
2. **调试放开**：隐藏层全部字段（真实职业/经济/爱好/感情/作息/阶层/来意/秘密）+ 敲门原因（`greetingChats.knockReason` 非空即显示，含未加好友）直接展示，不做加好友门槛。不做开关，调试期长期放开；将来要恢复分层时再加条件

## 7. 不改的（明确排除）

- 打招呼会话 / 加好友裁决 / AI 开场白的请求与上下文
- 地图协议与合并（全量/增量）、地图操作不触发陌生人刷新（现状满足）
- 数据结构（`WxMomentPost` 一套通用）
- 心情刷新既有协议（knocks/place/post 字段）
- 同城动态刷新协议

## 8. 提示词改动汇总（全部给出原文，别改写）

| # | 位置 | 改动 |
|---|---|---|
| 1 | 批量生成输出协议尾 | knocks 字段段（§2.2 ① 原文） |
| 2 | moments 条目 | declare 可选字段（§2.2 ② 原文） |
| 3 | 批量生成材料 | 【同一地点已有谁】段（§2.2 ③ 原文） |
| 4 | 扫描协议 | 【已有的世界书角色】段 + removed 输出 + 排除句（§3.3 原文） |
| 5 | 朋友圈请求组装尾 | 定位强提醒一行（§5.5 原文） |

## 9. i18n 预估新增 key（四语言，走 _i18n TSV + consolidate）

```
wx_nearby_refresh_random        刷新随机陌生人
wx_nearby_refresh_worldbook     刷新世界书陌生人
wx_nearby_empty_guide           点上方按钮，生成附近的人
wx_nearby_delete_is_contact     已是好友，请到通讯录删除
（沿用现有：确认层、保留标签、拉黑、档案字段等 key 二期已备）
```

## 10. 实施拆分与测试

```
A 交互骨架  openNearby 精简 + 两按钮 + busy 流 + 空态 + 闪烁（§1）
B 生成协议  knocks 内嵌 + declare + 同一地点已有谁 + 时序重排（§2）
C 扫描改造  视野/指纹/协议/固化/头像/去重/排除（§3）
D 转正者    入口/删除/统计/心情刷新排除（§4）
E 朋友圈    统一页面 + 顶栏遮挡 + 简介按钮 + 定位提醒（§5）
F 档案面板  删 recentNotes + 调试放开（§6）
G 收尾      i18n 四语言 + 全量单测 + 打包（模拟器验证用户自理）
```

单测（纯函数优先）：
- 扫描指纹：全量/触发模式视野、勾选变化算变化、同书稳定
- 扫描落档：upsert 保留运行时字段、removed 删除、同名去重、user/联系人重名丢弃
- 生成 knocks：按 name 落档、上限 2、空 knocks 不建会话
- 时序：生成失败不删人；心情刷新失败整轮中止
- 转正者：stalePeople/统计/确认层排除
- declare：解析落值、角标条件（UI 侧可断言构造字段）
- 现有测试同步改：`WechatNearbyScanTest`（协议）、`WechatNearbyGeneratorTest`（knocks/declare）、`WechatStrangerMomentsTest`（declare）、`WechatGreetingOpsTest`（stalePeople 排除转正者）

实施顺序 A→G；A 与 C/D/E/F 文件可并行（A 动 WxNearbyModule/WechatNearbyPage，C 动 Scan+落档，D 动页面/统计，E 动朋友圈，F 动档案面板——注意 A 与 D 都碰 WechatNearbyPage，让同一会话做或串行）。

## 11. 实装纪事（2026-12-23）

提交链（4312311/master）：`3c7c7d0` 功能 + 四语言文案，`99a071c` 单测。交付
`tellev-1.7.1.16-8.apk`（版本号未动；全量 `./gradlew test` 唯一失败为已知 flaky
`ChatSessionManagementTest`，单跑通过）。场景验证由用户自理。

落点：

- `WxNearbyModule`：`openNearby` 零请求（仅整理 + `worldbookDirty` 指纹比对）、`firstBatch`、
  `refreshRandom`（心情 force → 生成 → 成功才删/加）、`refreshWorldbooks`（finally 清闪烁）、
  `scanWorldBooks`（upsert + removed + 跨书同名去重 + 排除名单）。
- `WechatComms.worldBookView`：视野判定从 `buildWorldText` 抽出共享，扫描与聊天同源。
- `WechatNearbyScan`：`fingerprint`、更新+新增协议提示词、`ScanResult`（characters 带完整 Draft + removed）。
- `WechatNearbyGenerator`：`draftFromJson` 抽出（批量/扫描共用）、`buildBatchPrompt` 增加 occupants/knocks/declare、
  `stalePeople` 排除转正者、`applyMoodRefresh` 的 post 落 declare。
- `WxPersonMomentsPage`：personId / contactId 双模式；`WxSlideOver` 新增可选 `swipeBack`；
  `WechatMomentsPage.filterContactId` 删除；`WxMediaSlot` 角标条件 = declare 或 prompt 非空。
- i18n：`wx_nearby_refresh_random` / `wx_nearby_refresh_worldbook` / `wx_nearby_empty_guide` /
  `wx_nearby_delete_is_contact`，走 `_i18n/*.tsv` + `i18n_consolidate.py`。

实现取舍 / 边界：

1. 扫描排除名单对「挂 `worldBookRef` 的联系人」例外——否则世界书角色一转正，其条目每次扫描都被当重名丢掉，无法 upsert。
2. 同名去重从「本书内」扩到「跨书」：已有另一条目的世界书角色同名，不再建第二个。
3. 扫描改走 `runModuleTask(BOOK_SCAN)`（V2 §2.2 既有要求：扫描也跟随强力破限），原实现用 `runModuleGeneration`。
4. 新人敲门落档复用 `applyKnockEvents`、`maxPerSegment=2`：本段老人已敲的名额仍会扣减。
5. 档案面板不再实时读世界书条目兜底；旧档世界书角色（档案空）在点一次「刷新世界书陌生人」前显示「未知」。
6. §10 列出的时序类单测（生成失败不删人 / 心情失败整轮中止）未补：模块无既有测试宿主；纯函数（指纹、
   协议解析、knocks 绑定、declare、转正排除、同名/排除/removed）已覆盖。

遗留：真机场景验证；旧档世界书角色首次需手动重扫补 v2 档案；如真机反馈时序问题优先查 `refreshRandom` 串行段。
