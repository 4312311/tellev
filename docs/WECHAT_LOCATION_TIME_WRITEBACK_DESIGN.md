# 微信 → 正文回写：位置与时间（设计，2026-12-25 拍板）

> 状态：设计定稿，待开搞。本文自包含，实施会话以它为准，不要重新设计。
> 起因：用户实测正文里角色「在酒吧」，私聊回复却写 `<location>江棠=星河雅苑</location>`（在家）。
> 根因两条：① 正文那轮漏写 `<location>`（规则是「换地点才写」），手机存档一直是旧值；
> ② 手机里的位置是唯一一份，正文 / 微信谁后写谁赢，不比时间。

## 0. 白话总模型

手机里每个角色「现在在哪」、以及「现在几点」，各只有**一份存档**。现在两边都能改它，谁后改算谁，
改正文那边又会被下一次全楼层重扫压回去，所以会出现两边对不上。

改法一句话：**微信这边一改，就把它写进正文最近一个 AI 楼层的末尾**（位置写进那层原有的
`<location>` 块里那个人的那一行，时间写进那层的 `<CurrentDateTime>` 标签——后者是现成机制，
只是目前只给「手动设时间 / AI 生成时间」两个按钮用）。这样正文最后一楼永远是「最后一声」，
重扫也扫不出旧值。

```
正文最近 AI 楼层（唯一真相，末尾两个标签）
├─ <location>（位置块，一行一人）              ← 正文自己写 / 微信侧声明变了就回写那一行
│   ├─ 江棠=星河雅苑（联系人=地点）             ← 正文或私聊/群聊回复声明
│   └─ 我=公司（「我」=地点）                   ← 同上
└─ <CurrentDateTime>（时间标签，必须是最后一行）  ← 正文自己写 / 微信时钟前进就回写
         ▲                                   ▲
         │ 位置回写（M1，只改内容不动时间）      │ 时间回写（M2，复用 writeTimeTag 通道）
手机存档 WechatData                              手机时钟 nowMillis（微信侧四处会往前推）
```

## 1. 拍板清单（2026-12-25，用户原话 → 口径）

| # | 拍板 | 口径 |
|---|---|---|
| 1 | 「默认人的不回写」 | 附近的人 / 临时会话陌生人**不回写**正文（正文联系人名单里没有他们）。只有**正式联系人 + 「我」**回写 |
| 2 | 「变了再写」 | 回复落地后位置**与存档不同**才回写；声明和存档相同不碰正文 |
| 3 | 「群聊也开」 | 群聊窗口也拼位置声明段（此前只有私聊 / 临时会话），允许多行 |
| 4 | 「正文出场的人都写位置」 | 正文尾部位置声明段改措辞：出场即写、没换地点也写。它**已经**在尾部消息里（和时间标签同一条，`WechatLocationPrompt.storyTailSection`），只改文字 |
| 5 | 逗号加固 | `<location>` 块内一行多人（`江棠=A，林婉=B`）也能解析 |
| 6 | 「微信时间变了更新回正文」 | 微信时钟一往前走，就写回正文最近 AI 楼层的时间标签（自动化现有手动通道） |
| 7 | 「不用撤销，还是只撤销正文里的那部分」 | **不做任何微信内容回滚**。现状只撤「时间变了的那层自己导入的消息」照旧（§4.3 只收窄「纯改时间标签」这一种） |
| 8 | 「最好是不要动微信的时间，只提示是否修改正文时间，以微信时间为准」 | 手机时钟**不再跟着正文倒退**；正文时间早于微信时间时弹一次确认「是否把正文时间改成微信时间」，是 → 写回正文最近 AI 楼层，否 → 什么都不动（M6） |

不在本文范围（未拍板）：活动信息进正文、活动成员算不算 interacted。

## 2. 现状事实（实施前核对，代码为准）

