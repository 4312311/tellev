# 微信世界书统一走「世界书设置」+ 模块任务提示词三段式（设计）

状态：设计定稿，未实装（2026-12-24）。

## 0. 背景与证据

2026-12-24 在模拟器 debug 包上抓了强力破限模式下的真实请求入参（`files/logs/run-log.json`）：

- **换一批**：28 条消息。整块提示词（开头 + 全部材料 + 全部规则 + JSON 协议）被放进预设的角色卡位（第 8 条），预设把它渲染成"你扮演的角色〈地图与附近的人〉的描述"。规则之后还有 19 条消息，其中 11 条是预设历史后的角色扮演要求（`<game>` 包裹、思维链步骤、情绪别太激烈）。压轴的只有一句 98 字的【本轮任务声明】，且它引用的【任务】标题在提示词里并不存在。
- **地图初始化**（卡「熟女双人的夜恋」）：31 条消息、10.4 万字，普通路径同一任务 2.4 万字。世界书出现 6 次：提示词文本里 1 次（1.4 万字）+ 引擎按预设位置分 5 处注入（约 8.4 万字，含一条 3.7 万字的「回复格式规范」，本身就要求固定输出顺序）。
- 强力破限模式下微信「世界书设置」页实际不生效：排除条目、字数上限、强制带禁用条目都只管文本份，引擎拿的是整本书。

根因：`WechatComms.buildPresetModeModuleMessages` 把调用方拼好的整块 `instruction`（已含材料）当作角色卡 description，同时又把材料走 scenario / 楼层 / 引擎世界书各放一遍，偏离了 `WECHAT_NEARBY_V2_DESIGN.md` §2.2 的原意。另一窗口已把模块路径的重复材料去掉（`worldBooks = emptyList()`、scenario 与材料楼层移除），本文在其之上继续。

## 1. 目标

1. 微信所有请求里，世界书**选哪些条目**一律由微信「世界书设置」决定，破限与否一致。
2. 新开关决定选中的条目怎么进请求：**剥成纯文字合成一份**，或**交给预设引擎渲染、按预设位置注入**。
3. 模块任务提示词改成三段式：开头在首条、参考材料一份在中间、规则与协议在末条压轴。开关两态都适用。
4. 顺手：「微信内容贴近回复注入」开关从「剧情上下文」页挪到「微信上下文 → 微信 → 正文」分区。

## 2. 非目标

- 不在普通（非破限）模式渲染 EJS。
- 不给正文侧的提示词顺序做任何改动。
- 开关关时不追求字数上限精确（见 §5.3）。

## 3. 总览

| 请求类型 | 开关开（默认） | 开关关 |
|---|---|---|
| 模块任务（地图初始化 / 全量 / 增量、换一批、心情刷新、世界书扫描、加好友裁决） | 首条开头 → 材料一份（含剥好的世界书文字）→ 末条规则 | 首条开头 → 材料一份（不含世界书文字）→ 引擎按预设位置注入世界书 → 末条规则 |
| 聊天类破限路径（私聊 / 群聊 / 视频通话 / AI 代发 / 陌生人打招呼） | 【世界设定】楼层垫在聊天历史前；规则尾注不变 | 引擎按预设位置注入世界书 |
| 非破限的全部请求（普通聊天、朋友圈、钱包、联系人、关系分析、时间推断…） | 同现在，世界书文字剥脚本 | 同现在，脚本原文照发（即今天的行为） |
| 正文 | 不动 | 不动 |

## 4. 开关

| 项 | 内容 |
|---|---|
| 字段 | `WechatSettings.worldBookStripScripts: Boolean = true`，手机级（与 `worldBookCharLimit` 同级，不进 `WechatSessionSettings`，`forSession` 不用改） |
| 位置 | `WechatWorldSettingsPage`（`WechatMePages.kt`）顶部那个 `WxCellsGroup`，「条目全部注入」一行下面加一行，同款 `Column + Switch` |
| 持久化 | 开关即改即存 + `toast()`（同页「条目全部注入」的写法） |
| 兼容 | 旧存档无此字段，走默认值；`WechatSettingsStoreTest` 补一条往返 |

文案（`_i18n/wechat.tsv` + `_i18n/translations.tsv`，四语言同步，`强力破限模式` 沿用 `wx_preset_mode_switch` 的现成译法）：

