# 微信会话统一（正式聊天 / 陌生人）详细设计

状态：**已实装（阶段 0-5 全部完毕，2026-12-24 收口）**。本文自包含，动手以本文为准。
修订二（2026-12-23）：确立身份不变式——一人一 id、`chat.contactId` 恒为对端 id、转正不改 id；`nearbyPersonId` 作显式临时状态位；不合并 `WxContact` / `WxNearbyPerson`；assembler 对端注入缩为名字注入；目标「同一功能只在一处维护」，阶段 3 为必做。

实装进度（2026-12-24）：
- 阶段 0 ✅：`ChatPeer` / `PeerVoiceSettings` / status、assembler 名字注入（`peerName`）、语音气泡改吃 `PeerVoiceSettings?`、头像 / `chatDisplayName` 走 peer。
- 阶段 1 ✅：`chats` 统一（`nearbyPersonId` + `nearbyMeta` 含 `readMessageCount`）、`NearbyChatStore`（视图 ↔ chats）、`mainChats` / `storyChats` / `mediaChats`、转正保 id（含世界书自动关联路径）、旧档解码、全部 `greetingChats` 读写已收口。
- 阶段 2 ✅（务实版）：陌生人复用宿主的忙态 / 计时 / 停止 / Job；行解析改走 `messagesFromLines`（注入 `person.name`）；媒体档位在框架文本 / 解析 / 生图三处同源；语音 / 视频行按档位收。（原遗留的编排函数两处问题已由阶段 5 B1/B2 收口。）
- 阶段 3 ✅（务实版）：陌生人窗口改为实例化同一套 `WechatChatWindow`，差异全部走 `ChatExtras`（subtitle / topActions / aboveInput / emptyState / sendText / sendVoice / autoReply / contactFeatures / inputEnabled）；`WxGreetingWindow` 只剩外壳 + 对话层。未做（用户 2026-12-24 拍板暂缓，记入 `docs/AI_TASKS.md` §8）：把 2278 行窗口拆成独立文件（纯重构，无行为影响）。
- 阶段 4 ✅：删除 `WechatData.greetingChats`（旧 key 静默忽略）、`WxGreetingBubbles.kt`、`promotionContactId`；`WxGreetingChat` 降级为不落盘的运行时视图；模块文档同步。
- 阶段 5 ✅（收口，§17；2026-12-24 实装）：A 历史统一走 `formatHistory`（`bc27d56`）、B1 抽 `ChatRoundStrategy` + `runRound` 骨架（`24e65ff`）、B2 临时会话并入统一编排 `replyToNearbyChat`、删 `runGreetingRound` / `runPresetGreeting`（`4b98bfa`）、C 死代码清理（`d871599`，含「AI 开场白」整体移除与 i18n 词条下线）。手工回归路径（§17.6）待模拟器 / 真机验证。
关联纪要：`WECHAT_MAP_NEARBY_DESIGN.md`、`WECHAT_NEARBY_V2_DESIGN.md`、`WECHAT_NEARBY_V3_DESIGN.md`、`WECHAT_VIDEO_CALL_DESIGN.md`。
涉及代码：`core/wechat/*`、`feature/wechat/*`，约 6 处核心文件族（见 §16 落点索引）。

## 0. 已拍板

| # | 事项 | 结论 |
|---|---|---|
| 1 | 维护模型 | **前端一套**：共享窗口外壳 / 消息列表 / 气泡 / 输入栏，差异用能力位表达 |
| 2 | 数据模型 | 陌生人会话并入 `chats`；`greetingChats` 最终删除 |
| 3 | 旧数据 | **不写迁移器、不导入旧打招呼记录**；旧 JSON 解码不报错即可 |
| 4 | 提示词 | **不合并**：联系人 / 陌生人两个策略，保留现有纯函数与测试 |
| 5 | 媒体（图片/视频） | 与正式聊天同逻辑：由提示词设置 SINGLE 槽档位决定；不支持的类型降级成说明文字 |
| 6 | 语音兜底 | 共享语音气泡：无音色时点击展开文字（正式聊天现有行为）；本期不给陌生人配默认音色 |
| 7 | 差异语义 | 可见性 / 正文路由 / 自动回复 / 加好友 / 结束 / 敲门写成显式能力位，不靠"数据恰好在另一个列表" |
| 8 | 数据损失 | 旧档里的陌生人聊天消息记录会被丢弃（用户确认可接受） |
| 9 | 对端抽象 | `ChatPeer` 只放身份（id / 名字 / 性别 / 音色 / status）；人设与头像由策略 / UI 解析（世界书档案是异步读）。`status` 由 `chat.nearbyPersonId` 是否为空推导 |
| 10 | 存储适配 | `WechatGreetingOps` 的解析 / 裁决 / 评分保留；会话读写收口到 `WxChat` 适配层，不再直接读写 `greetingChats` |
| 11 | 行解析对端 | 单聊只需要注入**名字**：`chat.contactId` 恒为对端 id（陌生人=person.id），assembler 成员名册补 `person.name` 即可；发送人 / 反转归属 / 引用名 / 动作目标随之正确，不做全仓 peer 替换 |
| 12 | 身份模型 | 一人一 id：联系人 = `contact.id`，陌生人 = `person.id`（`wxn-…`），同一 id 空间；**转正不改 id**、不搬消息 |
| 13 | 临时状态 | `chat.nearbyPersonId` 非空 = 临时会话（显式状态位 + 档案链接）；转正后清空，反查走 `person.promotedContactId` |
| 14 | 实体类 | **不合并** `WxContact` 与 `WxNearbyPerson`（专属字段不同：TTS / 备注 / 人设 vs 心情 / 印象 / 标签 / 朋友圈）；存储仍是 `contacts` / `nearbyPeople` 两列表 |
| 15 | 维护点 | 用户目标：聊天体验统一、同一功能只在一处维护 → 阶段 3（共享窗口）为必做，不允许把「两个窗口共用几个组件」当终态 |

## 1. 背景

正式聊天（`WechatChatWindow` + `WxChat` + `runChatRound`）与陌生人打招呼（`WxGreetingWindow` + `WxGreetingChat` + `runModuleGeneration`）是两套数据、两套窗口、两套编排。打招呼是后加的三期功能，只复制了输入栏与气泡配色，没有跟上正式聊天后来加入的通用能力：

- 语音键是活按钮死功能：`WxInputBar` 永远画语音键（`WxKit.kt:1570-1577`），打招呼传 `onVoiceTap = {}`（`WxGreetingWindow.kt:139`）。
- 没有"对方正在输入 / 已等待 N 秒 / 停止"：正式聊天有 `_busyChats` 锚点与 `replyJobs`（`WechatViewModel.kt:216-232`、`:1080-1090`），打招呼只有一个 `_busy: Boolean` 且协程 Job 没存（`WxGreetingModule.kt:33-34`、`:73`）。
- 页面观感差距来自通用 chrome 缺失（时间分组、typing 行、耗时条、窗口内报错、图片/视频气泡），不是产品上刻意精简。

结论：聊天对象、生命周期、可见性确实有差异，但**界面与编排不该有两套**。本设计把差异收敛到三个策略位，其余全部共享。

## 2. 目标与非目标

### 2.1 目标

