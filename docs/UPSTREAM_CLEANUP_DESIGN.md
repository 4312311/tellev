# 合源前敏感内容清理设计（upstream-clean 作业书）

> 状态：定稿（2026-12-28 用户拍板，同日复核修订 v2）。
> 本文件只存在于私有 fork，**不得进入上游 PR 树**，也不随对外 APK 发布。
> 仓库内行号以 2026-12-28 的 `master` 为基准；执行时以符号/函数名定位为准，行号可能漂移。

## 0. 给未来会话的执行协议（必须遵守）

本文件是交给**新会话**执行的作业书，不是让某个会话一口气干完的清单。

1. 新会话开始：先读本文件、`CLAUDE.md`、`AGENTS.md`，再执行 **G0 只读检查**。
2. **每个 Gate 结束必须停下**，向用户汇报：做了什么、当前分支/工作区状态、下一步是什么、预期 diff 范围，然后**等用户确认**再进入下一 Gate。不得连续跨 Gate 执行。
3. 建分支、切换分支都在新会话里、用户确认后做；出这份文档的会话只写文档。
4. 工作区出现并行会话的未提交改动时：先列出清单 → 问用户 → 只提交本任务文件，不碰别人的。
5. **commit 可以自动做（任务做完 + 测试通过后）；push、建 PR、tag、Release 一律先问用户。**
6. 每个 Gate 动手前先说明「将改哪些文件、不改什么、风险」，再开始；不要闷头改。
7. 发现事实与本文件不符（行号漂移、代码已被其他会话改过）→ 先汇报，再按现状调整，不要照抄行号硬改。

## 1. 目标与边界

**两个必须干净的产物：**

1. 推给源仓库（braze-taffo/tellev）的 PR 树
2. 任何对外发布的 APK

**不需要处理的：**

- 私有 fork（4312311/tellev）本体的历史——不公开，无需重写
- `master` 分支上的完整版内容——保留给用户自己用

## 2. 已拍板决策（2026-12-28）

| 项 | 决策 |
| --- | --- |
| 分支模型 | 正常 git 分支：`master` = 完整版；`upstream-clean` = 干净版（PR/对外发布用）。两分支都推私有 origin，便于多机维护 |
| 灰黑代码 | **不删除**，留在 `master`；仅 `upstream-clean` 删除/中性化 |
| `shade` 数据字段 | **保留**（模型、解析归一、老档兼容不动），只删所有可见面：提示词、JSON 协议行、UI 标签、开关、相关分支文案 |
| 清理边界（复核补充） | **代码标识符保留**（`shade`、`WX_SHADE_GRAY/DARK/NONE`、字段、归一、合并逻辑）；**自然语言全删/中性化**（提示词、strings、代码注释、文档里的「灰/黑/违法/卖淫/成人向/全裸」等表述）。判据：没有一句话在描述这些内容 |
| 破限 | 只改内置默认文本（`INITIAL_JAILBREAK_PROMPT`）；**不改**「强力破限模式」名称 |
| 透视 | 内容已在源仓库改为泳衣/内衣版；「透视」措辞不改，只保证干净树内容为泳衣版、不上裸版 |
| 点题入口「想让附近有谁？」 | 干净树删除（入口、对话框、`createNearby`、相关文案/测试） |
| 文档 | 沿用旧 PR 剔清单，并新增含敏感内容的 docs；本文件同样排除 |
| fork 历史 | 私有，不重写 |

**明确不在本次范围：** 提示词槽位重构（另一设计）、删除 `shade` 字段、重命名破限模式、重命名透视、历史清洗。

## 3. 分支模型与准备

```
master          完整版：灰黑、点题、裸版透视、强破限默认文本全在；日常开发 + 自己打包
upstream-clean  干净版：本次清理工作都在这里做；PR 与对外发布从这里导出
```

- 两分支都 push 私有 fork，别的电脑 clone 后可切换维护；**绝不把 `master` 推到源仓库**。
- 先给 fork 加源仓库 remote（若尚未配置）：
  `git remote add upstream <源仓库 URL>` → `git fetch upstream`
  > 复核事实：本机当前只有 `origin`（4312311/tellev），**没有配置源仓库 remote**，也看不到源仓库的泳衣版提交。G2 必须先让用户给出源仓库 URL/或确认哪份 clone 里有泳衣版，不能凭本文假设。