| 事实 | 位置 |
|---|---|
| 正文同步把**全部楼层**拼起来重扫 `<location>`，同一人后者覆盖前者；每次回复停稳 800ms / 回前台 / 改删楼层都触发 | `WechatViewModel.kt:686-712`、`WechatComms.kt:2245`、`WechatLocationOps.kt:46` |
| 微信回复落地用回复里的 `<location>` 与 `[定位]` 行覆盖存档，不分窗口类型；`placeSetAtMillis` 写的是 `data.nowMillis`，正文楼层时间没记 | `WechatComms.kt:2006`、`:829`、`WechatLocationOps.kt:134/188` |
| 解析：按块 → 按 `lines()` → 每行第一个 `=`，右边整串当地点；无逗号切分（一行多人会生成一个名叫「A，林婉=B」的野地点并点亮发现红点） | `WechatLocationOps.kt:63-71/221-247` |
| 人名解析：联系人（昵称 / 备注 / 显示名精确）→ 附近的人（名精确）→ 「我」/ 用户昵称 | `WechatLocationOps.kt:254` |
| 位置声明段：私聊两种模式 + 临时会话都拼；群聊不拼（`chat.type != WX_CHAT_SINGLE` 直接返回空） | `WechatPromptKit.kt:1838`、`WechatComms.kt:888-898`、`:755/782/1093`、`WechatPromptKit.kt:2477-2501` |
| 回复文本进消息行解析前先 `stripLocationBlocks`，群聊也一样 | `WechatComms.kt:1965` |
| 时间写回通道：`WechatViewModel.writeTimeTag` → `WechatReplyAssembler.timeTargetFloor`（最近 AI 楼层，跳过末尾用户楼层）→ `WechatReplyParser.floorWithTimeTag`（删全部旧标签、新标签放最末）→ `storyFloorRewriter`（`ChatViewModel.rewriteFloorText`）→ `onStoryChanged`。**只有**手动设时间 / AI 生成时间两个入口调它 | `WechatViewModel.kt:793/819/860`、`WechatReplyAssembler.kt:923`、`WechatReplyParser.kt:907` |
| 微信时钟往前推的四处：聊天一轮结束（`advanceClock`）、朋友圈刷新、心情刷新快进、视频通话挂断 | `WechatComms.kt:438-441`、`:2460`、`WxNearbyModule.kt:1318-1330`、`WechatViewModel.kt:2264` |
| `mergeStory` 导入记录按楼层时间判失效：时间变了 → 这层导入的消息 / 朋友圈撤回重导（会再次触发 `addedPerChat` → 新消息通告）；**纯内容改动不动** | `WechatReplyAssembler.kt:533-546`、`WechatViewModel.kt:729-745` |
| 正文同步时「故事时间变了（前进**或后退**）→ 手机时钟跟到故事时间」，后退是**静默**的：微信里晚于新故事时间的消息原地不动、变成「未来消息」，没有任何提示；只有 STALE 横幅管「最新楼层没标签」，不管这个 | `WechatReplyAssembler.kt:717-726`、`WechatViewModel.kt:772-782` |
| 撤回只动 `storyImports` 记录里的消息 / 朋友圈：临时会话、私聊 AI 回复、朋友圈刷新、附近的人都不在记录里，正文怎么变都碰不到 | `WechatReplyAssembler.kt:536-578`、`:606-614` |
| 存档 `WxStoryImport`（楼层导入记录）字段：`storyMessageId / floorTime / messageIds / momentPostIds / momentCommentIds / momentLikes` | `WechatModels.kt:703` |

## 3. M1 位置回写（联系人 + 我，变了才写）

### 3.1 触发点

微信回复**落盘成功之后**、拿得到「落地前 / 落地后」两份数据的两处：
- 正式聊天（私聊 + 群聊，普通 / 预设 / 通话都汇到这）`WechatComms.kt:1995-2014`；
- 临时会话 `WechatComms.kt:829`（陌生人自己不回写，但它若声明了某个联系人的位置，走同一 diff）。

地图改名级联 / 删地点置空 / 全量替换**不触发**（那是地图维护，不是「有人在哪变了」）——所以不做全局观察者，只在上面两处显式调。

### 3.2 变更集（纯函数，放 `WechatLocationOps`）

