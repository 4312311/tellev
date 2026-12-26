# 微信请求「材料该带却没带」审计与修复交接

> 2026-12-27。本文是交接文档，不是实现说明。新会话按本文修复，行号只作大致定位（并行会话提交后行号会漂移），以符号搜索为准。

## 0. 一句话结论

问题不少，根因高度集中：**普通聊天、预设模式（强力破限）、AI 代发、模块任务、附近聊天各自手拼材料，没有一份统一的「材料计划」；开关、材料表和真实组装经常对不上。**

最典型的是世界书三态：**该带的不带、不该带的带、关掉开关反而整本注入**。其次是强力破限模式的独立管线只对齐了部分材料。

---

## 1. 当前状态

### 1.1 已经提交、不要重复修

- `e9983a2`：上下文说明页、模块固定必带节、注入量作用域。
- `477bfdf`：复核修正——页面指向改「微信上下文」、按真实路径显示携带、作用域补全、模块媒体跟随设置等。
- `279b01e`：陌生人视频通话说明页按打招呼请求列材料。

写本文时 HEAD 为 `94d4e88`。工作区可能还有别的会话的未提交改动，新会话先 `git status` / `git log`，不要假设干净，也不要提交别人的文件。

### 1.2 已修的是「页面说假话」，行为没修

- **预设模式聊天/通话/AI 代发仍然真的不带最近正文**。目前只把说明页改成「不携带（强力破限模式不带正文）」。
- 如果新会话修了行为，必须同步把说明页恢复成「携带」，并删掉 `wx_ctxinfo_story_off_preset` 的判定和文案。

---

## 2. 各路径材料总表（当前代码实际行为）

| 路径 | 角色卡/背景 | 我的身份 | 最近正文 | 世界书 | 窗口历史 | 群背景（TA 的群/成员私聊） | 活动信息/动态/我 | 互动事实 | 位置声明 | 提示词/破限 |
|---|---|---|---|---|---|---|---|---|---|---|
| 普通私聊/群聊回复 | 有 | 有 | 有 | 有 | 有 | 有 | 活动群才有 | 有 | 有 | 有 |
| 预设私聊/群聊回复 | 有 | 有 | **无（bug）** | 有（活动群开关可能写反） | 有 | **无历史时丢失（bug）** | 活动群有 | 有 | 有 | 预设+尾注 |
| 普通视频通话 | 有 | 有 | 有 | 有 | 有 | 有 | — | 有 | 有 | 有+CALL |
| 预设视频通话 | 有 | 有 | **无（bug）** | 有 | 有 | 无历史时丢失 | — | 有 | **无（已挂待拍板）** | 预设+CALL |
| 普通 AI 代发 | 有 | 有 | 有 | 有 | 有 | 有 | **无活动信息/动态/我** | 有 | **无** | 有 |
| 预设 AI 代发 | 有 | 有 | **无（bug）** | 有 | 有 | 无历史时丢失 | **无活动信息** | 有 | **无** | 预设+尾注，**无「世界里的微信」** |
| 附近聊天普通 | 档案 | 有 | 无（设计） | 无（设计） | 有 | — | — | 有 | 有 | 有 |
| 附近聊天预设 | 档案 | 有 | 无（设计） | 有 | 有 | — | — | 有 | 有 | 预设+尾注 |
| 附近陌生人通话普通 | 结构化档案（**非条目原文，bug**） | 有 | 无（设计） | 无（设计） | 有 | — | — | 有 | **对方地点缺失（bug）** | 有+CALL |
| 附近陌生人通话预设 | 结构化档案（bug） | 有 | 无（设计） | 有 | 有 | — | — | 有 | **无（待拍板）** | 预设+CALL |
| 活动群回复 | 有（受 actCfg 裁） | 有 | 有/预设无 | 有（预设关开关时写反） | 有 | 有（受 actCfg.chats 裁） | 有（actCfg.feed/me） | 有 | 有 | 有 |

---

## 3. P0：影响面最大，优先修

### P0-1 世界书「去脚本」关 + 普通模式 → 所有模块任务世界书整段消失

- 代码：`WechatComms.collectModuleContext` 中 `stripWorld = settings.worldBookStripScripts`，`worldBook = if (want(WORLD_BOOK) && cfg.worldBook && stripWorld) ... else ""`。
- 普通模块路径 `runModuleTaskNormal` 只发 `task.prompt.joined()`，没有引擎兜底。
- 影响：地图初始化/重生成/增量、生成新人、刷新心情、动态、召集、评论回复、活动群开场、好友判定，只要模块页「世界书」开关开着，实际一个字都不带。
- 文案却写「关：普通模式下脚本原文照发」「本页开关只决定带不带这一段」。

