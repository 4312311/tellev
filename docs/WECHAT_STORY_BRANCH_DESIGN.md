# 微信「剧情分支」设计（分支剧情窗口 + 结算式融入正文）

> 状态：**设计定稿（2026-12-26）**，待「开搞」。本文自包含，实施会话以它为准，不要重新设计。
> 复核：2026-12-26 对 §2 事实表逐条核对代码后修正（引用行号 / 字段归属 / 措辞），并补入评审发现的三条
> 实施注意：陌生人聊天记录取法（§4）、前缀不打各楼层标记（§3）、写回主线刷新路径（§5）。
> 起因：附近的人里的陌生人是 AI 随手生成的侧线玩法，和正文主线关系不大；跟陌生人聊出意思后，
> 想发生一段正式剧情，但既不想硬塞进主线、又想择机把它并回主线。
> 前序：`WECHAT_CONVERSATION_UNIFY_DESIGN.md`（一人一 id / 临时会话）、`WECHAT_MAP_NEARBY_DESIGN.md`、
> `WECHAT_NEARBY_V2_DESIGN.md`（档案 v2 / 转正）、`WECHAT_LOCATION_TIME_WRITEBACK_DESIGN.md`（回写管线先例）。
> 文中的文件行号是 2026-12-26 调研时的参考位置，动手前以符号名为准重新定位。

## 0. 白话总模型

正文 = 主线世界线（角色卡、预设、世界书、user 身份、正文时间线）。微信里的陌生人/联系人 = 另一层
短句气泡互动，陌生人是 AI 随手生成的，本来就没进过正文世界。于是「聊得有意思但没地方变成剧情」。

做法一句话：**在微信下挂一条「正文式的分支会话」**——世界、预设、世界书、身份都沿用主线，只有这个
角色和时间线是单独的；玩完可以丢弃，也可以在合适时机**结算**一次写回主线。

```
微信 ↔ 分支 ↔ 正文（三者关系）
 ├─ 微信私聊 / 陌生人会话（短句气泡）      ← 日常互动；可随时「开启剧情分支」
 ├─ 剧情分支 WxStoryBranch（正文式会话）    ← 本设计主体：独立窗口、真剧情描写、可 swipe / 重生成 / 流式
 │    ├─ 前缀 = 正文 0..锚点 楼层快照         ← 创建时复制冻结（A 全景快照）
 │    └─ 分支楼层（自己的 ChatMessage）        ← 用户驱动回合，套正文预设 + 世界书
 └─ 正文主线（唯一主线）                     ← 结算式融入：AI 总结 → 确认 → 主线末尾追加一条旁白楼
```

三个词先说清：

- **锚点**：分支从正文第几楼岔开。创建时把 `0..锚点` 整段复制进分支当前缀并冻结，之后主线怎么改、
  怎么推进都不影响分支。
- **分支临时条目**：把陌生人档案（快照）+ 该角色最近微信聊天记录（按天数/条数过滤后快照）渲染成
  一条**只在本分支生效**的世界书强制条目，不写进正文世界书、不改角色卡。
- **结算式融入**：不是把分支楼层搬进主线；先把分支压成一段主线能读的事件回顾（AI 总结、人可编辑），
  再往主线末尾追加一条**旁白楼**。分支继续写再合并时，只总结「上次已合并位置之后」的新楼层。

## 1. 拍板清单