```
floorLocationChanges（落地前 data，落地后 written）→ List<FloorLocationChange>
  遍历 written.contacts：placeName 或 placeRegion 与 data 里同一个联系人不同 → 一条
    change(contactId)（联系人 id，「我」为空串）← 用谁的那一行去匹配楼层里已有的行
    change(line)（要写进楼层的整行文本）        ← 「名字=地点」；远方「名字=地点@区域」（placeName 空时）
                                              ← 名字：联系人用 contactPromptName(c)，「我」写「我」
  map.myPlace / myFogRegion 变了 → 一条（contactId = ""）
  blocked 联系人跳过；附近的人（nearbyPeople）一律不出现在变更集里（拍板 #1）
```

### 3.3 楼层改写（纯函数，放 `WechatLocationOps`）

`mergeFloorLocationBlock(content, data, changes): String`

1. 用现有 `LOCATION_BLOCK` 正则找楼层里**最后一个** `<location>` 块；没有 → 跳到第 4 步。
2. 块内逐行用 `parseSetting`/`resolveWho` 认人；命中变更集里的人 → 该行替换成新行；没命中（别人、解析不了的行）原样保留。
3. 用改过的行重建块，写回原位置（块外的正文一字不动）。
4. 没有块：新块插在楼层**最末**；若末尾有 `<CurrentDateTime>` 标签，插在标签**之前**（时间标签必须保持最后一行）。前后各空一行。
5. `changes` 为空 → 原样返回（调用方也可不调）。

说明：解析端全文扫描不挑嵌套，块落在 `</game>` 之后也能读；不追像素级排版。

### 3.4 回写执行（ViewModel）

- `WechatComms` 新增可空钩子 `var locationWriteBack: (suspend (sessionId: String, changes: List<FloorLocationChange>) -> Unit)? = null`，
  两处触发点算出变更集非空就调；`WechatViewModel.init` 里赋值（它手里有 `lastSession` 与 `storyFloorRewriter`，不用动 `TellevRoot`）。
- **与 M2 共用一个去抖 Job**（§4.2）：800ms 内的位置 / 时间变更合并成**一次**楼层改写（先换位置行，再换时间标签，一次 `rewriter` 调用）。
- 写回成功 → `onStoryChanged(updated)`（现有逻辑会再同步一次，此时扫到的就是新值，三方一致）。
- 写回被拒（`rewriter` 返回 null：正文正在生成 / 会话不匹配）→ **静默放弃**，不报错不重试。

### 3.5 边界

- 最近 AI 楼层被用户手改过：照样写。
- 只有开场白没有正文楼层：写在开场白上（与时间标签同口径）。
- 写回被拒的那一次：手机存档保留微信侧的值，直到下一次正文同步可能被旧楼层压回——已知限制，下一次有变更会再写。
- 正文叙述「在酒吧」而标签写「星河雅苑」：模型下一轮跟哪个不可控，只能靠 M4 的措辞引导。

## 4. M2 时间回写（微信时钟前进 → 正文最近 AI 楼层）

### 4.1 触发点（§2 表里的四处）

`WechatComms` 新增可空钩子 `var clockWriteBack: (suspend (sessionId: String, millis: Long) -> Unit)? = null`：
- `WechatComms.kt:440` 聊天一轮：`end > data.nowMillis` 成立时调（传 `end`）；
- `WechatComms.kt:2460` 朋友圈刷新：同条件，传 `end`；
- `WxNearbyModule.kt:1330` 心情刷新快进：`next > current.nowMillis` 时经 `host.comms.clockWriteBack` 调；
- `WechatViewModel.writeCallEnded`（`:2264`）：VM 自己直接进合并 Job，不走钩子。

正文同步把时钟跟到故事时间（`mergeStory` 722-725）**不触发**（楼层本来就带着那个标签；块内推断出来的楼层更不能自动补标签——那是 STALE 横幅让用户处理的事）。

### 4.2 执行（ViewModel，与 M1 合并）

