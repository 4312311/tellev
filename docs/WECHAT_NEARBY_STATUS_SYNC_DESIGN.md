# 微信「附近的人」：打招呼口径 + 动态状态单源化 详设

- 状态：**已实装**（2026-12-27 设计定稿，2026-12-28 按 §9 九个提交实装并通过单测；§10 手验清单待真机验证）
- 范围：`feature/wechat/nearby`、`feature/wechat/map`、`feature/wechat`（联系人资料页 / 聊天位置声明）、
  `core/wechat`（GreetingOps / NearbyKnock / WechatRoutine / LocationOps / PromptKit / NearbyGenerator）
- 关联既有口径：2026-12-27 提交 `a54e986`（看过即不算新招呼 + 待回复标签）、`f3abb7a`（过滤改版）

> 读前须知：本文所有「现状」结论都对着 2026-12-27 的代码逐行核过，引用处标了 `文件:行号`。
> 拍板口径来自用户原话，实现时不要再改语义。

---

## 1. 「打招呼 / 新回复」的最终口径（用户拍板）

| 场景 | 定性 | UI 提示 |
|---|---|---|
| 我 **从没回过**这条对话（临时会话和转正私聊里都没有我发的消息），对方发来消息 | **打招呼**（每一次都算） | 顶部横幅「N 人给你打过招呼」（只数没回过的人）；卡片「N 条新招呼」红标；「新招呼」chip |
| 我 **回过**（临时会话或转正私聊里有我发的消息），对方再发来消息 | **新回复**（不是打招呼） | 不顶横幅、不进「新招呼」chip；卡片挂「N 条新回复」蓝标；回复角标 / 聊过 chip 红点（未读口径） |
| 招呼看过了、我还没回 | 待回复 | 卡片灰色「待回复」标签（仅标签，不做独立过滤分类；`a54e986` 已实装） |
| 会话已结束（婉拒 / 拒加好友） | 不算招呼也不算待回复 | 不提醒（`a54e986` 已实装） |

其它已拍板规则：

1. **点顶部横幅「全部标已读」只清 `knockSeen`，不拉 `readMessageCount`**——必须手动打开会话才算读过消息。
2. 被拒（我发加好友申请被对方拒绝/婉拒）后**冷却 1 个刷新段**（现有 `rejectedSegment` 字段此前从未被读取，见 §5.1）；累计 3 次永久出局（现状保留）。
3. 刷心情的提示词要为**已回过的人**注入临时会话近况、按「接着对话发新消息」写；没回过的人保持「第一条消息」写法。
4. 动态数据（心情/近况/地点/最近动态/朋友圈未读/作息）**以附近档案为唯一权威**；静态档案现状已统一（写回 `contact.profile` + 读侧实时优先档案读），不动。
5. 地图点头像：**有动态档案就打开档案面板**（无论联系人还是陌生人），只有「没有附近档案的普通联系人」才打开地图小卡。

---

## 2. 现状诊断（为什么要动）

### 2.1 转正的人同时挂在两条动态链上

```
联系人群（剧情驱动的动态）
 ├─ placeName / placeRegion（当前地点）        ← 剧情地点事件、私聊 [定位] 行写它
 ├─ placeSource / placeSetAtMillis（来源+新鲜度）← story/wechat 标签，跨刷新段过期
 └─ 过期 → contactDefaults（保底作息：家/工作/常去按时段推算，WechatRoutine.kt:50-64）

附近档案层（心情刷新驱动的动态）
 ├─ placeName / statusText（当前地点+近况）    ← 心情刷新写它
 ├─ moodSegment（新鲜度，按刷新段）
 └─ 过期 → person.routine（作息表，心情刷新会更新它，WechatRoutine.kt:104-136）
```

写口各管各的（证据）：

| 触发 | 转正者写到哪 | 代码 |
|---|---|---|
| 剧情地点事件 | 只写联系人链（`StoryWho.Contact`） | `WechatLocationOps.kt:153` |
| 私聊 `[定位]` 行 | 只写联系人链 | `WechatLocationOps.kt:222-229` |
| 心情刷新 | 只写档案（`person.placeName` / `routine`） | `WechatNearbyGenerator.applyMoodRefresh`（`:1188-1193, 1274`） |
| 未转正陌生人 | 都写档案，无问题 | `WechatLocationOps.kt:155 / 232` |

读口各管各的（证据）：