| # | 事项 | 结论 |
|---|---|---|
| 1 | 分支存储 | 正文同构的 ST JSONL 会话（`ChatSession`/`ChatMessage`），`metadata` 打 `origin=wechat_branch` 标；**正文会话列表按标过滤隐藏**，另提供分支专用列表查询 |
| 2 | 上下文快照 | **A 全景快照**：创建时把正文 `0..锚点` 楼层 + 会话 header/metadata（含 variables、world_info、角色绑定）整段复制进分支前缀并冻结；主线之后的变化不影响分支；改锚点 = 重建分支。前缀边界由 `anchorIndex` 推导，不逐楼打 tellev 私有标记（会漏进 ST JSONL，见 §3） |
| 3 | 世界书 | **走正文那套激活逻辑**（全局未禁用书 + 角色绑定书 + 会话 `metadata["world_info"]`），再叠分支临时条目（陌生人档案快照 + 微信聊天记录）。微信「两模式世界书」入口不参与 |
| 4 | 微信聊天记录 | **要带**：按 `chatDays`（默认 3 天，按微信时钟 `nowMillis` 过滤）+ `chatLimit` 最近 N 条取**该角色那一个会话**（含陌生人临时会话；不能直接复用排除临时会话的 `moduleChatsText`，见 §4）；创建分支时截取并**冻结进临时条目**（与快照同口径）；新增「剧情分支」独立的模块上下文设置组（默认开，按模块拆开惯例） |
| 5 | 预设 | 复用**正文当前选中预设**（`GenerationRuntimeResolver` 同一套），不是微信强化破限模式的预设副本 |
| 6 | user 身份 | 用**微信「我」的身份**（它本来就是从正文复制过去的）作为 `PromptBuildRequest.persona`，不取正文全局 persona |
| 7 | 时间 | 用**正文时间线从锚点继续**，不用微信时钟 |
| 8 | 融入方式 | **不能直接搬楼层**；结算式：选范围 → AI 总结（独立总结调用，不走正文预设）→ 用户编辑确认 → 写回主线末尾**旁白楼** → `mergeRecord` 记账 |
| 9 | 增量合并 | 分支合并后还能继续写；再次合并只总结「上次 `mergedUpToFloor` 之后」的新楼层 |
| 10 | 写回载体 | 主线末尾追加一条 **ST 原生旁白楼**：`role=System` + `metadata.type="narrator"`，`metadata` 另记 `branchId` / 合并范围。可编辑、可删除（删掉即回滚）、ST 兼容 |
| 11 | 时间/地点回写 | **先不做**：旁白楼落在主线历史里，下一轮主线 AI 自己会读到并生成合适的衔接 |
| 12 | 微信侧角色记忆 | **先不做，记后续项**。若做走独立字段（见 §9），不写进档案本体、不碰 `relationships`（攻略分析不进提示词） |

## 2. 现状事实（实施前核对，代码为准）