1. 一个会话容器（`WxChat`）、一个窗口实现、一套忙碌/计时/停止、一套行解析、一套气泡。
2. 陌生人会话获得正式聊天的全部**适用**能力：语音输入、语音气泡兜底、typing/耗时/停止、图片/视频（按档位）、emoji、编辑/删除（能力位）、AI 引用（补规则后）、AI 代发（能力位）。
3. 转正不再搬消息：同一条会话原地从"陌生人"变成"联系人"。
4. 删除 `WxGreetingWindow`、`WxGreetingBubbles`、`WxGreetingChat` 与 `greetingChats`，减少双份维护。

### 2.2 非目标

- 不合并两套提示词模板；现有 `WechatGreetingOps` 的解析 / 裁决 / 评分纯函数保留为陌生人策略；会话存取改为 `WxChat` 适配层（见 §3.4）。
- 不让陌生人进主会话列表、未读总数、全局横幅、正文 `<wechat>` 路由。
- 不开放红包 / 转账 / 视频通话 / 群聊给陌生人（能力位默认关闭，以后要开只需改一处）。
- 本期不做"陌生人默认音色"；`ChatPeer.voice`（`PeerVoiceSettings?`）留空即可，未来按角色风格映射时只补数据来源。
- 不改附近页的生成 / 心情刷新 / 世界书扫描请求。
- 不对旧档做数据迁移或兼容层。

## 3. 目标架构

### 3.1 会话容器

```
WxChat ★统一会话（正式 / 陌生人同一容器）
 ├─ id（会话 id）                    ← 单聊通常=对端 id（联系人原来就如此；陌生人=personId）；老档可能保留旧 id
 ├─ type（会话类型）                 ← single / group；群聊仍只属于联系人
 ├─ contactId（对端身份 id）         ← 恒为对端 id：联系人=contact.id；陌生人=person.id（同一 id 空间，转正不改）
 ├─ nearbyPersonId（临时状态位）      ← 非空 = 陌生人临时会话 + 附近档案链接；转正清空（新增）
 ├─ nearbyMeta（陌生人附加状态）      ← ended / lastActiveSegment / knockReason / knockSeen / readMessageCount（新增）
 ├─ unread（未读数）                  ← 仅正式会话计入主列表与横幅
 ├─ pinned（置顶）                    ← 仅正式
 └─ messages（消息列表）              ← 两边本来就用同一个 WxMessage，零改造
```

`peerKind(chat)` 是派生值，不落盘：

- `nearbyPersonId` 非空 → `NEARBY`（无论 contactId 是否可解析）
- 否则 `contactId` 非空 → `CONTACT`
- 否则视为损坏会话，按联系人处理并报错（不崩）。

临时状态显式落在 `nearbyPersonId`，**不看「`data.contact` 查不到」推断**；转正清空它，档案反查走 `person.promotedContactId`（`nearbyPeople` 里该 person 仍保留，转正后 `promotedContactId` = 自己的 id）。

`peerOf(chat)` **只适用于单聊**；群聊没有单一对端，仍走 `chatMembers` + 多联系人解析（`WechatPromptKit.chatMembers`），能力位按"联系人 + 群"推导。改 `buildChatSystemPrompt` 群分支时以现有成员逻辑为准。

转正时 **chat id 与 contactId 都不变**（联系人新建时直接沿用 `person.id`，见 §4.4），只清空 `nearbyPersonId`；`openSingleChat` 按 `contactId` 找已有会话（`WechatViewModel.kt:967`）自然命中，不搬消息、不改写 senderId。

### 3.2 对端解析

```
ChatPeer（对端身份视图，只做纯解析，不碰 IO / UI 资源）
 ├─ id（对端 id）                    ← chat.contactId（联系人=contact.id / 陌生人=person.id）
 ├─ name（显示名）                   ← displayName() 或 person.name
 ├─ gender（性别徽章）               ← contact.gender 或 person.gender
 ├─ promptName（提示词里的名字）      ← contactPromptName / person.name
 ├─ voice（音色配置，可空）           ← PeerVoiceSettings（ttsVoice / ttsCfg / ttsTimesteps / ttsEmotion / autoGenerate / autoPlay）；陌生人 null
 └─ status（对端状态）               ← FORMAL / TEMPORARY，由 chat.nearbyPersonId 是否为空推导，决定能力位

放在别处的两个解析（不进 ChatPeer）：
 ├─ personaText（提示词人设）         ← 联系人 contactPersonaText；陌生人由 Strategy 的 profileTextOf 解析（世界书来源要异步读 dataStore）
 └─ avatar（头像资源）                ← UI 层按 peer 类型取：联系人 WxContactAvatar / 附近人 rememberNearbyAvatarFile
```

统一入口：`WechatData.peerOf(chat): ChatPeer`。因为 `chat.contactId` 恒为对端 id，**不需要全仓把 `contact(chat.contactId)` 替换成 `peerOf(chat)`**：纯 id 读取天然正确；只有「显示名 / 头像 / 音色 / 提示词名 / 状态」这类需要区分来源的位置才走 peer（清单见 §11 阶段 0）。群聊不走 `peerOf`（见 §3.1）。

### 3.3 能力位

```
ChatCapabilities（由 peerKind + chat.type + 设置推导，不落盘）
 ├─ replyPolicy（回复触发）          ← CONTACT=manual；NEARBY=auto（发送即回）
 ├─ listed（主列表可见）             ← CONTACT=true；NEARBY=false
 ├─ storyRoutable（正文可路由）      ← CONTACT=true；NEARBY=false
 ├─ unreadPolicy（未读归属）         ← CONTACT=MAIN；NEARBY=NONE（敲门走 nearbyUnread）
 ├─ mediaTier（媒体档位）            ← settings.slotTier(chatPromptSlot(chat))，两边同源
 ├─ voiceCompose（我发语音）         ← 两边 true
 ├─ voicePlayback（对方语音出声）    ← peer.voice != null
 ├─ redPacket / transfer（红包/转账）← CONTACT 单人 true；其余 false
 ├─ videoCall（视频通话）            ← CONTACT 单人 + 档位支持
 ├─ aiCompose（AI 代发）             ← CONTACT true；NEARBY 默认 false（可开）
 ├─ regenerate（重新生成）           ← 两边 true（接近"再生成一轮"）
 ├─ edit / delete / multiSelect（用户侧动作）← 两边 true（按能力位可关）
 ├─ quote（AI 输出 [引用]）          ← CONTACT true；NEARBY 默认 false（提示词未教 [引用]，补规则后可开）
 ├─ addFriend / endable（加好友/结束）← NEARBY true
 └─ mediaLibraryVisible（进聊天媒体库）← CONTACT true；NEARBY 默认 true；媒体库要按 peer 取名
```

原则：**能力白名单**。解析、落库、UI 三处都看同一张表；模型写了未开放类型，按正式聊天的降级规则处理（见 §7.3），不是"藏按钮"。

### 3.4 策略

```
ConversationStrategy（只允许在这里分支）
 ├─ ContactConversationStrategy
 │   ├─ latestMessages → latestPrivateUserMessages
 │   ├─ buildNormal   → buildChatPrompt（JAILBREAK + SINGLE/GROUP + 世界/剧情 + 人设）
 │   ├─ buildPreset   → buildPresetModeMessages
 │   └─ applyReply    → appendReply（全类型 + 动作 + 媒体）
 └─ NearbyConversationStrategy
     ├─ latestMessages → latestPrivateUserMessages（同一口径）
     ├─ buildNormal   → buildGreetingPrompt（SINGLE 槽 + 陌生人框架）
     ├─ buildPreset   → buildPresetModeGreetingMessages
     └─ applyReply    → 先剥结构化行，再 messagesFromLines（能力过滤），最后 applyGreetingTurn
```

