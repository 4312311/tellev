# 微信「同城动态 / 活动」二期设计（媒体档位 / 动态上下文 / 活动群不转正 / 召集修订 / 闪退修复）

状态：**设计定稿（2026-12-25），待「开搞」**。
来源：五期交付（`fdfaa4e`）后用户实测反馈的对齐讨论——动态没有上下文设置、文字版仍在出图、
手动选人闪退、活动群把陌生人转正、群里少了人。
前序：`WECHAT_NEARBY_V5_DESIGN.md`（五期）、`WECHAT_NEARBY_V2_DESIGN.md` §2.4/§2.5（模块材料配置）、
`DESIGN_WECHAT_WORLDBOOK_MODULE_PROMPT.md`（模块提示词三段式）。
文中的文件行号是 2026-12-25 调查时的参考位置，动手前以符号名为准重新定位。

用户取向不变：体验排第一、token 靠后；一切手动触发；方案说明按「页面上有什么变化」讲。

## 0. 已拍板（2026-12-25）

| # | 事项 | 结论 |
|---|---|---|
| 1 | 媒体档位总开关 | 提示词设置顶部「内容版本」（`WechatSettings.contentTier`）是附近模块媒体的档位：文字版 = 生成新人 / 刷新心情 / 世界书扫描 / 附近动态的协议里**不出现** `avatarPrompt` / `imagePrompt` / `videoPrompt`；生图版 / 视频版字段出现且「可空」（不强制每条配）。**提示词层区分，不做生成层拦截**；解析侧照旧丢弃作兜底 |
| 2 | 聊天 / 朋友圈 | 维持现状：各槽位（单聊 / 群聊 / 朋友圈 / 附近的人 / 通话）的档位管自己那份提示词文本，不改 |
| 3 | 陌生人朋友圈视频 | 视频版下走视频（`WxMomentImage.type = video`，`generateMomentMedia` 已支持）；头像任何档位都是图片 |
| 4 | 动态管线 | 动态模块 5 个 AI 调用全部迁 `runModuleTask`：强力破限（预设路径 + 回退提示）与普通路径都支持 |
| 5 | 动态上下文 | 新增独立的「动态上下文注入」设置（`feedContext`）；入口在**附近的人页右上角 ⋯ 菜单**（动态 tab 就挂在该页内） |
| 6 | 名字即 id | 动态 / 活动全部协议改为 AI 写**名字**（照抄名单），app 按名字匹配到人；不再让 AI 抄 `wxnp-3f9a1c2b` 这类内部 id |
| 7 | 可发帖的人 | = 本地的附近的人 + 联系人，**不引入别的陌生人**。名单补齐身份 / 关系 / 住处后，不再另注通用「联系人」「附近的人」两段（同一批人） |
| 8 | 重复处理 | 转正者只留联系人；未转正但与联系人同名（昵称 / 备注都认）视为同一人、留联系人；同名联系人去重留一个 |
| 9 | 活动群不转正 | **建群不再自动把附近参与者转正成联系人**。附近的人以原 id 直接进群，群成员解析支持附近的人（联系人与附近的人档案已是同一份） |
| 10 | 活动群上下文 | 注入【活动信息】（标题 / 说明 / 地点 / 开始时间 / 发起人 / 报名者 / 状态）；「去现场」偶遇开场同时落进群。新增「活动群上下文注入」设置（`activityGroupContext`），入口同在附近的人页 ⋯ 菜单 |
| 11 | 闪退 | 「手动选人」弹层嵌套滚动导致崩溃，删内层 `verticalScroll` |
| 12 | 旧帖子 | 作者解析失败静默跳过，不抛错；不为旧帖做迁移 |

## 1. 媒体档位（拍板 #1 #3）

### 1.1 现状

| 内容 | 提示词跟档位？ | 结论 |
|---|---|---|
| 朋友圈（联系人） | 跟「朋友圈」槽位档位，落档按 `tierShows` 过滤 | 正确，不动 |
| 附近的人朋友圈（生成新人 / 刷新心情带的 post） | 协议写死要 `imagePrompt` | **文字版照样出图** |
| 附近的人头像 | 协议写死要 `avatarPrompt` | **文字版照样出图** |
| 附近动态 | 读 `contentTier`（正确），解析按档位丢媒体字段 | 维持 |

### 1.2 改动

- `WechatNearbyGenerator.buildBatchPrompt`（约 :261）与 `WechatNearbyScan`（约 :141）的协议行按
  `normalizeTier(settings.contentTier)` 分三档：
  - 文字版：不列 `avatarPrompt`、朋友圈 `imagePrompt`；
  - 生图版：`avatarPrompt`（可空）+ 朋友圈 `imagePrompt`（可空）；
  - 视频版：`avatarPrompt`（可空）+ 朋友圈 `videoPrompt`（可空）。
