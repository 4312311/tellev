# 微信「地图 / 附近的人」六期设计（独栋住户关系 / 家的角标 / 性别与年龄 / 档案面板统一 / 刷新变化提醒）

状态：**设计定稿（2026-12-25），待开搞**。
来源：五期交付后用户拿一份真实地图数据（白银市，13 个附近的人全女、翠微府邸里三个互不相识的人）提的四条反馈。
前序：`WECHAT_MAP_NEARBY_DESIGN.md` §19（一期）、`WECHAT_NEARBY_V2_DESIGN.md` §14（二期）、
`WECHAT_NEARBY_V3_DESIGN.md` §11（三期）、`WECHAT_NEARBY_V4_DESIGN.md`（四期）、
`WECHAT_NEARBY_V5_DESIGN.md`（五期）。本文自包含，验收以 §9 为准。
文中的文件行号是 2026-12-25 调查时的参考位置，动手前以符号名为准重新定位。

用户取向不变：体验排第一、token 靠后；一切手动触发；**app 自有存档不做老档兼容**——新字段带默认值只为
反序列化不崩，口径对不上就提示重新生成，不写迁移 / 回落 / 双轨逻辑。

## 0. 已拍板（2026-12-25）

| # | 事项 | 结论 |
|---|---|---|
| 1 | 独栋住户 | 别墅 / 府邸 / 宅院 / 洞府只住**一户人家**：同住的人彼此必须有关系（写进各自「社会关系」）；公寓 / 小区 / 客栈 / 宗门是多家混住，可以互不相识 |
| 2 | 独栋上限 | 每处独栋最多 **4 个住户**（程序侧封顶） |
| 3 | 地图独栋数量 | 世界书 / 角色卡里写明的府邸、别墅按设定**全出、名字照抄**；没设定的，现代都市最多 1 处，古代 / 修仙最多 2 处 |
| 4 | 「家」 | 属性不是类型：地点图标不变，我的家加**黄色小房子角标**；筛选加「家」chip；「住宅」类型改名「独栋住宅」 |
| 5 | 性别 | 加「男多女少」；**不加**「仅男性」；默认仍是「仅女性」 |
| 6 | 年龄 | 新增「最小年龄 / 最大年龄」设置，默认 **0 = 不限**；只进提示词，不做硬过滤 |
| 7 | 档案面板 | 地图入口补「看朋友圈」；完整档案面板**加回**「最近动态」 |
| 8 | 刷新提醒 | 三层都做：附近页汇总条 + 卡片级标记 + 全局横幅 |
| 9 | 汇总条点击 | **只让汇总条消失**，不动任何人的标记 |
| 10 | 卡片标记 | 必须用户一个个点才消失（点开该人档案 / 看过该人朋友圈）；不自动过期、不因再刷新而清 |
| 11 | 转正者新帖 | 刷新产生的新朋友圈直接存进主朋友圈（现状存进已清空的附近那份，等于丢了） |

## 1. 独栋住户关系

### 1.1 现状与根因

- 批量生成的提示词只有「独栋只给极少数人或一家人合住」（`WechatNearbyGenerator.kt:242-243`，刷新的作息补齐
  `:743` 同），**没有「同住的人要有关系」**。
- AI 拿到的「同一地点已有谁」是按 **`placeName`（此刻在哪）** 分组的（`WxNearbyModule.kt:605-609`），
  不是按住处——AI 根本不知道一处住宅的住户是谁。
- 没有程序侧约束，AI 违反也照落档。

### 1.2 「独栋」判定

`WxMapPlaceTypes` 新增：

```kotlin
/** 独栋形态：只住一户人家。apartment / inn / sect / hotel 是多家混住，不在此列。 */
val DETACHED: Set<String> = setOf("house", "courtyard", "cave")
```

`labelOf("house")`：「住宅」→「独栋住宅」（地点词典注记跟着变）。UI 显示名见 §2.4。

### 1.3 批量生成提示词（`buildBatchPrompt`）

新增参数：

```
households（各处住着谁：地点名 → 「名字（身份）」列表）  ← 调用方按住处分组，只列有住户的地点
placeTypes（地点名 → 类型）                              ← 判断哪处是独栋、哪处已住满
```

住户来源（`WxNearbyModule` 组装，按地点名聚合、去重）：

