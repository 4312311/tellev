# 附近的人 V4：时间快进 + 陌生人作息（设计定稿 2026-12-24）

> 状态：设计定稿，待开搞。前置阅读：`WECHAT_NEARBY_V3_DESIGN.md`（手动刷新框架）、
> `WECHAT_MAP_NEARBY_DESIGN.md` §2（保底作息 `WechatRoutine`）、`WECHAT_NEARBY_V2_DESIGN.md`（敲门 / 档案 v2）。
> **历史设计快照**：材料表 / 默认值 / 范围规则的**现状**以 `docs/WECHAT_MODULE.md` §11.1 的接口范围表为准（2026-12-24 复核后多处已修订：联系人朋友圈材料已删、聊天记录默认关、心情刷新范围含转正联系人等）。本文只保留设计理由与决策过程。

## 0. 要解决的两个问题

1. **时间锚点太粗**：心情刷新 / 陌生人创建的提示词只带「凌晨/上午/下午/晚上」四个时段词，
   不带日期钟点、不带「距上次过了多久」。AI 不知道时间流逝，两次刷新之间状态没有连续性；
   微信时间没变时强制重刷，结果纯靠随机。
2. **位置与作息脱节**：陌生人的 `placeName` 只在心情刷新时被 AI 写（且只填空的，从不变动）；
   没有家的概念——深夜没人刷新时，人还挂在白天的那条街上，卡片状态还是「正在加班」，出戏。
   联系人早有解法（`contactDefaults` 三档地点表 + `WechatRoutine` 零 AI 作息回落），陌生人没有。

方案一句话：**刷新 = 世界快进**。用户在三个入口弹窗里选「过去了多久」（默认 1 小时，可改到分钟），
提示词带「现在时刻 + 经过时长」双锚点，AI 按 persona 与时间跨度推演变化并回传 `currentDatetime`，
app 取 max 回写全局微信时钟；同时给每个陌生人建三档作息（家/工作/常去，全是**地图地点引用**），
app 按时段回落位置与状态文案，深夜自动回家。

## 1. 时间快进

### 1.1 UI：三个入口弹窗加「时间流逝」控件

| 入口 | 现状 | 改动 |
| --- | --- | --- |
| 「刷新随机陌生人」 | 已有确认层（保留筛选，`NearbyRefreshConfirmDialog`） | 层内加一行时间控件 |
| 「刷新世界书陌生人」 | 点按钮**直接跑、无弹窗** | 新建弹层（一句说明 + 时间控件 + 确认） |
| 「想让附近有谁？」 | 已有弹层（提示词 + 人数，`NearbyCreateDialog`） | 层内加一行时间控件 |

- 控件复用 `WxClockWheelDialog` 的双列滚轮（时 0–23 / 分 0–59，无秒），默认停在 **1:00**。
- 控件表达的是「**过去了多久**」（时长），不是钟点——弹层文案写清楚（如「过去了多久」，
  标注「时 / 分」两列），与手动设置「微信时间」的钟点弹窗区分。
- 确认后 `targetTime = nowMillis + 时长`，贯穿本轮所有请求与落库（见 §1.3）。
- 空池首建（`firstBatch`）**不加**（无弹层语义，直接发）。

i18n 新键（`_i18n/wechat.tsv`，四语言同步）：`wx_nearby_elapsed_label`（过去了多久）、
`wx_nearby_elapsed_hour` / `wx_nearby_elapsed_minute`（列头）、
`wx_nearby_worldbook_title`（新弹层标题）等。

### 1.2 存档：记住上次刷新时刻

`WechatData` 新增：

```kotlin
/** 上次附近的人心情刷新完成时的微信时间（算「距上次过去多久」用）；0 = 从没刷过。 */
val nearbyRefreshedAtMillis: Long = 0L,
```

旧档默认 0：提示词退化成只给「现在时刻」，不给「时间推进」段（§1.4）。

### 1.3 请求与落库时序（关键：失败不动钟）

沿用三期结论「进页不自动刷、手动按钮每次真调 AI」，时间快进**只在手动刷新成功后生效**：

1. 弹窗确认 → `targetTime = now + 时长`（**不立即改钟**）。
2. 组请求：提示词里的「现在」一律写 `targetTime`（§1.4）；请求 1（批量生成）与
   请求 2（心情刷新）并发（`refreshRandom` / `refreshWorldbooks` 现状）。
3. 全部落库时间戳（新人 `createdAtMillis`、敲门消息、post 的 `hoursAgo` 基准、
   事件/心情的刷新段 key）都用 `targetTime` 或其派生段。