| key | 中文 |
|---|---|
| `wx_worlds_strip_scripts` | 去除条目内的脚本 |
| `wx_worlds_strip_scripts_hint` | 开：条目里嵌的脚本（EJS 等模板）不执行，发送前整段去掉只留文字。关：强力破限模式下交给预设解析渲染、按预设位置注入；普通模式下脚本原文照发 |

## 5. 世界书条目的选取与两种去向

### 5.1 选取（两种开关状态共用，逻辑不变）

`WechatComms.worldBookView(sessionId, settings)` 现有逻辑：

- 勾了哪些书：`settings.worldBookIds`（会话级）
- 全量注入 / 关键词触发：`settings.worldBookAlwaysInject`（会话级）
- 排除与强制带入：`worldBookExcludedEntries` / `worldBookExtraEntries` + `WechatModuleHooks.forcedWorldEntries`
- 关键词扫描：`WechatPromptKit.keyedWorldEntries`，扫描正文最近 N 楼（§8 起并入聊天记录）

### 5.2 开关开：剥脚本后合成文字

```
选中条目 ──► stripWorldScripts ──► 结果为空的丢弃 ──► 宏展开 ──► fitCharBudget ──► joinToString("\n\n")
```

- 即现有 `buildWorldText` 的流程前面加一步剥脚本；剥空的条目不占字数。
- 「世界书设置」页的「已生效字数」（`effectiveEntries` / `picked`）在开关开时按剥后长度算，超限弹窗才和请求对得上。

### 5.3 开关关：交给预设引擎

新增 `WechatComms.worldBooksForEngine(sessionId, settings): List<WorldBook>`：

1. 用 §5.1 的 `worldBookView` 选出条目；
2. 按 `insertionOrder` 用 `fitCharBudget` 按原文长度先截一遍；
3. 返回每本书的副本：**选中的条目改成常驻**（`constant = true`、`keys = emptyList()`、`enabled = true`），**未选中的条目置 `enabled = false`**，条目不删除。

为什么要改常驻：引擎（`PromptEngine` 里的 `WorldInfoScanner`）会拿本轮聊天内容再扫一遍关键词，模块任务的聊天内容只有一句触发语，不改常驻的话这里选好的关键词条目会被引擎再筛掉一次。
为什么不删除未选中的条目：引擎的 `getwi` 目录是整本书的条目（`PromptEngine.kt` 的 `promptTemplateWorldCatalog`），留着才能让总控条目按名字拉到阶段条目。

已知限制：引擎有自己的 token 预算，可能再截一次，不处理。

调用点：`presetModeRequest`（聊天回复 + AI 代发）、`buildPresetModeGreetingMessages`、`buildPresetModeModuleMessages`，把现在的 `settings.worldBookIds.mapNotNull { dataStore.readWorldBook(id) }` 换成按开关分流——开 = `emptyList()`，关 = `worldBooksForEngine(...)`。

### 5.4 剥脚本函数

新增纯函数 `WechatPromptKit.stripWorldScripts(content: String): String`：

- 去掉所有 `<% … %>` 块（覆盖 `<%_`、`<%=`、`<%-`、`<%#`、`%%>`）；
- 剩余文字 trim，结果为空返回空串；
- `{{user}}` 这类宏不受影响（它们在之后由 `StoryBackground.expand` 展开）。

不要用 `PromptTemplateParser.parseWorldEntry(...).normalText`：它解析的是指令块，是否覆盖 EJS 标签没有确认过，自己写正则并补单测更稳。

## 6. 模块任务三段式

### 6.1 数据结构

`WxModuleTask` 的 `instruction: String` 替换为 `prompt: WxModulePrompt`（放 `WechatModuleTask.kt`）：

```
WxModulePrompt
├─ head（开头：一句任务定位 + 声明下面是参考材料）
├─ materials（参考材料：世界观 / 世界书 / 正文 / 聊天记录 / 联系人 / 地点词典 / 本次输入）
└─ task（规则 + JSON 协议）
```

`userTurn`、`context`、`validate` 不变。`context` 仍由 `collectModuleContext` 采集，供 build 函数拼 `materials`。

### 6.2 各任务怎么拆（文本本身不改，只挪位置）

