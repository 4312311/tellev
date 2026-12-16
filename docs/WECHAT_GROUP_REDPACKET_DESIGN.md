# 微信 · 群聊红包统一拼手气（联系人也能发、用户手抢）— 设计文档

> 状态：**设计中，未实现**。等用户说「开搞」才动手；第 0 节的待确认项先定。
> 基准：`master` @ `cbd9e79`。动手前先 `git log --oneline -5` 确认现状。
> 前置设计：`docs/WECHAT_PLUS_WALLET_DESIGN.md`（「+」面板与钱包，已实装）；现状总览 `docs/WECHAT_MODULE.md`，实现后同步它的 4.2 节。

## 0. 决策

### 0.1 已和用户定下的

| 点 | 决定 |
| --- | --- |
| 份数谁定 | 发红包的人定。联系人发 = AI 在 `[红包]` 行里写份数（方案 A）；我发 = 发红包对话框里填（现状） |
| 拆份额时点 | 红包**落库瞬间**随机拆好，之后只读不重摇。联系人发 / 我发 / AI 代发 / 正文楼层导入，四条路都一样 |
| 谁能抢 | AI 成员：模型写 `[抢红包]名字…`，按顺序领剩余份额。我：**只能自己点红包**领一份，模型不能替我抢 |
| 我抢不到 | 份额被抢光后点开 = 「手慢了」；模型从聊天记录的红包行尾看到「{{user}} 没抢到」，可嘲讽 / 取笑 |
| 一套规则 | 群红包不分「谁发的」，提示词、动作行、详情页、钱包全走同一条逻辑；唯一差别只是数字由谁填 |

### 0.2 待确认（文档里先按默认写）

| # | 问题 | 默认 |
| --- | --- | --- |
| 1 | AI 写 `[抢红包]` 名单要不要给我留一份？ | 提示词软性引导「通常留一份给 {{user}}，偶尔全抢光也正常」；代码不强制 |
| 2 | 联系人 / 代发没写份数的群红包 | 按 1 份处理（整额，一人拿走），不报错不丢 |
| 3 | 份数的写法 | 第二段必须带「份」或「个」：`8.88元|3份|沾沾喜气`。裸数字不算份数（留言「520」是常见彩蛋） |
| 4 | 我点开已抢完的红包 | 弹详情 + 顶部「手慢了」，并在聊天里插一条系统行「X的红包已被抢完，你手慢了」（同一条红包只插一次） |
| 5 | 我没点、被 AI 抢光 | **不**自动插系统行；靠红包行尾「已抢完，{{user}} 没抢到」让模型知道。提示词限定只在刚抢完的那一轮调侃 |
| 6 | 单聊提示词示例里同样的矛盾（联系人发红包后紧跟 `[领取红包]`） | 顺手一起修（同一个 commit） |

## 1. 现状与漏洞

已经通的：

- 联系人能发 `[红包]`（私聊 / 群聊 / 正文楼层 / 综合模式的提示词都允许），解析、落库、气泡、钱包记账都走通。
- 我点联系人发的红包 → 整条标已领 + 系统行「你领取了X的红包」+ 钱包 +全额。**不点不领**。
- 我在群里发的红包：对话框填份数，`sendMoney` 发送瞬间 `WechatWalletOps.luckyShares` 拆好 `shares`；`[抢红包]` 动作行让成员按顺序领；点气泡看领取详情。

漏洞：