- `WechatNearbyGenerator.buildMoodRefreshPrompt`（约 :702）post 行同样分档。
- 解析兜底：`parseBatch` / `parseMoodRefresh` / `WechatNearbyScan` 解析在文字版下把媒体字段置空；
  `personMoments`（`WxNearbyModule` 约 :610）与 `applyMoodRefresh`（`WechatNearbyGenerator` 约 :842）
  的 `WxMomentImage.type` 按档位取 image / video。
- 头像出图（`generateAvatars`）、朋友圈配图（`generateMomentMediaFor`）不动：文字版下没有提示词
  可出，自然不跑；仍以 `imageGenerationReady()` 为引擎门禁。
- 联系人头像的手动生成（资料页 / 头像页）不受档位影响。

## 2. 动态模块迁模块任务管线 + 动态上下文（拍板 #4 #5）

### 2.1 现状

- 刷新动态走 `WxFeedModule.collectInputs()` → `sharedContext()`，只拿角色卡 / 世界书 / 正文，写死无开关；
  走 `runModuleGeneration` 普通路径，不跟随强力破限。
- 评论回复 / 召集 / 建群开场 / 偶遇开场是裸请求（活动 + 名单），没有任何背景。
- `WxModuleTaskKinds.FEED` 与材料表已定义但无调用方；`moduleContextSettings(FEED)` 落到 `mapContext`，是死代码。

### 2.2 调用种类与材料

新增 kinds（`WxModuleTaskKinds`）并接到 `moduleTaskMaterials` / `moduleContextSettings` / `wxModuleTaskPositioning`：

| kind | 调用 | 取哪几节（都读 `feedContext`） |
|---|---|---|
| `FEED` | 刷新动态（帖子 + 顺带活动） | 角色卡 / 世界书 / 正文 / 聊天记录 / 同城动态 / 我 |
| `RECRUIT` | 活动召集（AI 挑人报名） | 同 `FEED` |
| `ACTIVITY_GROUP_OPENING` | 建群开场 | 角色卡 / 世界书 / 正文 / 我 |
| `ACTIVITY_ENCOUNTER` | 去现场偶遇开场 | 角色卡 / 世界书 / 正文 / 我 |
| `COMMENT_REPLY` | 评论回复（作者回 1~2 条） | 角色卡 / 世界书 / 正文 |

`WechatSettings.feedContext: WxModuleContextSettings`，默认：角色卡开、世界书开、正文开、
聊天记录**关**（动态是公开墙，不默认把私密聊天外泄上去；转正联系人发帖想呼应聊天由用户自己开）、
同城动态开、我开。材料表里 FEED 不含 CONTACTS / NEARBY（见 §2.4）。

### 2.3 刷新动态的上下文（迁后）

| 段 | 内容 | 进设置页？ | 默认 | 说明 |
|---|---|---|---|---|
| 角色卡背景 | 名字 + 描述(600) + 场景(200) | ✓ | 开 | `collectModuleContext` 的 character 节 |
| 世界书设定 | 会话选中世界书，预算 / 宏 / 会话设置与聊天同源 | ✓ | 开 | 破限模式下「去除条目内脚本」关着时材料段不带，交给预设引擎（与其他模块一致） |
| 最近剧情 | 最近 N 层，按剧情上下文过滤 | ✓ | 开 | 标题沿用「动态不参与主线」 |
| 聊天记录 | 各会话最近 N 条 / 几天内 | ✓ | **关** | 新增 |
| 已有动态 | 最近 N 条帖子摘要 | ✓ | 开 | **新增**：现状 AI 看不到上一批刷了什么，容易选题重复 |
| 我是谁 | `moduleMeText`（正文跟随的 persona 优先） | ✓ | 开 | 迁后与其他模块一致 |
| 可发帖的人 | 名单行：名字｜身份｜关系｜此刻在｜近况｜人设一句话 | ✗ 恒注 | — | 任务输入，见 §2.4 |
| 地点词典 | 本城地点名 | ✗ 恒注 | — | 任务输入 |
| 本时段同城事件 | 心情刷新产出的 `localEvents` | ✗ 恒注 | — | 任务输入 |
| 用户现在在哪 / 现在是 | 本地 | ✗ 恒注 | — | 任务输入 |

「—」= 恒注，始终开，不可关：动态是围绕这些生成的，没有它们 AI 只能瞎编。