策略对象由 `chat` 推导；编排外壳 `runChatRound(chat, strategy)` 只有一份。

两条硬约束：

1. **存储适配**：`WechatGreetingOps` 的解析 / 裁决 / 评分函数不动；读写会话的部分改为 `NearbyChatStore`（读：`WxChat` + `nearbyMeta` → 打招呼视图；写：视图 → 回写 `chats`）。阶段 1 必须**读写一起切**，不能只切读（否则旧窗口查不到会话）。
2. **对端名字注入**：`messagesFromLines` / `actionsFromLines` 的成员名册走 `chatMembers(chat) → data.contact(id)`；陌生人的 id 不在 contacts 里——id 本身不会错（`chat.contactId` 就是 person.id），但**名字会空**：`:81` 兜底 `contactId to ""`、`:108` 反转归属取不到 displayName、`:391` 领取红包名字退化成负载文本。给这两个函数加 peer 名字注入口（调用方传 `person.name`），并保证落库的 AI 行戳上 `senderName`；`formatHistory` / 引用 / 动作名随之正确。**不做全仓 peer 替换**。见 `WechatReplyAssembler.kt:56/81/108/221-223/391-407`。

### 3.5 界面

```
ConversationScaffold（外壳：顶栏 + 列表 + notice + 输入栏）
 ├─ ChatTopBar（标题、副标题/状态行、actions slot）
 ├─ ChatMessageList（时间分组、逐条揭示、typing 行、多选态）
 ├─ ChatBubble（按消息类型 + 能力位渲染：text/voice/image/video/quote/…）
 ├─ ChatNotice（待回复 / 正在输入 Ns / 停止 / 定格耗时 / 窗口内报错）
 ├─ ChatInput（WxInputBar：emoji、语音、plus 面板，已是共享组件）
 └─ slots：topActions / aboveInput（备注行、开场白 chips）/ emptyState
```

联系人窗口与陌生人窗口都实例化同一个 `ConversationScaffold`，只换能力位与 slots。

## 4. 数据模型与兼容

### 4.1 字段变更

`WxChat` 新增：

- `nearbyPersonId: String = ""`
- `nearbyMeta: WxNearbyChatMeta? = null`

`WxNearbyChatMeta`（新 `@Serializable`，字段全部带默认值）：

```
WxNearbyChatMeta（陌生人会话状态）
 ├─ ended（对方已结束）              ← 默认 false；[结束] 行落库
 ├─ lastActiveSegment（最后活动刷新段）← 默认 ""；敲门资格判断
 ├─ knockReason（敲门原因）           ← 默认 ""；个人卡展示 / 提示词
 ├─ knockSeen（敲门徽章已读）         ← 默认 **true**（老档不追溯亮徽章，同 WxGreetingChat）
 └─ readMessageCount（已读游标）      ← 默认 -1（旧档视为全部已读，不追溯亮角标）；新会话从 0 起算，打开 / 自己发消息置为当前条数
```

`readMessageCount` 是「回复」按钮数字角标的真相，旧设计漏搬；它随会话一起进 `nearbyMeta`，不要留在 `WxNearbyPerson` 上（一个人可能长期没有会话，但游标属于会话）。

`WxGreetingChat` 与 `WechatData.greetingChats` 在最终状态删除（阶段 IV）。新增 `@Serializable` 类要确认 `proguard-rules.pro` 的 keep 规则覆盖，否则 release 构建的 `serializer()` 会被剥离并运行时崩溃。

### 4.2 旧档处理（不迁移）

- `WechatStore` 的 Json 已开 `ignoreUnknownKeys = true`（`WechatStore.kt:28-32`）。
- 删除 `greetingChats` 后，旧 JSON 的该 key 被静默忽略；不抛异常。
- 阶段 1–3 字段仍保留在模型里，旧数据只是**不再被读写**；`encodeDefaults = true` 会把它原样写回。阶段 4 删字段后的第一次写盘，key 才真正消失、旧打招呼消息记录丢弃（已拍板）。
- `nearbyPeople` 保留：档案、心情、印象、标签、被拒计数、`greetedMe` 等字段照旧。转正后 `promotedContactId` 指向**自己**的 id（id 不变）→ 联系人 ↔ 档案反查稳定，不依赖「名字即 id」。
- 旧档里"有敲门标记但没有会话记录"的人：默认按现状显示，点开即新的空会话；如要清理，在解码时把孤儿 `greetedMe` 复位——这是清理，不是迁移（待定，见 §15）。

### 4.3 解码验收

保留一个 fixture（含 `greetingChats` 的旧 JSON），断言：

1. `decode` 成功，其余字段（contact/chats/moments/nearbyPeople）完好；
2. `encode` 成功；**阶段 4 之后**断言输出不再包含 `greetingChats`（阶段 1–3 允许原样写回）；
3. 不依赖迁移器、不修改 schema 版本号。

### 4.4 转正

`promoteToContact` 改为：

1. 找到该 person 的 nearby chat（`nearbyPersonId == person.id`）；
2. 建联系人，**id 直接用 `person.id`**（不再走 `promotionContactId` / `aiContactId` 名字规则；`aiContactId` 保留给正文生成的 AI 联系人），`persona` 用完整档案，`nearbySource` 记来源；
3. chat 的 `contactId` **本来就是** `person.id`，不动；清空 `nearbyPersonId`；`nearbyMeta` 清空，`knockReason` 如需留给个人卡另存；
4. person 记 `promotedContactId = person.id`（指向自己）；陌生人朋友圈迁入主流（现状不变）；
5. **不搬消息、不新建 chat、不改写 senderId** —— 消息一直指向同一个 id，转正前后都解析得到。

`openSingleChat` 已有按 `contactId` 找会话的分支，转正后直接命中（注意它保留 existing.id，不强制 id=contactId，`WechatViewModel.kt:962-977`）。

**第二条转正路径**：`WechatContactMerge.linkWorldBookNearbyArchives`（`WechatContactMerge.kt:101-138`）按**名字**把世界书附近档案关联到**已有**联系人。这种情况 formal 身份有一个不同的 id（`contact.id = 名字`），所以该路径要：把 nearby chat 的 `contactId` 改成命中的 `contact.id`、清空 `nearbyPersonId`，并给 `senderId == person.id` 的消息戳上 `senderName = person.name`（与修订前的转正口径一致）；否则 status 变 CONTACT 但 `contactId` 解析不到联系人。person 仍记 `promotedContactId = contact.id`。

**旧档双 id 兼容**：本修订前转正的数据是 `contact.id = 名字`、`person.id = wxn-…`、chat.contactId = 联系人 id 的双 id 形态。解码后照旧按 `promotedContactId` 反查档案，只读兼容，不做迁移改写。

### 4.5 删除 / 拉黑 / 换一批