| 入口 | 现读哪条链 |
|---|---|
| 私聊 / 群聊每轮 `<location>` 声明 | `contact.placeName`（`WechatPromptKit.kt:1949-1952`）；陌生人回落档案 |
| 正文 `<location>` 回写 | 只在聊天回复落地时触发（`WechatComms.kt:872/892、2177/2182`），且 `floorLocationChanges` 跳过附近的人（拍板 #1，`WechatLocationOps.kt:248-249`）；**刷心情不触发** |
| 地图图钉 / 附近动态 feed | `WechatRoutine.effectivePlace(contact)`（联系人口径） |
| 模块提示词材料的住处段 | `contactDefaults`（`WechatComms.kt:2034-2057`） |
| 附近档案面板 / 附近卡片 | `WechatRoutine.effectiveNearby(person)`（档案口径） |

结果：同一个转正者「当前在哪」有多个答案；刷心情改了位置，私聊/群聊/正文/feed 都不知情（用户实报）。

### 2.2 打招呼链的现状问题

- 「新招呼」chip 与卡片 `N 条新招呼` 已在 `a54e986` 改成「没回过 + 有未看」；**顶部横幅没加回过过滤**：`WechatGreetingOps.unreadKnockCount`（`:538-542`）只排除转正，已聊过的人被"敲门"一次横幅照样 +1 → 用户看到的「显示 1 人给我打过招呼但实际没有」。
- 敲门候选 `knockEligible`（`WechatGreetingOps.kt:298-310`）**不排除已回过的人**；敲门提示词却让模型写「她发出的第一条消息」（`WechatNearbyKnock.kt:139`），对老会话生成出「在的。这个点还没睡…」这种接话怪文——且**心情刷新请求根本不带陌生人临时会话记录**（`moduleChatsText` 只收 mainChats，`WechatComms.kt:2002-2004` 注释明说），AI 看不到已聊内容，衔接不上。
- `rejectedSegment` 字段有注释「被拒后冷 1 个刷新段」（`WechatMapModels.kt:266-270`），但全库无读取点 → 冷却从未生效。

### 2.3 卡片标签被挤掉 / 面板缺标签 / 地图小卡不同步

- 附近卡片名称行是不换行 `Row`（`WxNearbyCards.kt:296`），标签顺序为 名字→性别→状态→世界书→新朋友圈×N，**最后的「新朋友圈×N」在标签多/名字长时会被挤出屏幕宽度直接不可见**（用户真机报"详情有红点、卡片没标签"，数据侧 `changeMark.newPosts>0` 确认无误）。
- 档案面板头像旁只有名字 + 性别（`WxNearbyProfileSheet.kt:126-152`），没有任何状态标签。
- 地图点头像开的是地图小卡（`WxMapBottomCard.PersonCard`），不是档案面板；小卡缺地点/敲门原因/标签/看朋友圈入口。且**地图上转正者的图钉 `nearbyId=null`**（画人去重：`WxMapCanvas.kt:799-807`），但联系人能经 `linkedNearbyPerson` 找回档案。

---

## 3. 数据设计（唯一新增字段）

```kotlin
// WxNearbyPerson 新增（core/wechat/WechatMapModels.kt）
val placeSetAtMillis: Long = 0L
// 当前地点（placeName/region）的写入时间，微信时钟毫秒。
// 0 = 老档未知 → 新鲜度回落到 moodSegment（保持 2026-12-27 之前的行为）。
```

不需要其它字段：心情/近况/地点/作息/朋友圈/变化标记全部已在档案上。

**权威规则**：一个「有档案的人」的动态状态只看 `WxNearbyPerson`；`WxContact.placeName/placeRegion/placeSource/placeSetAtMillis`
只对**没有档案的普通联系人**生效（有档案的联系人身上这些字段变为历史残留，读侧一律忽略）。

**作息镜像**：`person.routine` 变化（转正、心情刷新 routine 更新）时覆盖写 `contactDefaults[contactId]`
（现有 `withNearbyRoutineDefaults` 是「已有则不覆盖」，改成以档案为准的覆盖；`contactDefaults` 从此是档案作息派生出的缓存，
供仍在读它的提示词材料/住户分组使用）。这样不必逐个改那段读方。

---

## 4. 统一解析器（收口核心）

新增/修改 `core/wechat/WechatRoutine.kt`：

### 4.1 `effectiveNearby`（档案侧，改判新鲜度）

现规则：`moodSegment == 当前段` → 不回落（用存档 placeName/statusText）；否则 routine 推算地点+状态。

