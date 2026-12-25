# 微信「地图 / 附近的人」五期设计（命中与动效 / 临时聊天渲染 / 同名合并 / 刷新编排 / 头像提示词）

状态：**已实装（2026-12-25，6 块全部落地），待真机验收**。实装纪事与自行拍板的点见
`docs/AI_TASKS.md` §14；本文自包含，验收以 §7 为准。
来源：四期交付（`00a290b`，纪事见 `docs/AI_TASKS.md` §12）后用户实测反馈的对齐讨论。
前序：`WECHAT_MAP_NEARBY_DESIGN.md` §19（一期）、`WECHAT_NEARBY_V2_DESIGN.md` §14（二期）、
`WECHAT_NEARBY_V3_DESIGN.md` §11（三期）、`WECHAT_NEARBY_V4_DESIGN.md`（四期）。
文中的文件行号是 2026-12-25 调查时的参考位置，动手前以符号名为准重新定位。

用户取向不变：体验排第一、token 靠后；一切手动触发。

## 0. 已拍板（2026-12-25）

| # | 事项 | 结论 |
|---|---|---|
| 1 | 地图点击命中 | 建筑与人物**同等权限**：按各自图标大小归一化后的距离取最近者，不再「人物恒优先」；余量 1.4 → 1.15 |
| 2 | 头像虚线 | 去掉（它是「未加好友的附近人」标记），保留心情色细实线 |
| 3 | 地图动效 | 新人 = 常驻循环**扩散波**；新消息 / 打招呼未读 = **QQ 式头像弹跳**；其余动效不动 |
| 4 | 地图酒店 | 类型与协议都有，缺在硬性规则的参考清单；补上，只影响新生成地图 |
| 5 | 临时聊天不渲染 | 生成落库后页面数据没回写；每轮结束（含配图落地）回写 |
| 6 | 【内心】点击区 | 语音气泡的「内心」行改为整行宽可点（文本气泡本来就是整行） |
| 7 | 附近页人数 | 计数 = 列表全部人数，并细分「新 / 打招呼 / 有新消息」 |
| 8 | 分类过滤 | 标签行上方占一行 chips：全部 / 新生成 / 我打过招呼 / 对方打过招呼 / 有新消息 / 已转正，默认「全部」 |
| 9 | 刷新编排 | ⋮「串行刷新」开关**保留**（开=先建人再刷心情，关=并行）；弹窗加复选「同时刷新附近人状态」默认勾；串行刷心情**排除本轮新人**；新增独立「只刷新心情」按钮，**弹时间弹窗** |
| 10 | 弹窗文案 | 「过去多久了」→「本次刷新后时间会过去多久」，四语言同步 |
| 11 | 头像写法 | 附近的人 `avatarPrompt`（批量生成 + 世界书扫描）跟随「生成结果写法」设置 |
| 12 | 其他图片提示词 | 头像提示词请求、附近的人 avatarPrompt / 朋友圈 imagePrompt 协议补与私聊群聊一致的 `${GLOBAL_PROMPT}` 描述；**请求组装时追加**，不改槽位默认文本 |
| 13 | 同名合并 | 转正先找同名联系人、有则合并；AI 生成联系人同名跳过并关联；关联后头像**一律覆盖** |
| 14 | 已有重复联系人 | 不自动删，用户手动删 |
| 15 | AI 生成联系人提示词 | **不动**（用户确认没问题，「资料旧」是选了继承模式保留旧数据所致） |
| 16 | 右滑返回直通桌面 | **本期不做**，记 `docs/AI_TASKS.md` §13 待办 |

## 1. 地图

### 1.1 点击命中（`WxMapCanvas.kt` `wxMapPickTarget`，约 :190-222）

现状：`reachPx = radiusPx × max(1, scale) × 1.4`；`kind` 为 person / me 的归 `bestPerson`，
其余归 `best`，人物恒优先于地点与雾团。地点 26dp、人物 18dp、雾团 30dp；「我」= 头像半径 + 6dp
= 16dp（`WX_MAP_ME_AVATAR_DP = 20`），×1.4 = 22.4dp，正好等于整圈扩散波（头像半径 10 + 12dp）。

改为：