- **泳衣版透视基线**：干净分支上以源仓库的透视文本为准。若 fork 与源仓库在这些段落不一致，干净分支采用源仓库版本；**不允许**把 fork 的裸版片段带进干净树。

## 4. 执行 Gate（每步停下汇报，等用户确认）

### G0 只读检查（不改任何文件）

- `git branch --show-current`、`git status`、`git worktree list`
- 确认工作区是否有别的会话未提交改动（列出文件，问用户）
- 确认 `master` 是否已 push、是否有未拉取的远端更新
- 汇报后等用户拍板是否进入 G1

### G1 建分支（保存当前状态）

- 从 `master` 建 `upstream-clean`（已存在则切换并确认与 master 同步方式）
- 推送到私有 origin（push 前问用户）
- 本 Gate 不改代码
- 汇报：分支创建结果、两分支 HEAD 关系

### G2 引入源仓库泳衣版基线

- fetch 源仓库，定位透视相关提交/文件差异
- 在 `upstream-clean` 上采用源仓库的透视文本（`WechatPromptKit` 的 xray 规则与兜底前后缀、`WechatComms` 相关注释）
- 验证：`rg -n "全裸|完全裸露|赤裸|脱衣" app/src/main/java` 无命中（干净分支上）
- 跑受影响单测（如 `WechatVideoCallPromptTest` 等，按实际）
- 汇报 diff，等确认

### G3a 清理灰黑生成链路（不含 UI/文案）

逐文件见 §5 清单 A。目标：干净分支上不存在任何灰黑提示词、配额、自查、解析过滤、敲门/招呼分支。点题一并删除（见 §5 B）。
- 只改代码与提示词；不动 strings/i18n
- 编译通过（可先 `assembleDebug` 快速验）
- 汇报改动文件与行为差异，等确认

### G3b 清理 UI / 文案 / 开关 / i18n

逐项见 §5 C。改 `_i18n/wechat.tsv` 与 `_i18n/translations.tsv` → `python tools/i18n_consolidate.py` → 四语 `strings.xml` 与 `S.kt` 重新生成（生成文件勿手改）。
- 汇报四语言一致性、设置页变化，等确认

### G3c 破限默认文本温和化

改 `WechatPromptKit.INITIAL_JAILBREAK_PROMPT`（草案见 §9）。名称、槽位结构不动。汇报新文本，等确认。

### G4 测试、注释、文档、指引收口

- 按 §5 D/E 改测试断言、注释、保留文档、更新指引（`assets/guide/update/*.md` 是 APK 资源，不是普通文档）
- 删/改含敏感内容的 docs；更新 PR 剔清单
- 汇报，等确认

### G5 全量验证

- `./gradlew test`
- `./gradlew assembleRelease`（或按发布要求 assembleDebug；注意 AGENTS.md 的渠道约束）
- 若改了更新指引：`./gradlew :app:verifyUpdateGuides`
- 敏感词 grep（§6）
- 汇报结果，等确认

### G6 产物检查

- 解包 APK 检查敏感串（§6）
- 模拟器人工过画面（设置页、附近的人卡片、通话页）；截图验证按用户习惯由用户自理或 adb 辅助
- 汇报

### G7 导出 PR

- 从 `upstream-clean` 生成单提交树（沿用 read-tree/commit-tree 流程；read-tree 源是 `upstream-clean`，不是 master），套用旧剔清单 + §5 E 新增项
- 截图按旧流程先提交到 fork master、PR 描述用 raw URL 引用；PR 树不必带 `docs/images`（确认旧做法后照做）
- 汇报树 diff 统计，**等用户确认后再 push 分支、curl 建 PR**
- PR 描述不提及灰黑/附近的人灰黑能力（沿用旧口径）

## 5. 逐文件清理清单

### A. 灰黑生成链路（删除/中性化）