| # | 漏洞 | 位置 |
| --- | --- | --- |
| A | 联系人的群红包 `shares` 为空 = 整额。我点一下拿走全部，整条标已领，其他成员永远抢不了，没有领取详情 | `WechatModels.kt:166`、`WechatViewModel.actOnMessage` |
| B | `[抢红包]` 只匹配 `senderId == WX_ME` 的红包，联系人发的写了也**静默丢弃** | `WechatReplyAssembler.kt:229、244` |
| C | 群聊 / 综合 / 单聊三处格式示例都是「联系人发红包 → 紧跟一条动作行」，与规则文字（只处理 {{user}} 发的）矛盾，模型照抄即被丢弃 | `WechatPromptKit.kt:370-374、652-654、301-305` |
| D | **AI 代发的群红包不拆份额**（`WechatProxySendOps.fromLines` → `messagesFromLines`，没有拆分这一步），代发的红包成员抢不了 | `WechatProxySend.kt:62` |
| E | 同一成员跨轮重复出现在 `[抢红包]` 名单里会领两份（没有去重） | `actionsFromLines` |
| F | 手机侧回复 `appendReply` 解析动作行时拿的是**追加新消息之前**的窗口，同一轮「发红包 + 抢」匹配不到新红包 | `WechatComms.kt:535`（正文楼层那条路 `mergeStory` 已经是带新消息解析的，`WechatReplyAssembler.kt:453`） |

## 2. 统一后的模型

`WxMessage.shares` 非空 = **拼手气红包**（群聊，不管谁发）；为空 = **整额红包**（单聊、历史数据）。

| | 拼手气（`shares` 非空） | 整额（`shares` 空） |
| --- | --- | --- |
| 谁能领 | 群成员（AI 动作行）+ 我（手点），**每人一份** | 单聊对方（动作行）或我（手点），一次领完 |
| 领多少 | `shares[claims.size]`，按先后对号入座 | 全额 |
| 何时算领完 | `claims.size == shares.size` → `actionState = claimed` | 第一次领取 → `actionState = claimed` |
| 我的钱包 | 我有 `WxPacketClaim` 才记 **我那一份**；没有就不记 | 联系人发的：领了记全额 |

不改数据结构：`shares` / `claims` / `actionState` / `WxPacketClaim` 全部复用，`claims` 里我的记录是 `contactId = WX_ME`。旧数据不迁移：已存在的联系人整额群红包保持整额（我点 = 全拿，和今天一样）。

## 3. 解析（`WechatReplyParser`）

- `ParsedLine` 加 `count: Int = 0`（0 = 没写）。
- `[红包]` 负载：`金额元|份数|留言`。
  - 第二段匹配 `^(\d{1,3})(份|个)$` → `count`，留言从第三段起。
  - 不匹配 → 维持现状（留言从第二段起）。`8.88元|520`、`8.88元|恭喜发财` 都不会把第二段当份数。
  - 单聊写了份数也解析，落库时忽略（见第 4 节）。

## 4. 落库拆份额（`WechatReplyAssembler.messagesFromLines`）

拆分从 `sendMoney` 的"只有我发才拆"挪进 `messagesFromLines`，四条路一次覆盖：联系人回复、正文楼层 `<wechat>` 块、AI 代发、我手发（`sendMoney` 保持自己的拆分不动，逻辑等价）。

```
WX_MSG_REDPACKET 行 →
  cents = centsOf(line.amount)
  群聊 且 cents > 0：
      count = (line.count 若 > 0 否则 1).coerceIn(1, 群人数)
      shares = luckyShares(cents, count)；拆不出（cents < count）→ [cents] 一份
  否则 shares = 空
```

- `messagesFromLines` 加 `random: Random = Random.Default` 参数，测试传定种。
- 份数夹在群人数内（AI 写 10 份、群里 5 人 → 5 份）。
- 正文楼层被重读（时间标签改了）时红包重新导入、份额重摇、`claims` 清空——和我发红包在正文里的现状一致，不另处理。

## 5. 动作行 `[抢红包]`（`actionsFromLines`）

群聊分支改为：

```
目标 = 本窗口最新一条「shares 非空 且 未领完」的红包（不限发送人）
剩余 = shares.size − claims.size − 本回复已排队的
名单逐个处理，跳过：
   - 解析出来是「我」（{{user}} / 我的昵称）——我抢不抢由用户点决定
   - 已经在这条红包的 claims 里（按 contactId，其次按名字）或本行前面已写过
取前「剩余」个 → ResolvedAction(claimed, 红包 id, 成员)
```

