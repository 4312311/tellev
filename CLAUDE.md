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
- 微信「我」的身份设计取向：应是拷贝自正文所选身份后自行维护的一份，不每次从 app 读取；正文切换身份时进「我」页要提示询问是否跟随切换（微信内已手改过也要提示）。
- 本机 git http.proxy 指向本地代理 127.0.0.1:7897，该代理常不在线：push 失败报 Couldn't connect to 127.0.0.1:7897 时，用 `git -c http.proxy= -c https.proxy= push` 直连绕过（仅本次命令覆盖，不改 git 配置）。
- 用户经 QQ 传文件时落在 `~/Library/Containers/com.tencent.qq/Data/Downloads/`；分析「新导出」的提示词 dump 前先与旧文件比 MD5，确认确实是新数据再下结论（曾发生同一份旧文件被当成新导出）。
- 本机模拟器启动必须带 `-dns-server 223.5.5.5,119.29.29.29`：Mac 首选 DNS 是 IPv6 地址，模拟器 DNS 转发走不了 IPv6，不带该参数时公网 IP 能 ping 通但所有域名解析失败；带参重启即可恢复，已装的包和数据保留。
- 用户常用预设开了 squash 且用 MVU 的 `{{压缩相邻消息}}`：该脚本在扩展阶段把聊天楼层连同 depth 0/1 注入一起折进一条 assistant 大消息，PromptEngine 的 depth 注入对这种预设形同虚设；需要贴近生成点的注入应改在扩展脚本处理完之后（ChatCompletionEvents.prepare 的 finalPrompt 之后）追加。
- ST 兼容性 bug 不要建议「逐卡 / 逐预设改数据」的治标方案：用户明确否决过（「难道以后所有卡都得改一遍」），要的是 app 层对所有卡通用生效的修复。
- 模拟器（AVD tellev）同时装着 `app.tellev` 和 `app.tellev.debug`，用户日常实际用的是 debug 包（usagestats 可见其活跃）：复现 / 装新包优先对 `app.tellev.debug` 操作，release 包用桌面交付的 APK 替换。
- 本机验 APK 签名必须用 build-tools 35.0.0 的 apksigner（36.0.0 会报 Unsupported command），且要 `JAVA_HOME=~/tools/jdk17/Contents/Home` 前缀；不要用 `build-tools/*/apksigner` 通配。
- GitHub 直连也不是总通：2026-12-11 出现代理与直连 443 同时不可达（`nc -z 127.0.0.1 7897` 与 `nc -z github.com 443` 都 down），HTTP/1.1 降级和多次重试 fetch 全失败；先探测两条路，都不通说明要等用户开代理，不要空转重试。
- shell 里 `git push 2>&1 | tail -2 || 兜底命令` 的 `||` 永远不触发（管道退出码取自 tail）：失败兜底要单独跑一条命令，不能挂在管道后面。
- 用户常并行开多个会话改同一仓库，工作区里可能出现别处未提交的改动：提交只挑自己改的文件；打包前发现工作区脏要先问用户，用户曾选「不打」（不愿把半成品打进交付包）。
- 用户报修复「没效果」先确认他手机装的包真的含该修复（桌面旧 APK 会被继续当最新版测），再怀疑代码。
- 模拟器截图验证惯性滚动类行为要等停稳（滑动后约 1-2s）再拍：停稳前截图会显示旧状态，曾把已生效的收起误判为修复失败。
- adb 模拟器 UI 自动化：点坐标必须先 `uiautomator dump` 解析 bounds 取中心（按截图估算会落空）；正文聊天页是沉浸态，单击唤不出底部导航栏，要双击消息区唤出三栏并趁 2-3s 窗口点导航；Compose 页 dump 常缺文本节点，以截图看状态、dump 只拿可点 bounds。
- 并行会话的半成品代码若编译不过会阻塞整个模块编译（全量 test / 打包都跑不了）：只提交自己已验证过的文件，打包等那边完成，不要为跑通构建去动别人的文件。
- 本机没装 gh CLI：建 PR 可用 `GIT_TERMINAL_PROMPT=0 git credential fill` 取钥匙串里的 GitHub token 后 curl 调 API（2026-12-11 给上游 braze-taffo/tellev 建 PR #14 即用此法）。
- 4312311/tellev（fork）截至 2026-12-15 从未发过 GitHub Release：App 内「检查更新」要能收到新包，必须按 CHANNEL 约定真正发 release（tag + APK 资产），仅 push 代码不够。
- 上游 braze-taffo/tellev 与 fork 的 release tag/资产命名约定相同但签名不同：上游 2026-12-14 发了 v1.7.2（高于用户当时的 1.7.1.10），更新源指错仓库时会提示装上游包且安装失败。
- 验证请求体改动不能只确认字段「存在」：要核对字段在 body 里的位置/结构与真实抓包格式一致（用户会拿实际请求样本对照，曾因只验证字段存在被打断纠正）。
- 桌面已交付过某版本 APK 后又有小改动：版本号不 bump（免得触发更新指引门禁），交付时文件名加后缀区分（如 `tellev-1.7.1.15-2.apk`），用户 2026-12-17 明确选此方案。
- 微信破限改走预设模式（2026-12-17 设计定，docs/WECHAT_PRESET_MODE_DESIGN.md，待开搞）：剧场版真机无效已整体回退（2132986），别复活它；现行=微信独立导入一份 ST 预设、聊天回复直接走 DefaultPromptEngine 正文管线；开关默认关、关=现状字节不变；只覆盖聊天回复（私聊+群聊）；预设里冲突条目（小说体/MVU 脚本）用户自己在预设里关、app 不处理；世界书交给引擎按关键词激活（不再是全量注入），别提议 app 侧脱敏。
- 微信破限预设模式已于 2026-12-18 转正为「强力破限模式」（上一条的「待开搞/开关默认关」已过时）：连续历史=默认行为、开关已移除（IN_CHAT 注入按 depth 降序整块插历史前，经 PromptBuildRequest.metadata["continuousChatHistory"] 传递，仅预设模式恒 true）；剧场版别复活；旧设计文档 WECHAT_PRESET_MODE_DESIGN.md 已删、细节查 git 历史。
- 微信「文字版/生图版/视频版」是 WechatPromptSlots 提示词档位，不是 git 渠道（mnn 分支已不存在）：微信新功能门控优先走档位——提示词里没格式声明，AI 就输出不了可解析内容。
- 微信视频通话设计已定稿（2026-12-18，docs/WECHAT_VIDEO_CALL_DESIGN.md 自包含规格）：换皮文字聊天、档位门控（生图版）、私聊 only、每 AI 轮 1 帧复用 [img_Declare]+[image]、快照回看；以文档为准别重新设计，待「开搞」。
- 用户实际用的预设回复格式自带外层包裹：`<think_nya>思维链</think_nya><game>…<wechat>块…</wechat>…</game>`（微信标签嵌在 game 里）；解析器全文扫描能容忍，格式优先级声明须显式允许外层包裹标签，改提示词时别把这条兼容写丢。
- 微信视频通话二次改版已于 2026-12-18 用户对齐（待开搞，覆盖设计文档部分内容）：台词统一 `[视频通话]`（带动作神态+可选 `[内心]`）、画面行 `[视频通话·画面]`，解析器兼容旧 `[文本]`/`[图片]`；接通保留自动开场、之后连发多条+手动「生成回复」（同私聊）；去掉通话对方头像；画面全屏+点空白收起/展开限高≈1/3 屏气泡；气泡改浅色磨砂玻璃非黑底；新增「视频通话提示词」槽位不再硬编码。
- 微信通话三期交互已 2026-12-21 用户拍板（待开搞）：切后置/遮挡镜头/截屏全是纯提示词仿真（只让 AI 以为发生并反应），app 不做真实切镜头/黑屏/截图，别往真功能方向设计；唯一真开关是闭麦（静音时禁发文字，只能动作/道具）。
- 微信通话透视（放大镜看脱衣）由 AI 在画面行后写 `[image_xray]` 提示词生成，app 不代生成——穿衣提示词下 app 追加脱衣后缀两词互相干扰；构图接受「大致相似」不追像素对齐（seed 由用户生图工作流管）；透视图进微信媒体库。
- 微信通话协议行全量改名（2026-12-21 决定）：`[视频通话]`→`[视频通话·文本]`，新增 `[视频通话·动作]`（AI 可输出纯动作行，胶囊双端渲染）/`[视频通话·道具]`，解析器/历史标注/预设楼层/默认槽位全改；「纯括号无台词是错误输出」规则只适用文本行。
- 微信 TTS/生成四项改动已 2026-12-21 用户拍板（待开搞）：音色下拉改目录树（文件夹展开/收起+打开自动定位选中）；私聊 ⋯ 声音参数改读写联系人档（联系人新增 ttsEmotion，null=跟随全局），群聊维持全局，且用户明确不要「恢复跟随全局」入口。
- 微信「生成回复」要可取消（2026-12-21 拍板）：协程 cancel 打不断 OkHttp 阻塞读，须包 `runInterruptible(Dispatchers.IO)`；私聊/群聊/视频通话统一支持，生成中按钮变「停止」、消息不落地；聊天页不加删除联系人入口（资料页 ⋯ 已有，用户确认不加）。
- 并行会话同时跑 Gradle 时 Kotlin daemon 偶发 `Daemon compilation failed: null`，单独重跑即过，别当真失败；且构建命令接 `| grep` 会吞退出码——编译报错时已 cp 到桌面的交付 APK 可能是旧包，必须删掉重验时间戳再交付（2026-12-21 曾交付过半编译态旧包后补救）。
- 微信通话四期已 2026-12-21 用户拍板（待开搞，推翻「AI 可输出动作行」）：`[视频通话·动作]` 只许 user 发、AI 只读不写（提示词删教 AI 写动作行的条目）；戳一戳/爱心因有真实屏幕反馈从动作重分类为道具（清单=大锤/水枪/口红印/戳一戳/爱心，双方可发、不占动作条）；戳一戳带次数，user 自己戳不晃屏、聊天框触发晃动，爱心=底部上飘。
- 通话道具表现四期要求：AI 道具行落地要自动播动画（现 bug 只落消息不播）；联系人道具行渲染文字胶囊、点击重播；通话页最小化时不播、点开后播；一次多个道具按顺序间隔播放不叠加。
- 通话透视放大镜入口用户认为该并入视频框右侧竖排按钮组（不该在输入框旁），且点击透视时视频框大部分内容应隐藏、不能与聊天框显隐点击冲突——此点还在讨论，分析答复后再定。
- 并行会话都改 `_i18n` 时生成文件（strings.xml/S.kt）是双方词条并集拆不开：对方的纯新增词条可随自己的 feature 提交一起走，无副作用；但对方主代码半成品会卡住全量 test，此时只跑自己改动相关的 `--tests` 用例验证。
- 工作区脏要问打包时机时，用户 2026-12-21 又拍板「不打包，等那边打包吧」：并行会话若另一方也会交付 APK，本会话就别重复打包，避免桌面重复交付。
- 并行会话提交会静默挤掉你的段落：另一会话工作副本是旧版本时，它的 commit 会把同文件里你已提交的代码悄悄回退（实测曾把 CallPage 的参数挤掉直到编译报错才暴露）；自己功能提交后每次打包前先 grep 几个关键符号确认还在，编译错误指向别人改过的区域时先怀疑合并事故。
- 微信通话「界面风格」切换开关（2026-12-22 用户拍板，待开搞）：开关放通话页 ⋯ 菜单、默认旧样式；新样式含深色毛玻璃气泡/上下渐变/对话区贴底限高/文字投影，毛玻璃用真模糊（Haze 库）还是伪半透明底待用户定。
- 大改造派并行子会话/agent 改同一仓库的切分模式（2026-12-23 二期 A→H 实测有效）：契约阶段（模型字段改名）必须由一方先单独提交，且**连全库机械改名一起收口编译**——字段改名波及所有引用点，不收口就没法单独提交；其后按文件所有权切分（如 map/** vs nearby|greeting|moments|feed 侧），i18n TSV 单一写者：给非写方预置全部 key 并单独 chore 提交，写方独占追加 + consolidate，避免双方写同一份 TSV 互相覆盖。
- 微信「附近的人」扩展：用户要求微信内任何时间一律以「微信时间」（共享时钟 nowMillis）为准、不用真实时间兜底；新功能必须能通过 API 互动生成并影响后续结果，不做纯装饰性 UI。二期（名称即 ID/全量增量/档案 v2/敲门打分/陌生人朋友圈/标签拉黑）已于 2026-12-23 实装完毕，纪事与遗留见 docs/WECHAT_NEARBY_V2_DESIGN.md §14。
- 设计取舍时 token / AI 调用消耗永远排最后、用户体验排第一（2026-12-23 用户明确）：别拿「省请求」当理由砍交互（如改下拉触发生成、同段限频去重），此类权衡默认选体验好的那边。
- 微信附近的人三期问题清单已 2026-12-23 对齐（待开搞）：转正者不再按附近的人处理（列表入口发消息、朋友圈入口跳主朋友圈、心情刷新剔除）；世界书扫描落档按名字去重并排除与 user 昵称/主角/联系人重名（现去重键 bookId+entryId 会因同角色拆两条目/跨书而重复，且提示词无排除名单会把 user 捞出来）。
- 用户明确附近的人展示格式必须统一：世界书角色不能落「结构化字段全空的壳」（卡片摘要空/档案面板割裂）；并倾向取消自动刷陌生人/世界书角色，附近页改手动两按钮（刷世界书/刷陌生人），世界书有变化时按钮闪烁提示。
- 附近的人三期补充拍板（2026-12-23，待开搞）：进页不自动扫描/生成/刷心情，下拉手势（过阈值震动+松手触发、缩回取消）；下拉/按钮每次都真调 AI 不做同段去重，手动刷心情=强制全量重刷（忽略刷新段机制）。
- 附近的人三期敲门定案（2026-12-23）：敲门并入批量生成请求（AI 在新批新人里挑、≤2 人、不做 3 分打分门槛），老人敲门仍在心情刷新、两处 knocks 同格式共用落档纯函数；流程按池子自适应——空池只发一次生成（人+心情+朋友圈+敲门全齐）、<6 有老人先刷心情后生成（老人状态先上屏）、≥6 只刷心情。
- 微信内置提示词槽位的默认文本改动对老用户无效（其设置里已固化旧槽位文本）：要全体生效的新规则应在请求组装时追加，不改内置默认。
- 微信地图地点类型定案（2026-12-23）：地图加 era 字段、现代/古代/修仙三套互斥类型枚举（本代没有的归 other 用「点」表示）；`road` 类型去掉（路网由地点 road 字段画）；「家」是属性不是图标类型（用户可能有多处家，type 只描述建筑形态，居住关系走 contactDefaults.home 等引用）。
- 跑单测子集要用 `:app:testDebugUnitTest --tests`：根任务 `./gradlew test` 不接受 `--tests` 选项，直接挂。
- 交付 APK 起后缀名前先 `ls ~/Desktop/tellev*.apk` 确认后缀未被占用再 cp（2026-12-24 曾未检查直接 cp 成 -9，覆盖了桌面上已有的交付包）。
- 微信各 API 接口的上下文设置要按模块拆开独立控制（地图/附近的人/附近聊天，2026-12-24 用户方向）：但来源逻辑必须统一——世界书一律走微信设置里那个两模式世界书入口，不能各模块自搞；正文上下文统一用剧情上下文设置过滤后的正文。
- 微信正文微信内容注入改版已 2026-12-24 拍板方向（待开搞）：正文回复常忽略微信内容，根因是微信大块走世界书条目（↓Char）离生成点太远；新增开关默认关=现状字节不变，开=微信大块不再走世界书条目、改独立 system 消息贴请求末尾注入（时间标签保持最末一条）；时间标签默认文本重写，要写明「参考微信内容，内容久远时权重降低」。
- 微信提示词注入联系人档案已 2026-12-24 拍板方向（待开搞）：统一档案后全文渲染太长，各注入点（聊天对象/朋友圈/模块材料等）不再全量注入，按「用户基本信息+当前状态+对 user 的关系和态度」挑字段；正文 {{wxContacts}} 的 120 字截断是有意的标题式设计（全文人设另有入口），别当 bug 放宽。
- 微信地图/附近的人六期方向已 2026-12-25 拍板（待开搞）：地图点击命中建筑与角色同权、按各图标大小归一化距离取最近（user 触达余量 16dp×1.4→1.15）；去掉附近人未加好友虚线（保留心情色细实线）；新人改常驻循环扩散波、新消息/打招呼未读改 QQ 式头像弹跳；现代城市参考清单补 hotel（古代 inn、修仙客栈/洞府），老图须重新规划才生效；临时聊天每轮结束要回写页面数据（生成后不渲染的根因）；语音气泡「内心」整行可点。
- 附近刷新与联系人重名定案（2026-12-25）：「串行刷新」开关保留（管串行）——用户明确否决了「删开关改弹窗复选」的提议，各刷新弹窗另加复选「同时刷新附近人状态」（默认勾），并新增「只刷新心情」按钮；刷心情排除本轮新人；附近页计数含转正者并加分类过滤 chips（占一行）；转正头像由陌生人出图回写联系人；重名要合并/关联——现状 promoteToContact 不查同名联系人、AI 生成联系人 appendNewContacts 与扫描关联都只按精确名字匹配且扫描不回写联系人头像/资料，会并存两个同名联系人。
- 微信图片提示词统一已 2026-12-25 随五期实装（0dd77b8）：附近的人 avatarPrompt 跟随「生成结果写法」+ 批量/扫描协议带生图规则引导；别再当待办提。
- 微信同城动态/活动二期设计已 2026-12-25 定稿（待开搞）：`docs/WECHAT_FEED_ACTIVITY_DESIGN.md`（838c1ed）自包含，以它为准别重新设计。要点：顶部「内容版本」是附近模块媒体档位且**提示词层区分不拦截**（文字版协议不出现媒体字段）；动态 5 个 AI 调用全迁 runModuleTask + 新 feedContext，入口在附近的人页 ⋯；**名字即 id**（用户明确：微信里都用名字作 id，AI 对名字敏感对数字不敏感，别再让 AI 抄内部 id）；可发帖的人=本地附近的人+联系人不引入别的陌生人，名单去重；**建群不再自动转正**，附近的人原 id 进群（groupMember 解析）+ 活动群注入【活动信息】+ 新 activityGroupContext；手动选人闪退=ParticipantPickDialog 内层 verticalScroll 嵌套。
- 用户要求过把交付 APK 发邮箱 727350534@qq.com：本机没有现成发信通道（Mail.app 未配任何账号、postfix 默认关），只能走 smtp.qq.com:465 + 用户提供的 QQ 邮箱 SMTP 授权码（非 QQ 密码），发完建议用户撤销该码。
- **任务搞完自动提交（2026-12-26 用户立的长期规矩，全局 CLAUDE.md 同步）**：顺序固定「做完 → 跑测试 → 过了 → 提交」——任务做完、测试跑完且通过后就直接 `git commit`，不用再问；测试没跑、没跑完或没过就不提交，先修或先汇报（用户明说「测试我跑过了」算跑过）。这是对「commit 须明确指令」的常驻授权，派子 agent 跑的活同样适用。只提交本任务改的文件，工作区里别的会话未提交的改动不顺带带走（除非用户明说「全部提交」）；多个功能混在一起时按功能拆提交，拆不开的归主要功能并说明。**push / tag / GitHub Release / 改版本号不在授权内**，仍要用户开口。没做完的半成品不提交。
- 微信世界书设置/附近的人五项修正已 2026-12-26 实装（任务书 `docs/WECHAT_WORLDBOOK_NEARBY_FIX_DESIGN.md` 自包含，4 功能提交 b446487/612076d/e5325a9/22256ac）：去脚本橙色破限警告；「重置为世界书原状」只清该书的排除/强带记录；附近头像**失败才借**关联联系人（成功仍单向回写覆盖联系人，别改成关联即拷）；刷新心情弹窗折叠勾人重生成头像（`regenerateAvatars` 只在心情刷新成功后触发）；世界书扫描未变化先确认（`worldbookUnchanged()` **现算**指纹，不吃点击后就被清掉的 `_worldbookDirty` 缓存；`worldBookView` 抛错按有变化=不弹确认）；空结果按 `ScanResult.duplicates` 分流「没新角色/没发现角色」；关联时附近档案写回 `contact.profile`（读侧那些直读 `contact.profile` 的入口因此拿到新档）。遗留（任务书 §8）：`mergeAiContacts` 重生成仍会覆盖已关联联系人的 profile，两边可能再分叉，另开任务；模拟器手验清单 §4 的 1–7 未做。
- **微信「上下文注入」面板复核铁律（2026-12-26 分支上下文页实炸 5 处后立规）**：写/复核任何模块的上下文面板（说明文案 + 「前往设置」跳转），必须逐条对着**该请求的实际组装代码**验证，禁止照抄相邻模块的入口或想当然外推。具体坑：①微信「我」tab 的世界书设置（`WechatSessionSettings.worldBookIds` 那套）**只喂微信模块材料**（附近的人/地图/附近聊天扫描落档），正文管线（剧情分支 `StoryBranchController` 等）完全不读它——分支的世界书 = 全局未禁用书全集 ∪ 角色绑定 ∪ 分支会话 world_info（`resolve(null)`，StoryBranchController.kt:175）∪ 配角书，正文聊天里会话级取消勾选不影响分支；②「用户身份」不是处处等于正文 persona——微信分支用 `wechatPersona()`（微信昵称+描述）合成；③方向词逐字核对代码边界（「锚点之前」实际含锚点楼、「全体成员档案」实际剔除拉黑）。以后排查各场景上下文面板先拿这条清单过一遍。
