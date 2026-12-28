# 合源前敏感内容清理设计（upstream-clean 作业书）

> 状态：定稿，待执行（2026-12-28 用户拍板）。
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

- 两个分支都 push 私有 fork，别的电脑 clone 后可切换维护。
- 先给 fork 加源仓库 remote（若尚未配置）：
  `git remote add upstream <源仓库 URL>` → `git fetch upstream`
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

- 从 `upstream-clean` 生成单提交树（沿用 read-tree/commit-tree 流程），套用旧剔清单 + §5 E 新增项
- 汇报树 diff 统计，**等用户确认后再 push 分支、curl 建 PR**
- PR 描述不提及灰黑/附近的人灰黑能力（沿用旧口径）

## 5. 逐文件清理清单

### A. 灰黑生成链路（删除/中性化）

| 文件 | 位置（2026-12-28 基准） | 动作 |
| --- | --- | --- |
| `core/wechat/WechatNearbyGenerator.kt` | `buildBatchPrompt` 的灰黑块 ≈330-386；频率/配额 ≈359-364；点题分支 ≈372-378；末尾自查 ≈441-445 | 整块删除，换成 §9 的白版「人群构成」文本；删除 `edgePeople` 参数及所有 shade 相关行 |
| 同上 | `buildBatchPrompt` 的 `directive`（用户点题）≈294-297、参数与所有 `【用户点题】` 分支 | 随点题入口一起删除（干净树无调用方） |
| 同上 | `batchComposition` ≈454-520（含 gray/dark 抽样、`shadeLine`、`shadeRolls`） | 删除 gray/dark 相关字段与抽样；只保留 normal/soliciting 与性别/时段句 |
| 同上 | `parsePeople` 的 `edgePeople` 参数与丢弃逻辑 ≈599、628-633 | 删除参数与丢弃；`shade` 归一保留（字段保留） |
| `core/wechat/WechatNearbyScan.kt` | `buildPrompt` 的 `edgePeople` ≈143-144、shade 教学 ≈197-203、协议里的 `shade` ≈206-219 | 删除 `edgePeople` 与 shade 教学；JSON 示例/字段表去掉 `shade` |
| 同上 | `parseReply` 的 `edgePeople` ≈243-244、过滤 ≈271 | 删除参数与过滤；`draftFromJson` 的 shade 归一保留 |
| `core/wechat/WechatPromptKit.kt` | `contactJsonOutputRule` 的 shade 说明 ≈3358-3360、示例字段 ≈3376 | 删除 shade 行与示例里的 `"shade":"none"` |
| `core/wechat/WechatNearbyKnock.kt` | 按 gray/dark 分的理由/文案 ≈36-60 | 删除分支，退回通用文案 |
| `core/wechat/WechatGreetingOps.kt` | 底色色调说明 ≈355-370、632-642 | 删除灰色/黑色分支，保留通用 |
| `core/wechat/WechatComms.kt` | 注释「灰色内容普通路径常被拒」≈1778 | 删除/中性化注释 |
| UI 侧 | 见 C 节 | 开关、标签、点题入口 |

### B. 点题入口「想让附近有谁？」（删除）

| 文件 | 位置 | 动作 |
| --- | --- | --- |
| `feature/wechat/nearby/WechatNearbyPage.kt` | 列表底部入口 cell ≈490-504；`NearbyCreateDialog` 调用 ≈831-839；对话框实现 ≈1257-1300；`createDialog` 状态 | 删除入口与对话框；清理未用状态 |
| `feature/wechat/nearby/WxNearbyModule.kt` | `createNearby` ≈448-487；`generateBatch` 的 `directive` 参数与传递 | 删除 `createNearby` 及调用点；`generateBatch` 不再有 directive |
| `_i18n/wechat.tsv` / `translations.tsv` | `wx_nearby_create_entry`、`wx_nearby_create_hint`、`wx_nearby_create_count`、`wx_nearby_create_confirm` | 删除词条并重新生成 |
| 文档 | 各处提到「点题 / 想让附近有谁」的段落 | 干净树文档同步删除 |

### C. UI / 文案 / 开关 / i18n

| 位置 | 动作 |
| --- | --- |
| `core/wechat/WechatSettings.kt` `nearbyEdgePeople` ≈392-397 | 字段保留（减少分支合并冲突），注释改为「干净版不使用」；干净树所有读取点删除 |
| `feature/wechat/WechatMePages.kt` 设置页开关 ≈1223-1241 与段落注释 ≈1097 | 删除开关行与灰黑文案 |
| `feature/wechat/nearby/WxNearbyCards.kt` shade 标签 ≈94-95 | 删除标签渲染 |
| `_i18n/wechat.tsv` + `translations.tsv` | 删 `wx_nearby_edge_setting`、`wx_nearby_edge_hint`、`wx_shade_gray`、`wx_shade_dark`；改 `wx_nearby_ctx_fixed_constraints_desc`（去灰黑与点题）、`wx_nearby_ctx_gen_hint`（去「按点题生成」）；可选手改 `wx_module_empty_hint`（去「可开启强力破限模式后重试」的建议——干净版灰黑已不存在，该提示会误导） |
| 重新生成 | `python tools/i18n_consolidate.py`（先确认 `python`/`python3` 哪条可用） |
| `assets/guide/update/{zh-CN,en,ja,ko}.md`、`README.md` | 涉及灰黑/破限/透视的句子按口径改写；更新指引属于 APK 资源，对外包必须改 |