- 删除附近人 → 删除其 nearby chat；
- 拉黑 → 同上 + 名字进 `nearbyBlocklist`；
- 换一批刷掉 → 同上（含敲门记录）；
- 删除已转正联系人 → 现有 `deleteContact` 按 `contactId` 删 chat（`WechatViewModel.kt:2389-2401`），自然覆盖；附近档案的去留沿用现状（审计项）。

## 5. 可见性与路由

`data.chats` 从此包含三类消费者，必须用访问器收口：

| 访问器 | 内容 | 使用点 |
|---|---|---|
| `data.mainChats` | 仅 `CONTACT` | 会话列表、未读总数、置顶、全局横幅、删除入口 |
| `data.storyChats` | 仅 `CONTACT` | `mergeStory.routeBlock`（`WechatReplyAssembler.kt:807`）、`syncWithStory`、`addedPerChat` 播报 |
| `data.mediaChats` | 默认全部（可关） | `WechatMediaLibrary`；按 peer 解析名字 / 头像，不能只查 contact |

`WechatScreen.kt:341/397` 的 `data.chats.sumOf { it.unread }`、`WechatChatListPage`（`:790`）必须换访问器。`openChat` / `data.chat(id)` 保持原样——它按 id 查，不关心可见性。`CONTACT` / `NEARBY` 一律按 `nearbyPersonId` 判定（§3.1），**不看 `data.contact` 是否存在**。

## 6. 能力矩阵

| 能力 | 正式联系人 | 陌生人 | 判定 |
|---|---|---|---|
| 文本 / emoji / 时间分组 / typing / 耗时 / 停止 | ✅ | ✅ | 共享列表与 notice |
| 「我」发语音（打字转语音条） | ✅ | ✅ | 同一输入弹窗 |
| 对方语音播放 | 有音色才播 | 无音色 → 点开看文字 | `peer.voice == null`（`PeerVoiceSettings?`） |
| AI 图片 / 视频 | ✅ | ✅ | `slotTier(SINGLE)`；不支持的类型降级文字 |
| 编辑 / 删除 / 多选（用户侧） | ✅ | ✅（按能力位可关） | 同一 assembler |
| AI 输出 `[引用]` | ✅ | 默认 ❌（提示词未教） | 补规则后可开，能力位 |
| AI 代发 / 重新生成 | ✅ | 代发默认关、重生成开 | 能力位 |
| 红包 / 转账 / 视频通话 / 群 | ✅ | ❌ | 能力位 |
| 加好友 / 被拒 / 结束 / 敲门 | ❌ | ✅ | 陌生人策略 |
| 主列表 / 未读 / 横幅 / 正文路由 | ✅ | ❌ | 访问器过滤 |
| 转正 | — | 挂 `contactId`，消息原地保留 | 单一路径 |

## 7. 提示词与解析

### 7.1 普通模式

- 联系人：`buildChatPrompt` 不变（`WechatComms.kt:656`）。
- 陌生人：`buildGreetingPrompt` 不变（`WechatGreetingOps.kt:513`）。

**待定项**：陌生人普通模式是否补 JAILBREAK 槽与会话级世界书。当前没有；正式有。为控制行为变化，本期默认**保持现状（不补）**，列为 §15 决策。

### 7.2 预设模式

同一个 `PromptEngine` + 导入预设，两个构造器：

- 联系人：`buildPresetModeMessages`（`WechatComms.kt:727`）——合成联系人卡、全量聊天楼层、预设尾注。
- 陌生人：`buildPresetModeGreetingMessages`（`WechatComms.kt:843`）——档案当角色卡、我当 persona、打招呼记录当一个楼层、尾注=SINGLE 槽+陌生人框架，保留 assistant 预填。

`runPresetGreeting`（`:903`）并入 `runChatRound` 的预设分支，不再单独出口。

### 7.3 媒体档位（本次修正的核心）

唯一来源：

```
chatPromptSlot(chat) → SINGLE（陌生人也是私聊）
  → settings.slotTier(SINGLE)（文本 / 生图 / 视频）
  → tierShows(tier, 图片|视频)
```

七处必须同源：

1. **槽位文本**：已同源；生图档 `INITIAL_SINGLE_CHAT_IMAGE_PROMPT`（`WechatPromptKit.kt:401-409`），视频档有视频规则（`:265-281`）。
2. **陌生人框架输出要求**：`greetingFrameText` 现在写死「文本|语音|图片」（`WechatGreetingOps.kt:606-611`），改为按档位生成；复用 `chatMediaRules(tier)` / `chatReplyFormatReminder`，不要手写第二份。若开放 AI 引用，这里同时补 `[引用]` 规则；未补之前能力位默认关。
3. **解析**：`parseGreetingReply` 现在丢弃视频（`WechatGreetingOps.kt:82-83`）；改为图片、视频都先收，交给落库过滤。
4. **落库**：统一走 `messagesFromLines(..., mediaTier = tier)`，并注入 peer（发送人 / 成员 / 反转归属，见 §3.4）。档位不支持的类型降级成一条说明文字（`WechatReplyAssembler.kt:139-158`）。
5. **生成**：`appendReply` 对 image/video 触发 `startMedia`（`WechatComms.kt:1518-1522`），`generateMedia` 按 `chatId + messageId` 回填；会话统一后陌生人零新增代码。
6. **历史**：用 `formatHistory(..., mediaTier, shortTime = true)` 取代自拼的 `greetingHistoryText`——打招呼历史一直用 `[HH:mm]`，`shortTime=false` 会变成完整日期；同时修掉"视频写成 `[图片]`"（`WechatGreetingOps.kt:516`）。
7. **气泡**：共享图片/视频气泡（生成中、失败重试、点击查看），陌生人自动获得。

行为变化（已确认）：SINGLE 槽为生图/视频档时，陌生人真的出图/视频；文本档不产生媒体气泡。档位是槽位级，改动会同时影响正式私聊和陌生人——这正是"同一逻辑"。

世界书生图规则：预设模式注入了世界书，按正式口径传 `worldBookHasImageRules(worldText)`；普通模式不注入世界书，传 false。

### 7.4 结构化行

陌生人回复里的 `[好友申请] / [印象] / [敲门] / [结束]` 不是消息行：

1. 先由 `WechatGreetingOps.stripStructuralLines` 剥掉（`:146-154`）；
2. 正文走通用行解析；
3. 裁决、印象、结束、敲门由陌生人策略单独落库（现有纯函数不变）。

联系人策略不识别这些行（现状）。

### 7.5 语音

共享语音气泡（从 `WechatChatWindow.kt:1763` 抽出）：

- 点击永远先展开文字；
- `peer.voice != null` 才合成/播放；`PeerVoiceSettings` 带 ttsVoice / ttsCfg / ttsTimesteps / ttsEmotion / autoGenerate / autoPlay（`WechatChatWindow.kt:1794-1806`、`WechatViewModel.kt:1408-1426`）；
- 陌生人本期 `voice == null`，行为就是"点开看文字"；
- 未来"按角色风格给默认音色"只需在 `ChatPeer.voice` 的解析里补映射，UI/播放/兜底不再改。

「我」发语音：同一个弹窗（`WechatChatWindow.kt:1076`），落 `WX_MSG_VOICE`；`sendGreetingMessage` 增加 `type` 参数即可（底层 `greetingMessage` 已支持，`WechatGreetingOps.kt:49-68`）。

## 8. 编排与状态