- 没有拼手气红包可抢时，回退到现有整额分支（我发的整额红包），单聊分支不动。
- `applyActions` 不变（`shares[index]` 对号入座，领满标 `claimed`）。
- `WechatComms.appendReply`：`actionsFromLines(chat.copy(messages = chat.messages + fresh), …)`，同一轮「陈阳发红包 → 林雨抢」能命中（修 F）。

## 6. 我抢红包（VM + 页面）

### 6.1 纯函数（可测，放 `WechatReplyAssembler`）

```kotlin
/** 我点一条联系人发的拼手气红包：领下一份；已抢完 → 只插「手慢了」系统行（同一条只插一次）。 */
fun claimByMe(data: WechatData, chatId: String, messageId: String,
              claimedNotice: String, missedNotice: String): WechatData
```

| 红包状态 | 结果 |
| --- | --- |
| 未领完 | `claims += WxPacketClaim(WX_ME, 我的昵称, shares[claims.size])`；领满 → `actionState = claimed`；追加系统行 `claimedNotice`（「你领取了X的红包，抢到 4.20 元」） |
| 已领完，我没份 | 追加系统行 `missedNotice`（「X的红包已被抢完，你手慢了」）；该红包后面已有同文案的系统行则不重复插 |
| 已领完，我有份 / 是我发的 / 整额已领 | 不动 |

系统行 `senderId = ""`、`type = WX_MSG_SYSTEM`、`createdAtMillis = nowMillis`，与 `actOnMessage` 现在写法一致。整额红包（单聊、旧数据）继续走 `actOnMessage` 原路。

`WechatViewModel.claimRedpacket`：拼手气且不是我发的 → `claimByMe`；其余 → `actOnMessage`。

### 6.2 页面变化（`WechatChatWindow.kt`）

- **气泡**（`WxRedpacketBubble`）：
  - 拼手气红包不分谁发：状态行「已领 x/y」/「已领完」；领完、或我已抢到一份 → 纸色；**始终可点**。
  - 联系人发的整额红包、我发的整额红包：现状不变。
- **点联系人发的拼手气红包**：没领完 → 立即领一份并弹详情；领完 → 直接弹详情。
- **领取详情**：`packetDetail` 从存消息快照改存**消息 id**，弹窗按实时数据找消息（领完的一瞬间弹窗里就有我的那份）。列表上方多一行：
  - 我抢到：「你抢到 4.20 元」
  - 领完我没份：「手慢了，红包已被抢完」
  - 我发的红包：不加这一行（现状）。
  - 下面照旧：谁抢到多少、手气最佳标星、「还没人抢」。

不做「开」按钮全屏开红包动画：点气泡即抢。

## 7. 钱包（`WechatWallet.kt`）

`entryOf` 红包分支：

| 消息 | 明细行 | 零钱 |
| --- | --- | --- |
| 我发的（任意） | 发出红包 −全额 | −全额（现状） |
| 联系人整额 · 已领 | 收到红包 +全额 | +全额（现状） |
| 联系人整额 · 未领 | 待领取 灰 | 0（现状） |
| 联系人拼手气 · 我有份 | 收到红包 **+我那一份** | +我的份额 |
| 联系人拼手气 · 未领完且我没份 | 待领取 灰（金额显示总额） | 0 |
| 联系人拼手气 · 领完我没份 | **不列** | 0 |

`moneyLines`（AI 初始化钱包的材料）拼手气行尾状态改为：「（拼手气 3 份，我抢到 1.37 元）」/「（已领 1/3 份）」/「（已抢完，我没抢到）」。钱包页只读 `Entry`，不用改。

## 8. 提示词（`WechatPromptKit.kt`）