改为：

```
placeFresh = placeSetAtMillis > 0 ? sameSegment(placeSetAtMillis, now) : (moodSegment == 当前段)   // 老档回落旧判据
moodFresh  = moodSegment == 当前段
新鲜       = moodFresh || placeFresh
新鲜 → return null（UI/读方用存档 placeName/statusText 原值）
不新鲜 → routine 推算（沿用现候选规则）
```

取舍说明：`placeFresh && !moodFresh`（典型：剧情/私聊刚把地点写到别处、心情还没刷到这一段）时
**保留存档地点与存档 statusText**，不让 routine 把剧情刚写的位置冲掉。statusText 可能落后一段，
可接受（下一次心情刷新会同步近况）；「位置与状态文案一起换」的既有防错位规则只约束 routine 回落分支。

### 4.2 `effectivePlace`（联系人侧，改委托）

```
effectivePlace(data, contact, now):
  linked = linkedNearbyPerson(data, contact)
  if (linked != null):
      eff = effectiveNearby(data, linked, now)
      if (eff != null) return eff.first to ""           // routine 回落的地点
      if (linked.placeName 在词典且本地) return linked.placeName to ""
      if (linked.region 非空) return "" to linked.region
      // 档案没位置 → 落到下面旧链（容错）
  旧链不变：联系人自己的 story/wechat 标签（未过期）→ contactDefaults 作息；manual 不回落
```

改动后**所有调 `effectivePlace` 的读方自动统一**：地图图钉（`WxMapCanvas.kt:759`）、附近动态 feed
（`WxFeedModule.kt:561/642/696/724`）等。

### 4.3 聊天/群聊位置声明

`WechatPromptKit` 单聊/群聊 `<location>` 段的对方（及群成员）地点取值改为 `effectivePlace(data, contact, nowMillis)`，
不再直读 `contact.placeName`（`WechatPromptKit.kt:1951`）。陌生人对端维持档案直读（现状已对）。

---

## 5. 逐项设计

> 编号即提交切分顺序（§10）。每项都要带 JVM 单测（§9）。

### 5.1 冷 1 段（rejectedSegment 真正生效）

- `WechatTimeFormat` 新增纯函数 `segmentIndex(key: String): Int?` 与 `segmentIndexAfter`（如按日期数字 ×4 + 段序
  dawn=0/morning=1/afternoon=2/evening=3；解析失败返回 null 视为无冷却）。
- `knockEligible`（`WechatGreetingOps.kt:298`）新增：
  `rejectedSegment 非空 && 当前段序号 <= 被拒段序号 + 1 → false`
  （当前段=被拒段时同样排除：刚被拒就在同段再来敲门不合常理）。
- `ensureMinimumKnocks` 自然继承（同一 `knockEligible`）。
- 单测：被拒段、下一段、再下一段三段判定；负数/跨日（evening→次日 dawn）边界。

### 5.2 横幅过滤（只数没回过的人）

- 把「已回过」判定下沉到 core：`WechatGreetingOps.hasRepliedGreeting(data, person): Boolean`
  = 临时会话里有 `WX_ME` 消息，或（转正）正式单聊里有 `WX_ME` 消息。`feature` 侧 `nearbyHasReplied` 改为委托（避免两份逻辑）。
- `unreadKnockCount` 的候选池加 `!hasRepliedGreeting(...)`。
- 不改 `nearbyHasUnread`（「聊过」chip 红点/发现页红点仍表示"有未读"，已回者也算）。
  - 2026-12-28 修正：「聊过」chip 红点已收窄为「聊过的人有新回复」（`nearbyChattedNewReplyCount`，转正读正式私聊 unread），否则「新招呼」里的未读会顶亮「聊过」红点；`nearbyHasUnread` 函数本身与发现页红点口径不变。
- 单测：已回者的新敲门不点横幅；未回者照常；转正照常排除。

### 5.3 敲门提示词分组（打招呼 vs 新回复）

`WechatNearbyKnock.promptSection` 拆两节（都要求输出到现有 `knocks` 数组，解析不新增字段）：

- **A 节【主动打招呼】**：未回过的人，现状写法（「她发出的第一条消息」）。
- **B 节【主动发新消息】**：已回过的人。每人额外注入【你们的聊天记录】（该人临时会话最近 6 条，
  `昵称: 内容` 单行格式，媒体行用 [图片]/[视频]/[语音] 占位）；指令改为：
  「接着这段对话往下说，不要重新自我介绍、不要从头寒暄；reason = 她现在为什么主动来找你。」