```
runChatRound(chat, strategy)                   ← 唯一一轮
 ├─ enabled / provider / timeSynced 门禁       ← 共用
 ├─ latest = strategy.latestMessages(chat)      ← 共用
 ├─ messages = strategy.buildMessages(...)      ← 分支
 ├─ generated = runGeneration(...)              ← 共用
 └─ strategy.applyReply(...)                    ← 分支
```

- **busy / 计时 / 停止**：直接复用 `_busyChats`（开始时刻）与 `replyJobs`（`WechatViewModel.kt:216-232`、`:1080-1090`）。打招呼窗口立即获得 `WxNoticeBar(busy, busyNote, busyCancelText, onCancel)` 与 typing 行。
- **自动回复**：`sendMessage` 后若 `replyPolicy == AUTO` 立即 `generateReply`；用户仍可停止。
- **定格耗时**：`_replyDurations` 共用。
- **对端注入**：附近人策略调 `messagesFromLines` / `actionsFromLines` 时传 peer（synthetic member + 反转归属 + 动作目标）；不传则 senderId 为空、引用 / 动作落错。
- **群聊**：仍走 `chatMembers` + 多联系人；`peerOf` 不参与群分支。
- **开场白 / 加好友裁决**：仍留在附近的模块里（不同动作），能力位决定按钮是否出现；它们不占用"回复轮"的 Job，避免"停止"误取消。
- **未读**：陌生人回复落地不写 `unread`，不播全局横幅；敲门仍走 `nearbyUnread`。

## 9. UI 拆分

从 `WechatChatWindow.kt`（2182 行）按现有实现抽出，**不要重写**：

| 抽出的组件 | 现位置 | 说明 |
|---|---|---|
| `ChatMessageList` | 列表 + 时间分组 `:548-562` | 时间分组、逐条揭示、多选态 |
| `WechatTypingRow` → `ChatTypingRow` | `:1571` | 头像改为参数（联系人头像 / 附近人头像） |
| 文本气泡（含纯 emoji 放大） | `:1490-1520` | 共享 |
| `WxVoiceBubble` → `ChatVoiceBubble` | `:1763` | 参数从 `WxContact?` 改为 `PeerVoiceSettings?`（头像另传） |
| 图片/视频气泡 | 同文件 typed bubbles | 共享，按能力位 |
| `ChatNotice` | 现 `WxNoticeBar` 已共享（`WxKit.kt:1173`） | 待回复 / 生成中 / 停止 / 定格耗时 |
| 输入栏 | 现 `WxInputBar` 已共享（`WxKit.kt:1469`） | 能力位控制语音键与 plus 面板 |

陌生人窗口的 slots：

- `topActions`：加好友按钮（现 `WxGreetingWindow.kt:80-88`）；
- `aboveInput`：灰说明行（被拒/已结束/已转正）+ 开场白 chips（`:141-157`）；
- `emptyState`：招呼空态文案；
- `notice`：加好友结果一次性弹层（`:170-185`）。

联系人窗口的 slots：顶栏个人页入口、plus 面板（红包/转账/通话/代发/重生成）、引用条等。

**验收口径**：终态只允许一套窗口实现。过渡期可以「旧窗口先吃共享单件」，但不得把「两个窗口共用几个组件」当终态保留——用户目标是同一功能只在一处维护。

## 10. 生命周期

| 事件 | 现在 | 统一后 |
|---|---|---|
| 对方敲门 | 建 `WxGreetingChat` | 建 nearby chat（`nearbyMeta.knockReason/knockSeen`），`nearbyUnread +1` |
| 我打招呼 | 建/追加 greeting chat | 同一条 nearby chat；发送后按 AUTO 起一轮 |
| 对方结束 | `WxGreetingChat.ended` | `nearbyMeta.ended`；输入禁用 + 说明行 |
| 被拒 / 冷却 | person 计数 + 理由消息 | chat 消息 + person 计数（不变） |
| 换一批 / 删除 / 拉黑 | 删 greeting chat | 删 nearby chat（同一份 `chats`） |
| 转正（加好友） | 建 chat + 搬消息 | chat 的 `contactId` 本来就是 person.id，只清 `nearbyPersonId`，消息不动 |
| 转正（世界书自动关联） | 只给 person 记 `promotedContactId` | 命中既有联系人（id 不同）时改 `contactId` + 清 `nearbyPersonId` + 消息补 senderName（§4.4） |
| 删除联系人 | 按 contactId 删 chat | 同左；附近档案去留待审计 |
| 正文同步 | 陌生人不在 chats，天然隔离 | 在 chats，靠 `storyChats` 显式隔离 |

## 11. 阶段计划

每阶段独立提交、可独立验收；先做行为零变化，再做可见修复，最后删旧。

### 阶段 0：抽象（行为零变化）

- 新增 `ChatPeer`（身份 + `PeerVoiceSettings?` + status）、`ChatCapabilities`、`WechatData.peerOf(chat)`（status 由 `nearbyPersonId` 推导；群聊不走 peerOf）。
- **不做**全仓 `contact(chat.contactId)` → `peerOf(chat)` 替换：id 读取天然正确。只替换需要区分来源的位置——`chatDisplayName`、头像（`WxContactAvatar` / `WxMessageAvatar` / typing 行）、语音气泡音色、引用发送人名（明细见 §12.2 A/B 两路调研结果）。
- assembler：给 `messagesFromLines` / `actionsFromLines` 加 peer 名字注入口（默认 null = 现状），行为零变化；陌生人分支留到阶段 2。
- 验收：`./gradlew test` 全绿；模拟器正式聊天行为不变（含群聊）。

### 阶段 1：数据层统一（不迁移）

- `WxChat` 加 `nearbyPersonId` / `nearbyMeta`（含 `readMessageCount`）；单聊 `contactId` 语义明确为「对端身份 id」；加 `mainChats` / `storyChats` / `mediaChats`（按 `nearbyPersonId` 过滤）。
- **读写一起切**：新增 `NearbyChatStore` 适配层；`WechatGreetingOps` 的会话读写、`WxGreetingModule`、`WxNearbyModule`、附近页 / 地图 / 敲门徽章全部改走 `chats`，旧窗口通过派生视图读。**不允许"只切读、旧模块还在写 greetingChats"的中间态。**
- 转正路径同步改：加好友保 id；世界书自动关联按 §4.4 改 `contactId` 口径。
- 旧档 fixture 解码测试；不写迁移器；`greetingChats` 字段保留到阶段 4（读不再读它，旧打招呼记录按已拍板丢弃）。
- 验收：旧档能读能写不报错；附近页 / 地图敲门状态正常；列表 / 未读 / 正文路由不受影响；转正前后同一会话 id 不变。

### 阶段 2：编排统一

- `runChatRound(chat, strategy)`；陌生人走同一套 busy / 计时 / 停止 / 自动回复。
- assembler 名字注入（成员名册 + `senderName`）；媒体档位七处同源（§7.3）；`parseGreetingReply` 接受视频；历史改 `formatHistory(..., shortTime = true)`。
- 验收：旧打招呼窗口上出现"正在输入 Ns + 停止"；生图档下陌生人真的出图；文本档无媒体气泡；正式聊天与群聊回归通过。

### 阶段 3：UI 统一（必做，不可作为「暂缓项」）