```
pendingWriteBack（去抖态）
├─ job（合并 Job，新请求 cancel 旧的、重新等 800ms）   ← 复用 storySyncJob 的写法
├─ pendingTime（待写时间，null = 没有）                ← 取最后一次；真正写时改读 _data.value.nowMillis（更新的赢）
└─ pendingLocations（待写位置变更，List）              ← 累加，同一个人后者覆盖

Job 跑：session = lastSession ?: return；target = timeTargetFloor(session.messages) ?: return
  content = target.content
  content = mergeFloorLocationBlock(content, data, pendingLocations)     （M1）
  content = floorWithTimeTag(content, nowMillis)                          （M2，只在 pendingTime != null 时）
  与 target.content 相同 → 不写（已一致，省一次改楼层）
  rewriter(session.id, target.id, content) ?: return（静默）
  onStoryChanged(updated)
跳过条件：nowMillis <= 0 / 未 timeSynced；scanStoryTime 最新标签已等于 nowMillis（不重复写）
手动设时间 / AI 生成时间两条路径保持「立即写 + 失败报错」，不走这个 Job。
```

防环：写回 → 同步 → 故事时间 = 新标签 = 手机时钟 → 时钟没动 → 钩子不响。✔

### 4.3 重导抑制（必做，否则 M2 有可见回归）

楼层时间一变，`mergeStory` 判这层导入失效 → 撤回重导 → `addedPerChat` 再次触发「新消息」通告、
用户在该层消息上的微信侧改动丢失。M2 让这种「只改时间标签」的编辑变得频繁，必须抑制：

- `WxStoryImport` 新增 `bodyHash: Int = 0`：楼层正文去掉思考块、全部时间标签
  （`WechatReplyParser.removeAllTimeTags`）、全部 `<location>` 块（`stripLocationBlocks`）、
  折叠空白后的 `hashCode()`。导入时写入。
- `mergeStory` 第 1 步 `valid` 过滤：
  - `imp.bodyHash != 0 && imp.bodyHash == 当前楼层 bodyHash` → **保留记录**，只把 `floorTime` 刷成当前值，
    不撤回、不重导；
  - 否则维持现状（时间相同才算未变；老记录 `bodyHash = 0` 首次同步按现状重导一次，不写迁移）。
- 纯内容改动（用户真改了正文）仍按现状：不动。只收窄「时间变 + 正文没变」这一种。

## 4A. M6 时钟不倒退 + 「正文时间落后」确认（拍板 #7 / #8）

### 4A.1 白话

正文某轮把时间写早了（模型犯错）、或用户重生成 / 删楼层让故事时间退后，现状是手机时钟**悄悄跟着倒退**，
微信里 23:48 的消息突然「来自未来」，用户完全不知道。改成：**微信时钟只往前、不倒退**；
发现正文时间早于微信时间时，弹一次问「要不要把正文时间改成微信时间」，点「改」就把微信时间写进正文最近
AI 楼层（M2 同一条通道），点「不改」什么都不动。不回滚任何微信内容（临时会话更不会）。

### 4A.2 时钟规则（`WechatReplyAssembler.mergeStory` 717-726）

```
现在：首次同步 → 时钟 = 故事时间；之后 故事时间变了（前进 / 后退 / 变 0）→ 时钟 = 故事时间
改成：首次同步 → 时钟 = 故事时间（不变，这是退役旧版真实时钟种子的那一步）
      故事时间 == 0（所有楼层都没标签）→ 时钟 = 0（不变：没有时间就什么都不许带时间，STALE 横幅管提示）
      故事时间 > 时钟 → 时钟 = 故事时间（正文领先，跟上去）
      故事时间 < 时钟 → 时钟不动（★ 新规则），故事时间照记进 storyTimeMillis，供 4A.3 判断
```

手动「设时间」（`setTimeManually`）不受影响：用户显式往回调仍然允许，且它本来就写回正文。

### 4A.3 落后确认（ViewModel + WechatScreen 一个 `WxDialog`）

- **时机**：每次 `syncStory` 跑完（进微信 / 回前台 / 正文停稳后都会走到）检查一次。
- **条件**：`storyTimeMillis > 0 && nowMillis - storyTimeMillis >= TIME_BEHIND_MIN_GAP_MS`（常量 60_000，
  一分钟以内的漂移不算——M2 回写正常工作时不该有漂移，有的是噪声）且这一对 `(storyTimeMillis, nowMillis)`
  没被用户点过「不改」。
