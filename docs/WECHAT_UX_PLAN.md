# 微信模块用户体验轮次 — 需求与设计

状态：已评审定稿（3c 采用方案 a：只有楼层时间变化才触发重导，重新生成但时间未动、纯文字编辑均不动微信侧数据）。本文是九条需求的设计定稿依据，实施时以本文为准，偏离处在 PR/提交说明里写明。
行号以 2026-12-08 `master`（`ababf89`）为准。

## 0. 总览

| # | 需求 | 主要改动点 |
| --- | --- | --- |
| 1 | 未打开正文聊天时微信整页遮罩 | `WechatViewModel.bindTo`、`WechatScreen` |
| 2 | App 级「使用微信」开关 | `AppPreferences`、新 `feature/settings/WechatSection.kt`、`WechatStoryBridge`、`WechatComms` |
| 3 | 长按菜单改微信样式 + 多选删除 + 导入只看时间 | `WxKit`、`WechatChatWindow`、`WechatReplyAssembler.mergeStory`、`WxStoryImport` |
| 4 | AI 联系人生成反馈 | `WechatMePages`、`WechatViewModel` |
| 5/7 | App 内全局顶部横幅（新消息 / 群消息 / 朋友圈） | 新 `WxGlobalBannerHost`，挂 `TellevRoot` |
| 6 | 剧情上下文默认「整层原文」 | `WechatSessionSettings` |
| 8 | 「我」的头像：上传 + 内置默认头像 | `WechatMePages`、`WxKit`、`res/drawable` |
| 9 | 「我」的角色描述（继承当前角色身份，可永久覆盖） | `WxUserInfo`、`withUser`、`WechatPromptKit` |

通用要求（每条都适用）：四语言 i18n 同步（`_i18n/*.tsv` → 四套 `strings.xml` + `S.kt`）；新增/改动的 `@Serializable` 字段确认 `proguard-rules.pro` 覆盖；单测按包镜像放 `app/src/test`；`docs/WECHAT_MODULE.md` 同步；微信界面颜色只用 `WxTokens`，不出现字面量 `Color(0x…)`。

---

## 1. 未打开正文聊天时，微信整页遮罩

### 现状与根因
`WechatViewModel.bindTo(null)`（`WechatViewModel.kt:175`）在无会话时回退到 `latestConversation()`——「没有打开对话时显示最近用过的那部手机」。这是刻意设计，但与需求冲突：用户希望没有正文对话时微信是空的并给出提示。

### 需求
没有打开任何一个正文对话时，进入微信看不到任何数据，整页被遮罩盖住不可点击，遮罩中间提示「需要先打开一个正文聊天才能使用微信」。

### 设计
- `bindTo(null)` 不再回退到最近会话：`_sessionId = null`、`_sessionInfo` 清空、`_data = WechatData()`（仅内存视图，磁盘数据不动）、`storyBridge?.sessionId = null`。
- 新增 `val bound: StateFlow<Boolean>`（`sessionId != null`）。
- `WechatScreen` 在 `!bound` 时整页渲染 `WxBlockMask`（见 §2 共用组件），文案 `wx_mask_no_chat`：「请先在聊天页打开一个对话，再使用微信」。
- 回到之前那部手机的路径不变：用户在聊天页打开某个对话 → `bindTo(session)` → 正常加载。`adoptLegacyDefault` / `restoreFromTrash` 等「手机不丢」的逻辑保留，只是触发点变为绑定真实会话时。
- 顶部 tab 上的微信未读角标（如有）在 `!bound` 时不显示。
- 其余函数已有 `val id = _sessionId.value ?: return` 守卫，无会话时所有生成/写入自然不发生。

### 验收
- 冷启动直接进微信：整页遮罩 + 提示，点击无反应。
- 打开一个正文对话再回微信：该对话的手机正常显示。
- 关闭该对话（回到角色卡列表）再进微信：遮罩；之前手机的数据在重新打开对话后完整回来。

---

## 2. App 级「使用微信」开关

