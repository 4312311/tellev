# CLAUDE.md

tellev 是 Android 原生（Kotlin + Jetpack Compose + Material 3）的 SillyTavern 兼容客户端，不是 WebView 套壳。
包名 `app.tellev`，minSdk 31 / targetSdk 36，AGPL-3.0。源码约 6 万行 Kotlin（`app/src/main/java/app/tellev`），
JVM 单测 117 个文件（`app/src/test`），Instrumentation 测试在 `app/src/androidTest`。

## 必读规则

@AGENTS.md

- `AGENTS.md` 定义了 `master`（正式版）与 `mnn-image-gen`（MNN 生图版）两个渠道的边界，以及每个版本必须同步更新四语言更新指引的发布门禁。动手前先读。
- 架构不可协商项见 `docs/ARCHITECTURE.md`：原生实现、不跑本地 LLM、以 SillyTavern 文件格式为数据真相、第三方前端扩展只跑在隔离 JS 宿主并通过桥接通信、Node 服务端插件必须移植到 `NativePluginApi`。

## 常用命令

构建环境：JDK 17、Android SDK（Gradle 8.11.1 / AGP 8.10.1 / Kotlin 2.1.21）。macOS/Linux 用 `./gradlew`，Windows 用 `.\gradlew.bat`。

```bash
./gradlew test                              # JVM 单元测试，提交前必跑
./gradlew :app:verifyUpdateGuides           # 校验四语言更新指引与 versionName 一致（preReleaseBuild 依赖它）
./gradlew assembleDebug                     # 调试包，applicationId 带 .debug 后缀
./gradlew assembleRelease                   # 正式包，签名凭据在仓库 signing.properties（见 docs/RELEASE-SIGNING.md）
./gradlew dependencyReport                  # 重新生成 DEPENDENCIES.md
node --test tools/openai-relay.test.mjs     # Node 工具链（tools/openai-relay.mjs）测试
python tools/i18n_consolidate.py            # 由 strings.xml 重新生成四套资源与 core/i18n/S.kt
```

Release 签名凭据（`tellevStoreFile` 等四个字段）与密钥文件 `.keystore/tellev.jks` 都随仓库走（`signing.properties` + `.keystore/`），clone 后即可用同一把 key 打包；读取优先级 `-P` → gitignored 的 `local.properties`（现只放 `sdk.dir`）→ `signing.properties`。这是 2026-12-08 起的临时安排，阶段结束应换新 key 并从历史移除材料；详见 `docs/RELEASE-SIGNING.md`。

## 代码结构

```
app/src/main/java/app/tellev/
├── MainActivity.kt / TellevApplication.kt   # 入口；attachBaseContext 里按用户选择切换语言
├── TellevGraph.kt                           # 手写依赖图：组装 provider、扩展宿主、密钥存储等
├── core/                                    # 与 UI 无关的引擎层
│   ├── extension/    # WebViewJsExtensionHost、slash 命令引擎、虚拟 /api/ 路由、事件目录
│   ├── prompt/       # DefaultPromptEngine：宏、instruct、上下文模板、世界书激活、token 预算
│   ├── provider/     # ProviderAdapter 及 16+ 个服务商适配器
│   ├── storage/      # StDataStore（filesDir/st-data/，镜像 ST 的 USER_DIRECTORY_TEMPLATE）、角色卡解析、codec
│   └── regex/ security/ i18n/ update/ memory/ model/ plugin/ guide/
├── feature/           # Compose 屏幕：chat / characters / world / settings / extensions / creation / guide / update / about
└── ui/                # 根导航、主题（theme/）、DSH 界面（dsh/）
```

- 新增服务或仓库时在 `TellevGraph` 接线，它没有 DI 框架。
- 测试按包镜像放在 `app/src/test/java/app/tellev/...`，fixture 在 `app/src/test/resources/fixtures`。
- `docs/` 下有架构、i18n、MVU 兼容矩阵、各版本发布说明（`RELEASE_X.md`）和 handoff 文档；`docs/AI_TASKS.md` 是任务队列。
- `tools/` 是独立于 App 的脚本（i18n 生成、OpenAI 中转、MVU 契约与模板评测），不被 Gradle 构建。

