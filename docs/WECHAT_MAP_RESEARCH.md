# 微信「地图 / 附近的人」阶段 0 调研落点清单

2026-12-22 由 4 个只读调研 agent 产出，供 §18 契约与 M1~M7 实现 agent 直接引用。
行号以 `717c4eb` 为准，实现时以符号名为准、行号仅作定位提示。

## R1 导航 / 存档 / 组件落点

### 1. WechatScreen.kt — 子页机制

没有 sealed class 的 pageState；子页靠一组 `rememberSaveable` 状态位 + `WxSlideOver` 推入层 + 对应 `BackHandler`，按组合顺序控制优先级。

- 状态位声明区：`feature/wechat/WechatScreen.kt:179-196`（`meSubPage`、`openChatId`、`showMoments`、`showMediaLibrary`、`crushOverview/…`、`profileContactId`）
- 子页打开：`WechatScreen.kt:464/479/483/539/555/565/577/589` 各层 `WxSlideOver(visible = 状态位) { XxxPage(viewModel, data, onBack = { 状态位 = false/null }) }`，写在 Scaffold 之外（盖住顶栏+tab）
- 退场动画撑住：`:293-294` `lastChatId` 模式
- 顶栏显隐：`:306-353`，只有「我」子页让位；底部 tab `:354-372` 无条件组合
- BackHandler 链：`:248-258`，后组合的优先
- 发现页调用：`:406-410` `2 -> WechatDiscoverPage(viewModel, onOpenMoments = { showMoments = true }, onOpenMediaLibrary = { showMediaLibrary = true })`
- 横幅跳子页先例：`:276-282` `openMomentsRequest` StateFlow + `LaunchedEffect`

### 2. WechatViewModel.kt — 状态与 AI 请求范式

- 类签名 `:105-125`：`class WechatViewModel(dataStore: StDataStore, comms: WechatComms, settingsStore: WechatSettingsStore, store: WechatStore, secretStore: SecretStore, storyBridge: WechatStoryBridge? = null, storyWorldInfoBudget, enabled, ttsRuntime/ttsPlayer)`
- `:127-128` `private val _data = MutableStateFlow(WechatData()); val data: StateFlow<WechatData> = _data`
- `:882-891` `private suspend fun updatePhone(transform: (WechatData) -> WechatData): Boolean`；`:140` `readPhone(id)`
- 子页状态先例：`:234-268` `VideoCallSession`；`:201-205` `_busyChats`；`:309-312` `AvatarBatchProgress`；`:326-327` `_pendingDialog`
- 最短「调 AI 并落盘」例子 `:1276-1290` `fun initializeWallet()`：busy 位 → `viewModelScope.launch` → `comms.initializeWallet(id)` → `reportError(result.error)` → `_data.value = readPhone(id)`；Comms 侧 `WechatComms.kt:1251`
- `:747` `setTimeManually(millis)`；`timeSync: StateFlow<TimeSync>` `:477`
- 会话 id：`_sessionId`（`:564` 绑定写入 `storyBridge?.sessionId = targetId`，`:525` 解绑置 null）
- `:2350` `saveContact`、`:2339` `updateContact`、`:2365` `deleteContact`（连带删单聊 / 朋友圈 / 关系 / 头像文件 `:2375-2384`）
- `:2469` `createGroup(name, memberIds)`、`:2489` `saveGroup`
- `:2190` `markMomentsSeen()`、`:2198` `publishMoment`
- `:3290` `updateSessionSettings`

### 3. WechatModels.kt