4. 两个请求都返回后，解析 JSON 顶层 `"currentDatetime": "yyyy-MM-dd HH:mm"`，
   **`nowMillis = max(当前值, AI 回传值)`** 回写（只进不退，与聊天回复 `<CurrentDateTime>`
   同规则；AI 没回传或格式坏 → 回写为 `max(now, targetTime)`，即至少快进用户选的时长）。
5. `nearbyRefreshedAtMillis` = 回写后的新时钟。
6. 任一请求失败：失败部分照旧报错保留成功部分（现状语义），时钟只在有成功部分时按 §4 回写；
   `createNearby` 单请求失败则什么都不动。

> 为什么不先改钟再发请求：请求失败时世界时间不能「白流」；提示词锚点用 targetTime
> 已保证 AI 视角的时间正确，成功后再落钟即可。

### 1.4 提示词：双锚点 + 时长差异化

心情刷新（`buildMoodRefreshPrompt`）顶部时间区改为：

```
【现在是】12月24日 20:30（晚上）                       ← 完整日期+钟点+时段，替换原 dayPartLabel 单行
【时间推进】距上次刷新过去了 1 小时 20 分（上次：19:10）。把他们当成这段时间里
真实生活过来的：心情、近况、位置都要体现流逝，按人设推演，不是重新编一轮。
* 过了几小时就是几小时后的世界：上班的下班了、饭点在外就餐、深夜已入睡、约了人的在赴约路上；
* 跨度小（半小时上下）则多半延续刚才的事，只是细节往前走；
* 心情不必每轮都变：没发生什么事的人 mood 原样写回即可，别全员剧变；
* 每个人变化幅度不同，有人这段时间什么都没发生也正常。
```

- `nearbyRefreshedAtMillis == 0` 时省去【时间推进】段，只留【现在是】。
- 批量生成（`buildBatchPrompt`）的【现在是】同样换成完整时刻（新人初见即知道现在是几点）。
- 心情刷新里每个人的档案行追加「家：XX / 工作：YY / 常去：ZZ」（§2），深夜 AI 自会让人回家。

## 2. 陌生人三档作息（家 / 工作 / 常去）

### 2.1 数据模型

```kotlin
/** 三档作息：地点全是**地图地点名引用**（白名单校验，非法整档置空）；文案贴人设与时代。 */
@Serializable
data class WxNearbyRoutine(
    val home: String = "",        /** 家（深夜/凌晨回落）。 */
    val work: String = "",        /** 工作地（白天回落；可空）。 */
    val hangouts: List<String> = emptyList(),   /** 常去（傍晚/夜间回落；可空）。 */
    /** 三档回落时卡片显示的状态短句（与档位一一对应；空则退回通用文案）。 */
    val homeStatus: String = "",   /** 如「在家休息」「在洞府调息」。 */
    val workStatus: String = "",   /** 如「在忙手头的项目」「在当值」。 */
    val hangoutStatus: String = "",/** 如「出来喝一杯」「在坊市闲逛」。 */
)
```

- `WxNearbyPerson` 加 `val routine: WxNearbyRoutine? = null`（旧档 null，无回落，行为同现状）。
- **不注入任何坐标、不新增地图建筑**——家就是地图里已有的住宅类地点
  （现代 apartment/house、古代 courtyard/inn、修仙 sect/cave 等，§4）。
- `WechatData` 同时加 `nearbyRefreshedAtMillis`（§1.2）。

### 2.2 谁来分配（三条路，全覆盖）

| 人 | 分配时机 |
| --- | --- |
| 第 1/3 类（批量生成 / 用户创建） | 创建请求协议加字段：`home`（必填，从地点词典选）、`work`、`hangouts`（可多选）、`homeStatus` / `workStatus` / `hangoutStatus`（各一句短文案）；`parsePeople` 落档时过地点白名单 |
| 第 2 类（世界书扫描） | 扫描协议不加——**心情刷新补齐**：`MoodUpdate` 加 routine 字段，AI 对 `routine == null` 的人顺带分配（提示词写明「没有作息表的人这次补上」），老档与世界书角色都被覆盖 |
| 旧档随机陌生人 | 同上，下次心情刷新自动补齐，无需迁移 |

分配规则（进创建/刷新提示词，按地图 era 措辞）：

```
* 住处（home）从地点词典的住宅类地点里选：按阶层分配——超高收入（公众人物）
  → 高档住宅（大平层/江景公寓/府邸/洞府，全城就一处，最多一两户）；
  中产 → 小区/普通宅院/宗门弟子居所；普通与低收入 → 公寓/老小区/城中村/客栈/坊市陋巷。
* 同一处住多人是常态（大平层、小区、宗门都是），别一户一人，也别全城挤一处；
  独栋（别墅/府邸/洞府）只给极少数人或一家人合住。
* work / hangouts 同样只能用地点词典的地名；文案（三句状态）贴人设与时代口吻。
```

