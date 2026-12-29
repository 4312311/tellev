# AI Implementation Tasks

Use this file as the work queue for lower-cost agents. Keep changes inside the
listed modules and add tests for each task.

> **Status note (updated):** Sections 1–2 are backed by unit tests under
> `app/src/test`. Sections 3–6 are implemented in source but their test
> coverage is partial or missing — checkboxes below now reflect reality
> rather than intent. Add the missing tests before striking any remaining
> `[ ]`.

## 1. Storage Compatibility

- [x] Implement PNG/WebP character-card metadata parsing and writing.
- [x] Port SillyTavern character import/export behavior for JSON, PNG, CHARX, and BYAF.
- [x] Parse SillyTavern chat JSONL into typed `ChatMessage` while preserving unknown fields.
- [x] Implement world book parsing including entry flags, priorities, depth, order, and selective keys.
- [x] Implement ZIP backup export/import with path traversal protection.
- [x] Add golden tests using fixtures copied from the SillyTavern baseline.

## 2. Prompt Compatibility

- [x] Port macros: `{{char}}`, `{{user}}`, date/time, random, variables, and extension-provided macros.
- [x] Port instruct mode and context templates.
- [x] Port world info insertion rules and tokenizer-aware context budgeting.
- [x] Port group chat speaker ordering and character-specific examples.
- [x] Add golden tests comparing generated provider payloads against the SillyTavern baseline.

## 3. Provider Adapters

- [x] Finish OpenAI-compatible streaming, cancellation, tool calling, vision, logprobs, and reasoning fields.
- [x] Add Anthropic, Gemini/Google, OpenRouter, NovelAI, Kobold/KoboldCpp, TextGen/Ooba, Ollama, llama.cpp server, Horde, Azure.
- [x] Add image generation adapters for Stable Diffusion-compatible APIs and OpenAI-compatible image APIs.
- [x] Add speech, transcription, translation, search, and embeddings/vector adapters.
- [ ] Add mock-server contract tests for each provider. (partial: only `OpenAiCompatibleAdapterTest` exists)

## 4. Extension Compatibility

- [x] Implement SillyTavern event names and payload shapes.
- [x] Implement slash command registration, autocomplete metadata, execution results, and command piping.
- [x] Implement extension settings storage under the SillyTavern-compatible extension directory.
- [x] Implement virtual `/api/*` endpoints for storage, characters, chats, world info, settings, secrets, and providers.
- [ ] Implement permission prompts for network, storage, provider requests, clipboard, and UI panels. (auto-grant on install + async request/grant flow exist; interactive UI prompts not yet)
- [ ] Add unit tests for the extension layer (`VirtualApiRouter` routing, permission gating, slash-command round-trip, `WebViewJsExtensionHost` shim).

## 5. Native UI

- [x] Replace placeholder screens with production Compose screens.
- [x] Chat: swipes, regenerate, edit, delete, bookmark, attachments, streaming, stop generation, retry.
- [x] Characters: list, tags, folders, import, edit, duplicate, export.
- [x] World: world books, entries, search, activation preview.
- [x] Settings: provider setup, presets, secrets, themes, backups, extension management.
- [x] Tablet: two-pane chat and three-pane management layouts.
- [ ] Add screenshot tests for small phone, large phone, foldable, tablet, dark mode, and long text.

## 6. Security and Compliance

- [x] Add source-code link and AGPL notice screen.
- [x] Add privacy/export warnings for backups and logs.
- [x] Keep secrets in `SecretStore`; never write API keys to plain JSON exports unless the user explicitly chooses that.
- [x] Harden `WebViewJsExtensionHost` with origin checks, capability tokens, and per-extension permissions.
- [x] Add dependency/license report generation before public release.
- [ ] Restrict cleartext traffic to loopback only via `network_security_config.xml` and document the LAN-provider limitation. (config added; LAN HTTPS guidance pending)

## 7. WeChat Map / People Nearby leftovers (2026-12-22)

The feature shipped the same day (design: `WECHAT_MAP_NEARBY_DESIGN.md` §19 has full
context and code anchors). Remaining polish items, each independently shippable:

- [x] Fog anchors hug the canvas edges: fog pills currently land mid-canvas instead of
      spreading around "my position" near the edge band (`core/wechat/map/WxMapEngine.kt`,
      `WxMapRules.FOG_RADIUS` / `FOG_EDGE_MARGIN` and the fogAnchors block in
      `WxMapEngineReal.layout`). Fixed: rays from "me" hit the inset border (`rayToCanvasBorder`,
      `FOG_EDGE_MARGIN` / `FOG_ORIGIN_MARGIN`); edge pills are clamped fully inside the canvas
      (`wxMapFogPillCenterPx`) and drawn above the fog band.
- [x] Place-label collision: adjacent pin labels overlap and become unreadable
      (`feature/wechat/map/WxMapCanvas.kt`; consider label nudging or zoom-gated labels).
      Fixed: pure-function label placement (`wxMapPlaceLabelOffsets`) tries below/above/left/right/diagonals
      and picks the least-overlapping slot; district names use `wxMapDistrictLabelCenters` on the same obstacles.
- [x] Feed post images: `WxFeedPost.imagePath` is plumbed but generation is not wired —
      UI shows a "pending" placeholder (`core/wechat/WechatLocalFeedOps.kt` +
      `WxFeedModule`; reuse the `generateAvatarImage` MediaGenerationRunner path).
      Fixed: background loop fills `imagePath` via `generateAvatarImage` (originalPath) for posts with
      `imagePrompt` and no path (`postsAwaitingImage` / `withPostImage`); failed posts are skipped for
      the session; `WxFeedCards` renders the image file once landed.
- [x] "Send message" / "open group" are placeholders: feed cards only toast for friended
      authors and activity groups have no jump-in entry; needs `WechatScreen` pageState
      wiring (`WxLocalFeedTab` / `WxFeedModule.requestOpenChat`).
      Fixed: `chatContactIdFor` resolves the author contact; `WxLocalFeedTab` opens it via
      `openSingleChat` and activity cards expose a jump button for `groupId`; `WechatScreen`
      closes the module overlays, switches to the chats tab and opens the chat window.
- [x] Knock frequency setting: design allows 0–3 per refresh segment, code hardcodes 1
      (`WechatGreetingOps.MAX_KNOCKS_PER_SEGMENT`); add a settings slot.
      Fixed: `WechatSettings.knockMaxPerSegment` (0–3, default 1) with a WeChat «我 → 附近的人»
      settings page; prompt/flagship landing clamp to the setting (`KNOCK_SETTING_MAX`,
      `clampKnocksPerSegment`), multi-person prompt section and per-segment cap on landing.
- [ ] Release gate: the feature adds two Discover entries — the four-language update
      guides (`assets/guide/update/*.md`) must describe it and `:app:verifyUpdateGuides`
      must pass before the next release.

### 7.1 Remaining after the 2026-12-23 pass (next session picks up here)

Items 1–5 above are done (commits `99eea0d`, `301789e`, `29e1b11`, `36f0431`, `8ee1d3f`).
What is still open:

- [ ] **Release gate（同上）**：发版前按 AGENTS.md 改四语言 `assets/guide/update/{zh-CN,en,ja,ko}.md`
      描述发现页「地图 / 附近的人」入口与用法，跑 `:app:verifyUpdateGuides`；本次未升版本、未建 Release。
- [ ] **动态配图真机/端到端验收**：③ 只接到 `generateAvatarImage` 同款 MediaGenerationRunner 通路并过了
      单测；当时本机生图通路本身不可用，用户明确跳过实测。通路修好后验证：附近动态刷新 → 卡片先显示
      「配图待生成」→ 后台逐张落图回填 `imagePath` → 卡片显示图片。图片落在 `user/avatars/avai-*.png`
      （未裁原图，复用头像通路）；`WechatMediaLibrary.collectAvatars` 按档案字段收集，不会把它混进头像相册。
- [ ] **全量单测**：2026-12-23 收尾时只跑了目标测试（map / UI / feed / greeting / knock 全绿），
      全量 `:app:testMvuValidationUnitTest` 被打断未重跑；下次改码前建议先跑一遍（记得已知 flaky：
      `CreationViewModelPersistenceTest` / `ChatSessionManagementTest` 单跑即绿）。

### 7.2 地图 / 附近的人 二期（2026-12-23 实装完毕）遗留

A–H 全部完成（提交链见 `docs/WECHAT_NEARBY_V2_DESIGN.md` §14.1），交付 `tellev-1.7.1.16-7.apk` 待真机验证。

- [ ] 换一批确认层 → 生成失败「什么都不动」的端到端验证（真实 AI 失败路径只过了纯函数单测）。
- [ ] 陌生人朋友圈赞名单只有「我」；要 AI 写多人赞需扩 §10.5 协议。
- [ ] 地图增量 update 无法把 road/region/description 清空为空串（协议可省字段语义）；如需表达「清空」要扩协议。
- [ ] Release gate（同 §7.1）：四语言更新指引描述二期功能 + `:app:verifyUpdateGuides`。

## 8. 微信会话统一遗留（2026-12-24）

阶段 0-5 全部实装完毕（见 `docs/WECHAT_CONVERSATION_UNIFY_DESIGN.md` 顶部进度，提交
`bc27d56` / `24e65ff` / `4b98bfa` / `d871599`）。剩余：

- [ ] **WechatChatWindow 按职责拆成独立文件**（纯重构，无行为影响）：现 2278 行单文件里装着
      窗口骨架（顶栏 / 通知条 / 输入栏接线 / 多选态 / 长按菜单 / 页内覆盖层，约 1100 行）、
      消息列表与单行布局（`WechatMessageRow` / typing 行 / 头像 / 时间格式化）、以及全部气泡
      （文本 / 图片视频 / 语音 / 红包 / 转账 / 定位 / 引用 / 系统提示 / 通话记录条）。
      按 §9 拆成 `ConversationScaffold` / `ChatMessageList` / 气泡文件；只是搬家不改逻辑。
      用户 2026-12-24 拍板**暂缓**，记此待办。
- [ ] **阶段 5 手工回归**（§17.6 五条路径，模拟器 / 真机）：陌生人自动回复（计时 / 停止）、
      预设模式陌生人（尾注 / 预填 / 话题卡）、正式聊天普通 / 预设 / 视频通话（来电 / 透视 /
      道具 / 帧）、加好友转正（同会话历史完整）、主列表 / 未读 / 横幅。

## 9. 统一档案注入压缩遗留（2026-12-24）