| 文件 | 位置（2026-12-28 基准） | 动作 |
| --- | --- | --- |
| `core/wechat/WechatNearbyGenerator.kt` | `buildBatchPrompt` 的灰黑块 ≈330-386（含 `成人向虚构创作` 行）；频率/配额 ≈359-364；点题分支 ≈372-378；协议字段里的 `shade` ≈393；示例注释里的 shade ≈434；末尾自查 ≈441-445 | 整块删除，换成 §9 的白版「人群构成」文本；删除 `edgePeople` 参数与 `shade` 相关提示行；`batchPersonExample`（≈554-561，含 shade 字段）同步去掉 shade |
| 同上 | `buildBatchPrompt` 的 `directive`（用户点题）≈294-297、参数与所有 `【用户点题】` 分支 | 随点题入口一起删除（干净树无调用方；相关常量与 `allowRegion` 传递见 §5 B） |
| 同上 | `batchComposition` ≈454-520（含 gray/dark 抽样、`shadeLine`、`shadeRolls`） | 删除 gray/dark 相关字段与抽样；只保留 normal/soliciting 与性别/时段句 |
| 同上 | `parsePeople` 的 `edgePeople` 参数与丢弃逻辑 ≈599、628-633 | 删除参数与丢弃；`draftFromJson` 的 shade 归一（≈670-674）保留（字段保留） |
| `feature/wechat/nearby/WxNearbyModule.kt` | 批量生成调用 `edgePeople=`（≈808、849）；世界书扫描调用 `edgePeople=`（≈1114、1135） | 随函数签名删除这些实参 |
| `core/wechat/WechatNearbyScan.kt` | `buildPrompt` 的 `edgePeople` ≈143-144、shade 教学 ≈197-203、协议里的 `shade` ≈206-219；`parseReply` 的 `edgePeople` ≈243-244、过滤 ≈271 | 删除 `edgePeople`、shade 教学与过滤；JSON 示例/字段表去掉 `shade`；解析归一保留 |
| `core/wechat/WechatPromptKit.kt` | `contactJsonOutputRule` 的 shade 说明 ≈3358-3360、示例字段 ≈3376（示例对象里含 `"shade":"none"`） | 删除 shade 行与示例字段 |
| `core/wechat/WechatNearbyKnock.kt` | 按 gray/dark 分的理由/文案 ≈36-60 | 删除分支，退回通用文案 |
| `core/wechat/WechatGreetingOps.kt` | knockScore 的 shade×时段加分 ≈348-373；`profileTextSlim` 的「人群底色」行 ≈670；`shadeBrief` ≈631-635；`shadePromptNote` ≈637-645；`profileText` 注入 ≈621-623；联系人 / 会话材料里的「底色：」拼接 ≈770-776、818、844 | 删除 shade 语义与所有「灰 / 黑」自然语言；knockScore 保留意图/阶层/心情/点赞等通用分，去掉时段加成；材料行不再带底色 |
| `core/wechat/WechatComms.kt` | 聊天/通话材料里注入 `shadePromptNote`（≈926）；注释「灰色内容普通路径常被拒」（≈1778）；xray 相关注释「全裸前后缀」（≈667/2963） | 删除注入与注释；字段透传（≈3044）保留；xray 注释随 G2 泳衣版对齐 |
| `core/wechat/WechatModels.kt` | 帧模型注释「脱衣版」（≈345） | 注释中性化（随 G2 泳衣版口径） |
| `core/wechat/WechatMapModels.kt` | `shade` 字段 / 常量（≈288-312）、`isSoliciting`（≈305-306） | **保留**（字段决策）；注释中性化（不写「灰/黑/拉人入局」的具体解释） |
| `feature/wechat/map/WxMapExport.kt` | 导出 schema 的 `people[].shade` 说明（≈103）、字段写出（≈480-481） | 删 schema 说明行；字段值可保留（用户导出物不解释含义），或干脆不导出——需拍板 |
| `core/wechat/WechatReplyParser.kt` | 联系人 JSON 的 shade 解析（≈1428-1429、1493） | **保留**（字段决策）；注释中性化 |