### P0-2 预设模块路径无视模块页的世界书开关和任务材料表

- 代码：`buildPresetModeModuleMessages` 中 `worldBooks = if (settings.worldBookStripScripts) emptyList() else worldBooksForEngine(...)`，不读 `cfg.worldBook`，也不看 `moduleTaskMaterials(kind)`。
- 后果：
  - 用户在模块页关掉世界书，预设模式下整本仍注入；
  - 好友判定（材料表只有 ME）、世界书扫描（角色卡+正文+我）、剧情分支总结（空材料表）也会被塞整本微信世界书；
  - 与「微信世界书设置不参与分支」的承诺相反。

### P0-3 预设聊天/活动群的世界书条件写反

- 代码：`presetModeRequest` 中 `worldText = if (strip && actWorld) ... else ""`，`worldBooks = if (strip && actWorld) emptyList() else worldBooksForEngine(...)`。
- 活动群关掉世界书时 `actWorld=false`，反而把整本交给引擎；说明页显示「不携带」，实际带了整本。

### P0-4 世界书扫描请求没有执行「去脚本」

- `WxNearbyModule` 直接拿 `entry.content` 进 `WechatNearbyScan.ScanEntry`，EJS/脚本原文发给 AI；设置页承诺「各请求的世界书文字都走去脚本这份」。
- 预算也按未剥脚本长度算，和设置页显示的字数不一致。

### P0-5 预设模式聊天/通话/AI 代发真的没有「最近正文」

- `presetModeRequest` 不调用 `buildStoryContext`，没有 story 楼层。
- 影响：开破限后 AI 不知道主线最近发生什么；调「剧情上下文」层数/过滤完全无效。
- 当前状态：只把说明页改成「不携带」，行为没修。
- 修法：
  - `presetModeRequest` 补一个 `【最近剧情】` system 楼层；
  - 受 `includeStoryContext`、层数/过滤、`activityGroupContext.story` 约束；
  - 放在世界书楼层之前、聊天历史之前；
  - 覆盖私聊、群聊、视频通话、AI 代发；
  - **不补附近陌生人打招呼**（普通模式也不带，是设计）；
  - 修完同步撤掉说明页的 `story_off_preset` 判定/文案，恢复「携带」。

### P0-6 预设模式下窗口没历史时，群背景整块丢失

- `presetModeRequest` 中只有 `floors` 非空才调用 `presetModeHeaderFloors`，才带「TA 参加的群聊记录 / 群成员与你的私聊」。
- 影响：刚加好友第一条私聊、新群第一条、无历史通话，预设请求没有群背景；普通模式没有这个问题。
- 修法：群背景楼层和世界书/正文一样独立组装，历史为空也要插入。

---

## 4. P1：开关被架空 / 页面和请求对不上

### P1-1 地图增量只吃 4 种材料，页面给 8 个开关

- `moduleTaskMaterials(MAP_INC)` = `character/worldBook/story/contacts`。
- 地图页编辑 `mapContext` 时显示全部 8 个开关 + 数量项；增量时 `chats/nearby/feed/me` 四个开关、`chatLimit/chatDays/feedLimit` 三个数字全部无效。
- 建议二选一：
  - 产品要增量也读：扩展 `buildIncPrompt` 并加入材料表；
  - 不读：地图页按三种操作分别说明，至少标明增量只用这 4 项。

### P1-2 动态页的聊天记录/同城动态/我的身份对「评论回复」无效

- 页面说明说三类请求都带；实际 `FEED_INTERACTIONS` 只采 `character/worldBook/story`。
- 建议：让评论回复也采 `chats/feed/me`（更符合页面承诺），或把 hint 改成「只对刷新动态/召集生效」。优先前者。

### P1-3 活动群页没有「群成员私聊 / 同城动态」开关，但聊天回复会读

- `activityGroupContext.chats/feed` 默认开，活动群聊天回复会消费；页面开关集来自开场任务材料表，不显示这两项。
- 建议：活动群上下文页 `includeKeys` 加 `CHATS`、`FEED`，描述注明「只作用于活动群聊天回复」。

### P1-4 AI 代发缺材料