联系人统一档案（WxNearbyProfile）的注入行压缩协议已落地（`WechatGreetingOps.contactPromptLine`，
三规则：随机生成/转正=压缩叙述流、世界书联系人=骨架、无档案=回落旧文本）。
**2026-12-24 复核已处理**（现状表在 `WECHAT_MODULE.md` §11.1）：联系人朋友圈材料删除
（定位外泄行踪）、聊天记录默认关+一次性迁移、模块路径联系人瘦身行（slim，含作息）、
心情刷新材料改组（+聊天记录按刷新名单优先、-世界书）、世界书扫描补角色卡/正文/我、
预设路径双注修复、地点词典带类型注记、设置页重构（开关+说明+数字挂节+弹窗输入）。
剩余：

- [ ] **附近的人等其他注入点没有独立上下文设置**：临时聊天（NearbyRoundStrategy）、视频号
      评论/活动、钱包等场景的人设注入仍无各自的材料/截断配置——上下文设置目前只有
      mapContext（地图 ⋯ 菜单）与 nearbyContext（附近的人设置页）两份；临时会话对端
      （tempPeer）与活动候选的档案渲染仍是全量 profileText，未接入压缩行。抽出独立设置时
      一并接 `injectChars` 类截断。
- [ ] **`feed` 调用读 mapContext（else 回落）**：同城动态生成算附近一侧，材料配置拆分时
      应归入 nearbyContext（`moduleContextSettings` 的 else 分支）。

## 10. 微信数据兜底与清理（2026-12-24）

- [x] **「清除本对话微信数据」已实装（2026-12-25）**：入口「我 → 数据 → 清除本对话微信数据」；
      确认框单独勾选「同时删除本对话的媒体文件」（默认勾）。保留「我」的身份 / 身份来源 /
      本对话设置与微信时钟，其余业务数据全部清空（口径 `WechatDataCleanup.cleared`）。
      文档重写在 `WechatStore.reset` 的一个锁里完成，坏档也能直接覆盖（读坏按空手机处理）；
      `wx_error_data_incompatible` 的提示改为指向该入口。媒体删除只动本文档引用、跳过正文
      媒体记录与仍被其他会话文档引用的路径；`builtin:` / 绝对路径 / 带 `..` 的路径不删。
      故事里已有的 `<wechat>` 内容会在下一次正文同步时重新导入（与新建对话一致）。
      待办尾巴：真机验证媒体删除范围（聊天图 / 通话帧 / 朋友圈 / 头像 / 动态配图），单测已覆盖
      路径收集与坏档覆盖（`WechatDataCleanupTest` / `WechatStoreTest`）。

## 11. 微信世界书/模块提示词三段式遗留（2026-12-25）

实装按 `docs/DESIGN_WECHAT_WORLDBOOK_MODULE_PROMPT.md` 完成（开关、三段式、聊天破限路径
【世界设定】楼层、关键词并入聊天记录、设置页两处迁移）。遗留：

- [ ] 破限路径链路单测缺口：`buildPresetModeModuleMessages` 的三段落位、`presetModeRequest`
      的 wxp-world 楼层与 `worldBooksForEngine` 整链路没有单测——`WechatComms` 没有 JVM
      测试 harness（dataStore/providerRegistry/mediaRunner 依赖重），现有测试只覆盖纯函数
      （`stripWorldScripts` / `worldBookForEngine` / 三段序 / `withPresetModeHead` /
      headerFloors 的 worldText）。要补就得先搭 WechatComms 的假依赖 harness。
- [ ] 实跑验收（设计 §13）：模拟器 API 429 期间无法看响应；额度恢复后按设计验收清单
      （世界书只出现一次、第 0 条【本轮说明】/末条【任务要求】、总字数对比、「回复格式规范」
      排除生效、两处设置页迁移）各过一遍 × 开关两态。

## 12. 微信临时聊天对齐 / 地图修正 / 位置注入（2026-12-25 用户不在场时自行拍板的点）

本轮按用户清单修了 13 项（JSON 壳、临时会话红包/转账/定位/来电、位置注入补齐、地图心情环 /
新人标记 / 坐标横幅 / 命中半径 / 复制信息、刷新串行开关、兜底标注、加好友转圈、新人光圈）。
用户明确「不确定的点先自己定」，以下是拍板记录，待用户复核：

- [ ] **预设模式通话轮不拼位置声明**（`presetModeCallTail`）：视频通话里不需要报位置，
      只加了「世界里的微信」一句。如果希望通话里也更新对方位置，再补 `locationSection` 参数。
- [ ] **临时会话 `[视频来电]` 来电接通了**（`NearbyRoundStrategy.apply` → `withIncomingCall`，
      `contactId = personId`）：来电覆盖层与通话页对陌生人已有分支（顶栏头像 / nearbyCallText），
      但 `WxPendingCall.contactId` 指向陌生人时的接听 / 挂断总结链路没有在模拟器上实跑验证。
- [ ] **`<location>` 对「已转正的人」走联系人记录**（`WechatLocationOps.resolveWho` 联系人优先）：
      临时会话里转正后模型仍写昵称，落的是 `WxContact.placeName` 而不是 `WxNearbyPerson.placeName`；
      地图上联系人取位置用的是哪一份要对一下（`wxMapResolvePeople` 联系人分支）。
- [ ] **兜底打招呼只做了「标注」**（档案卡「本地兜底」标签 + 名字去标点匹配），没有改
      `knockMinPerSegment` 的补人逻辑；用户选的是 B 方案（标注不冒充 AI），A 方案（请求失败才补）
      未做。
- [ ] **转正写互斥没加锁**：`applyFriendAgree` 与在途打招呼轮各自是一次 `store.update`，
      存储层串行；转正瞬间在途回复落下时消息进同一条会话（`nearbyPersonId` 保留），理论上无竞态，
      但没有写针对这个时序的单测。
- [ ] **心情环颜色为灰的联系人**：没有关联附近档案的正式联系人 `mood = null` → `moodCalm` 灰，
      这是「没有心情数据」的正确表现；要给联系人也上心情得另开「联系人心情刷新」。
- [ ] **命中半径公式** `reach = radius × max(1, scale) × 1.4`：地点 26dp → 36dp、人物 18dp → 25dp
      （scale 1 时），空白点击关卡片的区域相应缩小；如果觉得地点「太黏」把 1.4 降到 1.25。
- [ ] **串行开关只管两个刷新按钮**（刷新随机 / 刷新世界书），`createNearby` 本来就是单请求；
      串行时「刷新随机」先把新人落库再刷心情，心情刷新会覆盖新人自带的首帧心情（force=true）。
- [ ] **实跑验收未做**：模拟器 API 额度与时间关系，本轮只过了 2412 个 JVM 单测 + 编译 + 装包，
      没有在模拟器上逐项点过。验收清单：临时会话发红包 → 对方 `[领取红包]` 行能领；临时会话
      `[视频来电]` 弹来电；私聊（预设模式）请求尾注带【位置声明】并返回 `<location>`；
      地图点头像新人光环熄灭、心情环可见、横幅 4 秒消失；⋮ 复制出来的文本贴给 AI 能读懂。


## 13. 微信右滑返回直通桌面（2026-12-25 用户报，暂缓）

- [ ] **微信非根页面右滑返回，App 直接回桌面**（无「确定退出」弹窗、无提示、App 未被杀死）。
      环境：Android 最新版本（16），targetSdk 36。代码里微信 feature 内没有任何 `finish()`，退出 App
      必须经过 `ui/TellevRoot.kt` 的退出确认弹窗；怀疑是预测性返回在「没有 enabled BackHandler 的瞬间」
      由系统执行 back-to-home。候选空洞：微信 180ms 淡出期间 handler 已注销；某子页面打开时
      `WechatScreen.kt` 各层都 disabled 而子页自己没注册 BackHandler（临时聊天 `WxGreetingWindow`、
      底部弹层 / 对话框 showing、软键盘弹出时都要逐个核）。
      待办：列出 Activity → 微信最内层全部 BackHandler 的 enabled 条件与组合顺序，找出空洞；
      候选修法是微信覆盖层挂一个始终 enabled 的 BackHandler 由 `WechatScreen` 按内部栈统一分发。
      用户 2026-12-25 决定**先不查**，以后再搞。五期其余事项见 `docs/WECHAT_NEARBY_V5_DESIGN.md`。

## 14. 微信五期实装纪事（2026-12-25，docs/WECHAT_NEARBY_V5_DESIGN.md 全 6 块落地）

提交：43f8f93（地图）→ 3191b1d（临时聊天回写）→ 6698593（附近页 chips）→ baa1fb1（刷新编排）
→ db94a08（同名合并）→ 0dd77b8（头像提示词）。全量 `./gradlew test` 过；实机验收按 §7 清单
交给用户。以下是实现时自行拍板的点，待复核：

- [ ] **细分行「打招呼」= 我打过 + 对方打过之和**（设计只说「新 / 打招呼 / 有新消息」没定义口径）；
      chips 上两类分开各带数量。
- [ ] **分类 chips 行无条件显示**（不再以「列表有标签」为前提），chips 与标签同时生效；
      chips 带各类数量，「全部」不带。
- [ ] **「创建」弹窗勾「同时刷新附近人状态」时补一轮心情刷新**（此前 createNearby 只建人不刷
      心情）：勾选语义=建人+刷老人心情（排除本轮新人），不勾=旧行为。默认勾意味着创建多一次
      AI 请求，不想要就取消勾选。
- [ ] **「只刷新心情」也带地图门禁**（map == null 报错不跑），与另外两个刷新按钮一致。
- [ ] **scanWorldBooks 返回值改为 ScanOutcome(ok, createdIds)**：串行刷心情的排除名单跨本书
      汇总；并行分支不排除（心情请求发出时人未落库）。
- [ ] **appendNewContacts 的同名去重改为归一化 + 大小写折叠**（旧逻辑 trim 后全等）：行为变宽，
      "lin" 与 "Lin" 现在算同名；REPLACE_ALL 不走这里（维持现状，靠 linkWorldBookNearbyArchives）。
- [ ] **转正合并时联系人的 worldBookRef 为空则补 person 的**（与 linkWorldBookNearbyArchives
      同口径）；person 的 persona / profile 不覆盖联系人已有值（只迁头像 / 作息 / 朋友圈 / 会话）。
- [ ] **新人扩散波颜色**：地图画布用主题色 Wx.brand（设计「与『我』的波同画法、颜色不同」），
      附近列表卡沿用原光圈的 Wx.red；未读弹跳两处同参（500ms 跳 4dp + 1.2s 停）。