- 候选 = 点击距离 ≤ `radiusPx × max(1, scale) × 1.15` 的全部目标（me / person / place）。
- 在候选里取 **归一化距离 `d / radiusPx` 最小者**；并列时 person / me 优先于 place。
- 雾团（fog）只有在没有其它候选时才被选中（维持现状语义）。
- 「我」的基础半径保持 16dp，命中范围 18.4dp；人物 20.7dp；地点 29.9dp（scale 1）。
- 扩散波不参与命中（现状即如此，不改）。

### 1.2 去虚线（`WxMapPersonAvatar` drawBehind，约 :1287-1300）

`pathEffect = if (person.friend) null else dashPathEffect(4,3)` → 恒 `null`。描边颜色与线宽不变。
「是否好友」在地图上不再有视觉区分（好友已有未读琥珀圈等其它线索）。

### 1.3 动效重排（`WxMapCanvas.kt` 约 :1269-1360；动画本体在 `WxKit.kt` `WxAvatarGlow` 约 :620-644）

| 状态 | 现状 | 改为 |
|---|---|---|
| 新人（`isNew`，未看过） | `WxAvatarGlow.Speaking` 贴边柔光环（alpha 0.25↔0.75，700ms） | **常驻循环扩散波**：从头像边缘外扩 12dp、alpha 由 0.6 渐隐到 0，周期 1800ms，主题色（与「我」的波同画法、颜色不同） |
| 有未读（新回复 / 打招呼未读） | 贴边呼吸 1000ms（±3dp） | **QQ 式弹跳**：头像整体 translateY 0 → -4dp → 0，约 500ms，然后停 1.2s 再跳，循环 |
| 心情变化两波扩散（2400ms） | 不动 | 不动 |
| 联系人未读琥珀外扩圈 | 不动 | 不动 |

- 同一人既是新人又有未读：**弹跳优先**，扩散波暂停。
- 新人标记熄灭时机不变（点头像即熄，`WechatMapPage.kt` 约 :187）；进临时聊天后未读清零，弹跳随之停。
- 弹跳只位移头像本体，心情环随头像一起画在同一 offset 里（不要让环和头像错位）。
- 地图人物列表（非画布那一侧，四期同改的那处）同步：新人用扩散波、未读用弹跳。
- 颜色是 Composable 取色（`MaterialTheme.colorScheme`），别放进 `drawBehind` 之外的非 Composable 作用域（既有坑）。

### 1.4 酒店进参考清单（`WxMapGenerator.kt` `appendInitRules` 规则 1，约 :186-187）

```
现代城市参考：医院、公园、商场 / 超市、写字楼、酒吧、车站、酒店；
古代城镇参考：衙门、客栈、集市、寺庙、书院、医馆；
修仙门派参考：宗门、坊市、丹房、演武场、灵泉、客栈。
```

只改参考清单，类型清单（`appendTypeSection`，已有 `hotel` / `inn`）与 `WxMapPlaceTypes.kt` 不动。
「没有世界观依据的不要硬塞」这句保留，所以是「AI 更可能放酒店」，不是保证必有。
现有地图不变；要酒店用「规划新地点」或重新生成地图。

## 2. 临时聊天

### 2.1 生成后消息不渲染

根因：临时会话轮落库走 `store.update`（`WechatComms.kt` 约 :823），页面读的是
`WechatViewModel._data`（StateFlow），没人把新文档回写；退出重进时 `ensureNearbyChat`
（`WechatViewModel.kt` 约 :994-1005 → `updatePhone` :928-936）重读磁盘才出现。
正式聊天在 `WechatViewModel.runReply`（约 :1555-1578）结束后 `_data.value = readPhone(sessionId)`，
配图落地靠 `onMediaSettled`（约 :1568）回刷；临时会话两条都没有。

改法：

- `WechatViewModel` 暴露一个「重读会话并回写」方法（即 `runReply` :1577 那一行的提炼），
  `WxGreetingModule.runGreetingRound`（约 :149-178，`endReplyRound` 处）每轮结束调用；
  失败 / 取消也调（保证 pending 与消息状态正确）。