- 消息类型常量 `:30-38` `WX_MSG_TEXT/IMAGE/VIDEO/SYSTEM/VOICE/REDPACKET/TRANSFER/LOCATION/QUOTE`（字符串 const，不是 enum）
- `WX_MSG_LOCATION` 消息体：复用 `WxMessage.note`（街道地址，`:255`）/ `targetName`（地点名，`:257`）；渲染 `WechatChatWindow.kt:1231/1359/2072`
- `WxContact` `:144-225`：id, nickname, remark, gender, relation, persona, avatarPath, characterId, avatarPrompt, avatarOriginalPath, avatarPoseIndex, blocked, source("manual"/"ai"), tts* 多个, callBackgroundPath；`displayName()` `:224`
- `WxMessage` `:227-284`：id, senderId, senderName, type, text, inner, declare, mediaStatus, mediaPath, mediaFormat, posterPath, mediaError, createdAtMillis, floorIndex, fromAi, amount, note, targetName, durationSec, quoteSenderId/quoteSenderName/quoteText, shares, claims, actionState, callId, act, xrayPrompt
- 群 = `WxChat`（`:343-356`）`type = WX_CHAT_GROUP`（`:18`），`groupName`、`memberIds`、`messages`、`unread`；`WxGroupAvatar(data, chat, size)` WxKit.kt:674
- `WxUserInfo` `:359`（nickname/avatarPath/description）；`personaSourceId` `:698`；`withPersonaCopied` `:744`；`personaDiffersFromPhone` `:761`
- `WxRelationship` `:599-627`（milestones ≤50）；`relationships: Map<String, WxRelationship>` `:703`
- `WechatData` `:657-714`：userInfo, contacts, chats, moments, momentsRefreshedAt, momentsUnread, nowMillis(:677), storyTimeMillis(:683), clockMigrated, sessionSettings(:690), storyImports, personaSourceId, relationships, relLogs, wallet, videoCalls, pendingVideoCall
- `:718-719` `val timeSynced get() = nowMillis > 0L`；`WxData.contact(id)` `:716`
- `WechatSessionSettings` `:500-517`：worldBookIds(:501), worldBookExcludedEntries(:503), worldBookExtraEntries(:508), worldBookAlwaysInject(:513)
- `WxRelationshipMilestone` `:582`（kind/title/timeMillis/detail/quote/source）；`WX_MS_MEET = "meet"` `:538`

### 4. WechatStore.kt

- `:27-31` `Json { ignoreUnknownKeys; encodeDefaults; prettyPrint }`
- 路径 `:35-42` `<root>/wechat/<sanitize(sessionId)>.json`；废纸篓 `.deleted/`
- `:44` `read`（缺失/失败回 `WechatData()`）；`:53-56` `decodeDocument`（`normalizeLegacy` + `withCommentNos`）；`:58` `write`（JournaledFileWriter + Mutex）；`:71-89` `update(sessionId, transform)`；`:113` delete；`:137` exists
- 新顶层字段只需在 `WechatData` 加默认值，Store 不改

### 5. proguard-rules.pro

`app/proguard-rules.pro:18-25`：`-keep,includedescriptorclasses class app.tellev.**$$serializer { *; }` / `-keepclassmembers class app.tellev.** { *** Companion; }` / `-keepclasseswithmembers class app.tellev.** { kotlinx.serialization.KSerializer serializer(...); }`——通配覆盖，新类零改动。

### 6. WxKit.kt / WxIcons.kt 组件