- [ ] **临时聊天回写**提炼为 `WxModuleHost.refreshPhoneData(sessionId)`：成功 / 失败 / 取消都回写
      （取消路径包 NonCancellable）；配图回刷经 replyToNearbyChat 新增的 onMediaSettled。
      这条链路没有 JVM 单测（接线层），靠真机验收。
- [ ] **命中并列容差 1e-4**（归一化距离），并列时 person / me 优先；「我」命中圈 18.4dp、
      人物 20.7dp、地点 29.9dp（scale 1）。
- [ ] **弹窗复选按用户修正只加三个**（换一批确认 / 世界书 / 创建——带时间选择的弹窗）；
      未选复选时「换一批」并行分支也跳过心情请求（只发批量生成）。
- [ ] **旧测试改口径**：`promotion keeps the person id even when a same name contact exists`
      改名并断言合并行为（五期 §0#13 明确推翻「同名另建一条」）。


## 15. 微信同城动态/活动二期实装纪事（2026-12-25，docs/WECHAT_FEED_ACTIVITY_DESIGN.md 全 8 块落地）

提交：d842927（A1 闪退）→ 813a08f（A2 媒体档位）→ 9243a88（B1 契约）→ 071beb4（B2 名单）
→ 5979f99（B3 动态迁管线）→ a00d7f5（B4 活动群）→ 35d8dbf（B5 入口与 i18n）。全量
`./gradlew test` 过（CreationViewModelPersistenceTest 偶发红单跑即绿）；待用户按设计 §7
装机验收。实现时自行拍板、待复核的点：

- [ ] **解析只认名字**：`parseFeedDrafts` 对旧协议 `authorId` 形态不再兼容（id 对不回名字名单
      即丢弃）——旧帖（拍板 #12）本来就静默跳过，仅影响刷新当轮的 AI 回复。
- [ ] **同名联系人去重的「档案更全」= persona + relation + 档案明面字段总字符数**（没有更准的
      丰富度定义）；胜者输出保持原联系人列表顺序。
- [ ] **活动群【活动信息】插在系统提示词群成员名单之后**（普通路径）、**尾注优先级声明之后**
      （预设路径）；普通路径的动态 / 我节拼进同一段，预设路径垫 wxp-feed / wxp-me 背景楼层。
- [ ] **去现场落群仅在群已建时**（activity.groupId 非空）：群未建只回填正文输入框，不报错——
      偶遇开场本就允许无群使用。
- [ ] **无会话时的退化**：sendComment / recruit / 开场 / 去现场在 sessionId 为空时退回
      `runModuleGeneration(prompt.joined())` 散装请求（刷新动态要求会话，直接报错）。


## 16. 微信地图七期实装纪事与遗留（2026-12-25，docs/WECHAT_MAP_V7_DESIGN.md 全 10 块落地）

提交：4ebe89f（契约）→ b5045d2（引擎）→ 51d5ea6（底图）→ cf5b0e9（交互）。全量
`./gradlew :app:testDebugUnitTest` 2506 个用例过（CreationViewModelPersistenceTest 偶发红单跑即绿）；
用户已在模拟器过目，无明显问题。实施细节与自行拍板的 9 处偏离见设计文档 §10。遗留：

- [ ] **修仙 / 西幻专属色板**：本期 `xianxia_scroll` / `fantasy_parchment` 都映射到 ancient_ink，
      专属卷轴 / 羊皮纸色板留二期（`wxMapBaseColors` 内 TODO）。
- [ ] **theme / terrain 实际视觉效果**：本机模拟器没有 API，提示词解析与地形几何只有单测覆盖；
      需用真实 API 重新规划一张新图，对照设计 §1「靠海的世界东边真的有海 / 宣纸水墨」再验一轮。
- [ ] **路名沿路切线小字**（设计 §4.2 的可选加分项）未做；主干道不带路名（name = ""）。
- [ ] **LOD 阈值与箭头间距真机手感**：先按 s < 0.75 全隐、0.75≤s<1 只留大地点、s≥1 全显；
      边缘箭头同边最小间距 110dp。真机上如果太密 / 太稀再调这几个常量（都在 `WxMapCanvas.kt` 纯函数区）。
- [ ] 海带深度在「图钉铺到 0.88」时实际只有 0.08（设计目标 0.10~0.18）；实装取可用深度、≥0.06 才画，
      若真机看着太细，可考虑把铺开区间收到 0.12..0.86 换更深的带（需同步改 §4.1 的测试断言）。


## 17. 微信「灰色 / 违法人群」定义改版（2026-12-26 用户拍板并实装）

口径：shade 与来意解耦，按「营生里有没有违法成分」判（报警测试：没麻烦白、难立案灰、直接立案黑；
职业不决定档、行为决定档）。白含合法推销（中介 / 保险 / 老实微商）；灰 = 酒托 / 卖茶叶话术 /
崩老头 / 黑市中介 / 技师私接 92-95-98 / 暗面生活；黑 = 组织卖淫 / 卖春揽客 / 赌局 / 投资盘 /
传销 / 放贷 / 仙人跳，贩毒 / 人口买卖 / 命案默认不生成。配额（2026-12-26 二次改版：概率抽样、
不是硬指标）：黑 0~1（晚上 40% / 凌晨 25% / 白天 10%）；灰 0~2（晚上 {0,1,2}={15,55,30}%、
凌晨 {10,50,40}%；白天 0~1 各半）；至少留 1 白。黑里组织卖淫 / 卖春本人最常见、赌博拉人调低。
点题非空时点题优先、不打印分布行。总开关关 = 只丢 `shade ≠ none`，合法推销照常出现，世界书
扫描同样受约束。实装：批量生成提示词 + 概率配额、解析过滤、扫描协议与过滤、敲门评分 / 兜底
话术、私聊底色说明、i18n 四语言、AI 生成联系人补 `shade`（`WxContact` / 解析 / 合并 / 转正 /
资料页 / 地图）。`app.tellev.core.wechat.*` 913 个用例全绿。遗留：

- [ ] **联系人 ↔ 联系人重名合并尚未并 shade**：同名合并时取先到者；目前只有「转正 / 世界书档案
      关联」会把附近档案的底色覆盖到联系人。
- [ ] **旧档联系人 shade 默认 none**：不写迁移（符合 app 自有存档口径），重新生成联系人时刷新。
- [ ] **动态 / 朋友圈的底色行为只有材料行里一句「底色：…」**：灰 / 黑的人还不会主动在同城动态里
      发招揽帖（例如「新店开业」「兼职日结」），后续需要单独设计发帖动机。

## 18. 微信剧情分支实装纪事与待确认项（2026-12-26，docs/WECHAT_STORY_BRANCH_DESIGN.md P1–P3）

按设计实现 P1 存储与创建、P2 请求与窗口、P3 结算式融入（P4 后续项未做）；用户不在场，
以下自行拍板 / 待复核：

- [ ] **前缀过滤（用户答复「按剧情上下文方式过滤，自己设置要正文哪些内容」）**：创建页默认仍是
      A 全景快照（0..锚点全量），另提供「按剧情上下文设置过滤前缀」开关 + 最近 N 层步进
      （标签过滤模式沿用微信故事设置的 storyContextFilter/Tags）。若希望默认就走过滤，改
      `WxStoryBranchCreatePage` 的 `useFilter` 初值即可。
- [ ] **分支记忆自动摘要**：选「跳过」——分支不跑 `MemoryService.processPending`（避免额外调用与
      sidecar 混淆）；复制主线 header 仍会带走 `tellev_memory_mode` 键。
- [ ] **分支列表入口**：放「发现」页（用户从推荐选项里确认「发现页（推荐）」）。
- [ ] **窗口方案**：独立 `StoryBranchController` + 微信内 `WxSlideOver` 推入层，按 branchId 加载，
      不占正文 ChatViewModel 当前会话；微信覆盖层关闭（离开微信）时控制器 dispose。
- [ ] **设计漏项补议：快照放哪**：`tellev_branch` 原子段表没有冻结快照字段，实装加了
      `protagonistName / profileSnapshot / chatsSnapshot / chatsTitle` 四个快照字段（都放 header
      `chat_metadata["tellev_branch"]`，前缀楼层不打任何私有标记）。
- [ ] **空主线会话**：允许 `anchorIndex = -1` 空前缀创建分支（创建页锚点区显示「该主线会话还没有楼层」）。
- [ ] **融入写回**：新增 `ChatViewModel.appendFloorToSession / removeFloorFromSession`（打开的主线
      走 sessionRuntime 刷新 state；未打开走读盘 + commitChatMutation；主线正在生成时拒绝合并/撤销，
      提示 `wx_branch_merge_main_busy`）。旁白楼 `createdAtMillis` 取主线最后一楼时间（正文时间线续写）。
- [ ] **总结调用**：`runModuleTask(STORY_BRANCH_SUMMARY)` 走现有主 provider / 微信自定义 API 与
      预设双路径；`branchContext` 是独立配置组，但目前 `moduleTaskMaterials` 为空、只有创建时
      冻结聊天记录的天数/条数会读它；设置页 includeKeys 只显示「聊天记录」一节。
- [ ] **模拟器未验项 / 可能需真机调**：分支窗口复用 ChatBubble 时未加载角色卡的 TavernHelper /
      HTML 渲染宿主（ChatBubble 的 tavernRuntime 传空实现），纯文本/富文本样式正常，依赖角色卡脚本的
      HTML 卡片可能不渲染；如真机遇到再决定是否接完整运行时。

- [ ] **「融入完成」跳转正文对应位置**：目前只提示「已融入正文 · 第 N 楼」，未做跳转（正文
      ChatScreen 没有按楼层定位的路由）；需要时可在 TellevRoot 加关微信层 + 切聊天 tab 的回调。

- [ ] **复核修复（2026-12-26 上午，branch2 包）**：分支窗口长按发送键补「重新生成最近回复」确认弹窗 +
      控制器 `regenerateLatestReply`（含最新楼是 user 的补回复分支）；分支窗口改按 app 的 Material 配色渲染
      （停止按钮/气泡/输入栏与正文一致）；分支控制器表提升到 `TellevRoot` 持有，退出微信覆盖层后生成仍在
      后台继续并落盘；补 `tailPrompt/tailContextPrompt` 与 `characters` 入参对齐正文。已模拟器验证：
      正文 vs 分支请求体除预期差异（历史/分支临时条目/微信 persona/正文微信桥尾注）外结构一致。

- [ ] **用户反馈（2026-12-26 上午 branch2 后）「还是有点问题」但未说具体现象**：下一会话先问清现象再复现（重点怀疑：分支楼层编辑/删除/滑动/菜单重生成；陌生人分支聊天记录快照；增量二次合并/撤销；列表长按删除；浅色主题；HTML 卡片）。