### 现状
没有开关。微信内容进正文的唯一通道是 `WechatStoryBridge.kt:28-55`（把 `storyWechatPrompt` + 手机事实拼成常量世界书条目，order 1000、ignoreBudget）；仅当手机上没有任何数据时隐式不注入（`WechatPromptKit.kt:237-241`）。微信自身的生成入口全部经 `WechatComms`。

### 需求
1. 开关放在 **App 设置**（不在微信设置里）。
2. 关闭后：正文上下文不注入任何微信内容（聊天、朋友圈、联系人、微信全局提示词全部不进）；微信模块的一切生成/写入一并停掉。
3. 关闭后微信整页遮罩，提示「请在 App 设置中打开微信开关」，附「去设置」按钮跳到 App 设置（方案 1：遮罩不露出任何微信设置）。
4. 中途关闭再打开：关闭期间正文里产生的若干楼层，在重新打开后要一并解析进微信。

### 设计
**存储**：`AppPreferences`（`core/storage/AppPreferences.kt`）新增 `KEY_WECHAT_ENABLED`，`var wechatEnabled: Boolean`，默认 `true`（保持现有行为）。

**设置页**：新增 `feature/settings/WechatSection.kt`，一行 Switch「使用微信」+ 副标题「关闭后，聊天上下文中不包含任何微信内容，微信页面不可用」。插入位置：媒体生图设置之后。Switch 的 `onCheckedChange` 里写偏好并调用 `wechatViewModel.setEnabled(v)`。顶部导航的「微信」tab 保留（用户要能看到遮罩提示）。

**运行时状态**：`WechatViewModel.enabled: StateFlow<Boolean>`，初值读 `AppPreferences`；`setEnabled(v)` 更新它，并在 **false → true 的上升沿**调用 `resyncStory()`。

**关闭时生效的闸门**（三处，缺一不可）：
1. 注入：`WechatStoryBridge` 在 `!enabled` 时直接返回 `null`，不建世界书条目。这是进正文的唯一通道，一处即覆盖 `storyWechatPrompt` 与全部手机事实。
2. 生成与写入：`WechatComms` 的全部公开入口（聊天回复、朋友圈刷新/互动/图片、AI 联系人、故事同步 `syncWithStory`、媒体生成）在 `!enabled` 时直接返回「未启用」结果，不发网络请求。
3. 后台触发：`onStoryChanged`（防抖同步）、微信媒体 runner 的调度、其它定时任务在 `!enabled` 时不启动。

**在途请求**：关闭不中断已发出的网络请求，但其结果在返回时**丢弃不落盘**（`enabled` 为 false 时不 apply）。语义是「关闭 = 微信数据冻结」。

**重新打开**：`setEnabled(true)` 触发 `resyncStory()`。`mergeStory` 本就按楼层 id 逐层记录「读过没」，关闭期间从未读过的楼层按正常规则补读：楼层有时间（标签或块内推定）→ 导入聊天/朋友圈并按现有机制排队生图；没有时间 → 维持现有规则跳过不导、留待日后加标签。无需专门的回填逻辑。

**遮罩**：`WechatScreen` 在 `enabled == false` 时整页 `WxBlockMask`，优先级高于 §1 的遮罩。文案 `wx_mask_disabled`：「微信已关闭。请在 App 设置中打开「使用微信」后再回来。」按钮 `wx_mask_go_settings`「去设置」→ 切到设置 tab。tab 未读角标隐藏。

**共用组件** `WxBlockMask(message, actionLabel?, onAction?)`：`Wx.bg0` 铺满，垂直居中一个灰色图标 + 两行说明文字（`Wx.fg1`），可选一个品牌绿描边按钮；`Modifier.pointerInput` 吞掉所有点击；上层不放任何可交互元素。

### 验收
- 关闭开关：微信页遮罩、「去设置」跳转正确；正文发一轮消息，抓请求（运行日志）确认提示词里没有微信段。
- 关闭期间正文生成 3 层含微信块（带时间标签）的回复 → 打开开关进微信 → 3 层内容全部导入，无重复。
- 关闭瞬间朋友圈正在生成：生成结束后数据不变化；重新打开后数据仍是关闭前的样子。
- 打开开关：遮罩消失，手机恢复；注入恢复。