| 事实 | 位置 |
|---|---|
| 正文生成入口 `ChatViewModel.sendMessage` → `ChatGenerationCoordinator.sendMessageWithRole`；组装 `PromptBuildRequest` → `ChatPromptBuilder.buildPromptWithSessionScope` → `DefaultPromptEngine.build` → `providerRegistry.require(...).streamGenerate`（流式） | `feature/chat/ChatViewModel.kt:948`、`ChatGenerationCoordinator.kt:99,310,360,380-398`、`ChatPromptBuilder.kt:94`、`core/prompt/PromptEngine.kt:50,134`、`PromptEngineModel.kt:47-68` |
| `ChatSession`（id/title/characterId/groupId/messages/metadata/rawHeader）与 `ChatMessage`（role/name/content/createdAtMillis/isHidden/swipeIndex/swipes/metadata/raw/variables…）；`MessageRole` 含 `System("system")`；**无**会话分支/树机制 | `core/model/CoreModels.kt:10-25,45-66,69-80` |
| 正文会话文件：ST JSONL（首行 header + 楼层），路径 `chats/<characterId>/<sessionId>.jsonl` 或 `group chats/<groupId>/<id>.jsonl`，无角色/群属入 `chats/_orphan` | `core/storage/StDirectoryLayout.kt:92-94`、`core/storage/repository/ChatRepository.kt:141-149` |
| 枚举会话 `ChatRepository.listChatSessionSummaries/listChatSessions/sessionFiles` 扫 `*.jsonl` 与一级子目录 `*.jsonl`，**没有**按目录/元数据隐藏的过滤逻辑（`_orphan` 只是落盘目标，列表照样读） | `core/storage/repository/ChatRepository.kt:56-101,504-513` |
| 旁白楼先例：`role=System` + `extra.type="narrator"`；`ChatJsonlCodec` 写时对 System 楼层自动补 `type=narrator`、读时据此判 System，`ChatTavernAdapter` 的 `/system` 同口径；`ChatSessionMutation` 只在删除比对时做同一归一（不是写入 API）；UI 不按对话高亮（`highlightDialogue=false`），正则 depth 计算跳过 System/Tool | `core/storage/codec/ChatJsonlCodec.kt:96-98,171`、`feature/chat/ChatTavernAdapter.kt:458-460,745`、`core/storage/ChatSessionMutation.kt:130-133`、`feature/chat/ChatBubble.kt:293,310,352`、`feature/chat/ChatMessageActions.kt:348-360` |
| ST JSONL 私有 metadata 剥离白名单只有 `tellev_regex_normal_versions`（其它 metadata 原样写进楼层 `extra`） | `core/storage/codec/ChatJsonlCodec.kt:257-261` |
| 正文预设/身份/世界书来源：preset 取全局选中预设的工作副本（按 provider 类别）；persona 取当前选中 persona；worldBooks = 全部未禁用书 + 角色绑定书 + 会话 `metadata["world_info"]` + 配角书（`ChatTavernStorage.activeWorldBooks(...) + supportingBooks`）；世界书设置进 metadata 在 `buildPromptMetadata`；激活由 `WorldInfoScanner.scan` 完成 | `core/provider/GenerationRuntimeResolver.kt:37-85`、`feature/chat/ChatGenerationCoordinator.kt:322`、`feature/chat/ChatTavernStorage.kt:14`、`feature/chat/ChatPromptBuilder.kt:43-60`、`PromptEngine.kt:199-219`、`WorldInfoScanner.kt:54,92` |
| 请求级临时材料先例：`ExtensionInjection(role=System, depth=0, key="tellev-core-memory")`；微信模块用请求级合成 `WorldBookEntry`（`WechatModuleHooks.storyArchiveEntries/forcedWorldEntries`） | `PromptEngine.kt:439-442`、`core/wechat/WechatModuleHooks.kt:20,35-77` |
| 微信「预设模式」管线：`WechatComms.buildPresetModeMessages/presetModeRequest` → `DefaultPromptEngine.build`，合成卡 `WechatPromptKit.presetModeCharacter`、微信自己的「我」`presetModePersona`（取 `data.userInfo`）、预设副本 `presetModePresetJson`、`metadata["continuousChatHistory"]=true`；聊天记录按 `presetModeFloors` 拆楼层；无流式（`stream=false` 只取 Completed） | `core/wechat/WechatComms.kt:1072,1295,1370-1393,1609`、`WechatPromptKit.kt:2314,2396,2428,2436,2483,2542`、`PromptEngine.kt:462` |
| 微信模块上下文设置：`WxModuleContextSettings` 是**开关 + 数值**（`character/worldBook/story/chats/contacts/nearby/feed/me` 布尔；`chats` 默认 **false**；`chatLimit=20`、`chatDays=3`、-1 不限、`feedLimit`、`injectChars`）；按任务分组（mapContext/nearbyContext/refreshContext/feedContext/activityGroupContext，`moduleContextSettings`）。`storyContextFloors=10`/`storyContextFilter`/`storyContextFilterTags` 是全局配置（`WechatSettings`）与会话镜像（`WechatSessionSettings`），**不在** `WxModuleContextSettings` 里。`moduleChatsText` 按 `chatDays × 24h`（微信时钟 `nowMillis`）过滤、`takeLast(chatLimit)`，且**只遍历 `mainChats`（明确排除陌生人临时会话）** | `core/wechat/WechatSettings.kt:109-137,121,228-230`、`core/wechat/WechatModels.kt:567,581-583`、`core/wechat/WechatModuleTask.kt:97-107`、`core/wechat/WechatComms.kt:1874-1900` |
| 微信取正文材料 `storyLines` 取最近 N 层**非 System** 楼层（`skip System`），走 `storyContextFilter` | `WechatPromptKit.kt:2667-2692,2791-2809` |
| 微信侧只认 `role == Character` 的楼层：`scanStoryTime` 的 AI 楼层、`timeTargetFloor` 回写落点、`mergeStory` 导入循环都过滤 Character | `core/wechat/WechatReplyAssembler.kt:908,951,632` |
| 微信身份/档案注入：`WechatGreetingOps.contactPersonaText` / `contactPromptLine`（统一 `WxNearbyProfile` 渲染）；`person.impressions` 只进陌生人打招呼/好友申请裁决（【你对用户的印象】）；`WxRelationship`（好感/纪念日）**不进任何提示词管道** | `WechatGreetingOps.kt:593-745,911-912,967-968`、`WechatRelationship.kt:14-16` |
| 微信数据：`WechatData`（`chats`/`nearbyPeople`/`contacts`/`nowMillis`/`storyTimeMillis`/`storyImports`…）整份存 `st-data/wechat/<sessionId>.json`；`WxNearbyPerson`（id/name/profile/impressions/promotedContactId/worldBookRef…）；转正 `promoteToContact` 不改 id、清 `nearbyPersonId` | `core/wechat/WechatModels.kt:145,254,567,581-583,731`、`core/wechat/WechatMapModels.kt:223-270,318-365`、`core/wechat/WechatStoryBridge.kt`、`core/wechat/WechatGreetingOps.kt:1108` |
| 正文回写先例：`ChatViewModel.rewriteFloorText` 只在「当前打开的正是该会话 + 非生成中」时写、且**只改 content/swipes 不新增楼层**（微信时间/位置回写用）；`WechatReplyAssembler.timeTargetFloor` 找最近 Character 楼层 | `feature/chat/ChatViewModel.kt:141-170`、`core/wechat/WechatReplyAssembler.kt:950`、`docs/WECHAT_LOCATION_TIME_WRITEBACK_DESIGN.md` |
| 正文记忆/摘要：`MemoryService` sidecar `memory/<sha256(sessionId)>.json`，EPISODIC 按批总结，结果**不写回楼层**，经 `metadata["tellevMemoryContext"]` 临时注入；`tellev_memory_mode` 在 header metadata 且被 `ChatRepository` 锁定（复制主线 header 会一起带走） | `core/memory/MemoryService.kt:60,185,209-210`、`core/memory/MemoryStore.kt:18-24`、`feature/chat/ChatGenerationCoordinator.kt:297,353,527,544`、`core/storage/repository/ChatRepository.kt:151-163` |
| 两边共用同一个 `ProviderRegistry`（主 provider / 微信自定义 API 由 `resolveProviderConfig` 选） | `TellevGraph.kt:72,115-121,317`、`core/wechat/WechatComms.kt:62,161-197` |