- `WxSlideOver(visible, modifier, content)` `:1360`
- `WxActionSheet(onDismiss, items: List<WxActionSheetItem>, cancelText, modifier, onSelectItem)` `:1038`（ModalBottomSheet 封装；项目没有叫 WxBottomSheet 的组件）
- `WxCell(title, modifier, onClick, leading, desc, trailing, showDivider, dividerInset)` `:357`；`WxCellsGroup` `:317`
- `WxBadge(count, modifier, dot, ring)` `:489`；`WxIconChip(icon: WxIconData, tint, size = 28.dp)` `:414`；`WxIcon` `:139`
- `WxTopBar(title, modifier, onBack, subtitle, titleAnnotated, onSubtitleClick, actions, overlay)` `:163`；`WxTabBar` `:253`
- `WxAvatar(file: File?, name, size, modifier, corner)` `:556`；`WxAvatarRing` `:609`；`WxMeAvatar` `:762`；`rememberWxAvatarFile(contact)` WechatMePages.kt:164
- `WxPrimaryButton(text, modifier, enabled, destructive, tonal, onClick)` `:813`；`WxTextButton` `:850`；`WxTextField(value, onValueChange, modifier, placeholder, singleLine, minLines, maxLines, enabled, readOnly, keyboardOptions)` `:863`；`WxSearchBar` `:438`
- `WxDialog(onDismiss, title, text, content, confirmText, onConfirm, confirmEnabled, dismissText, onDismissConfirm, destructive, dismissDestructive, middleText, onMiddle)` `:909`
- `WxSectionTitle` `:426`；`WxBorderedCard` `:342`；`WxInputBar` `:1454`；`WxBanner` `:2062`；`WxBubbleMenu` `:1802`
- 没有统一 WxLoading 组件（busy 态零散用 `CircularProgressIndicator`）
- 子页骨架 `WechatSubPage(title, onBack, content)` WechatMePages.kt:813
- 图标：`WxIcons.kt:60` `class WxIconData`；`:471` `private fun wxIcon(source: String, vararg paths: String, translationX, fillType): WxIconData`；样例 `:298` `val WxIcDiscover: WxIconData by lazy { wxIcon("outlined-discover", "M12 20.8a8.8...") }`（24 视口 SVG path）

### 7. Compose Canvas 先例

- 缩放+平移+遮罩：`WechatContactsPages.kt:432-475`（`.pointerInput(Unit) { detectTransformGestures { _, pan, gestureZoom, _ -> … } }` → `graphicsLayer(scaleX/Y, translationX/Y)` → `Canvas` EvenOdd 压暗）
- 全屏 Canvas：`WechatVideoCallPage.kt:1837/2931/4180`；拖动小窗 `:4263`（`detectDragGestures`）+ `:4284` `drawBehind`
- 仪表环：`WechatRelationshipPage.kt:376/757`

### 8. WechatDiscoverPage

`WechatMePages.kt:117-156`：签名 `(viewModel, onOpenMoments, onOpenMediaLibrary = {})`；`LazyColumn` 唯一 `item(key="moments")` 里一个 `WxCellsGroup` 两条 `WxCell`（朋友圈 `:129` trailing `WxBadge(data.momentsUnread, dot = true)`；媒体库 `:138` `showDivider = false`）。

## R2 位置协议 / 注入通道落点

### 1. syncWithStory 调用链

- `TellevRoot.kt:342` `wechatViewModel.onStoryChanged(chatSession)`；`WechatScreen.kt:225/975`、`WechatMomentsPage.kt:140` `resyncStory()`；`WechatViewModel.kt:640` `onStoryChanged` → 800ms 防抖 → `:666` `syncStory(messages)` → `:672` `comms.syncWithStory(id, messages, readChatId, mediaScope, onMediaSettled)`
- `WechatComms.kt:1315` `suspend fun syncWithStory(sessionId, messages: List<ChatMessage>, readChatId = null, mediaScope = null, onMediaSettled = {}): StoryMerge?`
- `:1326` `store.update(sessionId) { current -> var merged = WechatReplyAssembler.mergeStory(current, messages, tier) … holder[0] = merged; merged.data }`；`:1337-1344` pendingVideoCall 处理；**钩子插在 `holder[0] = merged` 之前**
- 抽块：`WechatReplyAssembler.mergeStory(data, messages, mediaTier)` `:504`；`WechatReplyParser.extractReplyBlocks` `:506`（正则 `WECHAT_BLOCK` `:100`，`THINK_BLOCK` `:92` 来自 `MessageReasoning.block` `core/model/MessageReasoning.kt:10`）；`routeBlock` `:794`；`parseBlock` `:612` → `parseMessageLine` `:1018`
- `nowMillis` 推进：`WechatReplyAssembler.kt:693-700`（正文时钟，可倒退）；`WechatComms.kt:579-583`（手机回复，只进不退）；`:1559`、`:1832`

### 2. STORY 槽默认文案