---

## 3. 长按菜单、多选删除、正文导入规则

### 3a. 长按菜单改真微信样式

**现状**：`WechatChatWindow.kt:594-601` 用 `WxDarkMenu`（`WxKit.kt:726`），本质是竖向 M3 `DropdownMenu` 换深色皮。

**设计**：新 `WxBubbleMenu`（放 `WxKit.kt`），替换该处调用；`WxDarkMenu` 若无其它调用方则删除。
- 形态：深色横条（`palette.menuBg`），圆角 8dp（`WxDim.MENU_CORNER` 改 8），高 44dp，项为文字按钮（17sp、`palette.menuFg`、水平 padding 14dp），**单行横排**；放不下时自动折成两行网格（每格最小宽 52dp），与真微信一致。
- 定位：`Popup` + 自定义 `PopupPositionProvider`，锚点为被长按气泡的 `Rect`（`WechatMessageRow` 里 `onGloballyPositioned` 捕获，随 `expanded` 一起存进 `menuState`）。菜单出现在气泡**上方**，气泡靠右（自己发的）则菜单右对齐、靠左则左对齐；上方空间不足时翻到下方。
- 小三角：菜单下缘中间一个 8dp 的三角（同 `menuBg`）指向气泡。
- 选中态：菜单打开期间被长按的气泡底色加深（自己 `Wx.bubbleMePressed`、对方 `Wx.bubbleOtherPressed`，新增到 `WxTokens`），关闭恢复。
- 点击菜单外任意处关闭；点气泡本身也关闭。
- 菜单项：引用 / 编辑（仅 TEXT、VOICE、QUOTE）/ **多选** / 删除（红字）。不新增其它项。

### 3b. 多选删除

**设计**：
- 点「多选」后聊天窗口进入多选态：`selecting = true`，刚长按的那条预选中。
- 每行消息在对侧显示圆形勾选框（自己发的在左侧、对方的在右侧，与微信一致），点击任意行切换选中。
- 顶栏变为：左「取消」、标题「已选 N 项」（0 项时标题「多选」）。
- 底部输入条替换为操作条，仅一个「删除」按钮，0 项时置灰。
- 点「删除」→ 确认框 `wx_multi_delete_confirm`「删除选中的 N 条消息？」→ 确认后逐条走现有 `deleteMessage`（`WechatViewModel.kt:556`；它会把该 id 从对应 `storyImports.messageIds` 移除，所以导入来的消息删掉后不会被再导回）→ 退出多选态。
- 返回手势/「取消」退出多选态并清空选择。
- 多选态下长按无效；所有消息类型（文字、图片、语音、红包、转账、位置、引用）都可选。

### 3c. 正文导入规则：只看时间

**现状**：`mergeStory`（`WechatReplyAssembler.kt:146`）用 `storyMessageId + contentHash` 判断楼层是否「仍然有效」：正文楼层内容有任何变化（编辑、重新生成、用户在正文里改字）→ 旧导入撤回、按新内容重导。这是用户反馈「不该被重新加载回微信」的根因。

**需求（已确认）**：核心原则是不产生重复数据。从正文导入的聊天/朋友圈记录，只有当**楼层时间变了**才重导；重导时先删除该楼层之前导入到微信的全部数据（**即使在微信里被改过或删过**），再按正文重新导入。正文楼层被删除或被重新生成后消失 → 删除对应微信数据。

**已拍板（方案 a）**：重新生成的楼层若保留原 id 且时间标签未变，微信侧数据保持不动（即使正文内容已换）；纯手动编辑文字同理。只有时间变化才触发撤回重导。