- **普通代发**：没有活动群【活动信息】/同城动态/我的身份，也不按 `activityGroupContext` 裁世界书/正文/角色卡；回复路径是裁的。
- **预设代发**：缺活动信息；也缺「世界里的微信」开头句（普通代发有）。
- 两种代发都缺**位置声明**，而 `PROXY_SEND` 槽允许写 `[定位]`。
- 建议：代发不要再手拼一份，复用一个「窗口材料 → prompt」的共享构建器；至少补 activity info、位置段、世界线。

### P1-5 附近陌生人的视频通话

- 没传 `knockReason`，主动敲门原因丢失；文字附近聊天是传的。
- 世界书角色通话用结构化档案，不是世界书条目原文（应走 `nearbyProfileText`）；文字聊天路径是正确。
- 正常模式通话的位置声明里，对方地点取联系人 `placeName`，陌生人查不到 → 显示「位置未知」；应回落 `nearbyPeople.placeName`。
- 建议：电话路径和文字附近聊天共用同一份「陌生人档案 + 敲门原因 + 位置」构建。

### P1-6 AI 代发 / 朋友圈的世界书关键词扫描不含聊天记录

- 聊天回复传了 `extraScanText=historyText`；代发和朋友圈先算 `worldText` 再算历史，关键词条目可能整条不激活。
- 建议：先算历史，再传给 `buildWorldText` 的 `extraScanText`。

### P1-7 模块页「正文」开关被全局总开关架空，且没写明（补充项）

- `collectModuleContext`：`storyAllowed = settings.includeStoryContext || kind == BOOK_SCAN`。
- 现象：模块上下文页把「最近正文」开关打开，但「我 → 剧情上下文」里的**「携带剧情上下文」总开关关着时，模块请求仍然不带正文**（只有世界书扫描例外）。
- 现有文案冲突：
  - `wx_ctx_desc_story` 只说「层数/过滤跟随剧情上下文设置」，没提总开关；
  - 模块页 `wx_map_ctx_fixed_sources_desc` 说「本页开关只决定带不带这一段」，实际全局关时本页开关决定不了；
  - 生成新人 hint 说「关掉某项 AI 就看不到对应内容」——反向「打开就一定看得到」不成立。
- 建议：保持全局是总闸的话，所有模块 hint 补一句「还受『剧情上下文 → 携带剧情上下文』总开关控制」；或者让模块页开关覆盖全局（改动更大，要产品确认）。

### P1-8 预设附近文字聊天的档案来源也分裂（补充项）

- 普通文字附近聊天：用 `nearbyProfileText(person)`，世界书角色读**条目原文**。
- 预设文字附近聊天：
  - 角色卡（`buildPresetModeGreetingMessages`）拿到的是 `profileText`（条目原文）；
  - 但尾注里的陌生人框架用的是 `WechatGreetingOps.profileText(person)`（**结构化档案**）。
- 结果：同一个预设附近请求里，角色卡和尾部框架可能是两份不同的人物档案。
- 视频通话的同类问题见 P1-5；这条是**文字附近聊天预设路径**。
- 修法：把 `nearbyProfileText` 的结果同时传给角色卡和尾部框架；两处用同一份。

---

## 5. P2：确认但影响面较小

1. **朋友圈缺「互动事实」**：`WechatInteractionOps` 注释说朋友圈生成互动也能读到；实际 `runMomentsRequest` 没调用 `interactedText`。需要产品定范围：给全部联系人还是只给当前帖子作者。
2. **朋友圈文案要求从「微信联系人常在地点」选 location**，但联系人块里没有地点；要么补 `contactDefaults` 地点，要么改文案只靠动态语境。
3. **待处理好友申请不会抑制 AI 再次输出 `[加好友]`**：`canAskFriend` 只看 `friendRequestSettled`，不看 `pendingFriendRequest`。
4. **「陌生人提示词」槽的宏只展开 `user/chatName`**：UI 说支持 `{{date}}/{{now}}/{{chatType}}/{{members}}`。
5. **主动敲门的「我最近的动作」用旧时钟**：时间快进后「几小时前」会错；`promptSection` 也完全没读传入的 `nowMillis`。
6. **去现场偶遇的【在场的人】不含发起人**：AI 写了发起人台词会被解析丢掉。
7. **剧情分支总结的 `branchContext` 配置实际没被读**：summary 自己拼材料；分支页那个配置对总结无效。要么接上，要么删掉这句承诺。
8. **模块任务 `WxModuleTask.context` 是死字段**：runner 根本不读，材料全靠各 builder 自己拼进 `prompt.materials`；这意味着「某个 builder 忘拼一段」不会被发现。建议加测试工具。
9. **预设视频通话不报位置**：`AI_TASKS` 已挂为待拍板项，不是静默漏注；要做单独决策。
10. **关系分析请求（补充项）**：
    - `WechatSettings.peerGroupHistoryDays/Hours` 的 KDoc 写「只影响聊天回复 / **分析请求**」，但分析走 `WechatRelationshipOps.groupChatsText`，没有 days/hours 参数，时间窗口对分析完全无效 → 分析会带上所有旧群记录（反向多注）。
    - 分析请求的 `buildWorldText` 没传 `extraScanText`；虽然同一请求里已经算了 `chatText`/`groupText`，但世界书关键词扫描只扫正文 → 以聊天/群聊内容为 key 的世界书条目可能不激活（漏注）。
    - 建议：把时间窗下沉到 `groupChatsText`（或做带窗版本）；`buildWorldText` 传 `extraScanText = chatText + groupText`。