### 2.3 app 侧作息回落（扩展现有 `WechatRoutine`）

新增 `WechatRoutine.effectiveNearby(data, person, nowMillis): Pair<地点名, 状态文案>?`：

- 触发条件与联系人同口径：`person.moodSegment != 当前刷新段`（状态过期）且 `routine != null`。
- 按时段选档（复用 `slotOf`）：凌晨→home（`homeStatus`）、上午/下午→work 优先否则 hangouts
  （`workStatus`）、晚上→hangouts 优先否则 home（`hangoutStatus`）；确定性随机在 hangouts
  多个里挑（种子 = personId.hashCode() * 31 + 时段序号，与联系人同法）。
- 档位地点不在词典 / 是远方地点 → 逐档降级（hangouts→home→null），全空返回 null = 维持
  现状（显示旧地点旧状态）。
- **位置与状态文案一起换**，杜绝「人在家、状态在加班」的错位（这正是回落文案存在的原因）。

消费方（原来直读 `person.placeName` / `person.statusText` 的地方，全部改走 effective）：

1. 附近的人列表卡片（`WxNearbyPersonCard` 的地点与近况行）
2. 地图图钉与弹卡（`WechatMapPage` / `WxMapCanvas`，「附近的人直读字段」处）
3. 档案面板、打招呼提示词的「此刻地点」（`StalePerson.placeName` 组装处——**刷新请求始终给
   AI 真实存档值**，回落只影响 UI 显示；AI 自己会按时间推演）
4. 地点卡住客行（`WechatMapPage`：「X 住在这里」把 `routine.home == placeName` 的陌生人列进去）

> 转正联系人不受影响：`WechatRoutine.effectivePlace`（联系人版）不动；
> 陌生人的 `placeName` 字段语义不变，仍存 AI 最后一次写的地点。

### 2.4 转正衔接

转正（`WechatContactMerge` / 打招呼同意路径）时把 `person.routine` 写进
`map.contactDefaults[contactId] = WxContactPlaces(home, work, hangouts)`（已有表则**不覆盖**，
尊重联系人已有的保底作息），并带 `placeName` 现值。转正后联系人走原有 `WechatRoutine` 回落，
`homeStatus` 等三句文案是陌生人档案私有，不迁移（联系人状态另有体系）。

## 3. 位置变动协议（心情刷新）

- 输出要求从「place：地点为空的人选一个」改为「**place 每个人都要给**：按时间与作息推演此刻在哪
  （下班回家、外出就餐、深夜在家……），从地点词典选；多数人每轮小幅变动或不动，全员大挪移不对」。
- `applyMoodRefresh` 从「只填空」改为「**合法即覆写**」：AI 给的 place 在词典里 → 写入；
  空/非法 → 保留旧值。词典外的名字永远进不了档（白名单不变）。
- `MoodUpdate` 同时带上 §2.2 的 routine 补齐字段。

## 4. 地图住宅地点供给（源头保证有得住）

`WxMapGenerator` 初始化与「规划新地点」提示词的地点构成要求里追加一条：

```
* 住宅类地点按阶层金字塔给：高档 1 个（大平层/府邸/洞府这类少数人独占的）、
  中产 2~3 个（小区/普通宅院/宗门居所）、普通与低收入 2~3 个（公寓/城中村/客栈/坊市陋巷），
  按世界观时代取对应形态；总数 5~7 个，类型照【地点类型】的住宅形态取。
```

- 现有图没按这个建的**不迁移不重建**：陌生人分配只在词典现存住宅类地点里选，没有高档住宅时
  公众人物就住普通小区（提示词兜底句「词典里没有更高档的就选最接近的」），等用户自己扩图。
- `WxPlace.type` 已是三套 era 枚举（V2 §3 定案），识别「住宅类」用一组白名单常量：
  apartment/house/courtyard/inn/sect/cave（+hotel 兜底）。

## 5. 关联影响分析（逐机制）

