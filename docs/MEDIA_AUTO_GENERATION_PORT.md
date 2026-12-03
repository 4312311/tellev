# media-auto-generation 原生迁移 · Handoff

SillyTavern 插件 media-auto-generation（`4312311/media-auto-generation`，本机开发副本在
`~/game/SillyTavern-Launcher/SillyTavern/public/scripts/extensions/third-party/`）核心链路的
Android 原生迁移。一期已于 2026-12-03 完成并合入 `master`（提交 `6ecfcf2`…`458a71a` 区间，
M1–M6 六个里程碑）。本文是后续会话 / 其他机器接手的入口文档。

## 核心架构决策（不要推翻）

- **永不修改消息 content**：`[image]…[/image]` 标签保留在消息文本中，LLM 上下文天然正确。
  这替代了插件的三块复杂度：出口还原正则脚本、LLM 伪造 mag-* HTML 的 sanitize、
  流式 MutationObserver 微任务重放（对抗 ST 每 chunk 重写 DOM）。
- 媒体状态在 `MediaGenerationStore`（`user/images/media-gen/<sha256(sessionId)>.json`），
  record 主键 `sessionId:messageId:occurrence`；`promptHash` 仅作队列冷却/并发锁 key
  （同消息内同 prompt 第 2+ 次出现加 `#N` 后缀，移植自插件 `seenInThisMsg`）。
- 渲染切分发生在 UI 侧（segments 从 `:message_render` 子进程回来之后），
  `TavernRenderSegment` 跨进程契约不变；无 record 的标签回退为原文显示（不吞内容）。

## 模块地图

| 文件 | 职责 | 插件对照（index.js） |
|---|---|---|
| `core/media/MediaTagScanner.kt` | 标签双分支正则、思维链守卫（区段扫描防蛇形匹配）、HTML 属性守卫、occurrence/hash、declare 关联 | L87/110-139/191-282/4483-4554 |
| `core/media/MediaPromptPipeline.kt` | `[%style%]`/`[Shot 1]` 三分支前缀、后缀、`[%beauty:x%]`、风格循环游标（发出即消耗）、角色特征注入、JS 兼容 simpleHash | L520/799-871/883-1010 |
| `core/media/ComfyWorkflowSurgery.kt` | 引号 `%key%` 占位符、放大链注入终端节点、LoRA 链尾插入/旁路删除 | L675-778/2770-2961 |
| `core/media/MediaGenerationQueue.kt` | 串行队列，任务内部取消不杀 worker | L554-573 |
| `core/media/MediaGenModels.kt` / `MediaGenSettingsStore.kt` | 设置/配置档/记录模型；持久化在 `extensions/media-auto-generation/settings.json` | defaultSettings |
| `core/media/MediaGenerationStore.kt` | 会话级媒体记录 + 级联删除 | galleryManifest |
| `feature/chat/MediaGenerationCoordinator.kt` | 定稿扫描 → 守卫 → 入队 → 生成 → 落盘 → StateFlow；冷却/失败表/并发锁 | processMessageContent/generateViaComfy |
| `feature/chat/ChatDisplayEntry.kt` | segments → text/media 切分（纯函数可单测） | — |
| `feature/chat/MediaSlotCard.kt` | 气泡内媒体卡：三态占位/成图（复用 ChatBubbleImage）/重试 | mag-placeholder/mag-media |
| `feature/chat/MediaPreviewSheet.kt` | 聊天工具栏 BottomSheet：按记录预览 + 未生成过滤 + 跨会话图库多选删 | 媒体预览浮窗/图库 tab |
| `feature/settings/MediaGenSettingsScreen.kt` | 设置详情页（路由 `settings/mediagen`） | 7 tab 浮窗的子集 |

生成执行复用 `ComfyUiAdapter`（POST /prompt → 轮询 /history → /view），per-job
`ComfyUiSettings` 由 preset 经 `toComfyUiSettings()` 构造；`fetchLoras/fetchUpscaleModels`
直连 `/object_info/*`（原生无 CORS，比插件省掉 `--enable-cors-header`）。

## 一期未迁移（二期候选）

视频生成（ComfyUI VideoCombine + 原生播放器，超时 300s 分档）、流式即时预览
（当前流式期间标签以原文显示，定稿后落地）、风格图裁剪编辑器、`[RENDER:*]`、
`[InitialVariables]`、`<#escape-ejs>`、`LAST_SEND_TOKENS` 等计数变量、AI 输出侧模板执行、
自动回复 tab、请求日志 tab、多 ComfyUI 地址簿。

## 验证状态与清单

- `./gradlew test` 全绿（1302 tests，含 22 个 mediagen 测试；`MediaGenerationCoordinatorTest`
  用 FakeComfyAdapter 走完整触发→生成→落盘链路）；`assembleDebug` 通过。
- **真机/模拟器 E2E 未跑**：模拟器 AVD `tellev` 已建好，App 已装（`app.tellev.debug`），
  待配置 ComfyUI 地址（模拟器内宿主机 = `10.0.2.2`）后验证：
  1. 设置 → 媒体自动生成 → 连接拉 LoRA/放大列表 → 粘贴 API 工作流（带 `"%prompt%"`）→ 开总开关
  2. AI 输出含标签 → 占位卡 → 成图 → 复制 prompt/重新生成/放大
  3. 思维链里复述标签不触发；同 prompt 多图各自生成；3 分钟冷却拦截
  4. 删楼层/删会话 → 媒体文件与记录级联清理
  5. 工具栏媒体入口 → 预览过滤「只看未生成/失败」→ 重试；图库批量删

## 已知坑

- `tools/i18n_consolidate.py` 在当前 master 会因 41 个预存缺失 key 报错退出
  （`chat_attach_image` 等手补进 strings.xml 未回填 tsv）。新文案现状：同时写
  `_i18n/media_gen.tsv` + `translations.tsv` 和四语言 strings.xml + `core/i18n/S.kt`
  （S.kt fallback 里 `$` 要转义 `\$`）。脚本修复缺失 key 后重跑不冲突。
- `CreationViewModelPersistenceTest.closeFlushesBeforeAnImmediateReopen` 在全量并发下
  偶发失败，单独重跑即过（非本次改动引入）。
- 用户手配正则（非默认正则）是实际使用形态：`tagRegex` 从设置贯通到渲染切分
  （`MediaGenerationCoordinator.tagRegex` → `ChatViewModel.mediaTagRegex` → split），
  改扫描逻辑时不要绕开这条链。
- 渲染 split 与扫描的一致性依赖「显示文本未被 regex 脚本改写标签」；regex 改写标签的
  消息会回退原文显示（安全降级，不会错图）。