## 3. 数据模型

分支就是一条打了标的正文会话，元数据挂在 `ChatSession.metadata` 里（不再新建一套消息/存储模型）：

```
分支会话文件 chats/<characterId>/<branchId>.jsonl（复制主会话 header；群聊主线则 group chats/<groupId>/）
 ├─ metadata["tellev_origin"]                 ← "wechat_branch"（正文列表过滤掉的唯一依据）
 ├─ metadata["tellev_branch"]                 ← JsonObject，见下
 ├─ metadata["world_info"] / variables 等     ← 从主线快照复制（世界书选择 / MVU 变量连续）
 ├─ messages[0..anchor]                       ← 前缀快照：从主线复制冻结（边界由 anchorIndex 推导，不逐楼打标）
 └─ messages[anchor+1..]                      ← 分支自生楼层（用户/assistant 交替，支持 swipe/编辑/重生成）

metadata["tellev_branch"] ★分支元数据
 ├─ baseSessionId（锚定的正文会话 id）          ← 创建时记录
 ├─ anchorIndex（锚点楼层下标）                  ← 创建时选（默认主线最后一楼）
 ├─ baseAnchorFloorId（锚点原楼层 id，备查）      ← 便于人看
 ├─ protagonistKind（挂靠对象类型）             ← "contact" | "nearby"
 ├─ protagonistId（挂靠对象 id）                ← WxContact.id / WxNearbyPerson.id（一人一 id 体系，同一 id 空间）
 ├─ createdAtMillis（创建时的微信时钟）          ← 用于列表排序/快照口径
 ├─ mergedUpToFloor（已合并到分支第几楼，-1=未合并） ← 增量合并指针（分支 messages 下标）
 └─ mergeHistory（合并记录列表）                 ← 每次 { atMillis, fromFloor, toFloor, mainFloorId, summaryText }
```