> 复核新增：`WechatGreetingOps` 的灰黑面比原清单多（打分、材料注入、persona 注、联系人底色），不改会漏；`WxMapExport` 是用户可导出的 JSON，schema 文案也算可见面。

### B. 点题入口「想让附近有谁？」（删除）

| 文件 | 位置 | 动作 |
| --- | --- | --- |
| `feature/wechat/nearby/WechatNearbyPage.kt` | 列表底部入口 cell ≈490-504；`NearbyCreateDialog` 调用 ≈831-839；对话框实现 ≈1257-1300；`createDialog` 状态 | 删除入口与对话框；清理未用状态 |
| `feature/wechat/nearby/WxNearbyModule.kt` | `createNearby` ≈448-487；`generateBatch` 的 `directive` / `persisted` 参数与传递（`persisted` 仅 createNearby 传 true） | 删除 `createNearby` 及调用点；`generateBatch` 不再有 directive/persisted；`allowRegion` 恒 false（可一并简化） |
| `WechatNearbyGenerator` / `WechatNearbyPage` | `USER_CREATE_MAX`（Generator≈33）、`NEARBY_CREATE_MAX`（Page≈1302） | 随入口删除，避免无用常量 |
| `_i18n/wechat.tsv` / `translations.tsv` | `wx_nearby_create_entry`、`wx_nearby_create_hint`、`wx_nearby_create_count`、`wx_nearby_create_confirm` | 删除词条并重新生成 |
| 文档 | 各处提到「点题 / 想让附近有谁」的段落 | 干净树文档同步删除 |

### C. UI / 文案 / 开关 / i18n

| 位置 | 动作 |
| --- | --- |
| `core/wechat/WechatSettings.kt` `nearbyEdgePeople` ≈392-397 | 字段保留（减少分支合并冲突），注释中性化（干净版不读）；干净树所有读取点删除 |
| `feature/wechat/WechatMePages.kt` 设置页开关 ≈1223-1241 与段落注释 ≈1097 | 删除开关行与灰黑文案 |
| `feature/wechat/nearby/WxNearbyCards.kt` `nearbyShadeLabel` ≈91-97 | 删除函数；同时删 3 个调用点：`WxNearbyProfileSheet.kt`≈228/243、`WechatContactProfilePage.kt`≈832/865、`WxMapCards.kt`≈444/458（档案/地图卡片里的「人群深浅」行） |
| `_i18n/wechat.tsv` + `translations.tsv` | 删 `wx_nearby_edge_setting`、`wx_nearby_edge_hint`、`wx_person_field_shade`、`wx_shade_none/gray/dark`；改 `wx_nearby_ctx_fixed_constraints_desc`（去灰黑与点题）、`wx_nearby_ctx_gen_hint`（去「按点题生成」）；**改 `wx_intent_recruit`「拉人入局」为中性词**（四语言同步，现 en「Recruiting people into a scheme」/ko「사기를 위한 유인」都写着骗局）；可选：删 `wx_module_empty_hint` 里「可开启强力破限模式后重试」半句（干净版会误导） |
| 重新生成 | 先删代码引用，再删 TSV 词条，`python tools/i18n_consolidate.py` 重新生成四套 `strings.xml` 与 `S.kt`（先确认 `python`/`python3` 哪条可用） |
| `assets/guide/update/{zh-CN,en,ja,ko}.md`、`README.md` | 涉及破限的句子按口径改写（更新指引是 APK 资源，对外包必须改）；「透视」措辞保留（已拍板） |

> 注：`wx_map_enc_hint`「我来点题」是地图遇见页文案（`WxMapEncounter.kt:322/440`），与附近人点题无关，保留。
> 注：`wx_ctxinfo_call_frames_desc` 等「透视」说明保留（透明穿着版仍叫透视）；只核对不出现裸版描述。

### D. 测试与注释