## 约定

- **i18n**：四语言必须同步——`res/values`（简体中文，默认）、`values-en`、`values-ja`、`values-ko`。Composable 内用 `stringResource(R.string.x)`；纯类 / ViewModel / 适配器用 `UiStrings.get(S.x)`；composable 文件的 lambda 里先 hoist `LocalContext.current` 再 `ctx.getString(...)`。插值用位置占位符 `%1$s`。`core/i18n/S.kt` 是生成文件，不要手改。详见 `docs/i18n.md`。
- **版本发布**：改 `app/build.gradle.kts` 的 `versionCode` / `versionName`，同时更新 `app/src/main/assets/guide/update/{zh-CN,en,ja,ko}.md`（含 `<!-- release-version: X -->` 且首页标明版本）、README 顶部的更新日志和「当前源码版本」、新增 `docs/RELEASE_X.md`。tag 与 APK 资产命名必须符合 `CHANNEL` 约定（见 AGENTS.md）。签名四字段、打包/校验流程与换电脑迁移清单见 `docs/RELEASE-SIGNING.md`。
- **序列化**：数据类用 kotlinx-serialization 的 `@Serializable`。Release 开启 R8，新增序列化类后确认 `app/proguard-rules.pro` 的 keep 规则覆盖到，否则 `serializer()` 会被剥离并在运行时崩溃。
- **解析 ST 数据**：角色卡 / 聊天 / 世界书 / 预设的未知字段必须原样保留，避免导入再导出丢数据。
- **提交信息**：Conventional Commits 风格（`feat(scope): …`、`fix(core): …`、`docs:`、`chore:`），发版用 `Release X.Y.Z: …`；中英文描述均有先例。
- 行尾统一 LF（见 `.gitattributes`）。

## 会话沉淀