- `WechatPromptKit.kt:742` `fun initialStoryWechatPrompt(tier, worldBookImageRules = false): String`；接线 `WechatPromptSlots.kt:97`
- `<wechat>` 块写法原文 `:810-816`；消息类型逐条 `:818-852`（`[定位]` 在 `:842`：`"  * [定位]：写「地点名称|详细地址」。"`）；朋友圈块 `:801-809`
- `<game>` 包裹说明不在 STORY 槽，在预设模式尾注 `:2117-2121`；`<think_nya>` 只在 `MessageReasoning` 正则，抽块前剥掉
- `WechatPromptSlot` 全值（`WechatPromptSlots.kt:39-107`）：JAILBREAK/SINGLE/CALL/GROUP/STORY/AI_CONTACTS/CONTACT_AVATAR/PROXY_SEND/MOMENTS/TIME_TAG；`promptText(slot, worldBookImageRules)` `:163-164` = 用户预设文本或 `slot.defaultText(...)`

### 3. 回复协议

- 行格式 `[HH:mm] [类型]发送人: 内容`；`TYPE_TAG` `WechatReplyParser.kt:124-127`（含 `定位|位置|location`）；`parseLines(reply): List<ParsedLine>` `:564`；`ParsedLine` `:30-61`（sender/text/type/time/…/note/targetName/…）
- `parseMessageLine` `:1018`；`buildTyped` `:1091`，定位分支 `:1130-1134`（`targetName = parts[0]`，`note = parts.drop(1).joinToString("|")`）
- 聊天提示词：`initialSingleChatPrompt` `WechatPromptKit.kt:401`、`initialGroupChatPrompt` `:537`；`[定位]` 说明 `:426-429`；代码侧尾注 `chatReplyFormatReminder` `:1257-1272`；槽位 vs 尾注取舍原则 `:1828-1836`
- 朋友圈：`extractMomentsBlocks` `WechatReplyParser.kt:431`，行正则 `:411-413`，`blockAttrs` `:485`（通用 `name="value"`），`ParsedMomentPost` `:373-380`；提示词 `initialMomentsPrompt` `WechatPromptKit.kt:667`（`<post id author time>` `:676-684`）

### 4. 位置消息

- `WX_MSG_LOCATION = "location"` `WechatModels.kt:37`；`WxMessage` 无经纬度；落库 `WechatReplyAssembler.kt:171-172`；回灌 `WechatPromptKit.formatHistory:2039`；`WxLocationBubble(message, mine, interactive)` `WechatChatWindow.kt:2072`（`geo:0,0?q=` 文字查询）；`WxMomentPost` 无 location

### 5. storyWorldBook 并入

- 唯一调用点 `ui/TellevRoot.kt:166` `extraActiveWorldBooks = { enabledBooks -> listOfNotNull(graph.wechatStoryBridge.storyWorldBook(...)) }` → `ChatViewModel.kt:202` → `GenerationRuntimeResolver.kt:82-83` `activeWorldBooks = (enabledBooks + extra).distinctBy { it.id }`（排在用户世界书之后）
- `tailPrompt` 消费：`ChatGenerationCoordinator.kt:361-362`（`firstNotNullOfOrNull`，单值）→ `ChatCompletionEvents.kt:126-130` `withTailPrompt()`（`finalPrompt` 之后插为最后一条 System；末条是 Assistant 时插它前面）
- `WorldBook` `core/model/CoreModels.kt:201-213`（tailPrompt `:212`）；`WorldBookEntry` `:227-273`（含 `ignoreBudget` `:260`）；`WorldInfoPosition` `core/prompt/WorldInfoScanner.kt:8-21`
- STORY 条目用 `AFTER(1)` + `insertionOrder=100_000` + `ignoreBudget=true`（`WechatStoryBridge.kt:56-70`）

### 6. activeWorldEntries / keyedWorldEntries