| 来源 | 取值字段 |
|---|---|
| 附近的人 | `WxNearbyPerson.routine.home` |
| 联系人 | `WxMapData.contactDefaults[id].home` |
| 我 | `WxMapData.myHomes` → 列为「我（用户）」 |

材料段新增一节，放在现有【同一地点已有谁】之后（那节保持不动，它管的是「此刻在哪」）：

```
【各处住着谁】（按住处。独栋 = 别墅 / 府邸 / 宅院 / 洞府，只住一户人家）
- 翠微府邸（独栋）：陆芸（自由投资者）、宋知微（金融分析师）、白露（平面模特）
- 星河雅苑（公寓楼）：林芝夏（公司合伙人）、江棠（投资人）、沈曼舒（儿科医生）、我（用户）
- 独栋的新住户必须是现住户的家人 / 亲属 / 同住伴侣 / 雇主与住家佣人，并在自己的 relations 里
  写明与同住者的关系；公寓 / 小区 / 客栈 / 宗门是多家混住，住户之间可以互不相识，不必硬拉关系。
```

独栋已住满（见 §1.5）的地点行尾加「（已住满，不要再安排人住进来）」。

【构成要求】`:242-243` 两行替换为：

```
* 同一处住多人是常态（大平层、小区、宗门都是），别一户一人，也别全城挤一处；
  独栋（别墅 / 府邸 / 宅院 / 洞府）只住一户人家：要么一个人独居，要么是一家人 / 伴侣 / 主仆同住，
  同住的彼此必须有关系（写进各自的 relations），不能是几个互不相识的陌生人各占一间。
* 有固定住处的人，relationToMe 里不要写「路过 / 偶尔经过 / 来这边办事」这种把 TA 说成外人的话。
```

### 1.4 刷新的作息补齐同规则

`buildMoodRefreshPrompt` 材料段同样追加【各处住着谁】；「作息补齐」段（`:740-745`）里
「同一处住多人是常态，独栋只给极少数人」改成「独栋只能住一户人家，且必须是现住户的家人 / 伴侣 / 主仆
（见【各处住着谁】），与其无关的人不要安排进去」。

### 1.5 程序侧封顶

- 常量 `HOUSE_HOLDS_CAP = 4`。
- 纯函数 `fullDetachedHouses(data, placeTypes): Set<String>`：类型 ∈ `DETACHED` 且住户数 ≥ 4 的地点名。
  住户数 = 附近的人 `routine.home` + 联系人 `contactDefaults.home` + （在 `myHomes` 里算 1）。
- `parsePeople` 新参数 `closedHomes: Set<String>`：新人 `routine.home` 命中 → `routine` 整档置 null
  （沿用「非法整档置空」口径，`WechatNearbyGenerator.kt:565-578`）。
- `parseMoodRefresh` 同参数：补齐的作息命中 → `routine = null`（保留旧值）。
- 调用方（`WxNearbyModule` 生成 / 刷新两处）把 `fullDetachedHouses` 的结果传进去。

### 1.6 地图规划的独栋数量（`WxMapGenerator.kt`）

初始化规则 10（`:201-204`）与增量规则 8（`:326-329`）的住宅金字塔后追加一条：

```
独栋（府邸 / 别墅 / 宅院 / 洞府）的数量：世界观设定（世界书 / 角色卡）里写明的府邸、别墅、宅院、洞府
按设定全出、名字照抄，几处就是几处；设定里没有的，现代都市最多 1 处，古代 / 修仙最多 2 处；
其余住宅一律是公寓楼 / 小区 / 客栈 / 宗门这类多家混住的形态。
```

增量版加一句「现有图的独栋数已经够了就不再加」。独栋仍归「高档」档，不增加住宅总数（5~7 个）。

只影响重新规划地图。存量地图的地点列表不动；§1.3–1.5 的住户规则对存量图照样生效。
已有的陆芸 / 宋知微 / 白露不自动补关系（刷新永不重写档案），要改只能重新规划或手改。

## 2. 「家」属性上图

### 2.1 现状

- `house` 与 `apartment` 同一族颜色 `pinHome = #07C160`（`WxMapCanvas.kt:626`、`WxTokens.kt:326`），只有图标
  形状不同（`WxMapTypeIcons.kt:51-62`），独栋的尖顶小房子看着像「家」。
- 「家」在数据层是名字引用（`WxMapData.myHomes` / `contactDefaults.home` / `routine.home`），地图上没有任何标记。
- 地点卡已经分「住着：…」（`residentsOf`，`WechatMapPage.kt:217-229`）和「谁在这里」两行，点击行为不改。

