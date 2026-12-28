# 附近的人「刷新状态」AI 全权化设计

> 2026-12-28。目标：心情 / 近况 / 朋友圈 / 同城事件「变不变、变多少」完全交给 AI 按时间跨度与
> 聊天 / 剧情材料裁量；代码只保留管道（材料采集、解析校验、落档、时钟、兜底），不再做节奏闸门。
> 用户已拍板：接受「点刷新可能真的没变化」的 UX 代价（变化有由头才是重点，时间短不该硬变）。

## 1. 现状盘点

### 1.1 代码侧

| 位置 | 现状 | 处置 |
| --- | --- | --- |
| `WxNearbyModule.refreshMoods`（WxNearbyModule.kt:1244） | `force=false` 时同段跳过 | **死分支**：现有全部调用方（刷新随机 / 世界书 / 换一批 / 手动）都传 `force=true`。正式删除 force=false 语义与段跳过 |
| `nearbyMoodRefreshTargets`（WxNearbyModule.kt:230） | 非 force 走 `stalePeople` 段过滤 | 改为恒全量本地人（转正联系人含、雾团不含），保留 `excludePersonIds` 排除口径 |
| `stalePeople` / `moodSegment`（WechatNearbyGenerator.kt:911） | 段 key 当过期闸门 | `stalePeople` 只剩测试消费则一并收口；`moodSegment` **保留但降级为记账字段**——`WechatRoutine.effectiveNearby` 兜底新鲜度与氛围事件 segment 标注还要用 |
| 解析 / 落档（WechatNearbyGenerator.kt:1074+ / 1147+） | 五档归一、地点白名单、作息补齐、changeMark 旧→新比较 | **全保留**。AI 原样写回 = 新旧值相同，`changeMark` 不会标变化（V6 §5.3），「N 条变化」自然空转，无需改落档 |
| 聊天即时心情 `<moods>`（WechatMoodOps） | 协议 + 解析写回 | 不动（本来就是 AI 裁量 + app 管道） |
| `advanceClock` / `nearbyRefreshedAtMillis` | 时钟只进不退、回写时间标签 | 不动。`nearbyRefreshedAtMillis` 继续当「距上次刷新过了多久」的唯一锚 |

### 1.2 提示词侧（`WechatNearbyGenerator.buildMoodRefreshPrompt`，:928-1072）

已有且保留：`【时间推进】`双锚点（`elapsedAnchor(now, refreshedAt)`，从没刷过整段不出现）、
「心情不必每轮都变」「每个人变化幅度不同」、位置一致性硬规则（2026-12-28）。

要改的三处矛盾 / 缺口：

1. **AI 看不到每个人的当前心情层**（致命缺口）：`StalePerson` 只带瘦身人设 / 地点 / 作息
   （WxNearbyModule.kt:1270，`profileTextSlim`），提示词里「mood 原样写回」无从执行，AI 只能盲编。
   → 材料补齐（§3.1）。
2. **`post`：约三成的人追加一条朋友圈**（:1048-1052）：不看时间跨度、每轮强制产出，是
   「时间短也刷朋友圈」的元凶 → 改时间尺度（§3.2）。
3. **`localEvents` 给 2~3 条**（:1055）：同段氛围事件被硬性要求每轮换新 → 改「没有新的给空数组」。

## 2. 注入上下文对照（逐条核对实际组装代码）

`MOOD_REFRESH` 走 `collectModuleContext`（材料集 = `moduleTaskMaterials`，开关 = `settings.refreshContext`，
入口：附近的人页右上角 ⋯ → 「刷新心情材料配置」，WechatSettings.kt:416）。

| 材料 | 注入标题 | 来源 | refreshContext 默认 | 状态 |
| --- | --- | --- | --- | --- |
| 角色卡 | 【世界观背景】 | `ctx.character` | 开 | 已注入 |
| 世界书 | 【世界书设定】 | `ctx.worldBook`，带法按 `worldBookStripScripts`（TEXT/ENGINE） | **关** | 已注入（开关可开） |
| 正文剧情 | 【最近剧情】 | `ctx.story`，经剧情上下文过滤 | 开 | 已注入 |
| 微信聊天记录 | 【微信聊天记录】 | `ctx.chats`，每会话最近 `chatLimit=20` 条、近 `chatDays=3` 天，刷新名单会话置顶（peerIds，WxNearbyModule.kt:1254） | **开** | 已注入 |
| 同城动态 | 【同城动态】 | `ctx.feed`，`feedLimit=30` | 开 | 已注入 |
| 我的身份 | 【我是谁】 | `ctx.me`，空回落昵称 | 开 | 已注入 |
| 地点词典 / 各处住着谁 / 用户现在在哪 | 同名段 | 本地构建（地图数据 + householdsOf），不走配置 | — | 已注入 |
| 现在是 / 时间推进 | 【现在是】【时间推进】 | 微信时钟 + `nearbyRefreshedAtMillis` 双锚点 | — | 已注入 |
| 我最近的动作 | 【我最近的动作】 | `WechatNearbyKnock.myRecentActions`（点赞 / 我发的朋友圈） | — | 已注入 |
| 主动敲门 | 【主动敲门】 | `WechatNearbyKnock.promptSection`，`knockMinPerSegment` 下限 | — | 已注入 |
| **待刷新人的当前心情层** | — | — | — | **缺：本次补（§3.1）** |