### 2.4 名单（拍板 #6 #7 #8）

新增纯函数 `WechatLocalFeedOps.roster(data): List<RosterEntry>`（id、显示名、kind），**刷新动态 / 召集 / 手动选人弹层三处共用**：

1. 本地附近的人（`region` 为空），跳过 `hasLinkedContact`（已转正，联系人是同一人）；
2. 跳过「未转正但名字与某联系人相同」的附近条目（昵称 / 备注两个名字都认，归一化 + 大小写折叠，
   复用 `WechatContactMerge` 的同名判定）——视为同一人，留联系人；
3. 联系人（远方雾区的不发帖不召集）；
4. 按显示名去重，同名联系人只留档案更全的一个；
5. 显示名 = `displayName()`（备注优先，UI 上动态作者也显示备注）。

模块层（`WxFeedModule`）给名单补人设 / 地点 / 近况（`personaOf` 要读世界书，是 suspend），
并把名单行补上 身份 / 关系 / 住处（取 `contactPromptLine(slim = true)` 的字段），**不再**注入通用
「微信联系人」「已互动的附近的人」两段。

名字解析 `resolveRosterName(roster, name)`：精确（trim + 归一化）→ 唯一包含匹配（AI 写的名字是某项的子串或
反过来，且只命中一个）→ null（丢弃）。适用：帖子 `author`、活动 `author`、召集 `name`、开场行 `名字:`。

### 2.5 协议与解析改动

- `WechatLocalFeedOps.buildFeedPrompt`：改吃 `WxModuleContext`（三段式 head / materials / task），
  `authorId` → `author`（名字照抄）；`parseFeedDrafts` / `parseActivityDrafts` 按名字匹配。
- `WechatActivityOps.buildRecruitPrompt`：见 §4；`parseRecruitReply` 接受 `name`（兼容 `id`）与纯字符串数组。
- `buildGroupOpeningPrompt` / `buildEncounterPrompt`：参与者按名字列；解析行 `名字: 内容`，解析不到的行
  **丢弃**（现状落到第一个成员头上，是误归属）。
- `buildCommentReplyPrompt`：补角色卡 / 世界书 / 正文材料。
- 旧帖：`feedAuthorOf` 解析失败已 `return@launch`，保持静默。

### 2.6 入口

附近的人页右上角 ⋯ 菜单（`WechatNearbyPage` 约 :232/:239）加第三项「动态上下文注入」，
复用 `WxModuleContextSettingsPage`，`includeKeys = moduleTaskMaterials(FEED)`，页脚注明各调用取哪几节
（§2.2 表）。i18n 词条走 `_i18n/*.tsv` → `python3 tools/i18n_consolidate.py`，四语言同步。

### 2.7 破限路径的注意点

- `wxModuleTaskTail` 末尾固定一句「只输出一个 JSON 对象」——`ACTIVITY_GROUP_OPENING` /
  `ACTIVITY_ENCOUNTER` 不是 JSON 输出，需要一个不带这句的变体（或按 kind 选收口句）。
- 各 kind 的 `validate`：FEED = 能抠出 posts 或 activities 非空；RECRUIT = 至少一个合法名字；
  开场 = 至少一行能解析；COMMENT_REPLY = 至少一条。

## 3. 活动群（拍板 #9 #10）

### 3.1 建群不再转正

- `WechatActivityOps.withActivityGroup`（约 :296）：去掉 `promoteToContact` 循环与「清掉新冒出来的空私聊」
  的副作用（那是转正才需要的）；`memberIds` = 参与者原 id（附近的人 id / 联系人 id）。
- 转正兼容：`promoteToContact` 建的联系人 `id = person.id`，附近成员日后转正，`memberIds` 不用改。
- 新增 `WechatGreetingOps.personAsContact(person): WxContact`——从 `promoteToContact` 里抽出投影
  （id / nickname / persona / relation / profile / avatar / place / worldBookRef），**只用于读与提示词，不落盘**。
- 新增 `WechatData.groupMember(id): WxContact?` = `contact(id) ?: nearbyPeople[id]?.let(::personAsContact)`，
  替换所有「群成员 → 联系人」的解析点：
  - `WechatPromptKit`：成员名单宏（约 :1929）、【你扮演的对象】（约 :1810）、代发 personas（约 :1896）、
    群记录里的成员名（约 :1080）及其余 `memberIds` / `chatMembers` 消费点（约 :1379，动手前 grep 一遍）；
  - `WechatReplyAssembler`（约 :38，发送者匹配）；`WechatComms`（约 :1028、:1280）；
  - UI：聊天页成员头像（`WechatChatWindow` 约 :1012）、群头像合成（`WxKit` 约 :683）、
    群资料 / 编辑成员（`WechatContactsPages` 约 :574，选人列表加「附近的人」一节）；
  - 「群成员与用户的私聊记录」：临时会话按 `nearbyPersonId` 也算成员私聊。