- 候选集不变（`knockCandidates` 返回全部合格者，`promptSection` 内按 `hasRepliedGreeting` 分组；两组都受本段名额约束）。
- **本地兜底只补没回过的人**：`ensureMinimumKnocks` 的候选 `orderedKnockCandidates(...)` 增加过滤
  `!hasRepliedGreeting`（兜底开场白是"第一次搭话"口吻，用于老会话会穿帮）；AI 写够则不受影响。
- 数据侧不改：B 组事件照旧 `applyKnockEvents` 落会话（敲门标记 `knockSeen=false` 只驱动"未读"，横幅已被 §5.2 过滤）。
- 单测：分组正确；B 组 prompt 含聊天记录段与「接着」措辞；A 组不含；ensureMinimumKnocks 不挑已回者。

### 5.4 卡片「N 条新回复」蓝标 + 档案面板标签行 + 防挤

**统一标签计算**（新 shared helper，`feature/wechat/nearby` 内，`WxNearbyModule.kt` 旁）：

```kotlin
internal data class WxNearbyTagState(
    val promoted: Boolean,          // 已转正 → 「好友」
    val worldBook: Boolean,         // worldBookRef != null → 「世界书」
    val newGreetingCount: Int,      // 没回过 && 未看 → 「N 条新招呼」（红）
    val newReplyCount: Int,         // 回过 && 未读 → 「N 条新回复」（蓝，新增）
    val awaitingReply: Boolean,     // 看过没回 → 「待回复」（灰）
    val hasReplied: Boolean,        // → 「聊过」（灰）
    val newPosts: Int,              // changeMark.newPosts → 「新朋友圈 ×N」
)
internal fun wxNearbyTagState(data: WechatData, person: WxNearbyPerson): WxNearbyTagState
```

- `newReplyCount`：转正 → 正式单聊 `WxChat.unread`（`data.chats` 中 type=SINGLE 且 contactId=promotedContactId）；
  未转正且回过 → `unreadGreetingCount`。**判定条件 = 未读 > 0 且（已转正 || 回过）**——
  转正后不管我在正式私聊里发没发过消息，对方再发消息都不该算"招呼"（已转正的人本就不进招呼通道）。
- 渲染顺序（卡片 = 档案面板 = 地图档案面板头部/资料页顶部，一套）：
  `好友 | N 条新招呼 | N 条新回复 | 待回复 | 聊过 | 世界书 | 新朋友圈 ×N`。
- **卡片**（`WxNearbyCards.kt`）：名称行改 `FlowRow`（`@OptIn(ExperimentalLayoutApi::class)`），
  名字 + 性别 + 上述标签，**换行不裁切**（修「新朋友圈 ×N 被挤掉」）；已转正卡片的「发消息」按钮补未读角标
  （`WxUnreadCountBadge(newReplyCount)`，与地图卡联系人按钮一致）。
- **档案面板**（`WxNearbyProfileSheet.kt`）：新增参数 `tags: WxNearbyTagState`（默认空），
  在名字+性别行后渲染同一排标签；入口两处（附近页 / 地图页）都用 `wxNearbyTagState(...)` 计算传入。
- i18n：新增 `wx_nearby_tag_new_replies`（`%1$d 条新回复` / `%1$d new replies` / `新着返信 %1$d件` / `새 답장 %1$d개`），
  加 `_i18n/wechat.tsv` + `_i18n/translations.tsv`，跑 `python tools/i18n_consolidate.py`。
- 单测：`wxNearbyTagState` 各分支（转正未读 / 回过未读 / 未回过 / 待回复 / newPosts）。

### 5.5 地图点头像 → 档案面板

- `WxMapPerson` 增加 `archivePersonId: String? = null`（**不动 `nearbyId` 语义**，
  避免影响命中 key、导出分类 `WxMapExport.kt:456`、聚焦目标）：
  - 附近人条目：`archivePersonId = p.id`；
  - 联系人条目：`archivePersonId = linkedNearbyPerson(data, c)?.id`（转正/世界书关联者找回档案；普通联系人 = null）。
- `WechatMapPage.onPersonTap`：**有 `archivePersonId` → 打开 `WxNearbyProfileSheet`
  （`nearbyProfileId = id`，同时 `selection = null`，关闭面板后直接回地图、不落在地图小卡上）+ 记已看**；
  没有 → 现状（地图小卡）。点空白/返回语义不变。