- 抽 `ConversationScaffold` / `ChatMessageList` / `ChatBubble` / `ChatTypingRow`。
- 陌生人窗口改用共享组件 + slots；随后删除 `WxGreetingWindow`、`WxGreetingBubbles`。
- 目标「同一功能只在一处维护」：过渡期允许旧窗口先吃共享单件，但不得把「两个窗口共用几个组件」当终态。
- 验收：并排走正式/陌生人；语音、typing、耗时、媒体、提示行一致；截图对齐。

### 阶段 4：清理

- 删除 `WxGreetingChat`、`WechatData.greetingChats`、`greetingHistoryText` 等死代码。
- 更新测试、`docs/WECHAT_MODULE.md` 等文档。
- 验收：静态检查无残留引用；旧档解码测试保留。

## 12. 多 agent 并行方案

### 12.1 结论

**可以并行，但只在"接口冻结之后"、按文件所有权切分；阶段 0 和跨文件全局替换必须串行。**

- 适合并行：调研/清单（只读）、互不重叠的文件族改造、测试 fixture 补齐、i18n、文档。
- 不适合并行：阶段 0 的全局调用点替换（同一批文件）、同一文件的两次修改、同一 Gradle 工程并发构建/测试（本机并行负载下单测偶发 flaky）。

### 12.2 推荐编队

**准备期（只读，可 3 路并行）**

| Agent | 产出 |
|---|---|
| A | `contact(chat.contactId)` / `chat.contactId` 全量调用点 + assembler 的成员 / 发送人 / 反转归属 / 动作对端假设（文件:行、函数、语义） |
| B | `WechatChatWindow` 可复用件清单：气泡/列表/notice/快捷键/私有的、依赖 contact 的 |
| C | `greetingChats` / `WxGreetingChat` 读取点 + 相关测试 + i18n 字符串清单 |

三路都只读，不改代码；产出汇总进阶段 0 的任务单。

**编码期（1 个集成者 + 2~3 条车道，接口冻结后）**

| 车道 | 文件所有权（排他） | 依赖 |
|---|---|---|
| 集成者（串行） | `WechatModels.kt`、`WechatMapModels.kt`、`WechatStore.kt`、`WechatGreetingOps.kt`（纯函数 + `NearbyChatStore` 适配）、`WechatReplyAssembler.kt`（对端注入）、共享 `ChatPeer`/`ChatCapabilities` | 无 |
| L1 编排 | `WechatComms.kt`、`WechatViewModel.kt`、`WxGreetingModule.kt` | 集成者的接口 |
| L2 UI | `WechatChatWindow.kt`、新 `conversation/` 组件、`WxKit.kt`、greeting UI 文件 | 集成者的接口 |
| L3 路由/可见性 | `WechatScreen.kt`、聊天列表、`WechatMediaLibrary.kt`、附近页/地图的读取点 | 集成者的接口 + L1 的访问器 |
| L4 测试/i18n/文档 | `app/src/test/**` 对应文件、`_i18n/*.tsv`、`docs/*` | 各车道接口定稿后 |

规则：

1. **同一文件只能有一个 owner**；`WechatViewModel` 归 L1，`WechatChatWindow` 归 L2，避免最贵的合并冲突。
2. 每车道在自己的 worktree 里改；接口变更先合并到主干，再让车道 rebase。
3. 集成顺序：集成者 → L1 → L2 → L3 → L4；L2 可在 L1 之后并行开工（接口已定）。
4. **Gradle 构建/测试串行**：不要多 agent 同时对同一工程跑 `./gradlew test`；本机已有并行负载下 flaky 的先例。合并一条车道就跑一次。
5. 阶段 1 的数据层读写切换（含 `greetingChats` 全局替换）和阶段 4 的"删字段 + 清理死代码"由集成者单独做，不拆并行。
6. 每次并行不超过 3 个代码 agent；更多只会增加合并成本。
7. `WechatReplyAssembler` 归集成者，避免 L1 同时改 assembler + VM 成为新的串行瓶颈；assembler 必须先于 L1 合并。

### 12.3 不建议的并行

- 多个 agent 同时改 `WechatChatWindow.kt`（最大冲突面）。
- 一个 agent 改数据字段、另一个同时改所有读取点（编译期信号会被互相打断）。
- 在阶段 0 完成前开 L2/L3（接口未冻结，返工）。
- 同一时间跑多个 instrumentation/模拟器任务。

## 13. 测试计划

### 13.1 JVM 单测

- 新增：`ChatPeerResolverTest`、`ChatCapabilitiesTest`（status 由 `nearbyPersonId` 推导）、`NearbyChatDecodeTest`（旧档不报错；阶段 4 断言 encode 不再含 `greetingChats`）、`ChatVisibilityTest`（列表/未读/正文路由排除 nearby）、`NearbyMediaTierTest`（文本/生图/视频三档的解析与降级）、`AssemblerPeerInjectionTest`（名字注入：发送人 / 引用名 / 领取人名 / 反转归属）、`NearbyMetaDefaultsTest`（`knockSeen=true`、`readMessageCount=-1`）、`PromotionKeepsIdTest`（转正保 id、清状态位、消息不搬）、`AutoLinkPromotionTest`（自动关联命中既有联系人时改 `contactId` + 补 senderName）、群聊回归。
- 更新：`WechatGreetingOpsTest`、`WechatNearbyKnockTest`、`WechatNearbyGeneratorTest`、`WechatMapOpsTest`、`WechatMapModelsTest`（`greetingChats` → `chats`）。
- 保留：现有 assembler / story merge / prompt 测试全绿。

### 13.2 模拟器 / 真机手工路径

1. 陌生人：发送 → 自动回复（正在输入 Ns + 停止）→ 停止后重发；
2. 语音：点语音键发一条 → 气泡点开展文字；AI 语音气泡点开展文字（无音色）；
3. 媒体：SINGLE 槽切生图档 → 陌生人回图；切文本档 → 媒体行降级文字；
4. 加好友 → 转正 → 同一会话继续聊，历史完整；
5. 换一批 / 删除 / 拉黑 → 会话消失；
6. 正文同步：正文写 `<wechat>` 不应产生陌生人会话；
7. 主列表 / 未读 / 横幅不含陌生人；
8. 正式聊天回归：红包、转账、通话、群、代发、引用、编辑/删除。

## 14. 风险与回滚

| 风险 | 影响 | 缓解 |
|---|---|---|
| 正文路由漏过滤 | 正文楼层写入陌生人会话 | `storyChats` 访问器 + 专项测试 |
| 未读/横幅漏过滤 | 红点虚高、假新消息 | `mainChats` 访问器 + 手工路径 7 |
| `WechatViewModel` 过大，合并冲突 | 工期 | VM 单 owner；小步提交 |
| 阶段 1 只切读不切写 | 旧窗口空会话 | 阶段 1 定义成读写一起切的单一提交 |
| assembler 名字漏注入 | 陌生人 senderName / 引用名 / 领取人名为空或退化成负载 | 阶段 0 接口 + 阶段 2 专项测试 |
| 自动关联转正漏挂 chat | 加好友与自动关联行为不一致、status 变 CONTACT 但解析不到联系人 | `AutoLinkPromotionTest` |
| 转正改 id 规则 | 与旧档双 id、正文 AI 联系人 id 约定冲突 | `aiContactId` 只留给正文；旧档只读兼容；`PromotionKeepsIdTest` |
| 阶段 3 被暂缓 | 同一功能长期两处维护，违背目标 | 列为必做；过渡期的共享单件不算完成 |
| 旧档双 id 并存 | 新旧转正数据 id 形态不同 | 只读兼容、不改写；反查统一走 `promotedContactId` |
| 预设提示词回归 | 回复格式坏 | 保留现有纯函数；预设模式快照测试 |
| 媒体档位行为变化 | 陌生人开始出图 | 已确认；手工路径 3 覆盖 |
| 旧档丢弃打招呼记录 | 数据损失 | 已拍板；解码测试兜底 |
| 回滚 | 新 nearby chats 在旧版本不可见 | 阶段提交 + 发版前完整回归；不做向后兼容 |