**设计**：
- `WxStoryImport.contentHash: Int` 替换为 `floorTime: Long`：导入时该楼层解析出的时间（时间标签值；缺标签时为块内推定值）。
- `mergeStory` 第 1 步的新规则（对每条 `storyImports` 记录）：

  | 情况 | 处理 |
  | --- | --- |
  | 楼层已不存在（删除 / 重新生成后消失） | 撤回它导入的全部消息、朋友圈帖、评论、点赞；记录删除；**不**重读 |
  | 楼层当前时间 ≠ `floorTime`（含时间被改成无） | 撤回同上（无视微信侧改动）；记录删除；该楼层按「未读」重新导入，写入新的 `floorTime` |
  | 时间相同、内容变了（改字、重新生成但时间未动） | **不动**：微信侧数据与记录原样保留 |
  | 旧数据 `floorTime == 0`（字段替换前导入的） | 视为时间变化，撤回并重导一次（开发阶段，不专门迁移） |

- 「楼层当前时间」用现有 `scanStoryTime` 的解析结果逐楼层取值，与导入时同一套规则（标签优先，缺标签按块内最晚完整时间推定）。因此**内容改动导致推定时间变化**也会触发重导——这是预期行为（已确认）。
- 撤回 = 现有 stale 处理逻辑（按 `messageIds` / `momentPostIds` / `momentCommentIds` / `momentLikes` 删除），不改。
- 重导时图片/视频的 `reusePicture` / `reusePostPictures` 保留：同一张图的提示词拿回原图，不重跑生图。
- 朋友圈帖子、评论、点赞适用同一规则（同一张 `storyImports` 记录）。
- 用户在微信里**手动删除**某条导入消息：保持删除（`deleteMessage` 已从 `messageIds` 移除），不导回。

**触达时机**：`onStoryChanged` 目前只在最后一层 id/数量/文本 hash 变化时触发（`TellevRoot.kt:283-288`），中间楼层只改时间不会被即时同步；进入微信时的 `resyncStory()` 会补上。保持现状，不扩展触发条件。

### 验收（3c）
- 导入后改正文某层的文字（时间不变）→ 微信里数据不变，即便微信侧这条已被用户改过。
- 用户在正文里把该层时间标签从 12:00 改成 15:00 → 微信里旧消息消失，按 15:00 重新出现；微信侧对该条的编辑被丢弃。
- 删除正文该层 → 微信里对应消息/帖子消失，不重导。
- 把时间标签删掉（且块内无时间）→ 对应数据撤回。
- 关闭期间未读的楼层重开后只导一次，无重复。

---

## 4. AI 联系人生成反馈

### 现状
`AiContactsDialog`（`WechatMePages.kt:270`）在生成期间显示一个不可关闭的转圈 Dialog；完成后 `reportError(wx_ai_done)` 走页面级 snackbar 并关 Dialog。用户切出微信 tab 时 Dialog 随组合销毁、回调里的 snackbar 也不可见，看起来像「没反馈」。

### 需求
点击生成后「AI 联系人」入口一直转圈直到完成；完成后弹窗提醒，失败也弹窗；生成期间允许随意切页；期间退出微信则暂存弹窗，重新进入立刻弹出。

### 设计
- 去掉生成期间的模态转圈 Dialog。确认（首次直接开始 / 已有 AI 联系人时二次确认）后 Dialog 立即关闭。
- 「AI 联系人」行（`WechatMePages.kt:176-185`）在 `generatingContacts` 时：尾部显示 16dp 转圈、行禁用、副标题改为 `wx_ai_generating`「正在生成…」。
- 结果弹窗升级为 ViewModel 级待办：`WechatViewModel.pendingDialog: StateFlow<WxPendingDialog?>`，`data class WxPendingDialog(title, message)`。`regenerateContacts` 完成时 `pendingDialog = 成功(wx_ai_done_title, wx_ai_done N)` 或 `失败(wx_ai_failed_title, error)`。
- 弹窗宿主在 `WechatScreen` 根（WxDialog 样式、单「确定」按钮、点外部不关）：无论用户在微信哪个子页都会立刻看到；用户不在微信 tab 时 `WechatScreen` 不在组合树里，`pendingDialog` 留在 ViewModel，重新进入时组合即弹出。点「确定」→ `pendingDialog = null`。
- 生成结果仍写入发起时的那个会话手机（`id` 在启动时捕获）。若期间切换了正文会话，弹窗丢弃不弹（避免在新会话里提示旧会话的事）。
- `regenerateContacts` 的回调参数去掉，改为直接写 `pendingDialog`；调用点同步精简。