- [x] **修：分支窗口只显示思考链、正文消失（2026-12-26 用户实机反馈 + 模拟器复现）**：根因在前端显示层，不在请求/解析。
      用户预设（Meowssiah 系）的 `markdownOnly` 显示正则把 `<summary>/<comment>/<options>` 块转成 ```html
      前端卡片；正文 `TavernHtmlPanel` 在 `tavernRuntime.token == null` 时直接 return（整块不渲染），
      而分支窗口此前给 ChatBubble/StreamingBubble 传的是 `token=null` 的 stub（上一轮「HTML 卡片可能不渲染」的
      怀疑坐实）。修复：`StoryBranchController.messageVariablesJson/messageContextJson` 提供只读变量/上下文快照，
      分支窗口用稳定的合成 `RuntimeToken(sessionId=branchId, generation=0, source="wechat_branch")` 构造
      `TavernMessageRuntime`（消息气泡与流式气泡同改）。局限：分支内前端卡片的交互 `request` 回调 false、
      不接完整扩展宿主/角色卡 TavernHelper，卡片只读渲染（选项按钮点击不会发送）。
- [x] **群聊支持剧情分支（动态里发起的新建活动群等）**：新增 `WX_BRANCH_PROTAGONIST_GROUP = "group"`，
      `protagonistId` = `WxChat.id`（`wxc-…`）；群聊窗口 ⋯ 菜单出现「开启剧情分支」。群聊档案快照 =
      `activityInfoText`（若是活动群）+ 群成员名单与档案；聊天记录快照按 `WechatPromptSlot.GROUP` 媒体档冻结，
      标题「【群聊「群名」的微信聊天记录（· 最近 N 天）】」；临时条目抬头「群聊档案 · 群名」/
      「剧情分支·群聊档案（群名）」；创建页档案标签用 `wx_branch_create_group_profile(_empty)`。
      正文会话仍由创建页选（默认当前正文会话），分支走正文管线，群资料/群记录以临时世界书条目注入
      （模拟器请求体已确认含「群聊档案」条目、不含「角色档案」）。
- [x] **分支后台生成状态 + 并行发起（2026-12-26 用户追加）**：`StoryBranchUiState.unread` + `activityKind()`：
      `THINKING`（正在思考…）/ `STREAMING`（正在流式传输）/ `READY`（最新楼层已生成）/ `FAILED`（生成失败）。
      分支窗口 `DisposableEffect` 调 `setWindowVisible(true/false)`；窗口不在前台时生成完成/失败标 unread，
      首次可见清除。发现页「剧情分支」入口红点 + 发现 tab 角标（控制器表改 `mutableStateMapOf` 供观察）；
      分支列表行显示状态文案 + 红点，打开该分支窗口清未读。各分支控制器独立协程/Job、无全局单飞限制：
      模拟器实测两条分支同时生成（列表同时显示两条「正在思考…」）并先后落盘，后台完成后列表显示
      「最新楼层已生成」；离开窗口后生成继续、重进窗口流式结果在。
- [x] **本轮自行决策**：状态文案定为「正在思考… / 正在流式传输 / 最新楼层已生成 / 生成失败」；红点入口 =
      发现页剧情分支行 + 发现 tab 角标；未读只记录「窗口不在前台的完成/失败」，窗口内错误照旧只走页内报错条；
      i18n 新增 6 键（wx_branch_activity_*、wx_branch_create_group_profile*），列表空态/入口描述补「群聊」。

## 19. 微信地图九期实装纪事与遗留（2026-12-26，docs/WECHAT_MAP_V9_DESIGN.md）

九期把八期的点对点路网整体换成「街区切分即路」的多边形城市底图。提交：
`d9f14a8`（一期城市底图）→ `29a89da / 166a5c6 / 4193bf4 / 4090b3d`（二期：弯路 + 楼型变体 +
海岸退让 + 路名 + 气泡实测宽度）→ `a87c054`（三期：点击回归修复 + 气泡改版）→
`06f3c0e`（五主题 × 明暗 10 套色板）→ `b72a2dc`（古代 / 修仙 / 西幻楼型 + 坡屋顶 + 仙侠土路）→
`0e6dedd`（河裁到陆地、南北海码头、海名标签）。地图子集单测（UiTest / EngineTest /
GeneratorTest / ExportTest）全绿；主工程全量 `:app:testDebugUnitTest` 2563 个用例跑完，仅
`CreationViewModelPersistenceTest` 偶发红（known flaky，单跑即绿，与本次改动无关）。

三期拍板的几处口径（别回退）：

- **「街区本体可点」删掉**：九期一期加的大命中圈按 `d/r` 抢走头像 / 气泡点击，用户拍板恢复
  「只点图标」；打分改为直接比距离（触达半径只决定够不够得着）。
- **气泡**：预览 10 字、纯白底（暗色模式也白）、命中用气泡矩形而不是半宽×0.9 的圆；
  **尾巴指向发送人头像**（凸出气泡 10dp，早期版本藏在白底后面是「没看到凸起」的根因）。
  <1.0× 头像环收起时气泡不画。
- **路名**：两侧街区共用同一个 road 名的切缝才算「有名字的路」，按后缀分档画宽（大道/大街 = 主干道、
  路/街 = 次干道、巷/弄 = 窄支路）；路名在屏幕空间固定 9sp，不随缩放变大。
- **主题**：5 主题各有明暗两套城市色板；建筑继续按类型出不同形态（原型那套统一楼体不照搬）。
- **海名**：`WxTerrain.name` 由 AI 给，只对新图生效。

遗留：

- [ ] **提示词去偏向未验证**（`166a5c6` 把 terrain 示例 `[{sea,E}]` 改成 `[]`）：需真 API 重新规划
      一张新图，确认地貌不再一股脑给 sea/E，同时验二期观感（海岸退让 / 路名 / 弯路 / 楼型）。
- [ ] **五主题 / 坡屋顶 / 海名 / 南北海观感只在模拟器截图层面**：主题可 run-as 改地图 JSON 的
      `theme` 字段逐套看；海名要新图才有。
- [ ] **默认缩放 1.3× 未拍板**：真机看着不对就调 `WX_MAP_DEFAULT_SCALE`。
- [ ] **修仙 / 西幻专属形态仍偏薄**：目前是「古代模板 + 屋顶色相」，传送阵 / 洞天石门等以后再加。
- [ ] 九期各提交**未 push**（需用户开口）；发版仍受 update guide 门禁约束。

### 19.1 2026-12-27 追加（气泡漂移 / 造型 / 路名）

- [x] **气泡随缩放漂移**（用户实测「越放大离头像越近」）：日志实测图钉归一化 x=1.404（世界比视口宽），
      旧落位用「归一化 x × 画布 dp」当锚点再按画布宽钳位，等于拿视口外图钉当基准（偏移被钳到 -238dp）。
      已改**屏幕空间落位**（view.scale/offset 参与），图钉在视口外 80dp 不画气泡；1.3× / 2.08× 实测
      相对偏移 -7.5dp / -7.3dp 稳定。命中矩形与标签避让同步。
- [x] **气泡造型**：尾巴改为两条二次贝塞尔从气泡边缘鼓出指向发送人头像（填充盖住接口描边，
      气泡与尾巴连成一体），不再是圆角矩形旁硬贴三角；几何纯函数 + 单测。
- [x] **路名**：从世界像素层移到屏幕空间固定 9sp（放大不再变大变粗）；路名贴「两侧街区共用同名」
      的切缝，按后缀分档画宽（大道/大街 = 主干道 + 虚线、路/街 = 次干道、巷/弄 = 窄支路）。
- [ ] **地图画幅 / 距离口径 / 海带比例（用户 2026-12-27 两次提出后拍板「暂时不动」，记 TODO）**：现状世界
      1560×3432（2.2:1 竖屏，`WxMapWorld.ASPECT`）、陆地居中 60% 高（竖长方形，城市观感被拉长）、
      S/N 海岸线 0.81H、E/W 0.805W（海带仅约 19%）；用户嫌「海有点小、横短竖长」，且确认这不是
      实际地图的样子（真实地图各向同性、竖屏只是窗口）。
      附带一个口径问题：`normDistanceMeters` 把 dx / dy 同乘 metersPerUnit（未按 2.2 画幅折算），
      比例尺又只按宽度算——同一屏幕长度，南北向代表的米数只有东西向的 1/2.2，
      用比例尺量南北向的路会量出标注距离的 ~2.2 倍。
      候选：A 画幅 2.2→1.9 + 海岸线 0.72（海≈28%）；B 只加大海（0.70/0.72）；C 只改画幅；
      D 陆地 60%→70% 减少郊区空白；E **距离口径按画幅折算（dy × ASPECT）+ 陆地轮廓有机团块化**
      （小改、不动画幅，观感立刻不像被拉长，距离数字与视觉一致，推荐先做）；
      F 各向同性重做（真地图做法，竖屏变窗口，≈ 九期底图整层重调，建议与「导出给别的 AI 重画」合并做）。
      改动都在 `WxMapWorld.ASPECT` / `Terrain.coastCoord` / `LAND_HEIGHT` / `WxMapLayoutMath.normDistanceMeters`。
- [ ] **P0 点击四项用户尚未回报结果**（图钉→地点卡 / 头像→人物卡 / 气泡→打招呼 / 空白→关卡片）；
      我已在模拟器确认气泡不再漂移、可正确贴住头像。
- [ ] **五套主题 / 海名 / 南北海 / 坡屋顶**：仍未由用户逐项过目；主题可 run-as 改地图 JSON `theme`。

## 20. 附近人动态/活动四项（2026-12-27 实装）

用户四项：建群图标更醒目 + 点击置灰 / 删群后活动自动结束 / 活动发布加性别筛选（仅提示词、不做代码限制）/
白色皮肤下剧情分支页面白底浅字。

- [x] **活动性别筛选**：`WxActivity.genderFilter`（any / maleOnly / femaleOnly / ratio）+
      `maleRatio` / `femaleRatio`（1~9）；发布弹层四选 chip，ratio 档出男女步进器；召集提示词加
      【性别要求】+ 候选行标性别，task 要求按性别挑、不够少挑；**不做代码过滤**（AI 挑错就错了）。
      活动卡 meta 与活动群【活动信息】同步显示。提交 3aa5cf0（复核清理 94d4e88）。
- [x] **建群按钮**：满员后实心品牌绿 + 呼吸闪烁；点后 `WxFeedModule.buildingGroup` 置灰「建群中…」
      直到请求结束，成功变「已建群」，失败恢复可点。提交 3aa5cf0。
- [x] **删群结束活动**：`deleteChat` → `WechatActivityOps.withChatsRemoved`（过滤会话 + 结束对应
      活动 + 清 groupId 单趟）；删普通会话不动活动。测试覆盖。提交 3aa5cf0 / 94d4e88。
- [x] **剧情分支配色**：分支窗口此前把 App 的 `appColorScheme` 盖在微信皮肤底色上，白皮肤 + App 深色
      时白底浅字、输入栏发黑；改为直接继承微信页已提供的调色板 M3 方案。提交 5d581d4。
- [x] **复核清理**（94d4e88）：词条去重（复用 `wx_activity_building_group`、`wx_gender_male|female`）、
      `genderLabel` 复用 `normalizeGender`、人数/比例共用 `CountStepper`、比例读侧收敛 `genderRatio`、
      删群单趟、`publishActivity` 去死默认值。

遗留：

- [ ] 分支窗口配色三组合模拟器手验未做：App 深色 + 微信经典白 / App 浅色 + 经典白 / 夜间皮肤。
- [ ] 呼吸闪烁让整张活动卡每帧重组（可改 `graphicsLayer` 绘制阶段读值）；`_busy` 全局闸下其他
      活动动作（召集 / 去现场）被静默吞掉，需 per-activity 运行状态统一反馈。
- [ ] 活动性别筛选真机流程未验：发布（四档 + 比例）→ 召集 → 看请求提示词 / 报名结果。

## 21. 微信地图十期实装纪事与遗留（2026-12-27，docs/WECHAT_MAP_V10_DESIGN.md）

十期解决九期遗留观感：道路直弯分级、暗色板对比度、COMMON 组古代变体、古代楼画法
（屋脊/重檐/台基/等级瓦色）、现代楼细节、码头小船 + 路河桥面 + 心情图例收起、user 头像点击、
`+N` 随缩放展开。提交：`9e71926`（道路）→ `28c56a3`（暗色板）→ `7837e0b`（楼体 + 船桥）→
`bf6858d`（图例）→ `31d6a56`（点击 / +N）→ `86caed3`（二次重做，见下）。

**二次重做（`86caed3`，用户「效果非常好」确认）**：用户对照参考图指出「弯的居多 + 楼跟路一起歪」。
根因：① 14px/500px 高频短波（局部斜率 ~17°）；② 弯曲强度 `warpAmt` 乘在主弧振幅上，
强度梯度本身在过渡带制造 ~11° 额外斜率（实测 ∂x/∂y=0.198）；③ `boxCorners` 四角各自 warp，
楼被剪成平行四边形；④ 片区切缝取质心连线方向（任意角）。修法：主弧波长拉到 ~5200px 全域同幅、
删短波；`warpAmt` 只调 6px 肌理波；楼体只 warp 中心、四角刚性；切缝法线吸附正交轴（±3°），
郊区格子倾角 ±10°→±5.7°。模拟器两张老图验收：繁育司/青岩寺/明德书院楼体方正、路网成方格、
局部缓弧 3~4°。单测新增全图局部斜率上界 / 主干道近轴 / 郊外长弧累计位移；全量套件绿
（known flaky 单跑即过）。

遗留：

- [ ] 真机观感未验（模拟器已过）；弧线平/弯只调 `WxMapCityMath.warp()` 的振幅与波长。
- [ ] 船 / 桥缺带河地图数据，未做视觉验收（代码与几何在，等新图）。
- [ ] 暗色四套色板观感未逐套看（切暗色模式，单测只覆盖色值）。
- [ ] 十期各提交未 push（需用户开口）；九期遗留（画幅 / 海带比例待拍板、提示词去偏向未验证）仍在。

## 22. 地图惯性滑动 + 郊区山林带（2026-12-27 实装）

用户三点体验反馈：滑动没有惯性「不丝滑」、郊区只剩绿点点太空旷、纵向比横向长（第三点记 TODO，见 §19）。

- [x] **惯性滑动**：拖动手势挂 `VelocityTracker`（只喂单指轨迹），松手速度 ≥ 300dp/s 起滑、
      按 exp(-t×3.2) 指数衰减（`wxMapFlingStep` 纯函数，撞世界边界该轴速度清零 + 越界余量交回弹），
      低于 80dp/s 收滑走硬夹位 + 320ms 回弹；手指按下 / 双击先取消滑行。
- [x] **拖动性能（「不丝滑」另一半根因）**：标签避让 / 片区名避让 / 命中目标原本 keyed on 精确
      `view`，手指每动一像素就整份平方级重算；改 keyed on 量化缩放档位（`wxMapQuantizeScale`
      1/8 步进，`qInvScale` / `lod`）+ 头像环几何改读 `wxMapRingScale`（只在 1.5 / 2.2 门槛跳变）
      + 未读气泡落位改 `derivedStateOf`（结构相等不向下游传播）+ 变换层 `graphicsLayer` 改
      lambda 形式（平移只在 layer 阶段生效）。渲染仍用精确 scale。
- [x] **郊区山林带（不依赖 AI 地貌）**：`wxMapTerrainNoise`（三层正弦互扰 + seed 相位，
      seed = `wxMapSeed(map.id, FEATURE_BACKDROP)`，`WxMapLayout.seed` 新字段，不入存档）分档：
      ≥ 0.52 铺大片绿坡（径向渐变椭圆，相邻格子连成片），≥ 0.63 再叠山脊三角剪影；
      颜色走主题色板 `cc.hill / hillLight`（10 套主题各自协调），压在树点 / 田块下面，
      仍按 `t`（离内容区距离）向雾淡出，且不进陆地 / 海。
- [x] 单测：`WxMapUiTest` 补 fling 三例 + 量化 / 头像环档位两例；新增 `WxMapOutskirtsTest`
      （噪声值域 / 确定性 / 种子差异 / 两档覆盖）。

### 22.2 2026-12-27 山林带重做（用户否决首版：「全都是绿色包围了、整那些绿色三角形」）

首版按格子噪声分档铺绿（≥0.52 铺、≥0.63 叠三角），实测覆盖率 46% 的郊区面积、半径大于格距
必粘连——整圈绿毯 + 每格一个同款三角。重做口径：

- [x] **只长在局部峰上**：网格（步长 0.1）3×3 严格局部峰，`wxMapMeadowPeaks`（地面噪声，
      阈值 0.56、封顶 4 个）出草地锚点，`wxMapRidgePeaks`（错相噪声 `wxMapRidgeNoise`，
      阈值 0.55、封顶 3 个）出山峰锚点；一个都不到阈值时保底取全局最高峰，任何图都不会光秃秃。
- [x] **草地**：多层径向渐变绿斑，半径 0.13~0.22 画布宽，只成簇不连毯。
- [x] **山体**：主峰 + 两侧矮宽峰的三角剪影（后侧半透明）+ 左坡暗面 + 亮色脊线，
      朝向 ±0.25rad 微抖，峰高 0.055~0.16 画布宽随噪声值变化——读作「小山，而非一排三角」。
- [x] 锚点离世界边线内缩 0.10（`WX_MAP_PEAK_EDGE_INSET`），峰体不会被裁一半；仍只落在
      陆地 / 海之外的郊区，按离内容区距离向雾淡出。
- [x] 单测重写：峰集非空 / 封顶 / 确定性 / 降序 / 阈值；离线原型按整世界 1.7 跨度复验观感。
- [ ] 真机观感仍待用户过目。

遗留：

- [ ] 惯性滑动手感未真机验证（衰减 3.2 / 起滑 300dp/s 偏快偏慢调 `WX_MAP_FLING_*` 常量）。
- [ ] 山林带阈值 / 峰数（`WX_MAP_MEADOW_MIN/MAX`、`WX_MAP_RIDGE_MIN/MAX`、峰高与斑半径在
      `drawOutskirtsTerrain`）看好不好看直接微调。

### 22.1 2026-12-27 楼体压出园区（江棠宅反馈）

- 现象：园区里贴边摆的副楼（模板 `du≈±0.36` 的比例位）四角越过园区轮廓、压到路上；
  用模拟器真实存档复现，16 个园区里 7 处楼体出界，最大 29.7px（江棠宅本例 16.9px）。
- 根因（双叠加）：① `inscribedBox` 的保底尺寸（62 / 56）直接用 `max()` 给出，窄地块上可以比
  地块本身还大；② 园区轮廓随 warp 大弧弯、楼体是刚体（十期口径），贴边模板的 ~10px 余量
  被 warp 差（局部可达 ~30px）吃掉。
- 修复：`inscribedBox` 保底放不下就继续按 0.84 缩；`addBox` 宽深按中心偏移收口
  （`(1-2|du|)` 可用空间）；`placeProps` 收尾在 **warp 后的园区多边形**里收敛——出界角就
  把楼朝最近园内点平移回来（只动位置、不破方正，≤6 轮）；刚体四角数学上移到
  `WxMapCityMath.boxCorners`，渲染（`WxMapCityCanvas`）与收敛共用一份。
- 单测：`building boxes never poke outside their park yard`（6 个 seed × 10 地点，全部楼四角
  必须在园区轮廓里）；真实存档复现脚本验证出界清零（脚手架已删）。

## 23. 地图命中重做 + 头像详情卡按钮（2026-12-27 用户反馈实装）

用户三点反馈：① 放大后点图标 / 头像「没点上也能触发、点重叠头像点到别人」；
② 点头像直接进打招呼会话不该有，要手动点进；③ 详情卡「发消息」要像附近的人那样
（打招呼 / 发消息 / 回复 三分支 + 未读数字角标）。

- [x] **命中几何改回视觉形状 + 指尖探针**：旧实现命中圈 30~41dp（图钉图标才 12dp），
      放大后点空白也触发；现在目标 = 画出来的圆 / 矩形（圆章 r12dp + 名字条矩形、头像 r12dp、
      +N 气泡 r10dp、雾团药丸实测矩形、回复气泡矩形），手指余量统一由 `WX_MAP_HIT_PROBE_DP = 8dp`
      探针加；pick 改「探针覆盖面积最大者胜」——放大后 5/7 槽头像互相重叠时，点到哪个的
      面积大就选哪个（用户口径「手指碰到边缘就算、多个取最大碰触面积」）。
- [x] **点头像一律只开详情卡**（删掉 `knockKeys` 直达打招呼会话分支）；敲门 / 未读在卡片按钮上体现。
- [x] **个人卡按钮三态**：已转正 → 发消息 + 正式私聊未读角标；未转正 → 有招呼/聊过/未读 →「回复」
      否则「打招呼」，未读数字角标 + 有未读或未看敲门时外圈红色呼吸环（与新附近列表卡同一套组件）。
- [x] 单测：`WxMapUiTest` 改/补 place 图标+名字条、手指探针边缘判定、重叠头像最大面积、雾团矩形；
      全量 `:app:testDebugUnitTest` 绿（`CreationViewModelPersistenceTest` known flaky 单跑即过）。
- [x] **点击头像开到别人的卡（2026-12-27 用户实测：星河雅苑公寓最大缩放下点最上面的男性头像，
      开的是下方一位甚至没与他重叠的女性）** → **真根因：点击回调吃的是过期命中表**。
      `pointerInput(Unit)` 只在首次组合启动、之后不重启，闭包一直捕获进入地图那一刻的 `targets`；
      放大后 targets 已按新 qInvScale / ringScale 重建，点击却仍拿 1.3× 时的旧几何比对（模拟器实测：
      2.08× 时点头像圆心完全没反应/点错人，日志里命中圆心还停在 1.3× 的 3 槽位置，"我"偏移 61px
      而正确应为 37px）。图钉的命中位置与缩放无关，所以只有人物头像（及名字条 / 气泡这些按
      invScale 收进内容坐标的形状）点错。修法：`rememberUpdatedState` 让点击回调读**当前**的
      targets / people / placesByName。**叠罗汉 z 序修正保留**（这是独立正确的判定改进）：pick 改
      两层判定——①触点落进哪个画出来的形状就判**画在最上面的**那个（targets 按绘制顺序插入，
      列表末尾 = 最上层，倒序找第一个命中）；②都不在形状里才用 8dp 探针兜底、覆盖面积最大者胜；
      targets 插入顺序对齐渲染（未读气泡矩形排到头像前、雾团「我」排到区域头像前）。
      回归用例 `overlapping ring avatars resolve to the one drawn on top`；模拟器最大缩放实测
      点谁是判谁（点上层头像圆心/左缘都得本人、点下层露出的月牙得下层、点图钉开地点卡）；
      `WxMapUiTest` 全绿、全量 `:app:testDebugUnitTest` 绿。旧遗留（未细说现象的排查入口）留档如下：
      - 真机 / 模拟器日志：在 `onTap` 里临时打 tap 坐标 + `wxMapPickTarget` 结果 key（`WxMapCanvas.kt`
        的 detectTapGestures），对照点击位置和命中几何；
      - 候选目标几何：`targets` 构建块（圆章圆 + 名字条矩形、头像 r12、+N r10、雾团药丸矩形、
        回复气泡矩形）；头像中心偏移用 `qInvScale`（量化档位）而渲染用精确 `invScale`，
        极端档位差 ~1dp（环半径 38dp 时 ~4px@3x）；
      - 若「点头像进了会话」：很可能是**未读回复气泡矩形**抢了覆盖面积。实装几何：
        气泡上行中心 y = -(环半径 + 12 + gap + 13)，含 2dp 余量后底缘约 -（环半径+12+gap-2）；
        ≥1.5× 环半径 30、≥2.2× 环半径 38 时，与环顶头像（中心 -0.5r，上沿 -0.5r-12）只剩
        ~2dp/重叠缘——探针 8dp 同时碰到宽 ~100dp 的气泡矩形，覆盖面积远大于头像圆，就被
        reply 抢走直接进会话。修法：person 圆心距 tap ≤ 头像半径+2dp 时直接判 person（压过
        reply），或把气泡矩形下缘再缩 2dp；先让用户确认现象再动；
      - 若「点了没反应」：探针 8dp + 头像 r12 = 20dp；看是不是点在头像**描边/动画外扩环**上
        （动画位移不参与命中，newReply 弹跳会离开命中圆 4dp）。
      调参：`WX_MAP_HIT_PROBE_DP`（8dp）、`WX_MAP_AVATAR_SIZE_DP`（24dp）、`WX_MAP_HIT_PROBE_GRID`（9×9）。

## 24. 附近的人打招呼口径 + 动态状态单源化（2026-12-27 设计定稿，2026-12-28 已实装）

用户真机反馈汇总 → 全量详设见 **`docs/WECHAT_NEARBY_STATUS_SYNC_DESIGN.md`**（自包含，可直接按 §9 顺序实装）。
拍板口径速记：

- 「打招呼」= 对方发来消息且我**从没回过**（临时会话/转正私聊都算）；回过之后对方再发 = **「新回复」**，不顶横幅、不归「新招呼」。
- 横幅「N 人给你打过招呼」只数没回过的人；点头部横幅只清 `knockSeen`，**不拉满** `readMessageCount`（必须手动打开会话）。
- 被拒（我发加好友被拒）后**冷 1 个刷新段**（`rejectedSegment` 此前从未被读，本次真正生效）。
- 敲门提示词分组：没回过 = 「主动打招呼/第一条消息」；回过 = 「主动发新消息」，注入该人临时会话最近 6 条 +「接着对话」措辞；本地兜底只补没回过的人。
- 卡片/档案面板/资料页统一标签行：好友｜N 条新招呼（红）｜**N 条新回复（蓝，新增）**｜待回复｜聊过｜世界书｜新朋友圈 ×N；名称行改 FlowRow 防挤（真机「新朋友圈×N 被裁掉」的根因）。
- 地图点头像：**有动态档案（含 contact→linked 找回）直接开档案面板**，只有无档案的普通联系人开地图小卡（新增 `WxMapPerson.archivePersonId`，不动 `nearbyId` 语义）。
- **动态状态单源**：附近档案 = 唯一权威（新增 `WxNearbyPerson.placeSetAtMillis`）。剧情地点事件、私聊/群聊 `[定位]`、心情刷新全部写档案；`effectivePlace` 对有档案联系人委托档案解析（地图/feed/聊天位置声明/正文回写自动统一）；`contactDefaults` 降级为档案作息的派生缓存（覆盖写）且只兜无档案联系人；心情刷新落档后触发正文 `<location>` 回写。
- 复核发现并纳入：**群聊 `[定位]` 现状被丢弃**（`applyReplyLocations` 只看 `chat.contactId`，群聊为空）→ 本期补按 `ParsedLine.sender`（显示名）归属落档；群聊位置声明 `WechatLocationPrompt.groupChatTailSection` 同改统一解析。
- 刷心情提示词加位置一致性硬规则：正文/聊天里已出现的最新位置优先，`placeName` 须一致；没依据留空维持现值。
- 联系人资料页补只读「TA 的近况」动态区（心情/近况/地点/最近动态/朋友圈红点+标签行），实时读同一份档案。

实装收口：9 个提交，已 push（HEAD 3fed809）。2026-12-28 后续批次又改了两处与本节的标签口径：
「新朋友圈 ×N」改为「+N」，「保留」标签从「我的标签」行并入状态标签行且支持 × 删除（见 §25）。

## 25. 附近的人 / 地图交互批次（2026-12-28 用户逐条反馈实装）

提交：`90f861c`（附近的人 + 群 + 文字版弹窗）、`fa749e4`（地图筛选与定位光圈）、`b05a2a5`（删卡片分支按钮）、`abe6d2d`（提醒条胶囊按钮）。

- **待回复过滤分类**：分类 chips 顺序 全部｜聊过｜新招呼｜新生成｜待回复｜已转正。口径沿用 `nearbyAwaitingReply`（对方打过招呼 + 已看过 + 我没回 + 会话未结束 + 未转正）。新增 `NEARBY_CAT_AWAITING`，计数与 `nearbyInCategory` 同步；单测在 `NearbyCategoryFilterTest`。
- **保留标签**：渲染进名称旁状态标签行（`WxNearbyTagState.keep`），「我的标签」行只留其它标签；点「保留」出右上角 ×，再点删除。删除调用 `WxNearbyModule.dismissKeepTag`，同时落 `WxNearbyPerson.keepSuppressed = true`——换一批不再默认勾选、不再自动补回（用户拍板「删了就永久算」）；手动加回「保留」时清抑制。用户标签筛选 chips 仍从 `person.tags` 派生。
- **新朋友圈标签**：`wx_nearby_new_moments` 文案由 `×%1$d` 改 `+%1$d`（用户把乘号误看成删除叉号），四语言同时改。
- **手动建群默认开「AI 帮我想回复」**：`WechatViewModel.createGroup` 落 `topicCards = true`，与活动群一致。
- **文字版隐藏头像重生成区**：内容版本 = 文字版时，「刷新状态」「刷新世界书陌生人」两弹窗不渲染「同时重新生成头像」折叠区（文字版 `avatarPrompt` 为空、无配图）。
- **附近卡片「分支」按钮删除**：聊天窗/临时会话的创建提醒条是主入口，卡片底部不再重复；活动卡的「分支」pill 保留。
- **分支提醒条按钮**：右侧「去创建 / 查看」从纯品牌色文字改为品牌色实底白字小胶囊（用户反馈看不出可点击）；两条横幅统一。
- **地图筛选面板**：顶部「仅角色」右侧加「筛选」chip，点开浮出与附近页同款分类 + 用户标签 chips（选中后可叠加，点地图空白 / 再点 chip 收起）。过滤在 `WechatMapPage` 侧用纯函数 `wxMapFilterPeople` 完成：只筛有附近档案的人，无档案的普通联系人恒显示；聚焦目标被筛掉也强制留图。计数 / 标签从「地图上有附近档案的人」现算。单测 `WxMapFilterTest`。
- **地图定位高亮**：从附近卡片点位置跳地图，320ms 居中飞行保留；到达后目标地点图章 + 人物头像各播 3 圈品牌色光圈约 2.4 秒，页面顶部浮出「名字 · 地点」小条约 4 秒后消失。`WxMapFocusTarget` 扩 `personKey / placeName / label`；雾团里的人同样播光圈。
- **复核结论（不改）**：活动群聊天上下文始终注入【活动信息】（标题/说明/地点/开始时间/发起人/报名者/状态），与聊天记录窗口（最近 N 条）互不影响，手动发起与 AI 发起走同一活动表、同一 `buildActivityGroup`；开场白落库为纯文本是设计使然（`<wechat>` 只是输出协议标签，历史注入不依赖它）。
- **未处理**：附近详情页「看朋友圈」崩溃无法在模拟器/当前代码复现，用户判定为旧版本问题，作废。

## 26. 话题卡行浮动半透明（2026-12-28，23221a8）

用户白主题观感反馈两轮：先报「绿色胶囊融合白色很奇怪」，看完透明描边版后要求「这一行别把消息盖住，行和胶囊都要半透明」。终版：

- 话题卡行从输入栏上方固定位改为浮在消息列表底部（`Box(weight(1f))` 内 `align(BottomCenter)`），**行本身完全透明**；
  LazyColumn 在卡片行显示时底部 `contentPadding = 48.dp`，最后一条消息能完整滚到行上方、不被遮。
- 胶囊：亮色 = 品牌绿 16% 半透明底 + 55% 绿描边 + 深绿字（`brandPressed`）——滚过的消息从胶囊下透出；
  暗色 = 保持原样（30% 绿底 + 55% 描边 + 白字）。
- 隐藏条件不变（生成中 / 输入框有内容 / 多选时不显示）；视频通话页共用本组件、不带浮动位。
- 单测：全量 `:app:testDebugUnitTest` 绿；模拟器亮色实测滚动时消息从行下透出、最后一条不被遮。

## 27. 附近「聊过」chip 红点收窄 + 发现页红点单源化（2026-12-28 用户实报后实装）

两个用户实报现象、同一个病根——「红点口径挂在错误的位置/来源」：

- **「聊过」有红点、点进去没有待回的人；点开「新招呼」里的人后该红点消失**：修正前 chip 红点用全局
  `nearbyHasUnread`（任何未转正的人有未读就亮），「新招呼」的人按定义自带未读 → 必然顶亮「聊过」红点；
  打开临时会话把未读拉满后红点又跟着灭，看起来像「聊过」和「新招呼」没分开。实为分类成员分开、灯没分开。
  修正：新增 `nearbyChattedNewReplyCount`（`WxNearbyModule.kt`）= `wxNearbyTagState.hasReplied && newReplyCount > 0`，
  与卡片「N 条新回复」蓝标同源；未转正读打招呼会话未读、**转正读正式单聊 `unread`**（此前转正好友来消息 chip 红点完全不亮）。
  `nearbyHasUnread` 本身不动（发现页附近提醒仍用它）。提交 `60505762`，单测 `NearbyCategoryFilterTest`。
- **发现页「地图」/「附近的人」红点乱**（刷新地图后「发现」有灯、地图行没灯；点进地图灯不消，切「我」再回来才消）：
  根因是底部灯用一颗 `discoverDot` 事件布尔，被附近页 5 个刷新动作 / 动态墙刷新 / 地图生成与重生成 / 正文新地名
  共用，清除却只有「tab 变成 2」那一下——而地图/附近是发现页上的浮层，tab 一直是 2，浮层里刷新后
  `LaunchedEffect(tab)` 永远不重跑。且底部灯与行灯是两套口径，刷新地图成功不产生待规划地名 → 灯亮行不亮。
  修正（用户拍板方案 A「灯跟着行走」）：
  - `wxDiscoverDotState(data, branchActivity)`（`WechatMePages.kt`）现算三行灯：附近行=新人没看过/未看敲门/招呼未读
    （`WechatGreetingOps.nearbyReminders`），地图行=附近提醒∪待规划地名，分支行=后台生成/未读；底部「发现」灯 = `any`。
  - **删除 `discoverDot` 事件灯与死字段 `nearbyUnread`**（只写不读、注释承诺的「进页清零」从未生效）：
    刷新本身不再点灯（刷新≠有新东西）；内容消费后自然灭（规划完地名/逐个看过/看完分支），不再有「切 tab 清零」。
  - 地图首次生成/重生成成功后只保留胶囊闪烁引导 `nearbyHint`，不再点发现页灯（用户拍板「不点灯」）。
  - 「附近的人」行红点口径：**逐人消费才灭**（用户拍板），进页不清。旧档里的 `discoverDot`/`nearbyUnread` key 由
    `ignoreUnknownKeys` 静默忽略。
  - 单测：新增 `WxDiscoverDotStateTest`（安静档不亮 / 新人亮附近与底部 / 待规划只亮地图行 / 远方区域不算 /
    规划后灭 / 分支亮）；`WechatLocationOpsTest` 的红灯断言改为断言「新地名落成 `planned=false`」。

## 28. 世界书扫描建档补地点/作息 + 附近地点显示兜底（2026-12-28 实装）

用户实报：当前角色卡生成地图后，附近的人地点全是「未知」。诊断：那批人是「刷新世界书陌生人」扫进来的——
扫描协议不产地点、落档也不拷 `draft.placeName` / `draft.routine`；地图生成只给通讯录联系人发 `contactDefaults`，
不覆盖 `nearbyPeople`；扫描新人又被同轮心情刷新显式排除（V5 §3.2）。证据：`sess-a6814465` 3 人
`source=worldbook`、`placeName=""`、`routine=null`，而地图 15 个地点俱在；对照 `source=generated` 的人都有地点与作息。

实装两处：

1. **显示兜底** `WechatRoutine.displayNearbyPlaceName`：作息回落 → 档案 `placeName` → 已关联联系人的
   `effectivePlace`（含 `contactDefaults` 作息）。替换附近列表 / 附近档案面板 / 同城动态个人卡 / 地图个人卡 /
   打招呼窗口 / 联系人资料「TA 的近况」的显示读法；提示词组装仍直读存档值（与 `effectiveNearby` 同口径）。
2. **扫描建档补地点**：`WechatNearbyScan.buildPrompt` 加【地点词典】与
   `location/home/work/hangouts/homeStatus/workStatus/hangoutStatus` 输出字段；
   `WxNearbyModule.scanWorldBooks` 传本地地点表，落档经 `WechatNearbyGenerator.resolveScannedPlacement`
   （location 注记剥离、routine 过白名单；AI 没给时回落已关联联系人的 `contactDefaults` + 当前作息地点），
   并写 `placeSetAtMillis`，本时段先显式显示、下一时段再按 routine 回落。
3. 顺带：心情刷新「没依据就留空（维持现值）」加例外——当前地点为空的人按作息 / 人设补一个，避免扫描老档永远空着。

口径：**既有已扫出的空白档案要靠下一次「刷新附近人状态」补**（扫描对已初始化角色不会重出）；新扫描即时带地点。
单测：`WechatNearbyScanTest`（词典与输出字段 / 解析）、`WechatNearbyGeneratorTest`（`resolveScannedPlacement` 三例）、
`WechatRoutineResolverTest`（显示兜底四例）。

## 29. 删除联系人解绑附近档案 + 共用头像保留（2026-12-28 实装）

用户实报：删除联系人后附近的人还在（可接受），但头像没了；并问反过来删附近的人会不会留下不一致。
根因：转正时联系人**复用附近档案的头像路径**（联系人 id = 附近档案 id）；`deleteContact` 把附近档案里指向
同一路径的引用清空并无条件删文件。更麻烦的是 `promotedContactId` 悬空：档案仍被当成「已转正好友」——
卡片「发消息」经 `openSingleChat` 新建一个联系人已不存在的空会话、「看朋友圈」指向已删联系人、
打招呼 / 加好友被 `promotedContactId != null` 挡住，成为删不掉也聊不了的状态。

实装：
- `WechatContactMerge.removeContact`（纯函数，删联系人共用）：旧口径清理联系人会话 / 朋友圈 / 关系；
  `detachMissingContacts` 把关联附近档案解绑为普通陌生人（`promotedContactId=null`、
  `greetedMe/greetedByMe` 复位——会话已随联系人删除，避免假「待回复」），人设 / 位置 / 头像引用保留；
  头像只删「没有任何联系人 / 附近档案再引用」的（`referencedAvatarPaths`），共用头像不悬空。
- `detachMissingContacts`：幂等清理悬空转正标记 + `contactDefaults` 孤儿条目；`openNearby` 进页自愈旧档；
  「重新生成全部联系人」（REPLACE_ALL）换联系人后同样解绑，并只删无人引用的旧头像。
- 数据层防线：`deleteNearbyPerson` / `blockPerson` 拒绝已转正档案（UI 本就隐藏入口），防止只剩联系人半份。
- 单测：`WechatContactMergeTest` 新增 3 例（解绑 + 共用头像不删 + contactDefaults 清理 / 独占头像可删 /
  detach 幂等）。

口径（用户 2026-12-28 确认）：**删除 ≠ 拉黑**——删掉的世界书角色下次「刷新世界书陌生人」可以重新建档，
本来就是设计如此，不当问题。遗留（未实装）：①删除非转正的附近人不删头像文件（孤儿文件留在
user/avatars/，不可见）；②拉黑（`nearbyBlocklist`）目前只作用于随机生成与敲门，世界书扫描不读它，
拉黑的世界书角色仍会被重扫建回来——是否要让拉黑也挡扫描，待拍板。

## 30. 地图「筛选」改下拉 + 再点退出 / 一级「全部」复位（2026-12-28 用户实报后实装）

用户要求：①地图顶部「筛选」的选项从盖地图的浮层改成下拉；②已选中筛选时再点「筛选」要**退出筛选**
（此前只收起面板、筛选不失效，除非进面板点「全部」）；③点一级菜单「全部」时「筛选」按钮要回到未选中。

实装（`WxMapCanvas.kt`）：
- 下拉改用 `DropdownMenu`（纸面底色 + 14dp 圆角 + 边框/投影，分类 FlowRow + 分隔线 + 用户标签 FlowRow，
  自动换行），**非聚焦弹层** `PopupProperties(focusable = false)`：弹层不能再吞掉对 chip 的点按；
  页内保留透明层负责「点地图空白收起」。
- 「筛选」chip：有筛选时再点 = 清空分类/标签并收起；无筛选时 = 开/关下拉。chip 选中态只看
  「是否有筛选」（展开本身不算选中）。「全部」「仅角色」「家」/类型 chip 点击都会收起下拉；
  一级「全部」同时清空附近人的分类/标签，回到全量。
- 真机模拟器已验：开下拉 → 选「新招呼」→ 再点「筛选」→ 复位到「全部」、chip 取消高亮；
  选完再点一级「全部」同样复位且下拉收起。

## 28. 外围街道渐隐距离拉长（2026-12-28 用户口径）

用户：外围街道离建筑还不远（按建筑长宽 100 的比例，约 100 出头）就淡到看不清；要求「至少 150 以后才逐渐消失」。
路段 alpha 全在 `WxMapCityMath.renderSegments` 现算（布局不进存档，改公式对既有地图立即生效，无需重生成）：

- 渐隐起点 `fadeStart` 195/260（小街/主干道，离街区中心）→ **270/350**——扣掉街区半径后离建筑外沿约 180/260 才开始变淡；
- 渐隐跨度 340 → **380**（更平缓）；
- 山体衰减：`hStr > 0.22 起 ×(1-1.9×超出)` → **`hStr > 0.30 起 ×(1-1.1×超出)`**（山边路不再秒没）；
- 外围格子路 `outer` 系数 0.68 → **0.85**（不再一出生就淡三成）。
- 桥面绘制仍只给 alpha ≥ 0.4 的强路段补桥（`WxMapCityCanvas.drawBridges`，与渐隐无关）。

修订（2026-12-28，用户拍板按 B：白路样式不动、只看距离，最终看不见可接受）：
- 渐隐起点 270/350 → **380/460**（离街区中心；≈离建筑外沿 290/370，约 3 栋楼宽）；
- **最低可见度**：先降到 0.35 并保持一段（到 740/820 之前不再继续淡），最后 120 收尾归零，总消失点 1020/1100；
- **删除山体衰减与外围 0.85 折扣**：山只淡地形不拦路，郊区格子路与城里同一口径；
- 「两栋楼之间的路更清晰」本来就是这个口径（透明度只看到最近一栋楼的距离，不是到城中心的距离），未改。
- 用户否决过的改法：加深路缘（方案 1，会改变城里路风格）、远处转细灰线（A，暂不使用，作为 B 不足时的后手）。

## 31. 微信叠层改序：从哪儿来回哪儿去（2026-12-28 用户实报后实装，方案 B）

用户实报：附近的人卡片点地址跳地图，返回落到了「发现」页；要求「从哪儿来回哪儿去」，并要求排查同类。
根因：模块层（附近/地图）原与朋友圈/媒体库同级、彼此平铺——附近跳地图要先把附近页关掉，
返回只剩最底下的 tab（发现）。同类的还有「模块里发消息→聊天→返回落聊天列表」「地图内嵌附近页
回调只接了 4 个（地址/资料/分支入口死链）」「模块内分支页『前往设置』被仍开着的附近/地图盖住」。

实装（用户拍板方案 B，2026-12-28）：
- **根层叠层顺序改为（下 → 上）**：Scaffold → 附近 → 地图 → 聊天窗口 → 朋友圈 → 媒体库 →
  剧情分支 → 视频通话 → 资料页 → TA 的朋友圈 → 攻略各层（`WechatScreen.kt` WxSlideOver 组合顺序）。
  BackHandler 声明顺序同步按叠层重排（后组合优先）。
- **附近「看位置」/「去地图」不再关附近页**：只置 `showMap = true` 叠上去，返回退回附近，
  页签/筛选/滚动全保留（`WxSlideOver` 用 AnimatedVisibility，层一关内容就移出组合）。
- **`openChatFromModule` 只开聊天窗口**：不再关模块层、不再把 tab 拨回 0；关掉聊天回到来源模块页。
- **地图内嵌附近页接线补齐**（`WechatMapPage.kt`）：`onOpenStoryBranch` / `onOpenBranchWindow` /
  `onOpenContactProfile` 转宿主回调；「看位置」= 收起内嵌页 + 本图聚焦（新增 `onFocusPerson`，
  宿主置 focusPersonId/nonce，复用既有飞行/光圈/浮条）；「去地图」= 收起本层。
- **让路机制**：模块页拿到 `chatOpen`（聊天窗口盖在上面、本页还活着）——页内返回键与错误条让给
  聊天窗口，否则内层 BackHandler 晚注册会抢走顶层聊天窗的返回、两边抢错误流（两边各消费一半的旧坑）。
- **「前往设置」往返纳入模块层**：`openWechatSettings` 收 nearBy/map 并记进 settingsReturn*，
  回程先恢复模块层再恢复分支层（分支仍盖在模块上）。
- **补 TA 的朋友圈页自己的返回键**（顺带修的同类）：此前系统返回会落到资料页的 BackHandler，
  把底下资料页关掉、本页悬空，再按一次退出微信。

回归点（模拟器手验清单）：①附近卡片看位置→地图→返回=附近（页签/筛选保留）→再返回=发现；
②附近/地图/动态「发消息」→返回=来源页；③地图胶囊进附近→地址看位置=内嵌页收起+飞图；
④附近/地图内敲门窗口→分支创建→前往设置→返回=设置可见、回程叠层还原；⑤聊天里点朋友圈通知仍是朋友圈盖在聊天上。

补丁（2026-12-28，用户反馈「断头路」）：B 把外围路调亮后，郊区格子路在区块边界外的
几何断点（像素级确认：尽头仍纯白）变成显眼白线断头。`renderSegments` 对 `outer` 段沿
raw 线段两端各 taper（200，短段按段长 35% 折中）内渐出——线在断点前已看不见；城里路
（尽头都是交汇）不动。

**用户实报「越改越垃圾」（2026-12-28 晚）**：B 之后城区外沿一圈小路变成「中间白、两边灰」的
灰框/灰带（红框截图）。像素证据：路面白 `#FFFFFF` 只比纸面 `#F8F4EC` 亮 7 个色阶、路缘
`#E4DCCB` 暗 20 个色阶——不透明度 60% 时白芯只剩 4 阶（看不见了）、路缘还剩 12 阶（灰框还在）；
再叠加每 48px 一段圆头端帽、透明度重叠处再加深，就出现一截白一截灰的斑驳。
**结论：B 的「降透明度让白路变淡」手段本身不成立，到此为止。**