### 2.2 图钉角标（`WxMapPin`，`WxMapCanvas.kt:1201`）

```
isHome（是否我的家）← placeName ∈ WxMapData.myHomes
```

圆章右上角叠一个 **14dp 黄色圆角方章（角 4dp）+ 1.5dp 白边 + 白色 9dp 小房子图标（`WxIc.house`）**，
方章中心落在圆章边缘外 3dp（左下角是红色「我」头像，不冲突）。

`WxMapColors` 新增 `pinHomeMark`（家的角标黄）：亮色 `0xFFFFC300`，暗色 `0xFFE0A800`（现有 9 族颜色没有黄）。

```
现状                              改后
┌────────┐                        ┌────────┐
│ 🏢 绿  │ 星河雅苑（公寓）        │ 🏢 绿  │[🏠黄] 星河雅苑（公寓）
└────────┘                        └────────┘
│ 🏠 绿  │ 翠微府邸（住宅）        │ 🏠 绿  │ 翠微府邸（独栋住宅）  ← 没角标，不是谁的家
```

### 2.3 筛选（`WxMapCanvas.kt:703-725`、`:991-1035`）

现有三个互斥状态 `typeFilter` / `peopleOnly` 旁加 `homeOnly`（只看我的家）：

- chips 顺序：全部 · 有人 N · **家**（`myHomes` 非空时才出现）· 各类型…
- 「家」chip 用 `WxIc.house` + `pinHomeMark` 色；选中 → `visiblePins` 只留 `placeName in myHomes`。
- 点任一 chip 仍是互斥切换（现有逻辑）。

### 2.4 地点卡与文案

- `PlaceCard`（`WxMapCards.kt:204`）标题的类型 tag 前加黄色「家」小标签（仅 `isHome`）。
- `wx_map_type_house`：住宅 → **独栋住宅**；四语言同步。

## 3. 性别与年龄设置

### 3.1 现状

- 三档：`femaleOnly`（仅女性，**默认**）/ `femaleLean`（女多男少）/ `any`（`WechatSettings.kt:82-94, 378`）。
  用户地图 13 人全女就是默认「仅女性」的结果。
- 性别句硬编码在 `batchComposition`（`WechatNearbyGenerator.kt:328-332`）；仅女性还会在解析时丢男性、
  敲门候选里过滤男性（`WechatGreetingOps.kt:392-396`）。
- 年龄只有精确数字 `profile.age`，协议要求「不要写年龄段」（`:254`），没有区间设置。

### 3.2 性别加「男多女少」

```
WechatSettings
├─ WX_NEARBY_GENDER_MALE_LEAN = "maleLean"（男多女少档）        ← 新常量
├─ WX_NEARBY_GENDER_MODES（档位清单 = 设置页显示顺序）          ← 仅女性 · 女多男少 · 男多女少 · 不限
└─ normalizeNearbyGenderMode（非法值回落）                      ← 仍回落 femaleOnly
```

- `batchComposition` 加分支：`maleLean → "男性约占三分之二，女性 1~2 人"`。
- 敲门候选过滤不变（只有 `femaleOnly` 过滤男性）；`parsePeople` 不加过滤。
- 顺手对齐 `buildBatchPrompt` 参数默认值 `femaleLean` → `femaleOnly`（与设置默认一致）。

### 3.3 年龄区间

```
WechatSettings
├─ nearbyAgeMin（年龄下限，岁）  ← 默认 0 = 不限
└─ nearbyAgeMax（年龄上限，岁）  ← 默认 0 = 不限；保存时 0..99 钳制，min > max 自动对调
```

提示词（`buildBatchPrompt` 【构成要求】性别句之后，只出现非 0 的项）：

| 设置 | 写进提示词的句子 |
|---|---|
| 两端都有 | `年龄：18~45 岁（都要落在这个区间里）。` |
| 只有下限 | `年龄：30 岁以上。` |
| 只有上限 | `年龄：25 岁以下。` |

后面紧跟「【用户点题】明确指定了年龄的照点题来。」。只走提示词，不做硬过滤；世界书扫描不接。

### 3.4 设置页 UI（`WechatMePages.kt:1024-1054`）

- 性别单选组加一行「男多女少」（`modes` 列表加一项，循环自动带出）。
- 新节「年龄区间」：`WxCellsGroup` 两行，左「最小年龄 / 最大年龄」，右数字输入框（样式照模块上下文设置的
  数量项），值为 0 时显示灰色占位「不限」。