- `WechatPromptKit.kt:2704` `activeWorldEntries(entries, excluded, extra)`；`:2731` `keyedWorldEntries(entries, excluded, extra, entrySearchText)`；`:2756` `depthScanText`
- 调用点：`WechatComms.kt:932/934`（`buildWorldText` `:917-939`，`:930` `val extra = settings.worldBookExtraEntries[id]?.toSet().orEmpty()`）；`WechatMePages.kt:2429-2440`、`:2585`（预览字数）；测试 `WechatPromptKitTest.kt:552-648`
- 开关：`WechatSettings.kt:156` `worldBookAlwaysInject`；会话覆盖 `WechatComms.forSession` `:613-624`

### 7. ChatCompletionEvents.prepare

`:16` `prepare(host, config, request, adapter)`；`finalPrompt` `:57-65`（模板求值 + `withTailPrompt()`）；`withTailPrompt()` `:126-130`

### 8. 联系人档案注入

`buildChatSystemPrompt:1698-1709`（`【你扮演的对象】`，`chatMembers` `:1772`）；`buildProxySendSystemPrompt:1754-1764`；预设模式 `WechatComms.presetModeRequest:859-868`；正文侧 `storyContacts` `:1043-1055`（120 字截断 `STORY_PERSONA_CHARS` `:930`）

### 9. 时间

`WechatTimeFormat.kt:61` `callDayPart(millis): CallDayPart`（白天 06–17 / 黄昏 17–19 / 夜晚 19–06，`internal`）；**没有**四段「凌晨/上午/下午/晚上」函数；`buildChatMacros:1778` `SimpleDateFormat("yyyy-MM-dd HH:mm EEEE")`

## R3 联系人 / 头像 / 世界书 / 聊天落点

### 1. 联系人

- `characterId` 引用：`WechatMePages.kt:164`（头像）、`WechatComms.kt:2240-2243`（卡片 description 进头像提示词）、`:714-724`（`contactCardName`）
- 新建 UI：`WechatContactsPages.kt:112/361` → `newContactId()` `:653`（`"wxc-${时间戳}-${uuid6}"`）；资料页 `WechatContactProfilePage.kt:84`，保存 `viewModel.saveContact` `:494`
- AI 批量生成：`WechatComms.kt:1817` `generateContacts(sessionId): ContactsResult`（id 用 `WechatContactMerge.aiContactId(nickname)` `:1847` 稳定复用）

### 2. 头像

- `WechatComms.kt:2226` `generateAvatarPrompts(sessionId, contacts, poses): AvatarPromptsResult`
- `:2276` `generateContactAvatar(sessionId, contactId, prompt): AvatarImageResult`；`:2216` `imageGenerationReady()`；`:2281` `mediaRunner.generate(modified, MEDIA_TYPE_IMAGE, consumeStyle = false)`；落盘 `:2286-2302` `user/avatars/avai-<hex8>-<ts>.png` → 裁剪 `av-...png`；`AvatarImageCropper` `WechatAvatarImages.kt:30`，`avatarCropWindow` `:17`
- VM：`:2673` `generateContactAvatar(contactId, promptOverride, onDone)`；`:2737` `generateAvatarsBatch`；`:2635` `applyGeneratedAvatar`
- 测试：`WechatAvatarCropTest.kt`、`WechatAvatarPromptTest.kt`

### 3. 私聊 / 群聊

- `WechatComms.kt:299` `replyToChat(sessionId, chatId, windowOpen, mediaScope, onMediaSettled): SendResult`；内部 `readPhone` → `buildChatPrompt` `:655` → `runGeneration(config, systemPrompt, userTurn, settings)` `:998`（非预设）/ `buildPresetModeMessages` `:726` → `runGeneration(config, messages, settings, preset)` `:1010`（预设）；`resolveProviderConfig` `:156`
- 按会话类型区分：`chatPromptSlot(chat)` `:602`（single→SINGLE、group→GROUP）；`windowHistoryLimit` `:606`；`memberPrivateText` `:645`；`peerGroupText` `:631`
- `:1070` `appendReply(sessionId, chatId, data, reply, clock, markUnread, mediaScope, onMediaSettled, callId): List<WxMessage>`（`messagesFromLines` `WechatReplyAssembler.kt:36` → `store.update` 写 messages/unread → `startMedia`）；`markUnread = !windowOpen()` `:491-495`
- 群：`WxChat` type=GROUP，`groupName/memberIds`；建群 `WechatViewModel.kt:2469`；群成员 AI 发言靠多行回复按 sender 名解析
- 测试：`WechatReplyParserTest`、`WechatReplyAssemblerTest`、`WechatPresetModeTest`、`WechatPeerGroupHistoryTest`、`WechatMemberPrivateHistoryTest`、`WechatPromptKitTest`