1. **群聊规则 5**：`[红包]：发给全群，写「金额元|份数|留言」，例如 8.88元|3份|沾沾喜气。份数自己定，可以比群人数少。`
2. **群聊规则 7 / 综合模式规则 7**（统一口径）：
   - 群里的红包都是拼手气，不管谁发，发出时金额已随机拆好（份额序列在记录里看得到）。
   - `[抢红包]名字1、名字2`：让成员去抢最新一条没抢完的红包，名字取自群成员名单，按先后各领一份；已经抢过的人不要再写。
   - **{{user}} 抢不抢、抢到多少由 app 决定（TA 自己点），名单里不要写 {{user}}。** 通常留一份给 {{user}}（份数比名单多一个），偶尔全抢光也正常。
   - 以红包行尾为准：标「还剩 n 份」= {{user}} 还没抢，成员可以催；「已抢完」且名单里没有 {{user}} = 没抢到，可以在**刚抢完的那一轮**调侃手慢，之后不用再提；名单里有的才能说自己抢到。
3. **综合模式示例**（单聊块）：删掉林雨发红包后面的 `[领取红包]` 行（动作行只处理我发的，示例里没有这种红包；写法由注解说明）。群聊块保留 `[抢红包]`。
4. **群聊示例**：陈阳的红包改 `8.88元|3份|沾沾喜气`，后面的动作行改 `[抢红包]林雨`（留两份），注解改成「群里真有没抢完的红包时才写」。
5. **单聊示例**：删掉 `[领取红包]88.88` 行（待确认项 6）。
6. **AI 代发提示词**：`[红包]：写「金额元|份数|留言」，群聊里份数可写可不写，不写就是 1 份。`
7. **`moneyStateText`**（模型看到的红包行尾）：
   - 拼手气：`拼手气红包，份额已随机拆好（按抢的先后依次对应）：a、b、c；已抢：林雨 4.20元；还剩 2 份`
   - 领满：`…；已抢：林雨 4.20元、陈阳 2.31元、{{user}} 1.37元，已抢完`
   - 领满且没有我：`…，已抢完，{{user}} 没抢到`
   - 我的份额在名单里用我的昵称显示（和我的消息行同名）；函数签名加 `myName`。

## 9. 明确不做

- 「开」按钮 / 开红包动画 / 红包全屏页。
- 红包 24 小时过期退回。
- 模型替 {{user}} 抢；user 在聊天里写「抢」文字触发领取。
- 旧数据迁移（联系人整额群红包保持整额）。
- 单聊流程改动。
- 领取记录独立页面。

## 10. 改动文件清单

| 文件 | 改动 |
| --- | --- |
| `core/wechat/WechatReplyParser.kt` | `ParsedLine.count`；`[红包]` 份数解析 |
| `core/wechat/WechatReplyAssembler.kt` | `messagesFromLines` 拆份额（+`random` 参数）；`actionsFromLines` 群聊分支放开 + 去重 + 排除我；新增 `claimByMe` |
| `core/wechat/WechatComms.kt` | `appendReply` 用带新消息的窗口解析动作行 |
| `core/wechat/WechatModels.kt` | 只改 `shares` / `claims` / `WxPacketClaim` 的注释 |
| `core/wechat/WechatWallet.kt` | `entryOf` 拼手气分支；`moneyLines` 状态文案 |
| `core/wechat/WechatPromptKit.kt` | 第 8 节全部 |
| `feature/wechat/WechatViewModel.kt` | `claimRedpacket` 分流到 `claimByMe` |
| `feature/wechat/WechatChatWindow.kt` | 气泡状态 / 可点规则；`packetDetail` 改存 id；详情弹窗加「你抢到 / 手慢了」行 |
| `core/wechat/WechatProxySend.kt` | 不改（拆分在 `messagesFromLines` 里自然生效） |
| `_i18n/wechat.tsv`、`_i18n/translations.tsv` | 新词条，跑 `python3 tools/i18n_consolidate.py` |
| `docs/WECHAT_MODULE.md` | 4.2 节同步 |