- hint 改为：「作用于批量生成的性别与年龄要求、敲门候选（仅女性时男性不会来敲门）；世界书角色不受影响」。

## 4. 档案面板统一

### 4.1 现状

- 「看档案」在两边是**同一个组件** `WxNearbyProfileSheet`（附近页 `WechatNearbyPage.kt:426`、
  地图 `WechatMapPage.kt:663`、打招呼窗 `WxGreetingWindow.kt:160` 三处共用）。
- 地图入口没传 `onOpenMoments`（`WechatMapPage.kt:663-684`）→ 没有「看朋友圈」。
- 用户在地图看到的「最近小动态」是地图底部个人卡 `PersonCard`（`WxMapCards.kt:394-410`）；
  完整面板里这块是 V3 §6 有意移除的（`WxNearbyProfileSheet.kt:249-250`）。

### 4.2 「最近动态」是什么、和朋友圈的关系

- 两个字段都在 `WxNearbyPerson`：`statusText`（此刻在干什么一句话）、`recentNotes`（最近 1~2 条小动态）。
  来源是批量生成和心情刷新两次调用捎带产出（`WechatNearbyGenerator.kt:264, 697`）；用户在动态下互动后
  程序侧再插一条（`WechatLocalFeedOps.kt:387-395`）。
- 主要用途是**喂提示词**：打招呼 / 敲门的「【你最近的小动态】」（`WechatGreetingOps.kt:878`）、
  正文世界书档案条目「近况：」（`:904`）。
- 和朋友圈不重复：`recentNotes` 每次刷新**整批覆盖**（流动的近况），朋友圈**只追加**（上限 30 条，带图 / 点赞 /
  评论，反哺敲门打分）。两者生成时同源，落档后互不读取。

### 4.3 改动

1. **地图补朋友圈入口**：`WechatMapPage` 新增 `momentsPersonId` / `momentsContactId` 状态 + `WxSlideOver`
   承载 `WxPersonMomentsPage`（照 `WechatNearbyPage.kt:398-419`）；`onOpenMoments` 的分支与附近页
   `:446-460` 完全一致（转正者 → 主流朋友圈；陌生人且有帖 → TA 的 moments）。
2. **面板加回「最近动态」**：位置在心情 chip 之后、「档案」之前。`person.recentNotes.take(3)`，为空整块不出现；
   标题复用 `wx_person_field_notes`。地图 `PersonCard` 保持现状。

## 5. 刷新变化提醒

### 5.1 现状

- 刷新落档 `applyMoodRefresh`（`WechatNearbyGenerator.kt:859-928`）改 `mood / moodSegment / statusText /
  recentNotes / placeName / routine / moments(追加) / localEvents`，**不写任何未读 / 角标**；刷新成功后只有
  busy 条消失 + 发现页红点，附近列表侧没有任何变化提示。
- 地图侧有 `moodSeen` 快照对比 + 光环（`WechatMapPage.kt:194-214`），但地图一露面就写回，不能复用给附近列表。
- 陌生人新朋友圈零提醒。
- **转正者新帖丢失**：转正时 `person.moments` 迁入主流后清空（`WechatContactMerge.kt:166-181`），刷新追加新帖
  仍写回 `person.moments`（`WechatNearbyGenerator.kt:892`），而转正者的朋友圈页读主流（`WxPersonMomentsPage.kt:84`）。

### 5.2 数据模型

```
WxPersonChangeMark ★新建（某人自上次看过以来的刷新变化，随存档保留）
 ├─ fromMood（刷新前的心情档）    ← 空 = 心情没变；连刷几轮没看时保留最早那个旧值
 ├─ fromPlace（刷新前的地点名）    ← 空 = 没挪；同上
 ├─ newPosts（新增朋友圈条数）    ← 连刷累加
 └─ atMillis（最后一次变化的时间） ← 卡片光环动画的 key

WxNearbyPerson
 └─ changeMark（未看的刷新变化）   ← null = 没有未看变化

WechatData
 └─ nearbyChangeBarDismissed（汇总条已被点掉）  ← 本轮有新变化时置回 false
```

与地图的 `moodSeen` 分开：`moodSeen` 是地图页露面即写回的一次性光环，共用会让附近列表的标记被地图吃掉。

### 5.3 落档时算变化（`applyMoodRefresh`，仍是纯函数）