- 临时会话配图后台生成（`startMedia`）结束的回刷同样接上，与正式聊天 `onMediaSettled` 等价。
- 「生成回复」按钮逻辑不动：`pendingCount > 0 && synced` 显示（`WechatChatWindow.kt` 约 :636），
  busy 键 = `busyChats[chat.id]`。回写后 pending 清零，按钮自然消失——这是预期，不是 bug（用户已确认）。

### 2.2 语音气泡「内心」点击区（`WechatChatWindow.kt` 约 :1856-2002）

现状：文本气泡 `clickable` 挂整条气泡 Box（约 :1594）；语音气泡的「内心」行 `clickable` 只挂那一小行
（约 :1998-2002）。改为「内心」行占满气泡宽度（`fillMaxWidth`）且整行 `clickable`，展开 / 收起行为不变。
临时聊天与正式聊天复用同一 `WechatMessageRow`，改一处两边都生效。

### 2.3 临时聊天与正式聊天的其余差异（**不改**，设计使然）

均为 `contactFeatures = false`（`ChatExtras.kt`）或陌生人无联系人身份导致：
无聊天详情页；⋯ 菜单无攻略 / TTS / 删除 / 时间同步；头像点开附近档案面板；不推进微信时钟
（`advanceClock = false`）；音色走全局（`ChatPeer.kt` 约 :54 `voiceSettings = null`）；
发送只落库、`autoReply = false` 时显示「生成回复」按钮。用户若要补哪个再单开。

## 3. 附近的人页

### 3.1 人数与分类过滤（`WechatNearbyPage.kt`）

现状：`NearbyHeroHeader(people = localPeople.filter { it.promotedContactId == null })`（约 :256-259）
剔除转正者，而列表 `sortedPeople`（约 :193）含转正者 → 对不上。`localPeople` = `nearbyPeople.filter { region.isBlank() }`
（约 :167），含世界书角色与 user 创建的人。

改为：

- 计数 = `localPeople.size`（与未过滤的列表一致），下一行细分：`新 N · 打招呼 N · 有新消息 N`。
- 分类定义（都是现算，不新增持久化字段）：
  - 新生成：`person.isNew`（`WechatMapModels.kt` 约 :222）
  - 我打过招呼：`greetedByMe`（约 :205）
  - 对方打过招呼：`greetedMe`（约 :206）
  - 有新消息：`WechatGreetingOps.unreadGreetingCount(...) > 0`（约 :169）或 `NearbyChatStore.knockSeen` 为假（约 :175-176）
  - 已转正：`promotedContactId != null`（约 :219）
- chips 一行（默认「全部」），放在现有标签行 `NearbyTagFilterRow`（约 :296-302）上方；chips 与标签
  **同时生效**（先分类再标签），过滤结果为空时显示空态文案。
- 计数不随过滤变化（表示总人数）；chips 上可带各类数量（可选，空间够就带）。

### 3.2 刷新编排（`WxNearbyModule.kt`，页面 `WechatNearbyPage.kt`）

现状：`refreshRandom`（约 :143）串行分支（约 :184-196）= `generateBatch` → `appendRefreshedPeople`
→ `refreshMoods(force = true)` → `advanceClock`；`refreshWorldbooks`（约 :280）串行分支（约 :303-309）
= `scanWorldBooks` → `refreshMoods(force = true)`。`refreshMoods` 是 private（约 :879-896），`force` 分支
取全部本地人（约 :892），**刚落库的新人会被二次覆盖**。独立「刷新心情」按钮不存在
（`NearbyRefreshButtons` 约 :657-663 只有两个刷新按钮）。

改为：

- **串行开关保留**（`nearbySerialRefresh`，`WechatSettings.kt` 约 :389，默认开）：只决定「先建人再刷心情」
  还是「两者并行」。
- 三个带时间选择的弹窗（刷新随机 / 换一批确认 `NearbyRefreshConfirmDialog` 约 :1023-1086、世界书
  `NearbyWorldbookDialog` 约 :866-884、创建 `NearbyCreateDialog` 约 :822-855）都加复选「同时刷新附近人状态」，
  **默认勾**。不勾 → 只建人不刷心情（串行 / 并行都一样）。