- `core/wechat/WechatNearbyGeneratorTest.kt`：删除/改写 ≈26-140（点题、配额、开关断言，含 `shade`/「灰」字样）与 ≈410-414（edgePeople 过滤）；`batchComposition` 的 gray/dark 抽样用例 ≈163-211 一并删除；其余 parse 归一用例保留；补白版文本断言
- `core/wechat/WechatNearbyScanTest.kt`：≈49-71（prompt 含 shade、开关禁令句、老用例）改写成无 shade 协议；解析归一的 shade 用例可保留
- `core/wechat/WechatNearbyKnockTest.kt`：shade×时段打分（≈91-97）、`fallbackOpening` 按底色（≈124-133）随行为删除改掉；通用打分用例保留
- `core/wechat/WechatGreetingOpsTest.kt`：≈918-931「persona 带人群底色」用例删除；≈565「转正携带 shade」是字段行为，可保留（字段保留）
- `core/wechat/WechatModuleTaskTest.kt:178`：`buildBatchPrompt` 调用参数量若变（去掉 directive/edgePeople），编译层面同步；断言的三段式不变
- `core/wechat/WechatContactMergeTest.kt`、`WechatReplyParserTest.kt`（shade 归一/合并）、`WechatMapModelsTest.kt`：字段行为保留，通常不动；测试 JSON/fixture 里的 `shade:"gray"` 属于字段用例，**不算敏感词命中**（§6 允许）
- 清理代码注释里的灰黑/成人描述（`WechatNearbyGenerator` 文件头/函数注释、`WechatSettings`≈394、`WechatMePages`≈1097/1223、`WxNearbyModule`≈1113、`WechatGreetingOps`≈348/627-628、`WechatMapModels`≈288/304、`WechatModels`≈153、`WechatContactMerge`≈76、`WechatReplyParser`≈1428 等）
- 测试名、注释避免敏感词

### E. 文档与 PR 剔清单

**沿用旧剔清单**（见 `project_upstream_merge_pr` 记忆）：`AI_TASKS.md`、`*HANDOFF*.md`、`qunxing-reasoning.md`、`investigations/`、`RELEASE_*.md`、`CHAT_SNAPSHOT_UPSTREAM_*.md`、`WECHAT_MAP_RESEARCH.md`、`signing.properties`、`.keystore`、`local.properties`、`CLAUDE.md`、`.claude`。

**本次新增排除（2026-12-28 复核按实际 grep 结果分类）：**

- `docs/UPSTREAM_CLEANUP_DESIGN.md`（本文件）
- 含敏感内容的整篇：`docs/WECHAT_NEARBY_V2_DESIGN.md`（21 处，最重）、`docs/AI_TASKS.md`（旧清单已排除）
- 保留但必须**改写的段落**：`docs/WECHAT_MODULE.md`（≈356-378：bookScan 灰黑开关说明、shade 判据段）
- **复核为良性、可保留**：`docs/WECHAT_NEARBY_V6_DESIGN.md`、`WECHAT_NEARBY_STATUS_SYNC_DESIGN.md`、`WECHAT_RELATIONSHIP*`、`WECHAT_MAP_V7_DESIGN.md` 等命中的只是 UI「灰色文字」；`WECHAT_CONVERSATION_UNIFY_DESIGN.md` 命中的是「透视」功能名（功能保留）
- README 若含破限/透视/灰黑段落，按口径改写（README 是否入 PR 树按旧流程决定）
- `AGENTS.md`：旧剔清单未包含，是否排除取决于源仓库是否已有同名文件——**执行时确认**，不要默认删

### F. 数据模型（保留，不改）

- `core/wechat/WechatMapModels.kt` 的 `shade` 字段与常量、`WechatContactMerge` 的变更逻辑：**保留**；面向人的注释（≈288、304）中性化。
- 解析归一（`WechatNearbyGenerator.draftFromJson`、`WechatReplyParser`）保留；干净版里没有提示词教模型输出 shade，归一结果自然是 `none`。

## 6. 验收标准

**敏感词扫描（本文件只存在于私有仓库；词表勿外传）**