要点：

- **前缀楼层只读**：UI 上显示为不可编辑（或折叠 + 「── 分支从这里开始」分隔线）；进 prompt 时
  和普通历史楼层一样对待。前缀边界直接由 `anchorIndex`（`messages[0..anchorIndex]`）推导。
- **不要给前缀楼层打 `metadata["tellev_branch_prefix"]` 之类私有标记**：`ChatJsonlCodec` 只剥离
  `tellev_regex_normal_versions` 一个键，其它 metadata 会原样写进 ST JSONL 的 `extra`
  （`ChatJsonlCodec.kt:257-261`），违反「tellev 私有标记不漏进 ST 文件」约定。会话级
  `tellev_branch` 放 header `chat_metadata`，有 `tellev_memory_mode` 先例、可接受。
- **分支创建即自包含**：主线后续改/删/前进都不影响分支；分支文件可独立导出/删除。
- **一人一 id**：`protagonistId` 直接是 `WxContact.id` 或 `WxNearbyPerson.id`；转正不改 id，分支
  挂靠不失效（陌生人转正后 `person.promotedContactId` 指向联系人，分支仍可按原 id 找到）。
- 分支创建时同时把陌生人档案快照进临时条目（不实时读附近档案/世界书条目，与 A 快照同口径）。

## 4. 请求组装（走正文管线）

```
prompt 来源对照（分支 vs 正文 vs 微信预设模式）
 ├─ session/messages  ← 分支会话（前缀快照 + 分支楼层），直接复用 ChatPromptBuilder/DefaultPromptEngine
 ├─ character        ← 主线的角色卡（复制自主线会话 header 的 characterId/groupId）或主线群配置
 ├─ preset           ← 正文当前选中预设（GenerationRuntimeResolver 同一套）
 ├─ persona          ← 微信「我」的身份文本（复制/取当前微信身份；不是正文全局 persona）
 ├─ worldBooks       ← 正文激活逻辑（未禁用书 + 角色绑定 + 会话 world_info）+ 分支临时条目（请求级合成 WorldBookEntry，恒激活）
 ├─ 时间             ← 正文时间线从锚点继续（不用微信时钟）
 └─ 生成             ← 正文流式生成 + 取消（复用 chat 的 streamGenerate，不走微信 stream=false）
```

- **分支临时条目内容**（一条或两条请求级强制条目，形如 `WechatModuleHooks.storyArchiveEntries`，
  恒激活 + `ignoreBudget=true`）：
  - 陌生人/联系人档案快照（`WxNearbyProfile` 渲染文本，含隐藏层授权口径按联系人规则）；
  - 该角色的微信聊天记录快照：**直接按 `protagonistId` 取那一个会话**——联系人取
    `chat.contactId == protagonistId` 的主会话；陌生人取 `chat.nearbyPersonId == protagonistId`
    的临时会话（在 `WechatData.chats` 里 / `NearbyChatStore` 视图）。**不要复用 `moduleChatsText`**：
    它只遍历 `mainChats`、明确排除陌生人临时会话（`WechatComms.kt:1883-1885`）。取到后按创建当时
    的 `chatDays`（默认 3，可调）+ `chatLimit` 截取并冻结，附时间范围标题（如「【与 xxx 的微信聊天
    记录 · 最近 3 天】」）。
- **分支上下文设置**：按「各模块上下文设置拆开独立控制」惯例新增一组（例如
  `branchContext: WxModuleContextSettings`），`chats` **默认开**（模块默认 `false`，分支按拍板 #4
  要带），可调聊天天数/条数/是否带入微信记录；世界书不在此组（走正文）。`storyContextFilter`
  只服务微信模块取正文，**不用于**过滤分支的前缀快照。
- **时间来源**：不额外注入当前时间，也不用微信时钟——前缀楼层里的 `<CurrentDateTime>` 标签 +
  正文预设/宏自然延续正文时间线。