### 4. 好友申请

全仓零「好友申请 / friendRequest / 好友验证」概念；`WxContact.blocked` 是唯一关系开关。通讯录「+」`WechatContactsPages.kt:112`；聊天列表菜单「添加联系人」`:359-362`（`wx_menu_add_contact`）。

### 5. 世界书

- `core/model/CoreModels.kt:201` `WorldBook(id, name, entries, raw, tailPrompt)`；`:227` `WorldBookEntry(...)`；`CharacterCard.characterBook` `:99`
- `StDataStore.kt`：`listWorldBooks()` `:87`、`listWorldBookSummaries()` `:94`、`readWorldBook(id)` `:97`、`embeddedCharacterBookId(characterId)` `:172`、`readWorldInfoSettings()` `:147`
- 微信勾选 UI：`WechatMePages.kt:2380`（勾选 `:2392-2421`、条目子页 `:2429-2439`）
- 正文侧活动世界书：`ChatTavernStorage.activeWorldBooks(active, all, character, session)` `feature/chat/ChatTavernStorage.kt:15`；`GenerationRuntimeResolver.activeWorldBooks` `:22/82`

### 6. 角色卡与正文楼层

- `WechatComms.kt:972` `storyBackground(sessionId, userName): StoryBackground`（`readChatSession.characterId` → `readCharacter`，description 截 600、scenario 截 200）；`CharacterCard` `CoreModels.kt:83`
- `:954` `readStoryMessages(sessionId): List<ChatMessage>`；`WechatPromptKit.kt:2572` `storyLines(messages, floors, mode, tags)`；`:2617` `storyLinesForTime`；没有取「开头楼层」的专用函数（开场白 = `messages.first()`）
- 窗口历史 `formatHistory` `:2001`；`latestUserMessages` `:2840`

### 7. 朋友圈

- `WxMomentPost` `:428-448`；`WxMomentComment` `:398`；`WxMomentImage` `:374`
- 用户写操作 `WechatMomentsOps.kt`：`userPost` `:373`、`toggleMyLike` `:385`、`userComment` `:397`、`editedPost/deletedPost` `:415/420`、`nextNo` `:28`、`awaitingCount` `:55`
- AI：`WechatComms.kt:1458` `refreshMoments`、`:1474` `generateMomentInteractions`、`:1490` `runMomentsRequest`（`buildMomentsSystemPrompt` `WechatPromptKit.kt:2998` → `applyMomentsBlocks` `WechatMomentsOps.kt:120`）；`generateMomentMedia` `:1595`
- 未读：累加 `WechatReplyAssembler.kt:703`、`WechatComms.kt:1560`；清除 `WechatViewModel.kt:2190` `markMomentsSeen()`；角标 `WechatScreen.kt:367`、`WechatMePages.kt:135`

### 8. 关系页

`WX_MS_MEET = "meet"` `WechatModels.kt:538`；`MILESTONE_KINDS` `WechatRelationship.kt:64-67`；AI 链路 `runRelationshipAnalysis` `WechatComms.kt:1985`，合并 `mergeMilestones(old, new, fullReplace)` `WechatRelationship.kt:245`；无直写函数——偶遇回写直接 `updatePhone` 拼 `WxRelationshipMilestone(kind = WX_MS_MEET, timeMillis = nowMillis, …)`

### 9. 会话绑定

`WechatStoryBridge.sessionId` `:30`；写入 `WechatViewModel.kt:564/525`；接线 `ui/TellevRoot.kt:229`；VM 工厂 `WechatViewModel.kt:3468-3476`

## R4 i18n 与测试落点