- 关联小修：`openPersonProfile`（地图卡「看档案」）保留，仅普通联系人会用到；联系人资料页入口不变。
- 单测：`wxMapResolvePeople` 的 `archivePersonId` 解析（转正者、世界书关联、纯联系人、纯陌生人四类）。

### 5.6 动态状态单源：写口统一

- **私聊 `[定位]`**（`WechatLocationOps.applyReplyLocations`）：单聊对端解析为
  - 转正联系人且有档案 → 写 `person.placeName`、`person.region = ""`、`person.placeSetAtMillis = nowMillis`；
    **不再写 contact 的 place 字段**（读侧已忽略，避免再出现第三份值）。
  - 未转正陌生人 → 写 person + `placeSetAtMillis`（补时间戳）。
  - 无档案联系人 → 现状写 contact。
- **剧情地点事件**（`applyStoryLocations`）：`StoryWho.Contact` 若有档案 → 写 person（placeName/region + placeSetAtMillis）；
  否则写 contact。`StoryWho.Nearby` → person + `placeSetAtMillis`。
- **心情刷新**（`applyMoodRefresh`）：`update.placeName` 写入时同步 `placeSetAtMillis = nowMillis`；
  `update.routine` 写入时同步镜像到 `contactDefaults`（§3）。
- **转正/关联**：`withNearbyRoutineDefaults` 改为覆盖语义（以 `person.routine` 为准）。
- 幂等：值与时间戳都没变时不产生新对象（避免无谓落档与回写判定）。

### 5.7 动态状态单源：读口统一

| 读方 | 改法 |
|---|---|
| `WechatRoutine.effectivePlace` | 有档案 → §4.2 委托（自动覆盖地图图钉、feed） |
| 聊天/群聊位置声明 | §4.3 改 `effectivePlace`；群聊成员名单见 §5.10（`WechatLocationPrompt.groupChatTailSection`）|
| 模块材料「联系人住处」段（`WechatComms.kt:2047`） | 有档案读 `linked person.routine`（家/工作/常去），否则 `contactDefaults` |
| 住户分组（`WxNearbyModule.householdsOf:96`、`WechatNearbyGenerator:62`） | 同上（档案 routine 优先） |
| 正文 `<location>` 回写判定（`floorLocationChanges`） | 每个联系人用 `effectivePlace(before)` vs `effectivePlace(after)` 对比并取展示值；"跳过附近的人"保持（未转正陌生人不进正文） |
| 正文回写触发点 | **心情刷新落档后**：`before = 刷前快照`、`after = 刷后 data` → `floorLocationChanges(before, after)` → 非空则 `host.comms.locationWriteBack?.invoke(sessionId, changes)`（与聊天回复落地同一钩子）；仅转正者会产生条目 |

- 单测：resolver 委托（档案新鲜/过期回落/老档 placeSetAtMillis=0）；写口目标选择（转正/陌生人/纯联系人）；
  `floorLocationChanges` 对档案变动产生条目；心情刷新的回写调用（可用纯函数 + 桩验证变更集）。

### 5.8 刷心情提示词：位置一致性硬规则

`WechatNearbyGenerator.buildMoodRefreshPrompt`「时间推进」段后补：

> 若【正文剧情】或【微信聊天记录】里已出现某人的最新位置（正文的 `<location>` 块、聊天里的 `[位置]` 消息、
> 或对话内容明确说到去了哪），`placeName` **必须**与该最新位置一致；没有这些依据、且此人这段时间没有合理移动时，
> `placeName` 留空（维持现值），不要为每人都硬编一个地点。

前提说明：该规则只在刷新上下文材料开启（`refreshContext` 的 STORY/CHATS 开关）时才有输入可依；
材料关闭时不强求（保留现值）。

### 5.9 联系人资料页补「TA 的近况」动态区

`WechatContactProfilePage`（`WechatContactProfilePage.kt`）在「攻略进度 + TA 的朋友圈」组之后新增只读组
（仅当 `linkedPerson != null`，即这个人有动态档案）：

- 「TA 的近况」标题组：心情 chip（复用 `NearbyMoodChip`，含原因）、近况（`effectiveNearby` 展示值，回落后的）、
  当前地点（`effectiveNearby` 展示值 / 词典显示名）、最近动态（`recentNotes.take(3)`）。