11. **预设回复的图片规则用了「没扫聊天记录」的世界书文本（补充项，低）**：
    - `buildPresetModeMessages` 先算 `worldText = buildWorldText(...)`（没传历史），再用 `worldBookHasImageRules(worldText)` 决定槽位的图片规则。
    - 后面的 `presetModeRequest` 才用 `floors` 做关键词扫描并注入条目。
    - 结果：只靠聊天记录关键词命中的「世界书生图规则」不会进入槽位文案，但条目本身后面又被注入。
    - 建议：图片规则判断复用同一份带历史扫描的 worldText，或至少把 `latestText` 传进 `buildWorldText`。
12. **死代码点（卫生项）**：`WechatNearbyGenerator.Inputs.placeDigest` 每次都算，但 `buildBatchPrompt` 不读它；`WechatGreetingOps.settingsJailbreakIfPresent` 是死函数，永远返回空。不影响行为，但新会话看到别误以为它们在生效。

---

## 6. 明确不要动的「设计上就是这样」

- 附近聊天普通模式不带正文、不带世界书——设计文档 §7.1 明确保持现状。
- 附近聊天预设模式带世界书、但不带正文。
- 朋友圈不走强力破限预设——`wx_preset_mode_switch_hint` 只承诺聊天回复和 AI 代发。
- 活动群开场只带标题/说明/地点/当前时段/成员档案；开始时间/发起人/报名者/状态只在之后的群聊回复里。
- 预设视频通话不报位置——待拍板，不是静默 bug。
- 剧情分支的微信世界书设置不参与分支。

---

## 7. 我的修复建议

### 7.1 先做统一的「材料计划」和测试

- 每个请求 kind 声明「应该带哪些 section」，builder 只消费这份计划。
- 加一组 JVM 单测：对每个 `moduleTaskMaterials(kind)`，断言 builder 产出的 prompt 里每个 section 出现 0 或 1 次；配置关闭时 0 次。
- 现有 `WechatModuleTaskTest` 可以扩展。这是防止以后再漏的最有效手段。

### 7.2 世界书统一 resolver

- 输入：kind、settings、该模块 cfg、普通/预设路径。
- 输出：文字材料 / 引擎整本 / 空，三选一。
- 规则：
  - 先看任务材料表是否包含 `WORLD_BOOK`，再看 `cfg.worldBook`；任一关 → 空。
  - 普通路径：始终用 `buildWorldText`（它内部已按开关决定剥不剥脚本），不要再用 strip 当采集闸门。
  - 预设路径：strip 开 = 文字楼层；strip 关 = 引擎整本；二选一，绝不同时出现。
  - 活动群：`actCfg.worldBook == false` → 文字和引擎都为空。
  - 世界书扫描：`ScanEntry` 前统一过 `stripWorldScripts`（开关开时），预算按剥后长度算。
- 一次修掉 P0-1、P0-2、P0-3、P0-4，避免每个调用点再写一套条件。

### 7.3 预设模式不要只补正文

把下面这些放在一起对：

- `WechatComms.presetModeRequest`
- `WechatComms.buildPresetModeModuleMessages`
- `WechatComms.buildPresetModeComposeMessages`
- `WechatComms.buildPresetModeGreetingMessages`（附近打招呼，只带世界书不带正文）
- `WechatPromptKit.presetModeHeaderFloors`
- `WechatPromptKit.presetModeCallTail`
- `WechatPromptKit.presetModeProxyTail`
- `WechatModuleTask.moduleTaskMaterials` / `moduleContextSettings`

### 7.4 分批