- 串行分支里 `refreshMoods` 加 `excludePersonIds = 本轮新建 / 刚扫出的人`，并把排除名单传到请求组装
  （这些人不出现在待刷新名单里，不走「刷了再丢弃」）。并行分支不排除（心情请求发出时人还没落库，天然不冲突）。
- 新增「**只刷新心情**」按钮（按钮组第三个）：点击弹**同一个时间弹窗**（`NearbyElapsedRow`，可填 0，
  无复选框）→ `refreshMoods(force = true, targetTime)` → `advanceClock`。转正者维持现状不刷（三期规则）。
- 弹窗标签文案 `wx_nearby_elapsed_label`「过去了多久」→「本次刷新后时间会过去多久」，
  四语言同步（改 `_i18n/wechat.tsv` 再跑 `python3 tools/i18n_consolidate.py`）。该标签四处弹窗共用。
- 按钮组布局：三个刷新按钮 + 创建入口 + 换一批，放不下就两行或把创建 / 换一批收进 ⋮，以页面实际为准。

## 4. 同名合并（联系人 ↔ 附近的人 ↔ 世界书）

根因：三处各认各的 id——
转正 `promoteToContact`（`WechatGreetingOps.kt` 约 :1050-1091）联系人 id = person.id，**不查已有同名联系人**，
直接 `contacts + contact`；「AI 生成联系人」追加模式 `appendNewContacts`（`WechatContactMerge.kt` 约 :82-99）
只按 nickname trim 后全等去重；世界书扫描落档（`WxNearbyModule.kt` 约 :775-810）遇到同名联系人会关联
`promotedContactId`，但不回写头像。

改法：

1. **统一名字归一化**：新增/复用 `normalizeName`（`WechatNearbyScan.kt` 约 :227，trim + 去内部空白），
   下列所有同名比较都用它；比较前再做大小写折叠（英文名）。
2. **转正合并**：`promoteToContact` 先在 `contacts` 里找同名（归一化）且 `id != person.id` 的联系人。
   找到 → 不新建，把该联系人的 `promotedContactId`（或 `nearbySource` / 关联字段，按现有模型）指向 person，
   迁入附近档案字段（`withNearbyRoutineDefaults` 那套）与**头像**（`avatarPath` / `avatarPrompt`，
   一律覆盖），保留原联系人 id、备注、聊天记录；临时会话历史按既有「同会话历史完整」规则迁入。
   没找到 → 维持现状新建。
3. **AI 生成联系人落库**（`appendNewContacts`，`WechatViewModel.regenerateContacts` 约 :2609）：
   同名联系人已存在 → 跳过（现状）；附近的人 / 世界书档案里有同名且**尚未关联任何联系人**的 →
   把该 person 关联到同名联系人（有）或直接给新联系人 `nearbySource` 指向该 person（无），
   不再生成独立的一份。REPLACE_ALL 模式（先清空再重建，清空会连转正者一起删，现状不改）重建出的
   联系人同样按本条与附近的人 / 世界书档案关联。
   **提示词与解析不动**（用户确认）。
4. **头像覆盖规则**（用户拍板：覆盖）：关联建立时 `contact.avatarPath = person.avatarPath`
   （为空则清空？——**不清空**，person 为空时保留联系人现有头像）；之后 `generateAvatars`
   （`WxNearbyModule.kt` 约 :976-999）给 person 出图时，若 `promotedContactId != null` 同时回写该联系人。
   联系人侧手动改头像（`WechatViewModel.kt` 约 :3226 / 媒体库）**不**反向写 person（单向：附近 → 联系人）。
5. 资料页（`WechatContactProfilePage.kt` 约 :128 / :212-214）头像读取加兜底：联系人 `avatarPath` 为空时
   读关联 person 的 `avatarPath`。
6. 已存在的重复联系人不自动清理（用户手动删）；可在资料页 ⋯ 里不新增任何合并入口。
7. `mergeAiContacts`（`WechatContactMerge.kt` 约 :50-76，主代码无调用方）顺手删除或保留不动，由实现者定，不扩需求。

## 5. 头像写法与图片提示词

### 5.1 附近的人 `avatarPrompt` 跟随「生成结果写法」