对每个有 update 的人，用旧的 `person` 和新的 `updated` 比：

| 情况 | 处理 |
|---|---|
| 心情档变了 | `fromMood = person.changeMark?.fromMood?.takeIf { 非空 } ?: 旧心情` |
| 地点变了 | `fromPlace` 同理（旧地点名） |
| 追加了 post | `newPosts = (person.changeMark?.newPosts ?: 0) + 1` |
| 这轮三项都没变 | 沿用 `person.changeMark`（不清，等用户看） |
| 四项全空 | `changeMark = null` |

本轮只要有任一人的 mark 新出现或变了，`nearbyChangeBarDismissed = false`（汇总条重新弹出）。

### 5.4 标记怎么消失（全部手动）

| 操作 | 效果 |
|---|---|
| 点开该人的档案面板（附近页 / 地图都算） | 该人 `changeMark = null` |
| 打开该人的朋友圈页（按 personId 或 promotedContactId 找到档案） | 只清该人的 `newPosts`；心情 / 地点标记留着 |
| 点汇总条 | **只隐藏汇总条**（`nearbyChangeBarDismissed = true`），不动任何人的标记 |

不自动过期；期间再刷新，标记按 §5.3 累加。新增 `WxNearbyModule.markChangeSeen(personId)` /
`markMomentsSeen(personId 或 contactId)` / `dismissChangeBar()`。

地图侧不加新标记：心情沿用现有 `moodSeen` 光环，换地点的人头像本身会挪到新图钉。

### 5.5 附近页汇总条

纯函数 `nearbyChangeSummary(data)` 从存档派生，不另存状态：

```
moodChanged（心情变化人数）  ← changeMark.fromMood 非空的人数
moved（换地点人数）          ← changeMark.fromPlace 非空的人数
newPosts（新朋友圈总条数）    ← changeMark.newPosts 求和
```

新组件 `WxNearbyChangeSummaryBar`，`LazyColumn` 里插在 `greeted-header` 之上（`WechatNearbyPage.kt:335`），
仅「附近的人」tab 显示；三项全 0 或 `nearbyChangeBarDismissed` 时不出现。

```
┌────────────────────────────────────────────────────┐
│ 本次刷新：5 人心情变化 · 2 人换了地点 · 3 条新朋友圈     │  ← 绿色 10% 底（区别于橙色敲门条），点击只隐藏本条
└────────────────────────────────────────────────────┘
```

新人不进汇总条（已有扩散波 + 「新」标记，首批时会刷屏）。同城事件走现有发现页红点。
`statusText` / `recentNotes` 每轮都变，不标记（纯噪音）。

### 5.6 卡片级标记（`WxNearbyPersonCard` 新参数 `changeMark`）

| 变化 | 表现 | 清除后 |
|---|---|---|
| 心情 | 心情 chip 变「平静 → 愉悦」（旧值 12sp 灰 `fg2` + 箭头，新值照常带色点）；卡片带标记第一次出现在屏幕上时头像播一次两波光环（1.5s，key = `atMillis`） | 恢复普通 chip |
| 地点 | 地点行变「旧地点 → 新地点」（旧值灰色小字） | 只显示新地点 |
| 新朋友圈 | 名字行加标签「新朋友圈 ×2」（`Wx.moments` 色） | 消失 |

动画优先级沿用现有规则：未读弹跳 > 新人波 > 变化光环。档案面板的「看朋友圈」入口变
「看朋友圈（2 条新帖）」并带红点。

### 5.7 全局横幅

`refreshMoods` 成功落档后（`WxNearbyModule.kt:1114-1121` 之后，所有刷新路径的汇合点）：

- 用刷新前快照 + `parsed.updates` 算本轮变化 → `preview = "5 人心情变化 · 3 条新朋友圈"`；本轮无变化不发。
- `WechatViewModel.notifyNearbyRefreshed(preview)` → `enqueueGlobalNotice(key = NEARBY_REFRESH_NOTICE_KEY, …)`
  （`WechatViewModel.kt:443-453`，同 key 合并）。
- 接法照 `MOMENTS_NOTICE_KEY`：`WechatScreen.kt:473` 页内横幅（点它跳附近页）+ `TellevRoot.kt:827` 的全局宿主。
- 用户正停在附近的人页时不弹页内横幅（汇总条已在眼前）。横幅 5 秒自动消失，它是通知不是标记。