- **总结调用**（融入时用）不走正文预设：新建一个模块任务（如 `STORY_BRANCH_SUMMARY`），复用
  微信 `runModuleTask` 那套 provider 选择（主 provider 或微信自定义）与提示词槽位机制，有自己的
  「剧情分支总结」槽位，输出契约见 §5。
- 分支记忆：复制主线 header 时 `tellev_memory_mode` 会跟着复制并锁定（`ChatRepository.kt:151-163`），
  分支会按主线记忆模式跑 `memoryService.processPending`（额外调用，sidecar 按分支 sessionId 独立）。
  默认沿用；有额外调用顾虑时可对 `origin=wechat_branch` 跳过 `processPending`（见 §10）。

## 5. 结算式融入正文

```
融入流程 ★一次结算（手动触发）
 ├─ ① 选范围            ← 默认从「上次已合并的下一楼」到分支最后一楼；可改终点
 ├─ ② AI 总结           ← 独立总结调用：输入该段分支楼层 + 简短人物/锚点背景
 ├─ ③ 用户确认/编辑      ← 展示总结稿，可改，确认才落盘
 ├─ ④ 写回主线           ← 主线会话末尾追加一条旁白楼（不改/不插中间）
 └─ ⑤ 分支记账           ← mergedUpToFloor += 本次终点；mergeHistory 追加记录
```

**为什么不能直接融**：

1. 正文是 ST JSONL 楼层流，插在锚点处会挤动后面所有楼层下标——微信回写用的楼层定位/`bodyHash`、
   swipe、记忆引用全部失效；只能**追加末尾**。
2. 分支原文太长、时间线错位；整段灌进主线会被预设当「当前场景」。压成事件回顾省 token、不改剧情流向。
3. 分支合并后还会继续写，必须按 `mergedUpToFloor` 做**增量总结**，否则第二次合并重复总结旧段。

**总结调用输入/输出**：

- 输入：`messages[mergedUpToFloor+1..toFloor]`（不含前缀快照），加一小段背景（角色名/身份、锚点时间地点）；
  超长时按预算截断或分段（先只取最近段 + 注明前情）。
- 输出契约（JSON，两个块）：
  - `points`：结构化要点——时间地点推进、发生的事件、关系/状态变化（陌生人态度、承诺、物品/秘密）、
    遗留线索；
  - `recap`：一段可直接落主线的中文回顾正文（简练、第三人称/叙述体，写进主线后下一轮 AI 能读懂）。
- 用户确认页同时展示/编辑这两块；确认后只把编辑后的 `recap`（可含要点标题）落盘。

**写回主线**：

- 在主线会话 `messages` 末尾追加一条**旁白楼**：
  `role=System`、`name="System"`、「`metadata`: `{"type":"narrator","tellev_branch_id":…,`
  `"tellev_branch_from":…, "tellev_branch_to":…}`」、`content` = 确认后的回顾文本（带一行
  「【分支剧情回顾 · xxx】」标题）。
- **写回路径 / 刷新**：`ChatViewModel.rewriteFloorText` 只在「当前打开的正是该会话 + 非生成中」时
  能写，而且只改 content、不新增楼层（`ChatViewModel.kt:141-170`）。合并发生在微信窗口，主线
  可能不在内存——需新增「向指定主线会话末尾追加楼层 + 若当前正打开则刷新 state + 重新落盘」的
  路径（走 `ChatSessionMutation`/仓库），防止返回正文时旧 state 把写回覆盖掉。
- 兼容性核对（已查代码，实施时保持）：`scanStoryTime` / `timeTargetFloor` 只认
  `role == Character`（`WechatReplyAssembler.kt:908,951`），`mergeStory` 只处理 Character 楼层
  （`:632`），`storyLines` 跳过 System（`WechatPromptKit.kt:2791-2809`）→ 旁白楼**不会**抢微信
  时间/位置回写目标、不会触发 STALE、不会被微信同步当剧情导入/撤回。UI 侧 `highlightDialogue=false`
  （`ChatBubble.kt:293`），正则 depth 计算跳过 System/Tool（`ChatMessageActions.kt:348-360`）。