### 验收
- 点生成：Dialog 关闭，「AI 联系人」行转圈；立刻切到聊天 tab，等完成后回来 → 一进微信就弹「已生成 N 位联系人」。
- 生成中在微信各子页间切换：行上转圈持续；完成立刻弹窗。
- 接口失败：弹窗显示错误文案。
- 生成中切换正文会话：完成无弹窗，原会话手机里联系人生成成功。

---

## 5 / 7. App 内全局顶部横幅

### 现状
新消息提醒 `NewMessageBanner`（`WechatScreen.kt:268-305`）只在微信页内；朋友圈生成成功没有任何提示；App 没有 NotificationManager，根 `TellevRoot` 也没有全局 Snackbar/横幅层。

### 需求（已确认）
- 三类事件在用户**不在微信页对应位置**时给出 app 内全局顶部横幅：① 新单聊消息 ② 新群聊消息 ③ 朋友圈生成成功。
- 横幅统一微信样式，微信页内与 app 其它页面一致。
- 只做 app 内提醒，不做安卓系统通知。
- 点击横幅跳转到微信对应聊天 / 朋友圈。

### 设计
**事件源与路由**（都在 `WechatViewModel`，它已经掌握 `NewMessageNotice`、`MomentsResult`、当前打开的聊天与所在子页）：
- 新消息到达（现有 `_notice` 发射点，约 `WechatViewModel.kt:640`）：
  - 用户在微信 tab 且正打开该聊天 → 逐条揭示，不横幅（现状）。
  - 用户在微信 tab 但不在这个聊天 → 页内横幅（现状）。
  - 用户不在微信 tab → **全局横幅**。
- 朋友圈刷新 / 互动成功且 `addedPosts + addedComments > 0` → 横幅「朋友圈有新动态」（副标题「N 条新内容」），**无论用户在哪**（含正在朋友圈页看着转圈）。`generateMomentInteractions` 只落到用户自己帖子的点赞/回复时同一处理。
- 微信开关关闭时不会产生任何事件（生成已停）。

**页面可见性**：`WechatViewModel.tabActive: Boolean`（`TellevRoot` 在微信 tab 进入/离开时调用 `setTabActive`），`activePage` 记录当前子页（列表 / 聊天(chatId) / 朋友圈 / 联系人 / 我），由 `WechatScreen` 在切页时上报。路由判定集中在一个纯函数 `routeNotice(...)`，便于单测。

**队列与去重**：`WxGlobalNotice(id, kind: CHAT|MOMENTS, chatId?, title, preview, count)`；ViewModel 维护 FIFO 队列，一次只显示一条，每条 5 秒；同一 `id` 已在队列/正显示时合并：`preview` 换成最新一条，`count` 累加（角标显示数量）。

**宿主**：新 `feature/wechat/WxGlobalBannerHost.kt`，挂到 `TellevRoot` 根 `Box` 的 Scaffold 之上（与 `GuideOverlay` 同级，`TellevRoot.kt:648` 附近），`statusBarsPadding()`。它从 `TellevGraph` 取 `wechatViewModel`，收集 `globalNotice`。微信 tab 激活时宿主不显示全局横幅（页内横幅负责），避免双显。

**两个宿主、一个样式**：不在微信 tab → 全局宿主显示；在微信 tab → 微信页内宿主显示（现有 `NewMessageBanner` 位置，同样抽成 `WxBanner`）。朋友圈横幅按这条规则在哪个宿主都显示；聊天新消息横幅只在「不在该聊天窗口」时显示。同一事件只会进一个宿主，由 `routeNotice` 决定。

**样式**：把 `NewMessageBanner` 抽到 `WxKit.kt` 成共用 `WxBanner(notice, onClick, onDismiss)`，页内与全局共用同一 Composable。现有视觉不变：`Surface` 12dp 圆角、`Wx.bg2`、8dp 阴影、36dp 头像、标题 `Wx.fg0` 14sp Bold、预览 `Wx.fg1` 12sp、右上 `WxBadge`。全局位置：从顶部滑入（`AnimatedVisibility`，`slideInVertically` + fade），5 秒后滑出，上滑手势可提前关闭。朋友圈类横幅头像位用朋友圈图标（`Wx` 品牌色底）。