- 现有「TA 的朋友圈」行补红点与「（N 条新帖）」：`changeMark.newPosts > 0` 时（与档案面板同口径；
  点开朋友圈清 `newPosts` 的既有逻辑不变）。
- 头像下方补一行状态标签（`WxNearbyTagState`：世界书 / 新回复 N / 新朋友圈 ×N；好友标签在这个页面冗余，不显示）。
- 全部实时读 `data`（当前存档），不进「保存」草稿；编辑/保存逻辑不动。
- i18n：新增 `wx_person_dynamic_title`（`TA 的近况` / `Current status` / `近況` / `현재 근황`）。

### 5.10 群聊 `[定位]` 落档（复核时发现：现状被丢弃，本期补齐）

现状：`applyReplyLocations` 以 `chat.contactId` 为对端（`WechatLocationOps.kt:195-200`），群聊 `contactId=""` →
整段直接 return，**群聊回复里的 `[定位]` 行解析了但没有落库**（用户以为群聊会刷新位置，实际不会）。

解析层事实（复核确认）：`ParsedLine.sender` 是**发送者显示名**（可空），不是 id
（`WechatReplyParser.kt:39-40`；既有先例 `WechatReplyAssembler.kt:878` 也是按名字对联系人）。

设计：群聊分支按行归属落地——遍历 `lines` 中 `type == WX_MSG_LOCATION` 的行：

```
sender 为空                        → 跳过（不知道是谁挪的，宁可不落）
sender 对上某联系人（displayName/nickname 相等）→ 有档案写 person，否则写 contact（与 §5.6 同口径）
sender 对上某附近人（name 相等，活动群陌生人成员）→ 写 person + placeSetAtMillis
都对不上                           → 跳过（不误归给群主/任意成员）
```
地名仍按词典精确匹配/追加新地点（沿用现逻辑）。群聊位置变化同样走聊天回复的 `floorLocationChanges` 回写链路
（该链路已存在，联系人侧对比改档案后自动生效）。

连带读侧：群聊位置声明段 `WechatLocationPrompt.groupChatTailSection`（`WechatLocationPrompt.kt:89-96`）
当前逐成员直读 `placeName/placeRegion`——改为统一解析（成员经 `data.groupMember` 返回联系人时走
`effectivePlace`，附近人成员走档案显示值）。

### 5.11 不做的事（明确排除）

- 点顶部横幅不拉满 `readMessageCount`（保持手动读）。
- 未转正陌生人不进正文 `<location>` 回写（沿用拍板 #1）。
- 不为老档写迁移代码：新字段默认值即可，对不上按现状回落，不崩。
- 不改静态档案的写回机制（`contact.profile` 镜像保持现状）。

---

## 6. 关键取舍与风险

| 风险 | 说明与对策 |
|---|---|
| 双 AI 管线给同一人写位置 | 剧情/[定位]（真实事件）与心情刷新（推演）都会写档案：以"最后写入者为准 + 内容需过地点词典"；心情刷新提示词加 §5.8 一致性规则，要求以正文/聊天已定位置为准 |
| 正文回写与正文同步形成回路 | 回写只改"最新 AI 楼层"的 `<location>` 块；`applyStoryLocations` 幂等（同值不产生变更）。施加 guard：值未变时不更新时间戳、不触发回写 |
| 心情刷新加 B 组聊天记录导致请求变大 | 用户已明确 token 排最后、体验优先；按每人最近 6 条裁剪 |
| 档案地点与联系人标签残留 | 读侧统一忽略有档案联系人的 place 字段；不再写新值，历史残留可接受 |
| 「回复过」判定口径 | 统一在 core 的 `hasRepliedGreeting`（临时会话含我发消息 或 转正私聊含我发消息），横幅/标签/提示词/兜底全部复用它，禁止各处另写 |
| Compose FlowRow | 需 `@OptIn(ExperimentalLayoutApi::class)`（项目 Compose BOM 已含）；标签单行长度上限由既有 maxLines 约束 |

---

## 7. 状态标签数据源速查（实现时逐条核对）