| 任务 | build 函数 | head | materials | task |
|---|---|---|---|---|
| 地图初始化 / 全量 | `WxMapGenerator.buildInitPrompt` / `buildFullPrompt` | 现 `SYSTEM_PROMPT` 的角色定位 | `appendMaterialSections` + 现有地名 + 远方区域 | 【任务】+【输出】+【地点类型】+【硬性规则】 |
| 地图增量 | `WxMapGenerator.buildIncrementalPrompt` | 同上 | 材料 +【现有地点】+【用户反馈】 | 【任务】+ 类型 +【输出】+【规则】 |
| 换一批 | `WechatNearbyGenerator.buildBatchPrompt` | 开头两行 | 现有材料 + 地点词典 + 我是谁 / 在哪 + 同地点已有谁 + 现在 + 用户点题 | 【构成要求】到 knocks |
| 心情刷新 | `WechatNearbyGenerator.buildMoodRefreshPrompt` | 开头两行 | 世界观 / 剧情 / 地点词典 / 我在哪 / 现在 / 我最近的动作 /【要刷新的人】 | 【时间推进】四条 +【输出要求】+【主动敲门】+ JSON |
| 世界书扫描 | `WechatNearbyScan.buildPrompt` | 开头三行 | 【条目】+ 已有 / 排除 / 可关联名单 | 【输出要求】+【输出】 |
| 加好友裁决 | `WechatGreetingOps.buildFriendRequestPrompt` | 一句定位 | 陌生人档案、地点、打招呼记录、「我」 | `FRIEND_REQUEST` 槽文本 + 输出协议 |

`WxMapModule.runTask`、`WxNearbyModule`、`WxGreetingModule` 的调用点各改一行。心情刷新按另一窗口的修订不带世界书，`materials` 里自然没有【世界书设定】。

### 6.3 普通路径

`runModuleTaskNormal`：`system = head + "\n\n" + materials + "\n\n" + task`，`user = userTurn`。与现在相比只是【任务】从最前面挪到末尾、开头换成一句定位。

### 6.4 破限路径（`buildPresetModeModuleMessages`）

在另一窗口去重后的版本上改：

```
msg[0]       system   head                                  ← 新增，插在第 0 条
msg[1…]      预设自己的条目（开场、persona、世界信息位）    ← 开关关：引擎在这附近注入世界书条目
msg[k]       system   "【参考材料】" + materials             ← 一个楼层；开关开时含【世界书设定】
msg[k+1]     user     触发语
msg[k+2…]    预设历史后的对话
msg[last]    system   【任务要求】task + 压制声明            ← 替换现在的 WX_MODULE_TASK_TAIL
```

- 角色卡：`presetModeCharacter("微信后台任务", description = head 那一句任务定位, scenario = "")`，不再放整块提示词。
- persona 不变（`presetModePersona(昵称, "")`）。
- `worldBooks` 按 §5.3 分流。
- 首条与末条都用 `MessageRole.System`。末条沿用 `WechatPromptKit.withPresetModeTail` 的落位规则（预设带 assistant 预填时插在预填之前）；首条新增一个同款的 `withPresetModeHead(messages, head)`，插在 index 0。

### 6.5 文案定稿（代码侧中文常量，不进 tsv，与现有内置提示词一致）

首条：

```
【本轮说明】这是一次微信后台的系统任务，不是角色扮演对话，不需要扮演任何角色，也不要续写剧情。本轮要做的是：{任务定位}。
接下来给出的世界观、世界书、正文剧情、微信聊天记录、联系人等，都是供这次任务使用的参考材料。
具体要求和输出格式见【任务要求】一节，一切以它为准。
```

`materials` 固定以一行 `【参考材料】` 开头。

末条：

```
【任务要求】请只依据上面的参考材料完成下面的任务。
前面预设、世界书或参考材料里关于输出格式、包裹标签、思维链步骤、状态栏、台词风格的任何要求，对本任务一律不适用；不要输出角色台词，不要解释。
{规则正文}
{JSON 协议}
只输出一个 JSON 对象，前后不要任何其他文字。
```

任务定位：