| 机制 | 影响 | 说明 |
| --- | --- | --- |
| 共享时钟 `nowMillis` | **改** | 新增手动刷新回写路径（max 规则）。与聊天回复回写并存，两者都是只进不退，无冲突面 |
| 刷新段 `nearbySegmentKey`（4 段/天） | 不改机制 | 段语义原样；快进后段随新钟点重算，`moodSegment` 写新段。手动刷仍强制全量（忽略段），段只管「过期回落」与懒判断 |
| 敲门（`WechatNearbyKnock`） | 时间戳跟随 | 敲门消息/`knockReason` 落库时间改用 targetTime；`promptSection` 的时段参数用 targetTime 派生段。协议不动 |
| 陌生人朋友圈 | 时间基准跟随 | 追加 post 的 `createdAtMillis = targetTime - hoursAgo`；存量 post 不动。刷新后时钟前进，旧帖相对更旧，符合直觉 |
| 同城氛围事件 `localEvents` | 无 UI，段标记跟随 | 事件带新段标记过期；动态墙生成材料里的【现在是】同步换 targetTime 口径（`WxLocalFeedOps` 已吃 dayPart 入参，改传值即可） |
| 活动 `activities` | 不动 | 活动是独立协议（inHours 自带相对时间），下次刷新自然对齐新钟点 |
| 临时会话/聊天回复 | 不动 | 聊天回复本就推进时钟（V3 已实装）；刷新快进后再聊天，时间线自然衔接。临时会话不推进时钟的规则不变 |
| 朋友圈/正文注入（`WechatModuleHooks`） | 不动 | 注入读的是存档 `placeName`/`statusText` 字段本身；**保持直读不接回落**——AI 推演要用真实存档值，回落只是 UI 呈现层（§2.3 消费方第 3 条同理） |
| 地点删除/改名（`WechatMapOps`） | 跟随 | routine 里的地点名引用纳入改名同步（`rename` 的 ref 换名表）与删除确认（被引用则提示）；与 contactDefaults 同待遇 |
| 地图合并/迁移器（`WechatMapMigrator`） | 跟随 | 全量替换地图后 routine 引用落 `blankUnknown`（对不上置空），与 contactDefaults 同待遇 |
| 序列化/R8 | 新增 1 类 2 字段 | `WxNearbyRoutine` @Serializable 默认值全给、`WxNearbyPerson.routine`/`WechatData.nearbyRefreshedAtMillis` 有默认——旧档 `ignoreUnknownKeys` 直接兼容；确认 `proguard-rules.pro` keep 规则覆盖新类 |
| 微信设置 | 新增 0 项 | 时长每次在弹窗里选，不落全局设置（默认值 1:00 写死在控件） |
| i18n | `_i18n/wechat.tsv` 追加约 6~8 键 | 四语言 + consolidate；`WxClockWheelDialog` 复用现组件，无需新控件文案（列头复用「时/分」键，不够再补） |
| 单测 | 新增/扩展 | `WechatNearbyGeneratorTest`（新协议解析：currentDatetime/routine/place 覆写）、`WechatRoutineTest`（nearby 回落矩阵）、批量协议测试（home 字段）；现有用例里 dayPartLabel 断言需跟改 |

### 不做什么（边界）

- 不给陌生人画独立的家建筑、不注入坐标（§2.1）；不动联系人作息；不做自动定时刷新；
- 不给「家」做入口聚合页；时长不落全局设置；空池首建不加时间控件；
- 世界书扫描协议不加字段（扫描时人还没进池，routine 由后续心情刷新补齐）。

## 6. 风险

1. **AI 不守时间锚点**：currentDatetime 乱写 → max 钳制兜底；状态推演跑偏属内容质量问题，
   靠提示词时长差异化约束，不代码强校验。
2. **词典太小时分配拥挤**：住宅地点不足时多阶层挤一处（§4 有提示词兜底），可接受；
   用户扩图后自然改善。
3. **快进与聊天穿插**：刷完心情（+2h）立刻回聊天，下一条回复从 +2h 起算——预期行为
   （世界在动），文档向用户说明即可。
4. **R8**：新 @Serializable 类漏 keep 会在 release 崩溃——打包前按惯例核对 proguard-rules。

## 7. 验收清单（开搞后自测）

- [ ] 三个弹窗都有时间控件（时/分滚轮，默认 1:00），确认后请求提示词里能对上 targetTime
- [ ] 刷新成功后时钟前进（且 ≥ 所选时长）、`nearbyRefreshedAtMillis` 更新；请求全失败时钟不动
- [ ] 5 小时档：AI 返回的状态明显体现下班/回家等时段推移；半小时档：多数人状态延续
- [ ] 深夜（如 23:30）把微信时间快进后不刷新，附近列表/地图上的人位置在家、状态是 homeStatus 文案
- [ ] 新建/刷新后陌生人 routine 齐全且地名全在地图词典内；旧档刷一次后 routine 补齐
- [ ] 转正后联系人保底作息表带上陌生人的三档（已有表的联系人不被覆盖）
- [ ] 地点卡住客行列出住在该地的陌生人；改名/删地点不产生断引用
- [ ] JVM 单测全绿（`WechatNearbyGeneratorTest` / `WechatRoutineTest` 扩展后）