| 标签 | 数据源 | 代码位置 |
|---|---|---|
| 好友 | `person.promotedContactId != null` | 档案/卡片 |
| 世界书 | `person.worldBookRef != null` | `WxNearbyCards.kt:321` |
| N 条新招呼 | `!hasRepliedGreeting && (unreadGreetingCount>0 || knockSeen==false)` → 未读条数 | `WxNearbyModule.kt:134` `nearbyIsNewGreeting` |
| N 条新回复 | `未读>0 && (promoted || hasRepliedGreeting)`（转正=正式单聊 `unread`，未转正=打招呼会话未读） | 新增 `wxNearbyTagState` |
| 待回复 | `!promoted && greetedMe && !replied && !newGreeting && !ended` | `WxNearbyModule.kt:144` |
| 聊过 | `hasRepliedGreeting` | `nearbyHasReplied` 委托 |
| 新朋友圈 ×N | `person.changeMark?.newPosts ?: 0` | `WxNearbyCards.kt:325` |

---

## 8. 测试计划（JVM）

1. `NearbyCategoryFilterTest` 补：新回复标签计数（转正未读 / 临时会话未读）；已回者不计入新招呼（已有）；横幅过滤。
2. `WechatGreetingOpsTest` 补：`hasRepliedGreeting`；`unreadKnockCount` 排除已回者。
3. 新 `WechatNearbyKnockPromptTest`：promptSection 分组、B 组含聊天记录与「接着」措辞、A 组不含；兜底候选不含已回者。
4. 新 `WechatRoutineResolverTest`：`effectivePlace` 委托档案（新鲜/过期/老档 time=0）、`effectiveNearby` 的 placeFresh 分支、
   §5.6 各写口目标选择、`floorLocationChanges` 档案变动、mood 刷新回写变更集。
5. 新 `WechatSegmentIndexTest`：`segmentIndex` 及跨日（evening→次日 dawn）冷却边界。
6. `wxNearbyTagState` 单测（五分支）。
7. `wxMapResolvePeople` 的 `archivePersonId` 四类场景。
8. `WechatLocationOps` 群聊 `[定位]` 落档。
9. **既有测试要跟着改口径的**：`WechatLocationOpsTest`（applyReplyLocations/applyStoryLocations 对转正者的写入目标
   从 contact 改为 person）、`WechatRoutineTest`（effectivePlace 委托 / effectiveNearby 的 placeFresh 分支）、
   `WechatNearbyKnockTest`（promptSection 分组）、`WechatNearbyGeneratorTest`（applyMoodRefresh 写 placeSetAtMillis /
   routine 镜像）、`WechatGreetingOpsTest`（hasRepliedGreeting / unreadKnockCount / knockEligible 冷却）——
   旧断言按"联系人链"写的，必须同步改，改前先确认新口径。
10. 提交前全量：`:app:testDebugUnitTest`（并行会话 flaky 两条按既有约定单跑复核）。

---

## 9. 提交切分

1. `feat(wechat-nearby): 被拒后冷 1 个刷新段`（segmentIndex + knockEligible + 测试）
2. `fix(wechat-nearby): 横幅只数没回过的人`（core hasRepliedGreeting + unreadKnockCount + 测试）
3. `feat(wechat-nearby): 敲门提示词分组——未回过=打招呼、回过=新消息`（含兜底排除已回者 + 测试）
4. `feat(wechat-nearby): 新回复标签 + 档案面板标签行 + 名称行换行防挤`（tagState + UI + i18n）
5. `feat(wechat-map): 点头像有档案直接开档案面板`（archivePersonId + 测试）
6. `refactor(wechat): 动态状态单源——档案权威 + 写口/读口收口 + 正文回写`（placeSetAtMillis + resolver + 各写口 + floorLocationChanges + mood 回写 + routine 镜像 + 测试）
7. `feat(wechat-nearby): 刷心情提示词位置一致性规则`
8. `feat(wechat): 联系人资料页补「TA 的近况」动态区`（+ i18n）
9. `feat(wechat): 群聊 [定位] 按成员落档`（§5.10）

每步独立可编译、测试通过即提交（自动提交规矩）；push / 版本号不在本任务范围。

---

## 10. 手验清单（模拟器 / 真机）

1. 未回过的陌生人敲两次（不同段）：横幅、新招呼 chip、卡片红标都有；点横幅只清横幅，新招呼仍在；打开会话后新招呼消失、变「待回复」。
2. 回过一条后再收到对方消息：横幅不亮；卡片「N 条新回复」蓝标 + 返回后角标；打开会话清零。
3. 新增「N 条新回复」与「新朋友圈 ×N」同时出现：名称行换行完整显示，不被裁切。
4. 档案面板头部标签行与列表卡片一致；地图点头像（转正/陌生人/纯联系人三例）分别开档案面板/档案面板/小卡。
5. 刷心情改位置 → 档案面板/联系人资料页/地图图钉/feed/私聊位置声明同一值；进入正文查看 `<location>` 是否已回写该位置。
6. 私聊发 `[定位]` → 档案面板与联系人资料页立即一致；正文下次楼层带新位置。
7. 群聊成员 `[定位]` → 对应成员档案位置更新。
8. 发加好友被拒 → 下一刷新段她不再主动；再下一段恢复。
9. 被拒 3 次 → 不再敲门（回归）。
10. 「点横幅全部标已读」仍不拉满消息已读（回归）。