明确不注入（维持原判，不因本次改动翻案）：`CONTACTS` / `NEARBY` 两段通用名单（刷新名单自带瘦身
档案，重复）；联系人朋友圈（AI 生成定位会外泄联系人行踪）。

## 3. 改动内容

### 3.1 材料补齐：待刷新人带当前心情层

`StalePerson` 增加四个字段（WxNearbyModule.kt:1270 构造处同步填）：

```kotlin
data class StalePerson(
    ..., // id / name / persona / placeName / interacted / routine 原样
    val mood: String = "",          // 当前心情（五档词）
    val moodReason: String = "",    // 当前心情原因
    val statusText: String = "",    // 此刻在干什么
    val recentNotes: List<String> = emptyList(),  // 最近 1~2 条小动态
)
```

【要刷新的人】行格式改为（心情层有值才带，首刷空着不占行）：

```
* id=xx｜名字（用户已认识）｜此刻在 xx｜心情：平静（刚吃完饭）｜近况：在店里收拾｜
  最近动态：…；…｜作息：家 xx / 工作 xx / 常去 xx｜人设：…
```

### 3.2 提示词改写（【时间推进】块内替换 / 追加）

保留前两条已有规则（位置一致性、时间推进总述），把「心情不必每轮都变」一条扩成时间尺度版，
并重写 post / localEvents 两行：

```
* 距上次刷新越短，世界越该「安静」：不到 1~2 小时且期间没有新聊天 / 剧情事件的人，
  心情一律原样写回，statusText 只把「正在做的事」往前推一小步（如「在店里收拾」→「准备打烊」）；
* 心情变化要有由头：聊天里发生的事、剧情推进、时段切换（入睡 / 饭点）、同城事件波及。
  没有由头就不变，别全员剧变，有人这段时间什么都没发生也正常；
* 朋友圈按时间尺度给：距上次刷新不足 12 小时，原则上一条都不发；只有这人刚经历了值得发圈的事
  （剧情刚发生、刚到新地方）才破例；超过 12 小时，材料行标了「用户已认识」的人约四成、
  完全没互动过的人约一成五，各给一条（整体约两成）；
* 同城事件同理：时间短就沿用现有氛围，localEvents 给空数组，不硬凑 2~3 条。
```

2026-12-28 调参（用户拍板）：整体比例三成 → 约两成，并按互动与否分档（材料标「用户已认识」的
约四成 / 完全没互动约一成五）；放开阈值从「跨度一天以上」降到「超过 12 小时」。比例仍全在
提示词里由 AI 裁量，代码不加闸门。

主动敲门一节（`WechatNearbyKnock.promptSection`）**本次不动**：`knockMinPerSegment` 是用户
设置（0 = 不保证），敲门下限属独立功能口径，不与心情刷新混改。

### 3.3 代码闸门移除

- 删 `refreshMoods(force)` 的 force=false 语义：参数去掉或恒 true 化，`nearbyRefreshedSegment == segment` 跳过删除；
- `nearbyMoodRefreshTargets` 恒全量（保留 `excludePersonIds`）；
- 刷新成功后照旧写 `moodSegment` / `nearbyRefreshedSegment`（记账，供兜底与展示）。

### 3.4 不改清单

- `WechatTimeFormat` 四段段 key（作息兜底 / 氛围事件 segment 标注仍用）；
- `advanceClock` 与时钟回写正文时间标签；
- `<moods>` 聊天即时心情协议；
- `refreshContext` 设置入口、各节与默认值（材料配置粒度已够，不加新开关）；
- 落档 / changeMark / 「N 条变化」UI（空转是预期，不加「没变化」轻提示——用户已接受代价）。

## 4. i18n 与提示词常量

无新 UI 文案，不动 tsv。提示词改动全部在代码侧中文常量（`WechatNearbyGenerator` 内，
模块提示词不进 tsv、内置默认改动不影响已固化用户旧文本的问题不适用——模块任务提示词
不走 `promptPresets` 固化机制）。

## 5. 测试计划

- `buildMoodRefreshPrompt` 单测更新：断言新时间尺度规则行、post 行不再出现「约三成的人追加」
  恒比例表述、【要刷新的人】行含心情层；
- `nearbyMoodRefreshTargets` 单测改为全量口径（段不同 / 段相同都进名单、exclude 生效、转正含、雾团不含）；
- 解析与落档单测不动（行为未变）；
- 已知 flaky 单独重跑：`CreationViewModelPersistenceTest` / `ChatSessionManagementTest`。

## 6. 真机 / 模拟器验收点（交付后）

1. 短间隔连点两次「刷新状态」：第二次AI 判定没由头时心情/朋友圈基本不动，「N 条变化」不冒标；
2. 微信里聊一件明显影响某人的事后刷新：该人心情带由头变化，其他人稳定；
3. 时间快进跨半天以上后刷新：朋友圈 / 同城事件恢复正常产出节奏。