## 15. 开放问题（动手前确认）

1. 陌生人普通模式是否补 JAILBREAK 槽与会话级世界书？（默认：保持现状，不补）
2. 陌生人历史条数用 `WechatGreetingOps` 的 30 条，还是正式聊天的 `historyMessageLimit`？（默认：统一用正式口径 + `shortTime = true`）
3. 陌生人的图是否进"聊天媒体库"？（默认：进，媒体库按 peer 取名）
4. 陌生人用户侧编辑 / 删除 / 多选是否开？（默认：开）AI 输出 `[引用]` 是否开？（默认：关，先在陌生人框架补 `[引用]` 规则再开）
5. 陌生人是否开放 AI 代发？（默认：关）
6. 旧档"有敲门标记但无会话"的人是否清掉 `greetedMe`？（默认：不清，点开新会话）
7. 删除已转正联系人后，附近档案是否一并清理？（审计现状后定）
8. 陌生人自动回复在窗口关闭时落地，是否算未读？（默认：不算，不播横幅）
9. 转正后 `nearbyMeta.knockReason` 是否保留供个人卡？（默认：转存到 person 档案侧展示，chat 侧清空）

## 16. 落点索引

| 主题 | 文件:行 |
|---|---|
| 正式聊天一轮 | `WechatComms.kt:387`（runChatRound）、`:300`（replyToChat） |
| 正式提示词 | `WechatComms.kt:656`（buildChatPrompt）、`WechatPromptKit.kt:1661` |
| 预设构造 | `WechatComms.kt:727`（联系人）、`:843`（陌生人）、`:903`（runPresetGreeting） |
| 陌生人生成/解析 | `WechatGreetingOps.kt:513`（prompt）、`:541`（frame）、`:75`（parse）、`:806`（promote） |
| 陌生人模块 | `WxGreetingModule.kt:70`（send）、`:179`（friend）、`:297`（openers） |
| 正式窗口 | `WechatChatWindow.kt:548`（时间分组）、`:1571`（typing）、`:1763`（语音气泡）、`:1813`（展开兜底） |
| 发送/生成/停止 | `WechatViewModel.kt:986`、`:1058`、`:1080`、`:1483` |
| 数据模型 | `WechatModels.kt:365`（WxChat）、`:744`（greetingChats）、`WechatMapModels.kt:317`（WxGreetingChat） |
| 旧档解码 | `WechatStore.kt:28`（ignoreUnknownKeys）、`:53`（decodeDocument） |
| 正文路由 | `WechatReplyAssembler.kt:807`（routeBlock） |
| 可见性 | `WechatScreen.kt:341/397`（未读）、`:790`（会话列表） |
| 媒体档位 | `WechatPromptSlots.kt:156-164`、`WechatReplyAssembler.kt:139-158`、`WechatComms.kt:1518` |
| 行解析对端注入 | `WechatReplyAssembler.kt:56`（成员）、`:81`（默认发送人）、`:108`（反转归属）、`:221-223`（旧档修正）、`:391-407`（动作） |
| 会话存取适配 | `WechatGreetingOps.kt:868/886-906/913-931/934-949`（当前 `greetingChats` 读写点，含 `readMessageCount`） |
| 转正 id 规则 | `WechatGreetingOps.kt:811`（旧 `promotionContactId`）、`:833`（`promoteToContact`）、`WechatContactMerge.kt:101`（自动关联）、`WxNearbyModule.kt:894`（person id = `wxn-…`） |
| 人设异步解析 | `WxGreetingModule.kt:366-374`（`profileTextOf` 读世界书） |
| 世界书自动关联 | `WechatContactMerge.kt:101-138`（第二条转正路径） |
| 音色字段 | `WechatChatWindow.kt:1794-1806`、`WechatViewModel.kt:1408-1426` |
| 敲门徽章默认 | `WechatMapModels.kt:326-330`（`knockSeen` 默认 true） |
| 正式会话 id | `WechatViewModel.kt:962-977`（`openSingleChat` 保留 existing.id） |

## 17. 阶段 5：收口（2026-12-24 设计并实装完毕，提交 bc27d56 / 24e65ff / 4b98bfa / d871599）

### 17.1 背景

阶段 0-4 已让行为统一，但复核（2026-12-24）留下两处结构债：

1. **历史行两份**：临时会话自拼 `WechatGreetingOps.greetingHistoryText`（`WechatGreetingOps.kt:579`，
   `[HH:mm][类型]名字: 内容`，写死 30 条）；正式聊天用 `WechatPromptKit.formatHistory`
   （`WechatPromptKit.kt:2045`，含红包/转账领取状态、引用、定位、媒体提示词、内心，条数
   `settings.historyMessageLimit`，默认 200）。
2. **编排三处**：`WechatComms.runChatRound`（`WechatComms.kt:391`，正式 + 通话）、
   `WechatComms.runPresetGreeting`（`:918`，临时会话预设出口）、
   `WxGreetingModule.runGreetingRound`（`WxGreetingModule.kt:134`，临时会话普通路径）。

目标：行格式只有一处；一轮编排只有一处。除 §17.2 明示的历史口径变化外，用户可见行为零变化。
**不碰**窗口 / UI（`WechatChatWindow` 不拆）、地图与附近生成请求、版本号与打包。

### 17.2 任务 A：历史行统一（独立提交，先做）

**A1** `WechatPromptKit.formatHistory` 加可选 `peerName: String? = null`
（语义同 `WechatReplyAssembler.messagesFromLines` 的 `peerName`）：

- 发送人名解析（`:2064-2068`）：`contact(senderId)?.let(::contactPromptName)`
  `?: if (senderId == chat.contactId && peerName != null) peerName else senderName.ifBlank { senderId }`；
- 引用发送人（`:2085-2089`）与红包/转账领取状态解析（`:2080-2082` 的 resolver）用同一个
  “contact → peerName → 存名” 的解析顺序（临时会话本身不产生红包/引用行，但旧数据、导入数据可能带）。

**A2** 新 helper（放 `WechatGreetingOps`）：

```
fun nearbyHistoryText(
    data: WechatData, chat: WxChat?, peerName: String,
    limit: Int, mediaTier: String?, mediaFullCount: Int,
): String = if (chat == null) "" else WechatPromptKit.formatHistory(
    data, chat, limit, mediaTier, shortTime = true, peerName = peerName, mediaFullCount = mediaFullCount,
)
```

**A3** 纯函数改收历史文本，不再自算：