- **状态**：VM 新增 `_timeBehindPrompt: StateFlow<Pair<Long, Long>?>`（正文时间, 微信时间）+ `dismissedTimeBehind:
  Pair<Long, Long>?`（会话内记忆，不进存档；任一值变了会再弹）。
- **弹窗**：标题「正文时间落后于微信」；正文「正文最近一楼的时间是 %1$s，微信当前时间是 %2$s。要把正文时间改成微信时间吗？」；
  确认「以微信时间为准」/ 取消「不改」（复用 `wx_cancel`）。
  - 「以微信时间为准」→ `writeTimeTag(nowMillis)`（现有函数：写回 + 失败报 `wx_time_write_failed` + 触发重同步；
    时钟本来就是 `nowMillis`，不用再 set）→ 清掉提示。
  - 「不改」→ 记入 `dismissedTimeBehind`，清掉提示。之后用户仍可从时间横幅手动处理。
- **词条**（四语言，走 `_i18n/translations.tsv` + `python tools/i18n_consolidate.py`）：
  `wx_time_behind_title` / `wx_time_behind_text`（%1$s %2$s）/ `wx_time_behind_fix`。TSV 单一写者，见 §10。

### 4A.4 为什么够用

M2 让微信每次前进都写回正文，正常情况两边相等；出现落后只剩三种：正文标签写早了、M2 写回被拒（正文在生成）
后新楼层标签偏早、用户主动重生成 / 删楼层。前两种点「以微信时间为准」即修；第三种用户若真想让微信跟着退，
用现有「手动设时间」往回调（那是显式操作，允许倒退）。

## 5. M3 群聊位置声明段

`WechatLocationPrompt.groupChatTailSection(data, chat, map): String?`（没地图 / 没词典 → null）：

```
【位置声明】这次回复的最后必须带一个 <location>…</location> 块，写在所有 <wechat> 块的后面：
块内一行一个「名字=地点」，只写这次回复里发言或被点名的成员，以及挪了地方的人。
此刻已知：我 在「A」；「江棠」在「B」；「林婉」的位置未知；…
没挪地方就照抄上面的地点，挪了才换成词典里的别的地点。
【地点词典】…（与单聊同一份 placeDictionary）
```

- 「此刻已知」名单 = 群成员解析得出的联系人（`placeName` / `placeRegion`）和附近的人（活动群成员原 id，
  `WxNearbyPerson.placeName`），blocked 跳过，「我」单列。
- 接线两处：`WechatPromptKit.buildChatSystemPrompt`（`:1838` 的单聊分支旁加群聊分支）与
  `WechatComms.chatLocationSection`（`:888`，预设模式 `presetModeTail` 的 `locationSection` 就是它给的；
  顺手改 `presetModeTail` 注释里「群聊传空」）。解析 / 落档 / 回写都不用动：群聊回复已走
  `stripLocationBlocks` + `applyChatReplyLocations`，附近的人落 `nearbyPeople`，联系人进 M1 回写。

## 6. M4 正文尾部位置声明改措辞

`WechatLocationPrompt.storyTailSection` 第一段改为（其余不动）：

> 【位置声明】每次回复都要带一个 `<location>…</location>` 块（它不是微信块，与 `<wechat>` / `<moments>` 平级，放在正文里；嵌在 `<game>` 等外层包裹标签里也照常有效）：块内每行「角色=地点」，**这次回复里出场的人**（说了话、有动作、被「我」见到或提起的联系人）**和「我」各写一行，写 TA 此刻所在的地点——没换地点也要写；没出场的人不写。**角色用联系人名单里的昵称，用户本人写「我」；…

「地点必须一字不差照抄词典」与 NEW_PLACE_RULE 原样保留。注入点不变（已与时间标签同在尾部消息里）。

## 7. M5 解析加固