### 1. i18n 流程（`tools/i18n_consolidate.py`）

- 输入：`_i18n/<module>.tsv`（`key<TAB>zh`，`:31-47`）+ `_i18n/translations.tsv`（`key<TAB>en<TAB>ja<TAB>ko`，`:49-60`）；模块扫描 `:115-123`（跳过 `translations.tsv` 和 `_` 开头）
- 输出：四套 `strings.xml`（`:158-174`，缺翻译 WARN 回退中文）、`S.kt`（`:176-221`）
- 校验：占位符必须 `%1$s`（`:136-144`）；代码引用了 TSV 没有的键 → fail（`:146-153`）
- **`values/strings.xml` 是产物**：手改会被覆盖或让脚本 fail。第二个 xml（如 `values/ui_atmosphere.xml`）是手工维护特例，常规不用
- 新增步骤：① 追加 `_i18n/wechat.tsv`；② 追加 `_i18n/translations.tsv`（可后补）；③ `python tools/i18n_consolidate.py`；④ 看 WARN 补翻译再跑

### 2. UiStrings / S.kt

`S.kt` 格式 `const val wx_tts_settings = "wx_tts_settings"`；`UiStrings.get(name: String, vararg args: Any?): String`（`core/i18n/UiStrings.kt:25`，无 Resources 时走 `S.fallbackZh`）；用例 `WechatViewModel.kt:425`

### 3. 命名惯例

统一 `wx_` 前缀，子域 `wx_tts_*` / `wx_wallet_*`；源都在 `_i18n/wechat.tsv`

### 4. 测试

- `app/src/test/java/app/tellev/core/wechat/` 23 个：WechatStoreTest、WechatProxySendTest、WechatSettingsStoreTest、WechatContactMergeTest、WechatContactInheritTest、WechatRelationshipTest、WechatMomentsTest、WechatStoryBridgeTest、WechatReplyParserTest、WechatReplyAssemblerTest、WechatPromptKitTest、WechatPromptSlotsTest、WechatPresetModeTest、WechatPeerGroupHistoryTest、WechatMemberPrivateHistoryTest、WechatWalletTest、WechatMediaLibraryTest、WechatCallActionsTest、WechatVideoCallModelTest、WechatVideoCallPromptTest、WechatTimeFormatTest、WechatAvatarCropTest、WechatAvatarPromptTest、PersonaDiffersFromPhoneTest；`feature/wechat/`：WxThemePaletteTest、WxBuiltinAvatarTest、WechatVideoCallPageTest
- 写法：`Files.createTempDirectory` + `WechatStore(StDirectoryLayout.fromRoot(root))`，数据类字面构造，`runBlocking`；纯逻辑直接调 `WechatXxxOps.fromLines(...)`。**微信测试没有共享 FakeProvider**（现有两个 Fake 类都是各自文件私有）
- fixture `app/src/test/resources/fixtures/`：`world_book.json`、`character_v2.json`、`chat_sample.jsonl` 等；core/wechat 不用 fixture

### 5. 构建

- `app/build.gradle.kts:88` `testBuildType = "mvuValidation"` → 单测任务 `:app:testMvuValidationUnitTest`；无并行/headless 特殊配置
- 环境：`export JAVA_HOME=F:/ai/tellev/dev-env/jdk/jdk-17.0.13+11`；`export GRADLE_USER_HOME=F:/ai/tellev/dev-env/gradle-home`；SDK `F:/android-sdk/`；adb `F:/android-sdk/platform-tools/adb.exe`
- flaky：`CreationViewModelPersistenceTest`、`ChatSessionManagementTest`

### 6. 版本与更新指引

`app/build.gradle.kts:29-30` `versionCode = 58`、`versionName = "1.7.1.16"`；`verifyUpdateGuides` `:109-131`（`preReleaseBuild` 依赖）；`assets/guide/update/zh-CN.md` 首行 `<!-- release-version: 1.7.1.16 -->`，`## <版本>：<标题>` → 正文 → `<!-- where -->` → `<!-- steps -->`
