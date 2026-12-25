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

- [ ] **「清除本对话微信业务数据」功能未实装**：一次性清空本对话的微信业务数据（联系人、
      聊天记录、朋友圈、地图数据、附近的人等），微信设置保留；入口建议放「我」页或地图 ⋯ 菜单。
      目前 `WechatStore.readChecked` 读到不可解码的旧/坏数据时只给提示「数据不兼容，建议新建
      对话」（`wx_error_data_incompatible`），提示里指向的这个清理动作还没有。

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