---

## 11. 复核记录（写完后自检，2026-12-27）

自检发现与处置：

1. **群聊 `[定位]` 现状被丢弃**（`applyReplyLocations` 只看 `chat.contactId`，群聊为空串直接 return）——
   用户原话"群聊都会刷新 location"与代码不符。**追加 §5.10**（本期补齐，按行 `senderId` 落档）。
2. **心情刷新请求不含陌生人临时会话**（`moduleChatsText` 只收 mainChats）——§5.3 的 B 组聊天记录必须由
   `promptSection` 自己从 `NearbyChatStore` 拼，不能指望材料段；已按此写。
3. **`placeSetAtMillis=0` 老档判定**——若直接当"过期"，老档所有地点会在下个刷新段被 routine 冲掉；
   已写为"回落 moodSegment 判据"，保持现行为。
4. **双写回路**——正文回写会改 AI 楼层，而 `applyStoryLocations` 每轮 sync 都会扫楼层；已加"同值不产生变更/不更新时间戳"的幂等 guard（§6）。
5. **`WeChatPromptKit` 属 core**，可以直接调 `WechatRoutine.effectivePlace`；不引入 feature 依赖。
6. **`nearbyHasReplied` 与 core `hasRepliedGreeting` 双实现风险**——已规定 feature 版本改为委托，杜绝两份口径。
7. **地图 `nearbyId` 语义不可动**（影响命中 key / 导出分类 / 聚焦目标）——改为新增 `archivePersonId` 字段，§5.5 已按此写。
8. **转正者卡片的「发消息」按钮本就无未读角标**（与地图卡联系人按钮不一致）——并入 §5.4 一起补。
9. **档案面板与联系人资料页的「新朋友圈红点」同源**（`changeMark.newPosts`），两处清理时机沿用
   「关面板/开朋友圈时清」；资料页新增红点不新增清理逻辑，避免出现两种口径。
10. **「N 条新回复」用于转正者读 `WxChat.unread`**：该字段在打开会话时被清零（`WechatViewModel.kt:1106-1113`），
    与"手动打开才算读"的口径一致；无需额外已读逻辑。
11. **群聊 `[定位]` 的发送者归属**：复核后确认 `ParsedLine.sender` 是**显示名**（`WechatReplyParser.kt:39-40`），
    不是 id；§5.10 已改为"名字对联系人 → 名字对附近人 → 对不上跳过"的归属顺序（先例 `WechatReplyAssembler.kt:878`）。
12. **群聊位置声明读旧字段**：`WechatLocationPrompt.groupChatTailSection:93` 逐成员直读 placeName/placeRegion，
    与 §4.3 同一收口问题；已补进 §5.7/§5.10。
13. **地图点头像开面板后关闭的落点**：若保留 `selection`，关闭面板会回到地图小卡（用户预期是回地图）；
    §5.5 已写明打开面板时清 `selection`。
14. **`SOURCE_MANUAL` 无任何写入点**（全库只有定义与跳过分支，`WechatRoutine.kt:27,89`）：手动位置链实际是死代码，
    本期不动、不影响收口；若未来加"手动钉位置"需按 §4.2 的委托优先级重新接线。
15. **联系人资料页已有 `linkedPerson` 变量**（`WechatContactProfilePage.kt:109`），§5.9 的动态区直接复用，
    不必新增数据读取路径。
16. **转正但我在正式私聊里还没发过消息的人**：`hasRepliedGreeting=false`，若「新回复」沿用"回过"条件会漏标签；
    已把判定改成 `未读>0 && (promoted || hasRepliedGreeting)`（转正者本就不进招呼通道，给她的新消息只能是"回复"）。
17. **既有单测影响面**已列进 §8 第 9 条（LocationOps/Routine/NearbyKnock/NearbyGenerator/GreetingOps 五套断言要随口径改）。

结论：设计自洽，无阻断项；按 §9 顺序实装。