**点击跳转**：`onNavigateToTab(TellevTab.Wechat)`，然后 `wechatViewModel.openChat(chatId)`（聊天类）或切到朋友圈子页（朋友圈类）。横幅被点即消失。

**朋友圈未读红点**：逻辑不变（`momentsUnread`，进朋友圈页清零）。

### 验收
- 在聊天 tab：微信新单聊到达 → 顶部滑入横幅「张三：消息预览」；点它 → 跳到微信并打开该聊天。
- 群消息：标题为群名。
- 在朋友圈页下拉刷新成功 → 横幅「朋友圈有新动态」；在聊天 tab 时同样出现。
- 微信内聊天窗口中对方来消息 → 仍逐条揭示，无横幅。
- 连续 3 条同一聊天 → 一条横幅，角标 3，预览为最后一条。
- 微信开关关闭/无正文会话：无任何横幅。

---

## 6. 剧情上下文默认「整层原文」

- `WechatSessionSettings.storyContextFilter` 默认值 `WX_STORY_FILTER_INSIDE` → `WX_STORY_FILTER_ALL`（`WechatModels.kt:219`）。
- 只影响新建会话的默认值；不迁移历史会话（已确认：开发阶段）。
- 对应单测的默认值断言同步改。

---

## 8. 「我」的头像：上传 + 内置默认头像

### 现状
`WxMeAvatar`（`WxKit.kt:500-525`）只用绑定角色卡图，否则品牌绿底首字；`userInfo.avatarPath` 字段存在但无入口。联系人已有完整上传链：`GetContent("image/*")` → `AvatarCropDialog`（`WechatContactsPages.kt:376`，256×256 PNG）→ `saveContactAvatar` 写 `user/avatars/`。

### 需求
「我」的头像支持上传图片，并提供几个有设计感的默认头像。默认头像**不开放给联系人**。

### 设计
- 「我」页点头像 → 底部弹层三项：「从相册选择」「选择默认头像」（「取消」）。
- 上传：复用联系人的裁剪流程——把 `AvatarCropDialog` 从 `WechatContactsPages.kt` 抽到 `WxKit`（或新 `WxAvatarCrop.kt`）成共用组件；新增 `WechatViewModel.saveMeAvatar(bytes)`，写 `user/avatars/av-me-<ts>.png`，成功后更新 `userInfo.avatarPath` 为相对路径并清理上一张自上传文件。
- 默认头像：8 个矢量资源 `res/drawable/wx_avatar_01.xml … wx_avatar_08.xml`（108×108 viewport、满版方形底、扁平几何风格，两三种色系一组，避开角色卡/字母头像的观感）。这是固定配色美术资源，不走 `WxTokens` 主题色。以 `avatarPath = "builtin:wx_avatar_0N"` 存储，用 `painterResource` 渲染。
- 「选择默认头像」弹层：4 列圆角预览网格，点选即生效。
- 所有渲染「我」头像的位置（我页、聊天窗口自己气泡头像、会话列表「我」行、朋友圈、横幅）统一走 `WxMeAvatar` 的单一解析：`builtin:` 前缀 → 内置矢量；普通路径 → 本地文件；空 → 现有回退（角色卡图 / 首字）。实施时 grep 所有「我」头像渲染点确认没有绕过。

### 验收
- 上传一张图、裁剪、保存：所有出现「我」头像的地方同步更新；杀进程重开仍在。
- 选默认头像 3 号：同上；再上传图片则覆盖。
- 联系人编辑页不出现默认头像选项。

---

## 9. 「我」的角色描述

### 现状
`WxUserInfo` 只有 `nickname`、`avatarPath`。`withUser`（`WechatModels.kt:315-321`）把 persona 的 name → 昵称、description → `userDescription`，persona 取自 `currentPersona()` = `listPersonas().firstOrNull()`（**第一个**，不是当前聊天选中的）。`userDescription` 以「用户描述：」注入聊天上下文（`WechatPromptKit.kt:421`）与朋友圈上下文（`:887`）。