- 附近的人被用户从附近列表删掉后，解析返回 null——与「联系人被删」同口径处理（历史消息带
  `senderName`，照常显示）。

### 3.2 活动群上下文

新增 `WechatSettings.activityGroupContext`，附近的人 ⋯ 菜单第四项「活动群上下文注入」：

| 段 | 默认 | 说明 |
|---|---|---|
| 活动信息 | 恒注 | 标题 / 说明 / 地点 / 开始时间（含「X 小时后开始 / 已开始 X 分钟」）/ 发起人 / 报名者 / 状态（报名中 / 进行中 / 已结束） |
| 群成员档案 | 恒注 | 【你扮演的对象】现有行，附近成员走投影联系人，与联系人同一套档案行 |
| 角色卡背景 | 开 | 正文角色卡的【剧情背景】（名字 + 描述 + 场景） |
| 世界书 | 开 | 手机世界书 |
| 正文剧情 | 开 | 最近正文楼层 |
| 聊天记录（群成员与用户的私聊，含临时会话） | 开 | 现状已有的块 |
| 同城动态 | 开 | 活动出自哪条帖、同城在聊什么 |
| 我 | **关** | 【基本信息】已有昵称与描述；开了额外带正文 persona |

**普通与预设两种模式按同一份开关裁，口径一致**（用户 2026-12-25 明确：上下文设置不该因为开了破限就少管几样）：

| 节 | 普通模式 | 预设模式 |
|---|---|---|
| 角色卡背景 | 不拼【剧情背景】段 | 合成卡的 `scenario` 留空（`presetModeCharacter`）；合成卡本身来自群成员人设，**不受此开关影响**，始终在 |
| 世界书 | 不拼【世界设定】段 | 不垫 wxp-world 楼层，且这次请求不把手机世界书交给引擎 |
| 正文剧情 | 不拼【最近剧情】段 | 不垫正文楼层 |
| 聊天记录 / 同城动态 / 我 | 按开关拼对应段 | 按开关垫进背景楼层（`presetModeHeaderFloors` 的 wxp-bg 一族） |

落点：普通路径 `buildChatSystemPrompt` 里 `chat.id` 是某活动的 `groupId` 时，在群成员名单之后插
【活动信息】；预设路径走尾注注入（同位置声明的做法）。两条路径都要带。

### 3.3 「去现场」

偶遇开场改成与建群开场同格式（`名字: 内容` 行），app 把它落进活动群（AI 消息）并回填正文输入框（现状）。

## 4. 召集提示词修订

现状问题（`WechatActivityOps.buildRecruitPrompt` 约 :223）：

1. 让 AI 抄内部 id（`* wxnp-3f9a1c2b｜江棠…`）——改名字；
2. 【发起人】在发起人不是用户时打印的是 `organizerId`（内部 id），不是名字——修；
3. 要 AI 判「时间上说得通」却没给活动开始时间，只给了时段——加【开始时间】；
4. 候选列表没排除发起人（AI 发起的活动中发起人自己也在候选里）——排除；
5. 没有任何世界观背景——按 §2.2 补材料；
6. 解析只认 `{"participants":[{"id",…}]}`——兼容 `name` / `id` / 纯字符串。

新协议（名字照抄，JSON 形状不变）：

```
【活动】标题 ／【活动说明】／【地点】／【开始时间】12月25日 20:30（晚上）／【发起人】名字／【现在是】
【候选】name 只能从下面这些名字里一字不差地选：
* 名字，心情 X，此刻在 Y｜人设一句话
只输出 JSON：{"participants":[{"name","reason"}]}，最多 N 个。
```

## 5. 闪退修复（拍板 #11）

`WxLocalFeedTab.kt` 约 :456 `ParticipantPickDialog` 的内容 `Column` 自带 `verticalScroll`，而 `WxDialog`
的内容区已经是可滚动 Column（`WxKit.kt` 约 :945），嵌套滚动拿到无限高约束 →
`IllegalStateException: Vertically scrollable component was measured with an infinity maximum height constraints`。
修法：删内层 `verticalScroll(rememberScrollState())`。用户实测「群里只有陌生人」是它的连锁
（勾的联系人没存进名单）。

## 6. 任务清单（按提交拆）