> 注：`wx_map_enc_hint`「我来点题」是地图编码页文案，与附近人点题无关，保留。

### D. 测试与注释

- `core/wechat/WechatNearbyGeneratorTest.kt`：删除/改写 ≈26-140（点题、配额、开关）与 ≈410-414（edgePeople 过滤）；补白版文本断言
- `core/wechat/WechatNearbyScanTest.kt`：删除 ≈62-69 开关用例，其余 shade 归一用例保留
- 清理代码注释里的灰黑/成人描述（`WechatNearbyGenerator` 文件头注释、`WechatSettings`、`WechatMePages`、`WxNearbyModule` ≈1113 等）
- 测试名、注释避免敏感词

### E. 文档与 PR 剔清单

**沿用旧剔清单**（见 `project_upstream_merge_pr` 记忆）：`AI_TASKS.md`、`*HANDOFF*.md`、`qunxing-reasoning.md`、`investigations/`、`RELEASE_*.md`、`CHAT_SNAPSHOT_UPSTREAM_*.md`、`WECHAT_MAP_RESEARCH.md`、`signing.properties`、`.keystore`、`local.properties`、`CLAUDE.md`、`AGENTS.md`、`.claude`。

**本次新增排除：**

- `docs/UPSTREAM_CLEANUP_DESIGN.md`（本文件）
- 含敏感内容的 docs：`docs/WECHAT_NEARBY_V2_DESIGN.md`、`docs/WECHAT_NEARBY_STATUS_SYNC_DESIGN.md`、`docs/WECHAT_LOCATION_STORY_BRANCH_DESIGN.md` 等（逐一检查；要么整篇排除，要么出中性版）
- 保留文档若含敏感段：`docs/WECHAT_MODULE.md`（≈377 的 shade 段）、`docs/FEATURES.md` 等，删除/改写成中性版
- README 若含破限/透视/灰黑段落，按口径改写（README 是否入 PR 树按旧流程决定）

### F. 数据模型（保留，不改）

- `core/wechat/WechatMapModels.kt` 的 `shade` 字段与常量、`WechatContactMerge` 的变更逻辑：**保留**。
- 干净版里因为没有任何提示词教模型输出 shade，解析会归一为 `none`；这是预期状态。

## 6. 验收标准

**敏感词扫描（本文件只存在于私有仓库；词表勿外传）**

```bash
rg -n "92（|95（|98（|手交|口交|全套|卖淫|站街|组织卖淫|拉人入局|拉你入局|灰色|违法人群|全裸|完全裸露|赤裸|脱衣|成人向" app docs README.md
```

预期：`app/` 干净；docs 命中项必须确认都在被排除/已改写的文件里。

**构建与测试**

```bash
./gradlew test
./gradlew assembleRelease
./gradlew :app:verifyUpdateGuides   # 若改了更新指引
```

**APK 检查**

```bash
unzip -l <apk> | rg "guide/update|strings"
unzip -p <apk> resources.arsc | strings | rg "灰色|违法|全裸|成人向|破限" || true
```

- 官方渠道包不得含 `libstable_diffusion_core.so` / `assets/ldcvt/`（AGENTS.md）

**UI 人工检查**

- 设置页「地图与附近的人」无灰黑开关
- 附近的人卡片无 shade 标签；无「想让附近有谁？」入口
- 通话页无敏感文案；透视输出为泳衣/内衣版（按源仓库）
- 生成一批附近人：无灰黑人物，批次正常

## 7. 后续维护

- 每次再提 PR：`upstream-clean` 合入 `master` 新功能 → **重跑 §6 敏感词扫描** → 解决冲突时敏感文件保留清理版 → 再走 G5-G7。
- 建议把清理做成独立的 1~2 个 commit（不混功能 commit），方便后续重放。
- 若源仓库更新了透视/破限相关文案：以源仓库为准同步到 `upstream-clean`，不要让 fork 的裸版/强版反向覆盖。
- `master` 与 `upstream-clean` 长期分歧是预期状态；不要试图合并回 master。

## 8. 未决项（执行时问用户）

1. `wx_module_empty_hint` 是否删掉「可开启强力破限模式后重试」（干净版已无灰黑内容，提示会误导）。
2. 更新指引与 README 的破限/透视措辞是否本次一并改写（决定是否要跑 verifyUpdateGuides）。
3. 源仓库 PR 是否包含测试与设计文档（按旧流程是否带上改过的测试）。
4. `docs/WECHAT_MODULE.md` 等保留文档是剔除还是出中性版。

## 9. 文本草案

### 9.1 白版「人群构成」（替换灰黑块）

```text
【人群构成】
* 这批是世界观内真实生活、谋生的普通人：营生必须合法、明面能说；不写违法营生、地下行业，
  也不写以拉人入局为目的的人。
* 合法不等于无趣：把职业与生活质感写具体——中介的销售话术、微商的刷屏、势利的富家子、
  职场里的勾心斗角、欠债与攀比、感情里的算计和试探。烦人、世故、有秘密都可以，但都在法律之内。
* 来意分布：多数人是普通社交（chat / dating / curiosity）；sales / recruit 是合法推销与正当招工 /
  拉会员；seekHelp / network 合计 0~1 人。
* 阶层要拉开：至少覆盖 3 个阶层（底层 / 中产 / 富裕或公众人物）；公众人物最多 1 人。
* 每人照常写 jobReal / secret / weakness / 明面与隐藏之间的缝隙，但都在合法范围内。
```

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