- 用户报 bug 时口述常把多个叠加问题说成一个现象：先用 adb 在模拟器完整重放他的操作序列定位根因，再动手修；修完回归相邻路径并交付新 release APK 到桌面供真机验证。
- `./gradlew test` 在并行负载下偶发 flaky：`CreationViewModelPersistenceTest` 与 `ChatSessionManagementTest`，单独重跑即过，不要当真失败处理。
- 多步改动先完整说明方案（改哪些位置、不改什么、风险）再动手，用户会打断闷头开改的行为。
- 分析「新导出」的提示词 dump 前先与旧文件比 MD5，确认确实是新数据再下结论（曾发生同一份旧文件被当成新导出）。
- 用户常用预设开了 squash 且用 MVU 的 `{{压缩相邻消息}}`：该脚本在扩展阶段把聊天楼层连同 depth 0/1 注入一起折进一条 assistant 大消息，PromptEngine 的 depth 注入对这种预设形同虚设；需要贴近生成点的注入应改在扩展脚本处理完之后（ChatCompletionEvents.prepare 的 finalPrompt 之后）追加。
- ST 兼容性 bug 不要建议「逐卡 / 逐预设改数据」的治标方案：用户明确否决过（「难道以后所有卡都得改一遍」），要的是 app 层对所有卡通用生效的修复。
- GitHub 直连也不是总通：2026-12-11 出现代理与直连 443 同时不可达（`nc -z 127.0.0.1 7897` 与 `nc -z github.com 443` 都 down），HTTP/1.1 降级和多次重试 fetch 全失败；先探测两条路，都不通说明要等用户开代理，不要空转重试。
- shell 里 `git push 2>&1 | tail -2 || 兜底命令` 的 `||` 永远不触发（管道退出码取自 tail）：失败兜底要单独跑一条命令，不能挂在管道后面。
- 用户常并行开多个会话改同一仓库，工作区里可能出现别处未提交的改动：提交只挑自己改的文件；打包前发现工作区脏要先问用户，用户曾选「不打」（不愿把半成品打进交付包）。
- 用户报修复「没效果」先确认他手机装的包真的含该修复（桌面旧 APK 会被继续当最新版测），再怀疑代码。
- 模拟器截图验证惯性滚动类行为要等停稳（滑动后约 1-2s）再拍：停稳前截图会显示旧状态，曾把已生效的收起误判为修复失败。
- adb 模拟器 UI 自动化：点坐标必须先 `uiautomator dump` 解析 bounds 取中心（按截图估算会落空）；正文聊天页是沉浸态，单击唤不出底部导航栏，要双击消息区唤出三栏并趁 2-3s 窗口点导航；Compose 页 dump 常缺文本节点，以截图看状态、dump 只拿可点 bounds。
- 并行会话的半成品代码若编译不过会阻塞整个模块编译（全量 test / 打包都跑不了）：只提交自己已验证过的文件，打包等那边完成，不要为跑通构建去动别人的文件。
- 验证请求体改动不能只确认字段「存在」：要核对字段在 body 里的位置/结构与真实抓包格式一致（用户会拿实际请求样本对照，曾因只验证字段存在被打断纠正）。
- 桌面已交付过某版本 APK 后又有小改动：版本号不 bump（免得触发更新指引门禁），交付时文件名加后缀区分（如 `tellev-1.7.1.15-2.apk`），用户 2026-12-17 明确选此方案。
- 微信破限=「强力破限模式」（2026-12-18 预设模式转正，2026-12-27 结项）：微信独立导入一份 ST 预设、聊天回复直接走 DefaultPromptEngine 正文管线；连续历史=默认行为、开关已移除（IN_CHAT 注入按 depth 降序整块插历史前，经 PromptBuildRequest.metadata["continuousChatHistory"] 传递，仅预设模式恒 true）；预设里冲突条目（小说体/MVU 脚本）用户自己在预设里关、app 不处理；世界书交给引擎按关键词激活；剧场版真机无效已整体回退（2132986），别复活；旧设计文档 WECHAT_PRESET_MODE_DESIGN.md 已删、细节查 git 历史。
- 微信「文字版/生图版/视频版」是 WechatPromptSlots 提示词档位，不是 git 渠道（mnn 分支已不存在）：微信新功能门控优先走档位——提示词里没格式声明，AI 就输出不了可解析内容。
- 用户实际用的预设回复格式自带外层包裹：`<think_nya>思维链</think_nya><game>…<wechat>块…</wechat>…</game>`（微信标签嵌在 game 里）；解析器全文扫描能容忍，格式优先级声明须显式允许外层包裹标签，改提示词时别把这条兼容写丢。
- 微信通话透视（放大镜看脱衣）由 AI 在画面行后写 `[image_xray]` 提示词生成，app 不代生成——穿衣提示词下 app 追加脱衣后缀两词互相干扰；构图接受「大致相似」不追像素对齐（seed 由用户生图工作流管）；透视图进微信媒体库。
- 微信视频通话已结项（2026-12-27），口径速查：档位门控（生图版）、私聊 only；协议行 `[视频通话·文本]`/`[视频通话·画面]`/`[视频通话·动作]`（**只许 user 发，AI 只读不写**）/`[视频通话·道具]`（戳一戳/爱心等双方可发、不占动作条，AI 道具行落地自动播动画）；切后置/遮挡镜头/截屏全是纯提示词仿真，app 不做真实切镜/黑屏/截图，唯一真开关是闭麦；界面风格开关在通话页 ⋯ 菜单、默认旧样式；「纯括号无台词是错误输出」规则只适用文本行。
- 并行会话同时跑 Gradle 时 Kotlin daemon 偶发 `Daemon compilation failed: null`，单独重跑即过，别当真失败；且构建命令接 `| grep` 会吞退出码——编译报错时已 cp 到桌面的交付 APK 可能是旧包，必须删掉重验时间戳再交付（2026-12-21 曾交付过半编译态旧包后补救）。
- 并行会话都改 `_i18n` 时生成文件（strings.xml/S.kt）是双方词条并集拆不开：对方的纯新增词条可随自己的 feature 提交一起走，无副作用；但对方主代码半成品会卡住全量 test，此时只跑自己改动相关的 `--tests` 用例验证。
- 工作区脏要问打包时机时，用户 2026-12-21 又拍板「不打包，等那边打包吧」：并行会话若另一方也会交付 APK，本会话就别重复打包，避免桌面重复交付。
- 并行会话提交会静默挤掉你的段落：另一会话工作副本是旧版本时，它的 commit 会把同文件里你已提交的代码悄悄回退（实测曾把 CallPage 的参数挤掉直到编译报错才暴露）；自己功能提交后每次打包前先 grep 几个关键符号确认还在，编译错误指向别人改过的区域时先怀疑合并事故。
- 大改造派并行子会话/agent 改同一仓库的切分模式（2026-12-23 二期 A→H 实测有效）：契约阶段（模型字段改名）必须由一方先单独提交，且**连全库机械改名一起收口编译**——字段改名波及所有引用点，不收口就没法单独提交；其后按文件所有权切分（如 map/** vs nearby|greeting|moments|feed 侧），i18n TSV 单一写者：给非写方预置全部 key 并单独 chore 提交，写方独占追加 + consolidate，避免双方写同一份 TSV 互相覆盖。
- 微信「附近的人」扩展：用户要求微信内任何时间一律以「微信时间」（共享时钟 nowMillis）为准、不用真实时间兜底；新功能必须能通过 API 互动生成并影响后续结果，不做纯装饰性 UI。二期（名称即 ID/全量增量/档案 v2/敲门打分/陌生人朋友圈/标签拉黑）已于 2026-12-23 实装完毕，纪事与遗留见 docs/WECHAT_NEARBY_V2_DESIGN.md §14。
- 设计取舍时 token / AI 调用消耗永远排最后、用户体验排第一（2026-12-23 用户明确）：别拿「省请求」当理由砍交互（如改下拉触发生成、同段限频去重），此类权衡默认选体验好的那边。
- 微信内置提示词槽位的默认文本改动对老用户无效（其设置里已固化旧槽位文本）：要全体生效的新规则应在请求组装时追加，不改内置默认。
- 微信地图地点类型：现代/古代/修仙三套互斥类型枚举已实装（`WxMapPlaceTypes.kt`，本代没有的归 other 用「点」表示）；`road` 类型已去掉（路网由地点 road 字段画）；**era 字段未实装**（数据模型里没有，世界观区分走 style 主题，若要做落在 `WechatMapModels.kt`）；「家」是属性不是图标类型（用户可能有多处家，type 只描述建筑形态，居住关系走 contactDefaults.home 等引用）。
- 跑单测子集要用 `:app:testDebugUnitTest --tests`：根任务 `./gradlew test` 不接受 `--tests` 选项，直接挂。
- 交付 APK 起后缀名前先 `ls ~/Desktop/tellev*.apk` 确认后缀未被占用再 cp（2026-12-24 曾未检查直接 cp 成 -9，覆盖了桌面上已有的交付包）。
- 微信各 API 接口的上下文设置要按模块拆开独立控制（地图/附近的人/附近聊天，2026-12-24 用户方向）：但来源逻辑必须统一——世界书一律走微信设置里那个两模式世界书入口，不能各模块自搞；正文上下文统一用剧情上下文设置过滤后的正文。
- **任务搞完自动提交（2026-12-26 用户立的长期规矩，全局 CLAUDE.md 同步）**：顺序固定「做完 → 跑测试 → 过了 → 提交」——任务做完、测试跑完且通过后就直接 `git commit`，不用再问；测试没跑、没跑完或没过就不提交，先修或先汇报（用户明说「测试我跑过了」算跑过）。这是对「commit 须明确指令」的常驻授权，派子 agent 跑的活同样适用。只提交本任务改的文件，工作区里别的会话未提交的改动不顺带带走（除非用户明说「全部提交」）；多个功能混在一起时按功能拆提交，拆不开的归主要功能并说明。**push / tag / GitHub Release / 改版本号不在授权内**，仍要用户开口。没做完的半成品不提交。
- 微信世界书设置/附近的人五项修正（2026-12-26）与 `mergeAiContacts` 覆盖已关联联系人 profile 的修复（2026-12-27）已全部结项，口径以自包含任务书 `docs/WECHAT_WORLDBOOK_NEARBY_FIX_DESIGN.md` §8 与代码为准。
- **微信「上下文注入」面板复核铁律（2026-12-26 分支上下文页实炸 5 处后立规）**：写/复核任何模块的上下文面板（说明文案 + 「前往设置」跳转），必须逐条对着**该请求的实际组装代码**验证，禁止照抄相邻模块的入口或想当然外推。具体坑：①微信「我」tab 的世界书设置（`WechatSessionSettings.worldBookIds` 那套）**只喂微信模块材料**（附近的人/地图/附近聊天扫描落档），正文管线（剧情分支 `StoryBranchController` 等）完全不读它——分支的世界书 = 全局未禁用书全集 ∪ 角色绑定 ∪ 分支会话 world_info（`resolve(null)`，StoryBranchController.kt:175）∪ 配角书，正文聊天里会话级取消勾选不影响分支；②「用户身份」不是处处等于正文 persona——微信分支用 `wechatPersona()`（微信昵称+描述）合成；③方向词逐字核对代码边界（「锚点之前」实际含锚点楼、「全体成员档案」实际剔除拉黑）。以后排查各场景上下文面板先拿这条清单过一遍。
- 2026-12-28 清理会话沉淀：微信系列已全部结项的条目（破限/视频通话/TTS/正文注入/附近三期与六期/动态活动二期/世界书五项等）只保留索引线与关键口径；**当前状态与遗留一律以 `docs/AI_TASKS.md` 最新节（§24 之后）与 `git log` 为准**，别拿旧条目判断现状。地图九期「画幅/海带比例」仍待用户拍板（§19）、十期真机观感待验（§21）；§22–§23 修复与 §24/§25 均已 push。
- 地图点头像点错人（2026-12-27 已解决）根因可复用的教训：`pointerInput(Unit)` 闭包不重启、永远抱着进入页面那一刻的命中表——缩放后几何重建、点击仍按旧几何判；凡手势回调依赖频繁变化的状态，用 `rememberUpdatedState` 读当前值。判定同时按绘制顺序 z 序（触点落在谁画在最上面的形状里就判谁，探针只兜底）。
- 「附近的人」打招呼口径 + 动态状态单源（2026-12-28 实装，设计 `docs/WECHAT_NEARBY_STATUS_SYNC_DESIGN.md`）：打招呼=对方发来且我从没回过，回过之后=「新回复」；横幅只数没回过的人；动态状态单源 = 附近档案（`WxNearbyPerson.placeSetAtMillis`），有档案的人 `WxContact.place*` 一律忽略、`contactDefaults` 只是无档案联系人的作息缓存；心情刷新落档后同样触发正文 `<location>` 回写。细节见 AI_TASKS §24。
- 微信位置声明（2026-12-28 两批：正文/分支 `<location>` 上地图 + 二期白名单，f03aace/ead8cbc，设计 `docs/WECHAT_LOCATION_STORY_BRANCH_DESIGN.md`）：分支楼层经 `onStoryFloors` 回调走 `applyStoryLocationsTracked`（只落位置/地名词典，不导入微信块、不推进时钟）；主线新增生地名 → 微信页横幅 + 待规划地名（发现页地图行红点由它现算，原 `discoverDot` 事件灯已删，见下条），没认出的名字 → 横幅（每会话每名字提示一次）；正文尾部有「此刻已知」名单、分支请求经 `branchTailSection` 被教 `<location>`；分支落图用 `applyBranchLocationsTracked` 白名单（只认主角/群成员/我）且只扫 `branchFloorsAfterAnchor()` 自生楼层；分支独立时钟/位置覆盖层/回写正文均为拍板不做项。
- 发现页红点单源化（2026-12-28 用户拍板方案 A）：底部「发现」灯 = 发现页任一入口行有灯，全部由内容现算（`wxDiscoverDotState`，`WechatMePages.kt`）——附近行=新人没看过/未看敲门/招呼未读，地图行=附近提醒∪待规划地名，分支行=后台生成/未读；**事件灯 `discoverDot` 与死字段 `nearbyUnread` 已删除**（旧档该 key 静默忽略）。刷新本身不再点灯（刷新≠有新东西）；灯随内容消费自然灭（规划完地名/逐个看过/看完分支），**不再有「切到发现 tab 清零」动作**；地图生成成功的引导只靠地图页胶囊闪烁 `nearbyHint`。坑：地图/附近是发现页上的浮层，tab 一直是 2，旧「LaunchedEffect(tab) 清灯」在浮层里刷新后永远不触发，必须切走再切回才清。
- 微信地图惯性滑动（2026-12-28 修 53ec477）：上一版惯性无效的根因是 `awaitEachGesture` 每次手势结束就重进块体、块体第一行 `flingJob.cancel()`，松手瞬间把刚起的滑行取消；「按下即取消惯性」这类逻辑必须放在 `awaitFirstDown` 之后。
- 地图郊区路改画法（2026-12-28/29 实装，方案 A 取代 B）：B 的「降透明度让白路变淡」被用户实测否掉——白路`#FFFFFF` 只比纸`#F8F4EC` 亮 7 阶，一降 alpha 白芯先消失、路缘（暗 20 阶）剩成灰框。现为：`WxRoadSeg.far`（0=城里白路 → 1=远景细灰线），过渡起点 460/560、长 320px，路宽收细到 2.2~3.6、白芯收没、路缘色向中心虚线色过渡，颜色收向纸面代替半透明叠画；`far=0` 城里段像素级不变，细灰线清晰保持到离中心 1280/1360。**端点两件通用规则**（2026-12-29）：①「接街」——端点朝外 240px 内能碰到滨海大道线且途中不穿楼，就把路延长接上去（接上的端点不收笔）；②「收笔」——端点 18px 内没别的路、离街区/楼体边界 >26px 才算野外断头，200px 内推成细灰线再淡进纸面；交汇/贴楼端点不收（城里不断口）。**别再用 `far>0.15` 之类画法门槛或离城距离判断头**（密集图里分不出交汇和野外）。桥/行道树/中心虚线/路名只给城里段；仙侠土路按 far 折算；导出 roads 加 `far`。调参入口 `renderSegments()`+`drawRoads()` 的 `farTone`/`farCaseW`；layout 每次渲染现算不入档、立即生效。已否决：全图加深路缘。详见 `docs/AI_TASKS.md` §28。
- 世界书扫描出的新人在地图上零动效（2026-12-28 修）：地图上「已关联正式联系人的人」画的是联系人头像（key `contact:<id>`，附近档案那条被跳过防重复），而新人波纹 / 敲门新回复的动效状态存在档案上、按 `nearby:<档案id>` 查——直接拿 `person.key` 永远不匹配，世界书扫描匹配到已有联系人的新人「列表还在新生成、地图完全没动画」。修法：`wxMapRingStateKey(person)` 有 `archivePersonId` 就用它的附近键（`WxMapCanvas.kt`），两处头像环共用；点头像清 `isNew` 也回落到 `archivePersonId`。**凡新加按 key 匹配的地图动效/状态集，都要走这个函数，别再直接用 `person.key`。**
- 微信聊天窗「AI 帮我想回复」话题卡行视觉（2026-12-28 定型，23221a8）：整行透明、浮在消息列表底部（列表 `contentPadding` 底部让位 48dp，最后一条不被遮）；亮色胶囊 = 半透明绿底（16%）+ 绿描边 + 深绿字，暗色胶囊保持原样（30% 绿底+白字）。用户先报「白主题绿框融合白色很奇怪」，逐版调成现在的半透明口径。
- 微信刷新状态 AI 全权化（2026-12-28 用户拍板）：心情/朋友圈/同城事件全交 AI 裁量，代码不做节奏闸门；接受「点刷新可能没变化」，别再提议代码控频。
- **本机环境事实不写项目 CLAUDE.md（2026-12-27 用户立规）**：模拟器参数、签名/工具路径、代理、发邮件通道、装没装某 CLI 这类本机环境问题，一律写本机记忆（memory/），不进项目 CLAUDE.md；除非用户明确要求。项目 CLAUDE.md 只放跨机器成立的口径与流程。
- 微信聊天窗顶栏副标题带星期（2026-12-28 实装，c60b87d）：正式聊天副标题由「微信时间 2026-12-28 15:30」改「2026-12-28 15:30 周一」——去「微信时间」四字、星期跟在时间后；星期由毫秒按前推格里历现算（`WechatTimeFormat.phoneClockWithWeekday`，pattern `u-MM-dd HH:mm EEE`），**不改 currentDatetime / 提示词 / 存档**（用户拍板：能推算的显示信息在渲染层算，别动数据）；非常规时间已单测钉住（公元前负年 `-52-03-15 15:30 周一`、公元 698 年不补零、12000 年照常），日/韩/英走 `EEE` 自动本地化、不加 i18n 词条。临时会话副标题由「陌生人 · 临时会话」改「临时会话 · 时间 星期」（`wx_hi_subtitle` 改文 + 新增 `wx_hi_subtitle_time`；时间未同步只显示「临时会话」）。仅这两处副标题，主页时钟行/钱包/改时间弹窗/消息分隔条（2–6 天前本就带「周三」）保持原样。
- 2026-12-28 附近/地图交互批次（90f861c/fa749e4/b05a2a5/abe6d2d，纪事 `docs/AI_TASKS.md` §25）：新增「待回复」过滤分类（看过没回，排在已转正前）；「保留」标签并入名称旁状态标签行、点标签出 × 删除并落 `WxNearbyPerson.keepSuppressed`（用户拍板：删了就永久算，换一批不再默认勾选也不再自动补；手动加回时清抑制）；「新朋友圈 ×N」改「+N」（用户把乘号看成叉号）；手动建群默认开「AI 帮我想回复」；文字版内容版本下两个刷新弹窗不渲染「同时重新生成头像」区；地图「仅角色」旁加「筛选」浮层（分类+用户标签，无附近档案的普通联系人恒显示，聚焦目标被筛掉也强制留图，纯函数 `wxMapFilterPeople`）；附近卡片跳地图后目标地名图章+人物头像播 3 圈光圈约 2.4 秒 + 顶部「名字 · 地点」浮条 4 秒；附近卡片底部「分支」按钮已删——聊天窗/临时会话/活动群的创建提醒条是主推入口（按钮改实底胶囊），活动卡上的「分支」pill 保留。复核结论：活动群上下文注入与历史窗口条数无关；开场白纯文本落库是设计使然（`<wechat>` 只是输出协议）。
- 2026-12-28 世界书扫描建档补地点（纪事 `docs/AI_TASKS.md` §28）：扫描协议加【地点词典】+ `location/routine` 输出，落档经 `WechatNearbyGenerator.resolveScannedPlacement`（注记剥离、白名单校验、已关联联系人回落 `contactDefaults`）；附近页显示地点统一走 `WechatRoutine.displayNearbyPlaceName`（作息 → 档案 → 联系人 `contactDefaults`），提示词仍直读存档。地图生成只给通讯录联系人发 `contactDefaults`、不覆盖 nearbyPeople——别把「联系人地图有位置」外推到附近的人；既有空白老档要靠下次心情刷新补（扫描不重出已初始化角色）。
- 2026-12-28 删除联系人解绑附近档案（纪事 `docs/AI_TASKS.md` §29）：联系人删了附近档案**保留但解绑**（`promotedContactId=null`、招呼状态复位），头像引用/文件保留——共用头像只删「无人引用」的，别再把附近页头像一起清掉；`WechatContactMerge.removeContact` 共用、`detachMissingContacts` 进附近页自愈悬空转正标记 + 清孤儿 `contactDefaults`；换全部联系人同样解绑。已转正档案在数据层拒绝从附近删除/拉黑（UI 本就隐藏）。口径：删除 ≠ 拉黑，删掉的世界书角色下次扫描可重新建档（设计如此，用户 2026-12-28 确认）；拉黑目前只作用于随机生成/敲门、扫描不读 `nearbyBlocklist`（是否要挡扫描待拍板）。遗留：删非转正附近人不删头像文件（孤儿文件）。
- 地图「筛选」下拉（2026-12-28 用户实报后实装，纪事 `docs/AI_TASKS.md` §30）：选项从盖地图浮层改成 `DropdownMenu` 下拉（纸面底色/圆角/边框、分类+标签 FlowRow）；弹层必须 `PopupProperties(focusable = false)` + 页内透明层收「点地图空白」，否则 outside-dismiss 会吞掉对「筛选」chip 的第二次点击（用户报「选过分类后再点不退筛选」就是这么来的）。「筛选」chip 选中态只看是否有筛选（展开不算）；已有筛选时再点 = 清空并收起；一级「全部」同时清附近人分类/标签并收起下拉。
- 微信附近随机人生成口径（2026-12-28 用户拍板，未实装）：发布版默认关「灰黑人群」开关、默认提示词给非灰黑版，黑灰内部文本保留不删（用户自用才开）；用户选自定义提示词后开关失去意义、直接走自定义通路；世界书扫描出的附近人属用户导入内容，不受该开关过滤——管控边界是「app 自己生成的随机附近人」而非用户世界书。
- 上游 PR 清理口径（2026-12-28 用户拍板，未实装）：fork 私有、不重写历史；用正常 git 分支维护（`master`=完整版自用，`upstream`=干净版供 PR）；PR 前沿用旧剔除清单（CLAUDE.md/.claude/密钥/发版记录等）并清代码内敏感内容（灰黑提示词块、shade 开关、破限默认文本、含敏感词 docs/测试），保留 shade 数据字段与「强力破限模式」名称、「透视」措辞不改、只保证输出为泳衣/内衣版；strings/提示词/测试在代码文件里，删文件解决不了，须在 `upstream` 分支改文本，更新指引是 APK 资源不是纯文档。
- 微信根层叠层改序（2026-12-28 方案 B，纪事 `docs/AI_TASKS.md` §31）：**模块层垫底**——附近 → 地图 → 聊天窗口 → 朋友圈 → 媒体库 → 剧情分支 → 通话 → 资料页 → 攻略（`WechatScreen.kt` 的 WxSlideOver 组合顺序，BackHandler 声明顺序同步）。所以「附近卡片看位置 → 地图」返回退回附近（页签/筛选/滚动保留），模块里「发消息」的聊天关掉回模块页；不要再把附近/地图平铺或先关来源层，`openChatFromModule` 也不许再关模块层/改 tab。纵向修过：地图内嵌附近页回调全接线（看位置=收起+本图聚焦 `onFocusPerson`）、模块页 `chatOpen` 让出返回键/错误流、分支页「前往设置」往返收/放模块层、TA的朋友圈页补自己的返回键。加新推入层时：组合顺序、BackHandler 顺序、页面内部条件返回键三层要同序。
- 分支三件（2026-12-29 实装，纪事 `docs/AI_TASKS.md` §32）：①「结束分支」——分支窗口顶栏动作，`WxBranchMeta.endedAtMillis` 落字后分支只读（聊天/生成/总结/撤销/编辑删除全拦），**结束后主角微信聊天恢复对主线可见**（用户拍板：结束=人回主线，不等总结完）；②分支静音起点修正——藏主角微信聊天的起点从「建分支时刻」改成「最后一次并入正线的分支楼层时刻」（`branchMuteCutoffMillis`），总结过的时间段不再被反复藏/放；③分支总结落主线（预设模式）扫预设「小总结」条目抓包裹标签（`detectSummaryTag`：总结类名字优先、否则出现最多），回顾正文用该标签包裹，确认页亮出标签供核对，扫不到按旧旁白格式。