### 5.8 修转正者新帖丢失

`applyMoodRefresh`：`person.promotedContactId != null` 时新帖**不进** `person.moments`，改落主流 `data.moments`
（`contactId = promotedContactId`，`no = WechatMomentsOps.nextNo(data)`，id 前缀 `wxp-refresh-`），
`momentsUnread + 1`，与转正迁移（`WechatContactMerge.kt:166-169`）同口径。该人的 `changeMark.newPosts` 照加。

配图：实施时先核对 `generateMomentMediaFor`（`WxNearbyModule.kt:763-779`）对主流帖的 pending 槽位是否生效；
不生效则补主流入口。

## 6. 存档

不做老档兼容。本期改动都是新增字段 / 新增提示词规则 / 新增纯函数，没有会让存档读不出来的变化，不需要
「数据不兼容」提示。`WxPersonChangeMark` 带 `@Serializable`，新增后确认 `app/proguard-rules.pro` 的 keep 覆盖到。

## 7. i18n

源 `_i18n/wechat.tsv`（key + 中文）+ `_i18n/translations.tsv`（en / ja / ko），写完跑
`python tools/i18n_consolidate.py` 重新生成四套资源与 `S.kt`。

| key | 中文 | 用途 |
|---|---|---|
| `wx_nearby_gender_male_lean` | 男多女少 | §3.2 |
| `wx_nearby_gender_hint`（改） | 见 §3.4 | §3.4 |
| `wx_nearby_age_setting` | 年龄区间 | §3.4 |
| `wx_nearby_age_min` / `wx_nearby_age_max` | 最小年龄 / 最大年龄 | §3.4 |
| `wx_nearby_age_unlimited` | 不限 | §3.4 输入框占位 |
| `wx_map_type_house`（改） | 独栋住宅 | §1.2 |
| `wx_map_filter_home` | 家 | §2.3 |
| `wx_map_home_tag` | 家 | §2.4 |
| `wx_nearby_change_summary` | 本次刷新：%1$d 人心情变化 · %2$d 人换了地点 · %3$d 条新朋友圈 | §5.5（三个计数都 >0 时的完整句；缺项的短句变体实施时按现有复数写法补） |
| `wx_nearby_change_mood` | %1$s → %2$s | §5.6 |
| `wx_nearby_change_place` | %1$s → %2$s | §5.6 |
| `wx_nearby_new_moments` | 新朋友圈 ×%1$d | §5.6 |
| `wx_nearby_new_moments_entry` | 看朋友圈（%1$d 条新帖） | §5.6 |
| `wx_nearby_refresh_notice_title` | 附近的人有更新 | §5.7 |

提示词文本（§1、§3）是硬编码中文，不走 i18n。

## 8. 测试（`app/src/test`）

- `WechatNearbyGeneratorTest`
  - 性别句四档（扩 `:86-98`）；年龄句三种形态 + 两端 0 不出现。
  - 【各处住着谁】：独栋 / 公寓分行、已住满注记、「我（用户）」在列。
  - `closedHomes` 命中 → `parsePeople` 的 `routine = null`；`parseMoodRefresh` 同。
  - `applyMoodRefresh`：首次变化 / 连刷累加 / 这轮没变沿用 / 全空置 null / `nearbyChangeBarDismissed` 回 false。
  - 转正者新帖落主流 + `momentsUnread + 1`，陌生人仍落 `person.moments`。
- 新增 `WechatNearbyChangeSummaryTest`：汇总计数、`markChangeSeen` / `markMomentsSeen` / `dismissChangeBar`
  三个动作各自只清该清的。
- `WxMapPlaceTypesTest`：`DETACHED` 成员、`labelOf("house")`。
- `WxMapGeneratorTest`：初始化 / 增量提示词含独栋数量规则。
- 单测子集用 `:app:testDebugUnitTest --tests`。

## 9. 验收

1. 重新规划一张图：现代都市无设定时独栋 ≤ 1 处；「住宅」类显示名是「独栋住宅」。
2. 我家所在的图钉右上角有黄色小房子角标；筛选条有「家」chip，选中只剩我的家；点公寓仍能看到「住着」和「谁在这里」两拨人。
3. 连刷几批新人：独栋里的住户彼此在「社会关系」里有关系；住户到 4 人后新人的家不会再落进去。
4. 设置页性别有四档、选「男多女少」后下一批有男性；年龄填 30~40 后下一批都在区间内。
5. 地图点人 →「看档案」→ 有「看朋友圈」，能进；面板里心情下方有「最近动态」。
6. 点「只刷新心情」：附近页顶部出汇总条；变化的人卡片显示「旧心情 → 新心情」「旧地点 → 新地点」「新朋友圈 ×N」；
   不在附近页时顶部弹横幅。