### 需求
「我」加角色描述字段，默认从 **当前正文聊天选择的角色身份** 继承，并注入微信聊天上下文；一旦填写即永久覆盖。

### 设计
- `WxUserInfo` 新增 `description: String = ""`。
- 继承源改为当前会话选中的 persona：`TellevRoot` 的绑定改为同时传 `chatState.selectedPersona`——`LaunchedEffect(chatSession?.id, chatState.selectedPersona?.id) { wechatViewModel.bindTo(chatSession, chatState.selectedPersona) }`。`WechatViewModel.currentPersona()` 改为读绑定时传入的 persona；未绑定（null）时不再回退到 `listPersonas().firstOrNull()`。
- 生效规则（在 `withUser` 计算）：`userDescription = userInfo.description.trim().ifBlank { persona.description.trim() }`。
  - 留空 → 实时继承：切换角色身份后微信上下文随之变化（与昵称跟随一致）。
  - 非空 → 永久覆盖：不再跟随角色身份变化。不做「恢复继承」按钮；把文本清空即回到继承。
- 昵称仍按现状继承 persona 名，本次不改昵称的覆盖逻辑。
- 实施注意：`bindTo` 开头的提前返回（`boundOnce && _sessionId.value == id`）之前必须先更新 persona，否则同一会话内切换角色身份不生效。
- 「当前聊天选中的角色身份」= **正文提示词引擎为这个会话实际解析出的 persona**。若 `chatState.selectedPersona` 可能为空而正文引擎有默认回退（如第一个 persona），则取引擎解析结果，保证微信注入的描述与正文用的一致；若引擎也无回退则为空、不注入「用户描述」。
- 注入点不变（`WechatPromptKit.kt:421`、`:887` 的「用户描述：」），因为注入读的是 `userDescription`。
- UI：「我的资料」页昵称下方新增一行「角色描述」（副标题显示当前生效来源：`继承自「<角色身份名>」` 或 `已自定义`）→ 编辑弹窗：多行 `TextField`，placeholder `wx_me_description_hint`「留空则使用当前聊天选择的角色身份」，字数上限与 app persona 描述一致（取 `Persona` 现有限制，没有则 2000）。
- 保存经现有 `updatePhone { it.copy(userInfo = …) }`。

### 验收
- 不填：微信上下文里的「用户描述」= 当前聊天选中的角色身份描述；在聊天页切换角色身份后，下一次微信回复使用新描述。
- 填写后：切换角色身份，微信上下文仍是填写内容。
- 清空：回到继承。

---

## 测试清单

**JVM 单测**（新增/修改）：
- `WechatReplyAssembler.mergeStory`：时间规则四种情况 + 旧 `floorTime=0` + 朋友圈 + 手动删除不导回 + 图片复用。
- `WechatStoryBridge`：关闭时返回 null；打开时与现状一致。
- `WechatComms`：关闭时各入口不请求、直接返回未启用。
- `WechatSessionSettings` 默认值 = `WX_STORY_FILTER_ALL`。
- `withUser`：空描述继承 / 非空覆盖 / 切 persona。
- `routeNotice`：tab 内外 × 子页 × 聊天是否打开 的路由矩阵；队列合并（同 id 累加计数、更新预览）。
- `WxStoryImport` 序列化：新字段编解码。

**模拟器手测**：按各节「验收」逐条过；重点抓一次正文请求日志确认开关关闭时无微信段。

## 实施顺序

1. §6 默认值（一行 + 测试）
2. §2 开关与闸门、`WxBlockMask`
3. §1 无会话遮罩（复用 `WxBlockMask`）
4. §9 角色描述
5. §8 头像
6. §3c 导入规则
7. §3a 长按菜单、§3b 多选
8. §4 联系人反馈（引入 `pendingDialog`）
9. §5/7 全局横幅（抽 `WxBanner`、挂根宿主）

每步：`./gradlew test` 绿 → 模拟器验收 → 四语言 i18n → 一个主题一个提交。
