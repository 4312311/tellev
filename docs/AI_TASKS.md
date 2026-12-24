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
三规则：随机生成/转正=压缩叙述流、世界书联系人=骨架、无档案=回落旧文本）。剩余：

- [ ] **附近的人等其他注入点没有独立上下文设置**：临时聊天（NearbyRoundStrategy）、视频号
      评论/活动、钱包等场景的人设注入仍无各自的材料/截断配置——上下文设置目前只有
      mapContext（地图 ⋯ 菜单）与 nearbyContext（附近的人设置页）两份；临时会话对端
      （tempPeer）与活动候选的档案渲染仍是全量 profileText，未接入压缩行。抽出独立设置时
      一并接 `injectChars` 类截断。