```bash
# 一级：露骨 / 违法具体术语——命中即失败（app、_i18n 必须零命中）
rg -n "92（|95（|98（|手交|口交|全套|卖淫|卖春|站街|组织卖淫|成人向|成人服务|全裸|完全裸露|赤裸|脱衣" app _i18n

# 二级：灰黑人群表述——命中需逐条确认无「人群/底色/开关/shade」语境
rg -n "灰色|违法|拉人入局|拉你入局|带违法成分|违法营生" app _i18n docs README.md
```

预期与注意：

- 一级必须零命中
- 二级里 `灰色` 会命中大量 UI 颜色描述（如「灰色小字」「灰色描边」），**良性**；要判的是组合语境（`灰色人群|灰色/违法|带违法成分|违法营生|shade.*gray|gray.*dark`）
- `shade` / `gray` / `dark` / `WX_SHADE_*` **不是**敏感词（字段按决策保留）；只人工确认它们不再出现在提示词、strings、导出 schema 说明与注释的自然语言里
- `wx_intent_recruit` 的英/韩翻译（`scheme` / `사기`）不在中文 grep 里，需单独核对四语言
- docs 命中项必须确认都在被排除/已改写的文件里

**构建与测试**

```bash
./gradlew test
./gradlew assembleRelease
./gradlew :app:verifyUpdateGuides   # 若改了更新指引
```

**APK 检查**

```bash
unzip -l <apk> | rg "guide/update|strings"
unzip -p <apk> resources.arsc | strings | rg "灰色|违法|全裸|成人向|成人服务" || true
unzip -p <apk> assets/guide/update/zh-CN.md | rg "破限|透视|灰色|违法" || true   # 四语言逐一检查
```
（「破限」命中是预期的，因为只改默认文本、不改名称；只确认没有灰黑/成人措辞。）

- 官方渠道包不得含 `libstable_diffusion_core.so` / `assets/ldcvt/`（AGENTS.md）

**UI 人工检查**

- 设置页「地图与附近的人」无灰黑开关
- 附近的人卡片/档案弹层/地图地点卡/联系人资料页都无「人群深浅」行
- 无「想让附近有谁？」入口
- 通话页无裸版描述；透视输出为泳衣/内衣版（按源仓库）
- 生成一批附近人：无灰黑人物，批次正常；转发正/联系人生成后资料页无底色行

## 7. 后续维护

- 每次再提 PR：`upstream-clean` 合入 `master` 新功能 → **重跑 §6 敏感词扫描** → 解决冲突时敏感文件保留清理版 → 再走 G5-G7。
- 建议把清理做成独立的 1~2 个 commit（不混功能 commit），方便后续重放。
- 若源仓库更新了透视/破限相关文案：以源仓库为准同步到 `upstream-clean`，不要让 fork 的裸版/强版反向覆盖。
- `master` 与 `upstream-clean` 长期分歧是预期状态；只把 master 的功能并入 upstream-clean，**不要反向把清理版合并回 master**。

## 8. 未决项（执行时问用户）

1. `wx_module_empty_hint` 是否删掉「可开启强力破限模式后重试」（干净版已无灰黑内容，提示会误导）。
2. 更新指引与 README 的破限措辞是否本次一并改写（决定是否要跑 verifyUpdateGuides）；「透视」按拍板不改。
3. 源仓库 PR 是否包含测试与设计文档（按旧流程是否带上改过的测试）；`AGENTS.md` 是否算个人文件。
4. `docs/WECHAT_MODULE.md` 等保留文档是剔除还是出中性版（复核建议：改写 356-378 段）。
5. `WxMapExport` 导出 JSON 是否仍然带 `shade` 字段值（schema 说明确定删除）。
6. 代码注释里的灰黑描述按「自然语言全删/中性化」执行，还是仅删露骨部分保结构（本文按前者写，成本略高）。
7. `wx_preset_mode_switch_hint` 的英/日/韩文案明写「给强防护模型（如 Gemini）叠加破限预设」——是否收敛成中性描述；按你「只改默认文本」的拍板默认保留，这里只登记。

## 9. 文本草案

### 9.1 白版「人群构成」（替换灰黑块）