**已换方案 A（2026-12-28 晚实装，用户拍板）**——远端换画法而不是调淡白路：
- `WxRoadSeg` 新增 `far`（0 = 城里白路，1 = 远景细灰线）；`renderSegments` 按离街区中心
  380/460（小街/主干道）起、260px 内把 `far` 从 0 推到 1，`alpha` 只剩整体可见度
  （细灰线清晰保持到离中心 1280/1360，之后 160px 淡回纸色）。
- `WxMapCityCanvas.drawRoads`：路缘宽度 `lerp(caseW, 2.2~3.6, far)`、白芯 `lerp(fillW, 0, far)`
  （收没了就不画）、路缘色向「远路线色」（`roadCase` → 中心虚线色 60%，浅色纸是深灰、深色纸是米灰）
  过渡；`alpha` 通过颜色收向纸面实现（不再用半透明叠画）。`far=0` 的城里段与旧版像素级一致。
- 配套：桥面 / 行道树 / 中心虚线 / 路名只在城里段出现（`far` 门控）；仙侠土路用
  `alpha × (1-0.85·far)` 保持原来的出城渐淡；导出 JSON roads 增加 `far`；绘制次序说明同步。
- 端点收笔（outer 断头）改为只对 `far > 0.15` 的灰线段收——城里白路不再被收笔拖进半透明鬼影。
- 单测 `WxMapCityMathTest.far roads switch to the thin line style before fading out`：
  `far∈[0,1]`、`far=0` 段 `alpha=1`、必须存在 `far>0.9 且 alpha>0.9` 的远景段。