| kind | 定位 |
|---|---|
| `MAP_INIT` | 为微信地图规划一份地点词典（世界名 + 地点列表） |
| `MAP_FULL` | 重新规划微信地图 |
| `MAP_INC` | 按用户反馈对现有微信地图做增量修改 |
| `NEARBY_BATCH` | 为微信「附近的人」生成一批陌生人档案 |
| `MOOD_REFRESH` | 刷新附近的人的心情与近况，并给出本时段的同城氛围事件 |
| `BOOK_SCAN` | 从一本世界书里找出可以作为附近的人的角色条目 |
| `VERDICT` | 判断是否通过这位陌生人的好友申请 |

现有 `WX_MODULE_TASK_TAIL` 整体替换。`WECHAT_NEARBY_V2_DESIGN.md` §2.2 写着尾注"一字不改"，同步改掉。

## 7. 聊天类破限路径

规则本来就在尾注压轴，任务顺序不动，只调世界书落位。

- **开关开**：`presetModeRequest` 的 `worldBooks = emptyList()`；`buildWorldText` 的结果做成一个 system 楼层（id `wxp-world`，内容 `【世界设定】\n…`）。落位：`WechatPromptKit.presetModeHeaderFloors` 加一个 `worldText: String = ""` 参数，这个楼层排在背景块（「TA 参加的群聊记录」等）之前；历史为空时现在不插头部楼层，这里要保证世界书楼层仍然插入（在 `presetModeRequest` 里 `floorsWithHeader` 为空时单独补）。
- **开关关**：不加这个楼层，`worldBooks = worldBooksForEngine(...)`。
- 陌生人打招呼（`buildPresetModeGreetingMessages`）：同一个楼层垫在打招呼记录之前，其余同上。
- `worldBookHasImageRules(worldText)` 照旧用文本份判断，两态都算。

## 8. 关键词扫描并入聊天记录

`worldBookView(sessionId, settings, extraScanText: String = "")`：`depthScanText` 产出的每个深度的扫描文本后面拼上 `extraScanText`。

- 聊天类请求（普通 `buildChatPrompt`、破限 `presetModeRequest`、打招呼）传最近聊天记录的格式化文本（与请求里发的是同一份 `formatHistory` 输出，按窗口条数上限取）。
- 模块任务与其余请求不传，仍只扫正文。
- 「世界书设置」页的「已生效」统计按会话算、没有具体窗口，仍只扫正文，和请求会有小出入；`wx_worlds_strip_scripts_hint` 之外的现有说明不用改。

## 9. 「微信内容贴近回复注入」开关挪页

现状：开关在「剧情上下文」页（`WechatStorySettingsPage`），和「携带剧情上下文」并排。那一页是正文 → 微信的方向、层数与标签是会话级；这个开关是微信 → 正文的注入位置、手机级，同类参数（注入记录时间范围、联系人行截断、注入条数上限）都在「微信上下文」页的「微信 → 正文」分区。方向、作用域、同类参数三处错位。

改法：

1. `WechatStorySettingsPage`：删掉 `tailInject` 状态、那个 Switch `Row`，以及下方的 `wx_story_tail_inject_desc` 说明行。`wx_story_include_desc` 与 `wx_session_settings_note` 留下。
2. `WechatInjectSettingsPage`：在 `WxSectionTitle(wx_inject_story_section)`（「微信 → 正文」）下，现有 `WxCellsGroup`（注入记录时间范围那格）里加一个 Switch 行放在**第一项**，即改即存 + `toast()`；说明文案跟在该组下方。页面 kdoc 的分区列举补一句。
3. 文案 `wx_story_tail_inject_desc` 改为：`正文总不看微信内容时打开：聊天记录和朋友圈改为贴在回复生成点前注入，模型必然读到。关 = 按世界书条目注入`（四语言同步）。

逻辑代码（`WechatSettings.storyTailInject`、`WechatStoryBridge`）不动。

## 10. 改动清单