**实装状态（2026-12-25 当日全部落地，d842927..35d8dbf 七个提交；JVM 全量绿，待 §7 装机验收）：**

- [x] A1 闪退：删 `ParticipantPickDialog` 内层滚动（独立 fix 提交，先出）
- [x] A2 媒体档位：生成新人 / 刷新心情 / 世界书扫描协议分档 + 解析兜底 + 陌生人朋友圈 type（§1）
- [x] B1 契约：`feedContext` / `activityGroupContext` 字段、新 kinds、材料表与配置映射、`wxModuleTaskPositioning`、
      `wxModuleTaskTail` 非 JSON 变体（单独提交收口编译）
- [x] B2 名单：`roster` / `resolveRosterName` / `personAsContact` / `groupMember` 纯函数 + 单测
- [x] B3 动态迁管线：刷新 / 评论 / 召集 / 建群开场 / 偶遇开场走 `runModuleTask`，协议改名字，
      解析改名字匹配（§2.5、§4）
- [x] B4 活动群：`withActivityGroup` 去转正、`groupMember` 替换全部成员解析点、【活动信息】两条路径、
      偶遇开场落群（§3）
- [x] B5 入口与文案：附近的人 ⋯ 两项新入口、设置页脚注、i18n 四语言（§2.6、§3.2）
- [x] B6 单测：名单去重 / 名字解析 / 召集解析容忍 / 文字版媒体丢弃 / 活动群成员解析 / 活动信息段

打包：本地交付不 bump 版本号；桌面已有 `tellev-1.7.1.*.apk` 时文件名加后缀（先 `ls` 确认未被占用）。

## 7. 验收

1. 顶部选文字版：换一批 / 刷新心情 / 刷世界书 / 刷新动态，请求里没有 `avatarPrompt` / `imagePrompt` /
   `videoPrompt`，附近的人头像是首字占位，动态无配图；选生图版字段回来且可空；选视频版陌生人朋友圈出视频。
2. 附近的人 ⋯ 菜单四项：生成新人 / 刷新心情 / 动态 / 活动群；关掉动态设置的「世界书」，刷新动态请求里没有世界书。
3. 强力破限开：五个动态调用都走预设路径；人为制造解析失败能看到回退提示。
4. 发活动 → 手动选人：弹层可滚动不崩；勾 2 联系人 + 1 陌生人 → 建群：三人都在群里、附近的人**没有**变成联系人；
   群聊请求里有【活动信息】与三人的档案行；群里 @ / 头像 / 群资料页都显示附近成员。
5. 召集请求：候选按名字列、发起人是名字、有开始时间、有世界观材料；回复能正确落报名者。
6. 刷新动态请求：【可发帖的人】没有重复名字，转正者只出现一次（联系人形态）。

## 8. 2026-12-27 追加：召集性别筛选 / 建群按钮 / 删群结束活动

- **性别要求（用户 2026-12-27 拍板）**：发布活动新增 `genderFilter`（any / maleOnly / femaleOnly /
  ratio）+ `maleRatio` / `femaleRatio`（1~9，仅 ratio 档有意义）。发布弹层四选 chip，ratio 档出
  「男 − n ＋ : 女 − m ＋」。**只进召集提示词**：materials 加【性别要求】，候选行标「男/女」，
  task 要求按性别挑、不够少挑；**app 不做代码过滤**（AI 挑错就错了）。活动卡 meta 行与活动群
  【活动信息】同步显示；比例收敛在 `WechatActivityOps.genderRatio` 一处（卡片与提示词同口径）。
- **建群按钮**：满员后「建活动群」= 实心品牌绿 + 呼吸闪烁；点后 `buildingGroup` 立即置灰
  「建群中…」到请求结束，成功变「已建群」，失败恢复可点。文案复用 `wx_activity_building_group`。
- **删群结束活动**：删聊天所有入口走 `deleteChat` → `WechatActivityOps.withChatsRemoved`，
  过滤会话 + 结束对应活动 + 清 `groupId` 单趟完成；删普通会话不动活动。
- i18n：本批新键放独立 `_i18n/wechat_activity_gender.tsv`（避开并行会话的 `wechat.tsv`）；
  男/女步进器标签复用 `wx_gender_male` / `wx_gender_female`，不新增重复键。
- 测试：`WechatActivityOpsTest` 覆盖性别存储与比例钳制、召集提示词、活动信息、删群结束。
- 遗留：呼吸闪烁仍让整张活动卡每帧重组（可改 `graphicsLayer` 绘制阶段读值）；`_busy` 全局闸下
  其它活动动作（召集/去现场）被静默吞掉，需要 per-activity 运行状态才能统一反馈。