- 调参入口仍是 `renderSegments()`（`styleStart`/`styleSpan`/`greyUntil`/`fadeSpan`）+
  `drawRoads` 的 `farTone`/`farCaseW`。layout 每次渲染现算、不进存档，改公式对既有地图立即生效。

**二修（2026-12-29，用户实报两件事）**：
- **断头没修掉**：上一版收笔门槛是 `seg.outer && far > 0.15`，而断头往往发生在「还是白路」
  （far≈0~0.1）的段上，全被跳过——白线仍是 5px 满白硬截断。改为**通用端点判据**：
  端点 18px 内没有别的路经过、且离任何街区/楼体边界 >26px → 认定「野外断头」，200px 内把
  `far` 推到 1（细灰线）再 `alpha` 淡进纸面；旁边有路（交汇）或贴着楼 → 不收笔（城里断口）。
  不依赖世界观、不看离城距离猜（离城距离在密集图里分不出交汇和野外）。
- **右边路接不到滨海大道**（用户问「为啥不延伸过去」）：两套路网各自生成、没有公共端点。
  新增「接街」：端点朝外方向走 ≤240px 内能碰到滨海大道线（`seaSignedDist=0` 陆侧 2px）的，
  沿直线把路延长过去；途中若穿过任何街区/楼体则放弃。延长段按位置取画法（近城白路、深处
  细灰线）。接上的端点不再收笔。用 `WxMapCity.roadSegs` 一起绘，无额外数据。