| 批次 | 内容 | 原因 |
|---|---|---|
| 1 | 世界书 resolver（P0-1~4）、预设正文（P0-5）、预设群背景（P0-6）、附近通话三缺（P1-5） | 直接影响所有请求，且都是「该带没带」 |
| 2 | 地图增量/动态评论/活动群页开关口径（P1-1~3）、代发材料（P1-4）、关键词扫描（P1-6）、模块正文总开关说明（P1-7）、预设附近档案（P1-8）、模块材料计划+测试 | 把开关和页面拉到一致，防回归 |
| 3 | P2 清单（含关系分析、预设图片规则、死代码） | 单点问题，逐条修 |

---

## 8. 验收清单

**世界书：**
- 对一个模块任务跑 `strip on/off × normal/preset` 四组合：世界书出现 0 次或恰好 1 次，不能双注、不能整段消失。
- 预设活动群关世界书 → 文字和引擎书都为空。
- 好友判定/世界书扫描/分支总结在预设模式下不出现微信世界书。
- 世界书扫描请求不含 EJS/脚本原文。

**预设正文/群背景：**
- 开破限私聊一条：请求里恰好出现一次 `【最近剧情】`。
- 活动群关正文：不出现；关世界书：不出现。
- 新私聊第一条（有共同群）：仍出现群背景块。
- 预设代发：出现活动信息、位置段、「世界里的微信」。
- 修完后说明页恢复「最近正文：携带」。

**页面开关：**
- 地图增量只应显示/说明实际消费的 4 项。
- 动态页评论回复的 chats/feed/me 要么生效，要么文案明确不生效。
- 活动群页能看到并调整群成员私聊/同城动态。
- 模块正文开关在全局总开关关闭时的行为有明确文案。

**附近通话：**
- 敲门理由、世界书条目原文、对方当前位置都出现在通话请求里。
- 预设附近文字聊天的角色卡和尾注框架使用同一份档案。

---

## 9. 环境与并行会话注意事项

```bash
export JAVA_HOME=F:/ai/tellev/dev-env/jdk/jdk-17.0.13+11
export GRADLE_USER_HOME=F:/ai/tellev/dev-env/gradle-home
export JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=F:/ai/tellev/tmp"
./gradlew.bat :app:testDebugUnitTest
```

- 已知偶发：`CreationViewModelPersistenceTest` 失败时单独重跑；不是回归。
- 并行会话在改活动/动态文件时，主工作区可能编译不过；**用独立 worktree，只拷自己的文件跑 `--tests`**（见 memory `parallel-session-worktree-testing`）。
- i18n 源是 `_i18n/*.tsv`，四语言同步；`python tools/i18n_consolidate.py` 生成 `strings.xml`/`S.kt`。别的会话可能正在写 TSV，先 `git status`/`grep HEAD`，不要覆盖。
- 提交只挑自己的文件；共用文件（如 `WechatComms.kt`）若混了别人的 hunk，用 `git apply --cached` 只暂存自己的 hunk，不要 `git add` 整个文件。

---

## 10. 给新会话的开场白（可直接贴）

> 继续修微信请求「材料该带却没带」的问题。先读 `docs/WECHAT_MATERIAL_INJECTION_AUDIT.md`。主战场：`WechatComms.collectModuleContext / runModuleTaskNormal / buildPresetModeModuleMessages / presetModeRequest / buildPresetModeComposeMessages / composeForMe / runMomentsRequest`、`WechatModuleTask.moduleTaskMaterials / moduleContextSettings`、`WechatPromptKit.presetModeHeaderFloors / presetModeProxyTail / buildProxySendSystemPrompt`、`WechatGreetingOps.greetingFrameText`、`WxNearbyModule`、`WxFeedModule`、`WechatActivityOps`、`WxMapGenerator`。
>
> 第一批先做：世界书统一 resolver（普通模块 strip off 漏注、预设模块无视开关、活动群世界书写反、扫描未剥脚本）、预设聊天/通话/代发补正文、预设无历史补群背景、附近陌生人通话补敲门理由/条目原文/位置。第二批做页面开关口径、代发材料、关键词扫描、模块正文总开关说明、预设附近档案、模块材料计划测试。第三批做 P2 单点。
>
> 不要动这些设计决定：附近普通模式不带正文/世界书、朋友圈不走预设、活动群开场字段范围、分支不读微信世界书。预设视频通话位置是否补，单独问用户。
>
> 每批完成补 `WechatModuleTaskTest` 的材料计划断言，跑全量单测（flaky 单独重跑），只提交自己的文件。