`applyLocationText` 取块内每一行后：按 `[；;，,、]` 切段，**只保留含 `=`/`＝` 的段**逐段 `parseSetting`；
整行没有任何段含 `=` 时按现状整行解析（兼容）。代价：地点名自带逗号 / 顿号时被截成前半（「巴黎，法国」→「巴黎」），
可接受。单聊 / 临时会话段里「块内一行写…」改「块内每行一个…」。

## 8. 不做

- 不做位置 / 时间的「谁更新谁赢」时间仲裁：有了回写，正文最后一楼就是最后一声。
- **不做任何微信内容回滚**（消息 / 朋友圈 / 钱包 / 联系人状态 / 附近的人 / 动态活动；拍板 #7）：
  「以正文时间为准」那条路整个不要，正文时间落后时只问要不要改正文。
- 手机时钟不再自动倒退（拍板 #8）；用户手动往回调仍允许。
- 陌生人不回写；地图维护操作不触发回写。
- 不给块内推断时间的楼层自动补时间标签。
- 除 M6 的三条词条外不加 i18n；M1–M5 全部静默。

## 9. 测试

| 文件 | 用例 |
|---|---|
| `WechatLocationOpsTest` | 一行多人逗号 / 分号 / 顿号各解析成两人；地点名含逗号截前半；`mergeFloorLocationBlock`：替换命中行保留他人行、无块追加在最末、无块追加在时间标签前、changes 空原样返回、「我」行替换、远方 `地点@区域` 写法 |
| `WechatReplyAssemblerTest` | `bodyHash`：只改时间标签 → 记录保留、`floorTime` 刷新、无撤回无新增；改了正文 → 与现状一致；`bodyHash = 0` 老记录 → 现状重导一次；时间标签 + 位置块都改也只算「正文没变」 |
| `WechatStoryBridgeTest` / `WechatPromptKit` 相关 | `storyTailSection` 新措辞；`groupChatTailSection`：无词典 null、成员位置列表、未知写「位置未知」 |
| `WechatReplyAssemblerTest` | M6 时钟：故事时间后退 → `nowMillis` 不动、`storyTimeMillis` 更新；前进 → 跟上；全部标签删光 → 归 0；首次同步迁移照旧 |
| ViewModel | 钩子合并 Job / 落后确认若现有测试基建可覆盖则加「位置 + 时间一次改写」「被拒静默」「落后 ≥1 分钟才提示、点不改后同一对不再弹」；不可覆盖则在模拟器手验 |

命令：`.\gradlew.bat :app:testDebugUnitTest --tests "app.tellev.core.wechat.WechatLocationOpsTest" --tests "app.tellev.core.wechat.WechatReplyAssemblerTest" --tests "app.tellev.core.wechat.WechatStoryBridgeTest"`，
收尾跑全量 `:app:testDebugUnitTest`。

## 10. 实施顺序与提交切分

1. `feat(wechat): <location> 一行多人解析加固 + 群聊位置声明段`（M5 + M3）
2. `feat(wechat): 正文位置声明改为出场即写`（M4）
3. `feat(wechat): 微信侧位置 / 时间回写正文最近 AI 楼层 + 导入记录 bodyHash 抑制重导`（M1 + M2 + §4.3）
4. `feat(wechat): 微信时钟不倒退 + 正文时间落后确认弹窗`（M6，含四语言词条）

前三步不碰 `_i18n/`；第四步要追加 3 条词条到 `_i18n/translations.tsv` 再跑 consolidate——并行会话也在写
TSV，动手前先 `git status` / `git diff _i18n/` 看那边是否未提交：有就只追加自己的三行、提交只挑词条相关文件，
或等那边先提交。模拟器手验清单：
私聊让角色「出门」→ 回复带 `<location>` → 正文最后一楼该人的行换了、时间标签变成微信时间、
该层导入的消息没有重新弹「新消息」通告；群聊回复多行 `<location>` 各自落档；正文下一轮照着末尾标签写位置；
手改正文最近一楼时间标签早于微信时间 ≥1 分钟 → 进微信弹一次确认，点「以微信时间为准」后标签变回微信时间、
点「不改」后同一次不再弹，且微信时钟始终没倒退。