- `buildGreetingPrompt`（`:614`）、`buildFriendRequestPrompt`（`:758`）各加参数
  `historyText: String = ""`，内部删掉 `greetingHistoryText` 调用；`【打招呼记录】` 表头保留，
  但格式说明改为与正式聊天一致（“格式：[HH:mm] [消息类型]昵称: 内容”）。
- `buildOpenerPrompt`（`:825`）若活到本期结束（见 §17.5），同改；否则随死代码删。

**A4** 调用点接上：

| 调用点 | 变更 |
|---|---|
| `WxGreetingModule.kt:160`（普通路径 history） | 改用 `nearbyHistoryText(current, NearbyChatStore.chat(...), person.name, settings.historyMessageLimit, mediaTier, settings.effectiveMediaPromptFullCount)` |
| `WxGreetingModule.runPresetGreeting` 的 `historyText` 入参（`:236-241` 一带） | 同上（预设路径的历史 floor 文本同源） |
| 裁决提示词调用点（`buildFriendRequestPrompt`，历史=裁决前记录） | 同上 |

**A5** 删除 `greetingHistoryText`（`:579-606`）。

**有意行为变化（仅此一处）**：临时会话历史 30 条 → `historyMessageLimit`（默认 200）；媒体占位符
与正式聊天一致（最新 `effectiveMediaPromptFullCount` 张带完整提示词）；红包/转账行带领取状态；
时间戳仍是 `[HH:mm]`。提示词 token 消耗变大——按“体验优先于 token”原则接受。

测试：更新 `WechatGreetingOpsTest` 涉及历史行的 fixture；新增用例：`nearbyHistoryText` 渲染对端名 /
`[视频]` 标签 / 红包 payload / `[HH:mm]` 短时间戳；预设路径 floor 文本与 helper 输出一致。

### 17.3 任务 B：编排统一（同一目标下拆两个提交）

**B1（行为零变化的抽象）**

- 新文件 `core/wechat/ChatRoundStrategy.kt`（`internal`）：策略接口 + 结果类型。
  建议形状（以实现时编译为准）：

```
internal interface ChatRoundStrategy {
    val chatId: String
    fun latestMessages(chat: WxChat): List<WxMessage>
    suspend fun build(sessionId, settings, data, chat, config, clock, topicCardsOn): BuildOutcome
    suspend fun apply(/* reply, clock, markUnread, mediaScope, onMediaSettled */): ApplyOutcome
    val advanceClock: Boolean          // CONTACT=true（现状）；NEARBY=false（现状）
    val marksUnread: Boolean           // CONTACT = !windowOpen；NEARBY 恒 false
}
```

- `runChatRound` 改造成 `runRound(strategy, ...)`：保留共享骨架（`enabled`/provider/时间门禁、
  latest、`runGeneration`、落库、媒体、话题卡），把普通分支、预设分支、通话分支收进
  `ContactRoundStrategy`（WechatComms 私有内部类）。`callRound` 的帧 / 透视 / 来电 / 道具 /
  重试逻辑全部留在 Contact 执行体，不进接口。
- `replyToChat` / `replyToCall`（`:303` / `:389`）签名不变，内部构造 Contact 策略。
- 验收：wechat 全量单测绿；视频通话手工回归（来电、透视、道具、停止、预设）。

**B2（临时会话切过来）**

- 新增 public `WechatComms.replyToNearbyChat(sessionId, personId, ...)`，内部 `NearbyRoundStrategy`：
  - `build`：普通 = `buildGreetingPrompt`（历史走 A2）+ `runModuleGeneration`；预设 =
    `buildPresetModeGreetingMessages`（现行 `runPresetGreeting` 的组装原样搬入）；
  - `apply`：`NearbyChatStore` 视图 → `parseGreetingTurn`（peerName 注入已有）→
    `applyGreetingTurn`（段 key 在此应用）；媒体走现有 `startMedia`；
  - `marksUnread=false`、`advanceClock=false`（保持现状）。
- `WxGreetingModule.runGreetingRound` / 其内部 `runPresetGreeting` 包装删除；
  `WechatComms.runPresetGreeting` 出口删除（模块不再需要）。
  `sendGreetingMessage` / `generateGreetingReply` 改为：`beginReplyRound` →
  `replyToNearbyChat`（用户消息落库/段 key 逻辑保持现状）→ `publishChatTopics` →
  `endReplyRound` + `reportError`；忙态、计时、停止语义不变。
- **决策（默认，不阻塞）**：临时会话回复**不**推进微信共享时钟（保持现状）；若要推进，把
  `advanceClock` 设 true 并补时间推进测试——本期先 false。
- 风险与缓解：通话/预设回归（B1 前后各跑一遍；`WechatProxySendTest`、`WechatPresetModeTest`、
  视频通话系列必过）；落库语义（markUnread / 段 key / 已读游标）由 `WechatGreetingOpsTest`、
  `NearbyChatStoreTest`、`ChatVisibilityTest` 覆盖。

### 17.4 提交拆分

| 提交 | 文件 | 信息 |
|---|---|---|
| A | `WechatPromptKit.kt`、`WechatGreetingOps.kt`、`WxGreetingModule.kt` + 测试 | `refactor(wechat): 临时会话历史统一走 formatHistory（shortTime）` |
| B1 | `WechatComms.kt`、新 `core/wechat/ChatRoundStrategy.kt` + 测试 | `refactor(wechat): 抽一轮编排策略（正式聊天行为不变）` |
| B2 | `WechatComms.kt`、`WxGreetingModule.kt` + 测试 | `refactor(wechat): 临时会话并入统一编排，删除模块内 runGreetingRound` |

### 17.5 C：顺手清理（可选，不计入本期验收）——已随 `d871599` 完成

- 死代码：`WxGreetingModule.aiOpeners`（`WxGreetingModule.kt:448`，无调用方）、
  `WxGreetingWindow.WxOpenerChips`（`WxGreetingWindow.kt:196`）、
  `WechatGreetingOps.buildOpenerPrompt/parseOpeners`（`:825/:864`）、`OPENER` module task kind、
  i18n key `wx_hi_openers_*`。删代码即可；i18n key 未用无害，要删须改 `_i18n/wechat.tsv`
  再跑 `python3 tools/i18n_consolidate.py`（单独 chore 提交）。
- `ChatExtras.regenerate` 默认值 true 与临时窗口显式传 false 不一致：把默认改 false 或在注释
  写明“临时会话关”（择一；纯默认值/注释，无行为影响）。

### 17.6 验收

```
JAVA_HOME=~/tools/jdk17/Contents/Home ./gradlew :app:testDebugUnitTest --tests 'app.tellev.core.wechat.*'
```

手工路径（模拟器 / 真机）：

1. 陌生人：发消息 → 自动回复（计时/停止正常）→ 停止后重发；历史里红包/转账/视频行显示正确。
2. 预设模式陌生人：回复格式与统一前一致（尾注、预填、话题卡）。
3. 正式聊天：普通 / 预设 / 视频通话（来电、透视、道具、帧）回归。
4. 加好友转正：同一会话、历史完整、继续聊正常。
5. 主列表 / 未读 / 横幅不受影响（`ChatVisibilityTest`）。

已知 flaky：`CreationViewModelPersistenceTest`、`ChatSessionManagementTest` 单跑即绿，不当失败。
不升版本、不打包、不发版。