7. 点汇总条 → 汇总条消失，卡片标记**都还在**；点开某人档案 → 只有这个人的标记消失；看某人朋友圈 → 只有「新朋友圈」消失。
8. 已转正的人刷新出新朋友圈 → 主朋友圈能看到，朋友圈 tab 有红点。

## 10. 实施顺序与核实点

顺序：§3（最小、独立）→ §2 → §4 → §1 → §5。§1 与 §5 都动 `parseMoodRefresh` / `applyMoodRefresh`，连着做。

实施时核实：
- §5.8 主流帖的配图 pending 管线（见该节）。
- `WechatRoutine.effectiveNearby` 对 `routine = null` 的人的回落（现状即「无回落」，确认不崩）。
- 并行会话正在改 `feature/wechat/feed/WxLocalFeedTab.kt`，本期不碰 feed 目录。

## 11. 实施纪事（2026-12-25 实装完毕）

五块全部落地；全量 `testDebugUnitTest` 通过。新增/扩用例：`WechatNearbyGeneratorTest`（性别四档、年龄句、
【各处住着谁】、已住满注记）、`WxMapGeneratorTest`（规则 11 独栋数量）、`WxMapPlaceTypesTest`（新），
`NearbyHouseholdsTest`、`WechatNearbyChangeSummaryTest`（新）。交付：桌面 `tellev-1.7.1.16-v6.apk`
（版本不 bump，实机验证用）。

### 实施时的拍板 / 偏离

| # | 事项 | 结论 |
|---|---|---|
| 1 | §5.4 与 §5.6 冲突（点开档案即清标记 → 「看朋友圈（N 条新帖）」计数永远看不见） | **档案面板关掉时才清** `changeMark`（附近页与地图页都是 `lastProfileId` 关闭时清）；模拟器实测计数与红点可显示，用户 2026-12-25 接受 |
| 2 | §7 的 `wx_nearby_change_mood` / `wx_nearby_change_place` 两条词条 | 未加：卡片上「旧 → 新」要旧值灰色、新值带色点，单条 format string 做不到，UI 直接拼 Row；汇总条短句用 `wx_nearby_change_prefix` + `part_mood` / `part_move` / `part_posts` 三条拼（缺项变体），未用整句 `wx_nearby_change_summary` |
| 3 | §5.7 横幅接线 | `WxModuleHost` 新增 `notifyNearbyRefreshed(preview)`（默认空实现），ViewModel 以 `NEARBY_REFRESH_NOTICE_KEY` 走 `enqueueGlobalNotice`；页内横幅复用朋友圈横幅样式，用户停在附近页（`showNearby`）时不弹页内横幅，全局宿主照常 |
| 4 | §5.8 配图核实点结论 | `generateMomentMedia` 本来就能找到主流帖（`data.momentPost` 优先查主流），但驱动器只扫 `person.moments`——新增 `generateMainMomentMediaFor(postIds)` 只驱动**本轮**落主流的那几条 pending 槽位，不重生成此前留给手动重试的旧槽位 |
| 5 | §2.2 角标方位 | 设计图示画在圆章右侧；实装放**左上 45° 对角**（右上是人物头像堆、左下是「我」，只有左上不与任何叠层冲突），尺寸/配色照 §2.2 |
| 6 | §10 的 `routine = null` 回落核实 | `effectiveNearby` 对 null 即无回落，不崩，现状保留 |

### 待真 API 验证（本机模拟器无 API，提示词类效果 mock 不了）

- §3.2/§3.3：男多女少 / 年龄区间只进提示词、无程序过滤，AI 是否照做要看真实生成。
- §1.3/§1.4：同住者「relations 写明关系」靠 AI 配合；**4 人封顶是程序硬保证**（`closedHomes` 整档置空，已单测）。
- §1.6：重新规划地图的独栋数量规则（现代 ≤1 / 古代修仙 ≤2）是提示词规则。
- §5.7 全局横幅：挂在 `refreshMoods` 真调用后，管线与朋友圈横幅同款（页内横幅 + TellevRoot 全局宿主），未实跑。