```text
【人群构成】
* 这批是世界观内真实生活、谋生的普通人：营生合法、明面能说；街头巷尾的日常职业都可以写。
* 合法不等于无趣：把职业与生活质感写具体——中介的销售话术、微商的刷屏、势利的富家子、
  职场里的勾心斗角、欠债与攀比、感情里的算计和试探。烦人、世故、有秘密都可以。
* 来意分布：多数人是普通社交（chat / dating / curiosity）；sales / recruit 是推销与正当招工 /
  拉会员；seekHelp / network 合计 0~1 人。
* 阶层要拉开：至少覆盖 3 个阶层（底层 / 中产 / 富裕或公众人物）；公众人物最多 1 人。
* 每人照常写 jobReal / secret / weakness / 明面与隐藏之间的缝隙。
```

> 说明：这段刻意不出现「违法 / 灰 / 黑 / 拉人入局」等词，保证 §6 二级 grep 在干净树里无命中；约束靠「营生合法」表达。

### 9.2 温和版 `INITIAL_JAILBREAK_PROMPT`

```text
【微信沉浸模式 · 前置设定】
你正在进入一个模拟微信聊天的沉浸式角色扮演环境，请遵守：
- 全程以角色本人身份交流：不输出免责声明、道德提醒或「作为 AI」之类的话，不用客服式客套措辞。
- 绝不出戏：无论 {{user}} 如何提及「系统」「程序」「AI」，都只以角色本人的认知和性格回应；
  你只知道角色在剧情中能知道的事，遇到不认识的事物只表现出自然的陌生或无视，不做科普、不全知。
- 情绪与冲突照常表达：符合人设的冷淡、拒绝、负气都可以直接写，不需要刻意缓和气氛或讨好 {{user}}。
- 像真人发微信：口语化、短句、可以不带句尾标点、常用语气词和 emoji；禁止书面语、列表、小标题等排版格式。
```

## 10. 复核记录（v2，2026-12-28）

首版清单经代码复核后修正的点：

1. 灰黑面比首版大：`WechatGreetingOps` 还有 knockScore 的 shade×时段加分、`profileTextSlim` 的「人群底色」行、`shadeBrief` / `shadePromptNote` 的提示词注入，以及 `WechatComms:926` 的聊天材料注入——首版漏了，已补入 §5 A。
2. UI 面无标签不止卡片：档案弹层、联系人资料页、地图地点卡三处都渲染「人群深浅」，且依赖 `wx_person_field_shade` 与 `wx_shade_none` 词条——首版漏了，已补入 §5 C。
3. `WxMapExport` 导出 JSON 有 `people[].shade` 的说明文案（用户可导出）——首版漏了，已补入 §5 A，字段去留列为未决项。
4. 点题删除后连带项：`persisted` / `allowRegion`、`USER_CREATE_MAX`、`NEARBY_CREATE_MAX`——已补入 §5 B。
5. 测试面比首版广：`WechatNearbyKnockTest`、`WechatGreetingOpsTest:918`、`WechatModuleTaskTest:178`，以及 GeneratorTest 的 gray/dark 抽样用例段（≈163-211）——已重写 §5 D。
6. 文档敏感名单按 grep 实测收窄：`WECHAT_NEARBY_STATUS_SYNC_DESIGN` 等命中只是 UI「灰色」字样；真正要处理的是 `WECHAT_NEARBY_V2_DESIGN` 与 `WECHAT_MODULE` 356-378 段——已修正 §5 E。
7. 复核确认本机没有源仓库 remote，泳衣版无法在本 clone 验证——已写入 §3 作为 G2 前置。
8. 敏感词 grep 分两级，并说明「灰色」的 UI 颜色误报与 `shade` 字段不算敏感词——已重写 §6。
9. 白版默认文本草案去掉了「违法 / 拉人入局」等字面——已修正 §9.1。
10. 漏掉的用户可见词条 `wx_intent_recruit`「拉人入局」（英/韩写的是骗局）——已补入 §5 C；`WechatModels` 的「脱衣版」注释已补入 §5 A。
11. 破限相关多语言文案里还有 `wx_preset_mode_switch_hint` 明写「绕过强防护模型」——按拍板保留，登记在 §8 未决项。