- **白线加长**（用户：建筑周围白线不长）：过渡起点 460（小街）/560（主干道）、过渡长度 320px，
  细灰线清晰保持到离中心 1280/1360。
- 单测新增：`suburb roads extend to the coastal highway`（带东侧海的世界必须存在端点落在
  海路线上）、`open road ends taper instead of hard-cutting`（存在 alpha<0.3 且 far>0.5 的
  收笔段、且有 0.3~0.9 的过渡带）。

## 32. 分支三件：结束分支 + 静音起点修正 + 小总结标签包裹（2026-12-29 实装）

用户复盘分支总结逻辑时拍板的三件事，全部实装：

- **结束分支**：`WxBranchMeta.endedAtMillis`（0 = 进行中）。分支窗口顶栏加「结束分支」
  （确认弹窗说清后果）；结束后只读——输入栏换成说明条、融入正文/撤销按钮隐藏、聊天/
  生成/总结/撤销/切卡/编辑/删除全部在控制器入口拦掉。**结束后主角的微信聊天对主线恢复
  可见**（用户拍板：结束 = 人回到主线，不用总结完才解锁）。列表 desc 加「已结束」、
  正文横幅/聊天窗「分支进行中」横幅、发现页不再算进行中。
- **静音起点修正**（用户指出旧口径不合逻辑）：旧 =「进行中就把主角从分支创建时刻起的
  微信聊天全藏」，总结完恢复可见、继续分支又整体藏回去，来回翻转。新 = 藏的起点改成
  「最后一次并入正线的分支楼层时刻」（`branchMuteCutoffMillis`），已总结给主线听过的
  时间段保持可见，只有总结点之后的新聊天被藏；从未并入过回落创建时刻。摘要性知识靠
  主线旁白 recap 楼永久保留，不受静音影响。
- **小总结标签包裹**（用户提的预设兼容）：用户的预设带「小总结」机制且各预设包裹标签
  不同，主线正则只认自己那个标签。分支总结落主线时（预设模式）扫预设开启条目里含
  「小总结」字样的正文，抓成对 `<标签>…</标签>`：名字像总结类（总结/summary/recap/plot/
  剧情）优先，否则取出现最多的（`WechatStoryBranchSummary.detectSummaryTag`）；扫到的
  标签在融入确认页显示让用户核对（`wx_branch_merge_tag_hint`），回顾正文用
  `<标签>回顾</标签>` 包裹落主线（`buildNarratorMessage(summaryTag=…)`），metadata 记账
  不变。扫不到 = 按旧旁白格式落，行为不变。

单测：`WechatStoryBranchTest` 新增 3 个（标签识别偏好/兜底/缺省、旁白楼包裹、结束后
停止静音 + 静音起点推进）。
