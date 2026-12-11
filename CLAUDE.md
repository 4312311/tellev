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