## 11. i18n 词条（`wx_` 前缀，四语言）

| key | 中文 |
| --- | --- |
| `wx_redpacket_your_amount` | 你抢到 %1$s 元 |
| `wx_redpacket_missed` | 手慢了，红包已被抢完 |
| `wx_sys_redpacket_group_claimed` | 你领取了%1$s的红包，抢到 %2$s 元 |
| `wx_sys_redpacket_missed` | %1$s的红包已被抢完，你手慢了 |

复用：`wx_redpacket_group_count`、`wx_redpacket_group_done`、`wx_redpacket_detail_title`、`wx_redpacket_nobody`、`wx_redpacket_best`、`wx_sys_redpacket_claimed`（整额用）。

## 12. 测试

- `WechatReplyParserTest`：`8.88元|3份|沾沾喜气` → count 3 / 留言；`3个`；`8.88元|520` 与 `8.88元|恭喜发财` 不当份数；单聊份数照解析。
- `WechatReplyAssemblerTest`：
  - 拆份额：群聊联系人红包份数 = count、和 = 总额；没写份数 = 1 份；超群人数夹住；金额不够拆 → 一份；单聊 → 空；代发路径（`WechatProxySendOps.fromLines`）我的群红包也拆。
  - 动作行：`[抢红包]` 命中联系人的红包；同一轮新发的红包能命中（带 fresh 的窗口）；已领过的人跳过；`{{user}}` / 我的昵称跳过且不占名额；名单超剩余截断；整额 / 单聊老用例全绿。
  - `claimByMe`：领一份 → 份额 / 领满标 claimed / 系统行；领完没份 → 手慢行且只插一次；领完有份 / 我发的 → 不动。
- `WechatWalletTest`：拼手气五种状态的明细与零钱；`moneyLines` 三种文案。
- `WechatPromptKitTest`：`formatHistory` 行尾「还剩 / 已抢完 / {{user}} 没抢到」；群聊提示词含「份数」写法；三处示例不再有「联系人红包 + 动作行」相邻。
- 回归：`./gradlew test` 全绿（已知 flaky：`CreationViewModelPersistenceTest`、`ChatSessionManagementTest`，单独重跑）。

## 13. 提交拆分与验证

1. `docs(wechat): 群聊红包统一拼手气设计文档`
2. `feat(wechat): 群红包不论谁发都拆份额，[抢红包] 放开到联系人的红包并去重`
3. `feat(wechat): 用户点群红包领一份，抢完显示手慢了，钱包按抢到额记账`
4. `fix(wechat): 红包动作行提示词统一口径，修正示例矛盾`
5. `docs(wechat): 现状文档同步群红包拼手气`

每次改完自动提交并 push（代理不通就直连绕过）。验证：单测全绿后模拟器 `app.tellev.debug` 走一遍——生成一轮让联系人在群里发红包、点红包领一份、等 AI 抢完后点开看「手慢了」、钱包明细金额、领取详情。AI 实跑部分以真机为准。要 release 包再打（打包前确认工作区干净）。

## 14. 风险与边界

- **我大概率手慢**：AI 一轮就能把份额抢光。靠提示词软性留一份；用户想抢就得多点几轮，这是拼手气的本意。
- **模型不写份数**：退化为 1 份整额，行为同今天的联系人红包，不会更坏。
- **模型把 {{user}} 写进名单**：代码跳过，不占名额；提示词明说不要写。
- **嘲讽拖太久**：「没抢到」在行尾常驻，模型可能每轮提。提示词限定只在刚抢完的那一轮调侃；观察后不够再加时间衰减。
- **正文楼层重读**：楼层时间改了会重导消息，份额重摇、我的领取记录丢失（联系人红包在正文里的现状如此，不恶化）。
- **行尾变长**：每条拼手气红包多「还剩 n 份」几个字，token 影响可忽略。