- 下一轮主线生成自然把该楼层读进历史上下文（`PromptEngine.kt:262` 只过滤 `isHidden`，System
  楼层映射为 System 消息进请求；无需额外时间/地点回写）。

**回滚**：删除主线那条旁白楼 + 在分支页「撤销合并」重置 `mergedUpToFloor`（或直接重做一次合并）；
分支文件本身不动、不删。重做合并会重新生成总结。

**微信取正文材料的连带效果（注意）**：现 `storyLines` 取正文材料时**跳过 System 楼层**
（`WechatPromptKit.kt:2795`），所以合并后的旁白楼不会自动进微信模块（附近/心情/动态等）的材料。
如果要微信侧也「知道」，走 §9 的后续项，而不是改旁白楼角色。

## 6. 入口与界面

- **入口 1**：微信单聊/陌生人聊天页 `⋯` 菜单 → 「开启剧情分支」→ 创建页。
- **入口 2**：微信「我」页（或发现页）→「剧情分支」列表：按挂靠角色分组、未合并的在前，
  显示「角色名 · 创建时间 · 已合并到第 N 楼 / 未合并」；点击进分支窗口，长按删除。
- **入口 3（2026-12-28）**：私聊 / 临时会话 / 活动群的聊天窗顶部「创建分支提醒条」是**主推入口**
  （条右侧胶囊按钮「去创建」，`abe6d2d`）；有未合并分支时同位置换「分支进行中」横幅。
  附近卡片底部的「分支」按钮已删除（`b05a2a5`），活动卡上的「分支」pill 保留；附近列表的动作
  只在聊天窗里给，不在卡片上重复。
- **创建页**：
  - 选正文会话（默认当前打开的正文会话）；
  - 选锚点（默认主线最后一楼，可回退到任一楼；显示将带入的前缀楼层数）；
  - 带入材料预览：陌生人档案快照 + 该角色微信聊天记录条数（天数/条数可调，默认 3 天）；
  - 「创建并开始」。
- **分支窗口**：复用正文聊天页的 UI 组件（消息列表、气泡、swipe、编辑/删除、重生成、流式/停止），
  **不套微信气泡**；外包一层导航壳（返回微信），标题「剧情分支 · 角色名」+ 状态标签；顶部提供
  「融入正文」入口（有未合并楼层时可用）。
  - **注意路由接缝**：分支会话被正文列表过滤掉，窗口必须**按 sessionId 加载**（不能从正文会话
    列表进）；不要把分支设成正文的「当前会话」，返回正文/微信时不能串会话（独立路由 / 独立
    ViewModel，或给 ChatViewModel 加显式 sessionId 入口）。
- **前缀显示**：前缀楼显示为只读（不可编辑/删除），或折叠为一条「── 分支从这里开始（正文 N 楼）──」
  分隔线 + 可展开回看。
- **融入确认页**：总结稿编辑器 + 范围选择 + 「写入正文」/「取消」；完成后提示「已融入正文 · 第 N 楼」
  并可跳转正文对应位置。
- i18n：新增文案走四语言同步（`values`/`values-en`/`values-ja`/`values-ko`，`S.x` 走 `python tools/i18n_consolidate.py`）。

## 7. 实现阶段

| 阶段 | 内容 | 关键落点 |
|---|---|---|
| P1 存储与创建 | 分支会话模型/元数据（前缀不打楼标记）；`ChatRepository` 列表按 `origin=wechat_branch` 过滤 + 分支专用查询；创建流程（复制 header/metadata + `0..锚点` 前缀快照 + 临时条目快照：档案 + 按 protagonistId 取单一会话并过滤天数的微信记录）；分支列表 | `core/storage/repository/ChatRepository.kt`、`CoreModels.kt`、`core/wechat/*` 新分支类 |
| P2 请求与窗口 | 复用 `ChatPromptBuilder`/`DefaultPromptEngine` 组装（character/preset 继承主线，persona 取微信「我」，世界书走正文 + 临时条目，streamGenerate 流式/取消）；分支窗口按 sessionId 路由复用正文 UI；入口 1/2；前缀只读 | `feature/chat/ChatGenerationCoordinator.kt`/`ChatPromptBuilder.kt` 调用侧、`feature/chat/*` UI 复用、`feature/wechat/*` 入口 |
| P3 结算式融入 | `STORY_BRANCH_SUMMARY` 模块任务 + 提示词槽位；总结解析/确认页；向主线追加旁白楼（含刷新已打开主线会话的写回路径）；`mergeRecord`/增量/撤销 | `core/wechat/WechatComms.kt`（任务框架）、`core/wechat/WechatModuleTask.kt`、`ChatViewModel`/`ChatRepository` 写楼层 |
| P4 后续项（本设计不做） | 微信侧角色记忆；时间/地点回写；分支上再开分支 | 见 §9 |