现状：`settings.avatarPromptFormat`（`WechatSettings.kt` 约 :196，默认 `WX_AVATAR_FORMAT_TAGS`）只在
`buildAvatarPromptSystemPrompt`（`WechatPromptKit.kt` 约 :3183-3197）经 `avatarFormatRule(format)`
（约 :1233-1237）生效，调用方只有联系人头像提示词请求 `WechatComms.generateAvatarPrompts`（约 :3096-3114）。
附近的人批量生成协议（`WechatNearbyGenerator.kt` 约 :261）与世界书扫描协议（`WechatNearbyScan.kt` 约 :141/146）
硬编码「avatarPrompt 英文生图提示词」。

改为：两处协议行改为「avatarPrompt：人物头像的生图提示词」+ 追加 `avatarFormatRule(settings.avatarPromptFormat)`，
与联系人头像同一条规则。旧档案里的英文提示词不动。

### 5.2 其他图片提示词补 `${GLOBAL_PROMPT}` 描述

现状：私聊 / 群聊档位默认文本含 `mediaTagRule()`（`WechatPromptKit.kt` 约 :97-108）：「`${GLOBAL_PROMPT}` 是交给
生图端的提示词，用中文、英文或标签写都可以；【世界设定】里有生图规则时，语言、格式、标签、描述长短一律照它；
没有规则就按画面自己写全」，`worldBookHasImageRules()`（约 :77）探测世界书是否带生图规则。
头像提示词请求、附近的人批量生成（`:180-183` 注世界书设定）、世界书扫描（`collectModuleContext`，
`WechatComms.kt` 约 :1721-1759）都没有这段。

改为：在**请求组装时**（不是改槽位默认文本——老用户设置里固化了旧文本）给以下三处追加同一段描述
（复用 `mediaTagRule()` 文案；头像提示词与 avatarPrompt 把「图片」措辞换成「头像」即可）：
- `buildAvatarPromptSystemPrompt`
- 附近的人批量生成的 avatarPrompt / moments imagePrompt 协议尾部
- 世界书扫描请求头部

`${GLOBAL_PROMPT}` 占位符 app 不做替换、原样交生图端（与私聊一致，由用户的生图工作流 / 世界书消费）。
世界书有生图规则时优先照规则——这条只靠提示词约束，app 不做校验。

## 6. 不改什么

- AI 生成联系人的提示词、解析、渲染（用户确认无问题）。
- 临时聊天与正式聊天因「无联系人身份」产生的功能差异（§2.3）。
- 陌生人转正后的心情刷新范围（转正者不刷，三期规则）。
- 现有地图数据、现有重复联系人、旧档案里的英文头像提示词。
- 右滑返回直通桌面（`docs/AI_TASKS.md` §13）。

## 7. 验收清单（模拟器 / 真机）

- 地图：建筑与人像挨着时点建筑选建筑、点人像选人；「我」的命中范围明显小于扩散波；头像无虚线；
  新人循环扩散波、点头像熄灭；陌生人来新消息头像弹跳，进聊天后停。
- 新生成一张地图（现代世界观），核对 `places[].type` 含 `hotel`（不保证必有，多次应出现）。
- 临时聊天：点「生成回复」→ 结束后消息立刻出现（含 `[图片]` 配图落地后出现）；语音气泡点「内心」行任意位置可展开。
- 附近页：顶部人数 = 列表条数；chips 切换各类，与标签叠加生效。
- 刷新：串行 + 勾选 → 先出新人再刷心情，新人自带首帧心情不被覆盖；不勾 → 只出新人；「只刷新心情」弹时间弹窗后刷；
  弹窗文案为「本次刷新后时间会过去多久」。
- 同名：附近的人 A 加好友 → AI 生成联系人（追加）输出 A → 不再出现第二个 A；先有联系人 B 再刷世界书出现 B
  → B 关联、头像被陌生人头像覆盖；之后陌生人头像重生成也回写联系人。
- 头像写法：设置改「中文描述」后新生成的陌生人 `avatarPrompt` 为中文；请求体里能看到 `${GLOBAL_PROMPT}` 描述段。
- `./gradlew :app:testDebugUnitTest`（命中排序、刷新排除、同名合并、回写各有单测）。