| 文件 | 改动 |
|---|---|
| `core/wechat/WechatSettings.kt` | 新字段 `worldBookStripScripts` |
| `core/wechat/WechatModuleTask.kt` | `WxModulePrompt`；`WxModuleTask` 换三段；尾注常量替换为 §6.5 两段 |
| `core/wechat/WechatPromptKit.kt` | `stripWorldScripts`；`withPresetModeHead`；`presetModeHeaderFloors` 加世界书楼层 |
| `core/wechat/WechatComms.kt` | `worldBookView` 加 `extraScanText`；`buildWorldText` 剥脚本；`worldBooksForEngine`；三个聊天预设入口与模块入口分流；`buildPresetModeModuleMessages` 重排；`runModuleTaskNormal` 拼接 |
| `core/wechat/map/WxMapGenerator.kt`、`WechatNearbyGenerator.kt`、`WechatNearbyScan.kt`、`WechatGreetingOps.kt` | build 函数返回 `WxModulePrompt` |
| `feature/wechat/map/WxMapModule.kt`、`nearby/WxNearbyModule.kt`、`greeting/WxGreetingModule.kt` | 调用点 |
| `feature/wechat/WechatMePages.kt` | 世界书设置页开关 + 字数统计；贴近回复注入开关挪页 |
| `_i18n/wechat.tsv`、`_i18n/translations.tsv` | 新词条两条 + 改 `wx_story_tail_inject_desc`，跑 `python tools/i18n_consolidate.py` |
| `docs/WECHAT_NEARBY_V2_DESIGN.md` §2.2、`docs/WECHAT_MODULE.md` | 与实装同步；`docs/AI_TASKS.md` 若另一窗口在改，等它提交后再补 |

## 11. 前置与协调

- 另一窗口正在改 `WechatComms.kt`、`WechatModuleTask.kt`、`WxMapGenerator.kt`、`WechatNearbyGenerator.kt`、`WechatNearbyScan.kt`、`WechatGreetingOps.kt`、`WechatMePages.kt` 及对应测试与文档（模块路径去重、材料清单修订等）。**等它提交后再开工**，在它的版本之上改，不要并行改同一批文件。
- 开工前先 `git log --oneline -5` 与 `git status` 确认工作区干净。

## 12. 测试

单测（按包镜像放 `app/src/test/java/app/tellev/core/wechat/...`）：

- `stripWorldScripts`：去掉 `<%_ _%>` / `<%= %>` / `<% %>`，保留其余文字；纯脚本条目返回空串。
- `worldBooksForEngine`：选中条目为常驻且启用、未选中的禁用；排除生效、强制带入的禁用条目被启用；超上限按顺序截。
- 关键词扫描：条目关键词只出现在 `extraScanText` 时命中；不传时不命中。
- 模块提示词：各任务普通路径 `system` 以 head 开头、以 task 结尾、materials 在中间；现有 `contains` 断言全部保留。
- 破限路径模块消息：首条是 head、末条是 task、`materials` 只出现一次；开关开时 `worldBooks` 为空且楼层里有【世界书设定】，关时楼层里没有且 `worldBooks` 非空。
- 聊天破限路径：开关开有 `wxp-world` 楼层且 `worldBooks` 为空；关时相反；历史为空时开态仍有世界书楼层。
- `WechatSettingsStoreTest`：新字段往返、缺字段走默认。

跑法：`gradle.bat :app:testMvuValidationUnitTest`（环境见 `tellev-debug` skill；`CreationViewModelPersistenceTest` 偶发 flaky，单跑即绿）。

## 13. 验收（实跑，单测判断不了生成质量）

装 debug 包后，私聊、地图初始化、换一批各点一次 × 开关两态，拉 `files/logs/run-log.json` 核对：

- 世界书每条内容只出现一次（搜一个标志性条目名，如卡里的角色深度标题）；
- 破限路径第 0 条是【本轮说明】，最后一条以【任务要求】开头且 JSON 协议在最后；
- 开关开时总字数对比改前（地图应从十万级降到两三万）；
- 「回复格式规范」这类条目在排除后不再出现；
- 「微信上下文 → 微信 → 正文」第一项是贴近回复注入开关，「剧情上下文」页不再有它；
- 模拟器 API 目前是 429（额度用完），入参照样落日志，响应看不到；生成质量要等额度恢复后由用户判断。

## 14. 风险

- 提示词顺序变化会影响生成质量，只能实跑看。
- 开关开时 EJS 状态块（`<当前氛围>`、阶段指引）在微信里消失，联系人只能从档案行和最近正文推断阶段；靠 `getwi` 拉的阶段条目也不会带进来。这是产品取向（微信里世界书只提供世界观和角色设定），不是遗漏。
- 开关开时条目的 `@深度` / 位置全部并成一块放在前面，靠位置起作用的条目（状态栏、贴生成点的提醒）会变弱。