## 8. 非目标

- 不复用微信预设模式管线（短句格式、无 swipe、不流式），不套微信气泡。
- 不用微信「两模式世界书」入口，不往正文世界书写条目。
- 不做自动合并、不做分支楼层直插主线中段。
- 不做时间/地点回写（先不做）、不做微信侧角色记忆（后续项）。
- 不合并 `WxContact`/`WxNearbyPerson`，不改转正/一人一 id 体系。

## 9. 后续项（先不做，记录方向）

- **微信侧角色记忆**：合并后让微信里这个人也知道分支经历。做法 = 新增独立字段（如「剧情记忆」，
  只追加不覆盖），在微信联系人请求里作为【和对方一起经历过】附加材料注入；**不**写进
  `WxNearbyProfile` 本体（`relationToMe` 生成约定只写稳定初始关系），**不**碰 `WxRelationship`
  （不进提示词）。联系人与转正者统一读。也可考虑升级合并旁白楼让微信 `storyLines` 可读。
- **时间/地点回写**：若将来要求分支结尾的时间地点影响主线，复用
  `WECHAT_LOCATION_TIME_WRITEBACK_DESIGN.md` 的已有通道（默认不勾）。
- **分支上再开分支**：暂不考虑；分支只从主线锚点岔开。

## 10. 待实施确认的小项

- 微信聊天记录快照口径：按文档默认**创建时冻结**（「过滤器 + 天数」在创建那一刻生效，与 A 快照一致）；
  若实施时想做成实时/手动刷新，先和用户确认。
- 陌生人档案快照：按 A 快照口径创建时冻结（默认）。
- 分支是否跳过正文记忆自动摘要（`MemoryService.processPending`，含 `tellev_memory_mode` 随 header
  复制的问题）以免额外调用与 sidecar 混淆。
- 分支列表放「我」页还是发现页（界面位置二选一）。
- 分支窗口路由方案：独立路由 / 独立 ViewModel，还是给 `ChatViewModel` 加显式 sessionId 入口
  （见 §6 路由接缝）。


## 11. 增补（2026-12-26 branch3：前端卡片渲染修复 / 群聊分支 / 后台状态与并行）

- **分支窗口正文消失**：预设 `markdownOnly` 显示正则把 `<summary>/<comment>/<options>` 转成 ```html
  前端卡片，`TavernHtmlPanel` 要求非空 `RuntimeToken` 才渲染；分支窗口改用合成稳定 token +
  `StoryBranchController.messageVariablesJson/messageContextJson` 只读快照（ChatBubble/StreamingBubble 同改）。
  前端卡片在分支内只读（`request` 回调 false），不接完整扩展宿主。
- **群聊分支**：`protagonistKind = "group"`、`protagonistId = WxChat.id`；群聊窗口 ⋯ 菜单入口；档案快照 =
  活动信息 + 群成员档案；聊天记录快照走 GROUP 媒体档；临时条目抬头「群聊档案 · 群名」。
- **后台状态**：`StoryBranchUiState.unread` + `activityKind()`（正在思考… / 正在流式传输 / 最新楼层已生成 /
  生成失败）；窗口可见性 `setWindowVisible` 控制未读；发现页入口红点 + 发现 tab 角标 + 分支列表行状态；
  各分支独立控制器，可并行发起/同时生成。
