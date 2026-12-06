# 设计文档：会话管理面板 + 内置主题 + 微信 UI 重做

> **给换会话后执行的人（或模型）看的施工图。** 读完这一份即可动手，不需要重新调研。
> 基线：`master`，HEAD = `7284dd1`，**工作区有大量未提交改动**（微信模块、media、provider-log 等）。用户明确要求：没有得到指令不要 commit / push。
> 写于 2026-12-06。文中行号是当天基线，可能漂移，**以符号名（函数 / 变量名）为准**。
> 配套文件（直接拷走用，不要手抄）：
> - `docs/design-appendix/ThemePalettes.kt.txt` — 工作包 B 的 7 套新主题配色（完整 Kotlin）
> - `docs/design-appendix/WxIcons.kt.txt` — 工作包 C 的 35 个微信风格图标（完整 Kotlin，含 MIT 许可声明）

---

## 0. 执行须知

| 事项 | 要求 |
|---|---|
| 开工前 | `git branch --show-current` 必须是 `master`；读 `AGENTS.md`、`CLAUDE.md` |
| 禁止 | 不要 commit / push / tag；不要动工作区里与本文无关的未提交改动；不要新建分支 |
| 顺序 | **B（主题）→ A（会话面板）→ C（微信 UI）**。三个包互不依赖，可只做其一 |
| 构建 | Windows：`gradlew.bat`。先设环境变量，否则 wrapper 会去 C 盘/外网：<br>`export JAVA_HOME=F:/ai/tellev/dev-env/jdk/jdk-17.0.13+11`<br>`export GRADLE_USER_HOME=F:/ai/tellev/dev-env/gradle-home` |
| 单测 | `gradlew.bat :app:testDebugUnitTest`（或 `:app:testMvuValidationUnitTest`，只是变体不同；CLAUDE.md 里的 `:app:test` 会把所有变体都跑一遍，更慢）。动手前先跑一遍记录基线：`CreationViewModelPersistenceTest` 偶发红，单跑即绿，不算回归 |
| i18n | 四语言同步。流程：代码引用 key → `_i18n/<模块>.tsv` 加 `key<TAB>中文` → `_i18n/translations.tsv` 加 `key<TAB>en<TAB>ja<TAB>ko` → `python tools/i18n_consolidate.py` 重新生成四套 `strings.xml` 和 `S.kt`。`S.kt` 是生成文件不要手改。详见 `docs/i18n.md` |
| 装机验证 | 微信 UI 的改动**必须**在模拟器上截图核对尺寸（用户级 skill `/tellev-debug` 有完整手册；PixelTest 模拟器由执行者自己后台拉起） |
| 每个包的完成标准 | 该包「测试」小节全绿 + 「验收清单」逐条勾掉 + 模拟器截图确认 |

---

## 1. 总览

| 包 | 目标 | 新增文件 | 主要改动文件 | 规模 |
|---|---|---|---|---|
| **B 内置主题** | 「主题色」升级为 9 套完整配色主题（亮 + 暗），设置页改成色卡网格 | `ui/theme/ThemePalettes.kt`、`ThemeAccentTest.kt` | `Theme.kt`、`SettingsAppearanceSection.kt`、`AppearanceSettingsController.kt`、i18n | 小 |
| **A 会话管理面板** | 经典界面的「会话」下拉菜单换成管理面板：显示消息数/大小/创建时间，支持重命名、多选批量删除，删完不关 | `ChatSessionPanel.kt`、`SessionStatsCache.kt`、`SessionSummaryParts.kt` + 3 个测试 | `ChatSessionSummary.kt`、`ChatSessionSummaryReader.kt`、`ChatRepository.kt`、`ChatViewModel.kt`、`ChatScreen.kt`、`DshDrawer.kt`、i18n | 中 |
| **C 微信 UI** | 按 WeUI / 微信规格重做：tab 图标、44dp 顶栏、带图标和分割线的分组列表、带尾巴的气泡、微信式输入栏和对话框 | `WxTokens.kt`、`WxIcons.kt`、`WxKit.kt`、`core/wechat/WechatTimeFormat.kt` + 1 个测试 | `feature/wechat/` 全部 6 个 UI 文件、i18n、`docs/WECHAT_MODULE.md` | 大，分 3 批 + 1 个可选 |

**为什么是这个顺序**：B 最小且管道现成；A 是纯功能缺口；C 最大，且微信目录当前全是未提交改动，放最后做，出问题最容易隔离。

---

## 2. 工作包 B：内置主题

### 2.1 现状

```
主题偏好（AppPreferences，SharedPreferences「tellev_prefs」，按枚举名持久化）
├─ themeModeName（明暗模式）      ← "theme_mode"：Light / Dark / System，默认 System
├─ themeAccentName（主题色）      ← "theme_accent"：Warm / Classic，默认 Warm
└─ interfaceStyleName（界面风格） ← "interface_style"：Classic / Dsh，默认 Classic
```

管道已经通了，B 只往里加数据：

- 枚举 `ThemeAccent`（`ui/theme/Theme.kt`）→ `lightColors()` / `darkColors()` 返回 `ColorScheme` → `TellevTheme` → 全 App 322 处 `MaterialTheme.colorScheme` 自动跟随。
- 聊天气泡 WebView 从 `colorScheme` 取色（`ChatWebViewPanel.kt` 的 `TavernHtmlPanel`，`SmartTheme*` 变量），新主题会传导进去。
- 气泡底色是 `colorScheme.surfaceVariant` + 透明度（`ChatBubble.kt`），所以每套主题的 `surfaceVariant` 就是气泡色。
- 经典界面里剩下的硬编码颜色都是盖在图片上的遮罩/白字（`CharactersScreen.kt`、`AtmosphereComponents.kt` 的封面渐变等），**与主题无关，不要去改**。
- 设置入口：设置 → 「外观」分类 chip → 「主题」分区（`SettingsAppearanceSection.kt` 的 `appearanceSectionItems`）。

用户觉得「只有白色」的原因：Warm 和 Classic 都是白底，只换强调色和极淡的表面色。

### 2.2 设计

**枚举名就是持久化值。`Warm`、`Classic` 两个名字和它们的现有颜色一个字节都不能动**，否则老用户的选择会回落到默认。只在后面追加：

| 枚举名 | 中文名 | 亮色主色 | 亮色主色容器 | 亮色背景 | 亮色气泡面 | 暗色主色 | 暗色主色容器 | 暗色背景 | 暗色气泡面 |
|---|---|---|---|---|---|---|---|---|---|
| `Mono` | 墨黑 | #474747 | #E2E2E2 | #F9F9F9 | #E0E3E5 | #C6C6C6 | #474747 | #141414 | #454749 |
| `Sakura` | 樱粉 | #9D3F4B | #FFDADB | #FFF7FB | #FFD8E9 | #FFB2B7 | #812534 | #1B1115 | #53424A |
| `Forest` | 森绿 | #2F6A42 | #B2F1C2 | #EFFDF3 | #C2EDCF | #97D4A7 | #13512B | #0C160F | #394B3F |
| `Ocean` | 海青 | #006972 | #99F0FA | #F0FBFF | #BFE9F7 | #7DD4DE | #004F56 | #0B1518 | #38494F |
| `Lavender` | 薰衣草 | #6E4EA0 | #E8DDFF | #FBF8FF | #EBDCFF | #D2BBFF | #563585 | #16121B | #4B4455 |
| `Amber` | 琥珀 | #845400 | #FFDDB4 | #FFF9EE | #FFDEA7 | #FCBA62 | #643F00 | #1A1205 | #53452D |
| `Midnight` | 夜幕 | #3F5E97 | #D4E3FF | #E5EEFF（偏暗） | #CBDEFF | #A9C7FF | #28457D | #081328（深海军蓝） | #33476B |

每个主题的亮/暗两套 `ColorScheme` 全部 34 个颜色槽都已生成好，在 `docs/design-appendix/ThemePalettes.kt.txt`。

生成方式（改配色时按这个重生成，不要手改单个值）：OKLCH 色相/彩度 + Material 3 色调。亮色：前景 40、容器 90、背景 98、气泡面 90、次级文字 30；暗色：前景 80、容器 30、背景 6、气泡面 30。**已用脚本逐对验证 WCAG 对比度：14 对前景/底色组合最低 5.45，全部 ≥ 4.5。** 新主题额外定义了 `error` / `outline` / `outlineVariant`（旧的两套沿用 M3 基线默认值，不动）。

### 2.3 改动点

**B-1 新建 `app/src/main/java/app/tellev/ui/theme/ThemePalettes.kt`**
把 `docs/design-appendix/ThemePalettes.kt.txt` 的内容原样拷入（它已经是 `package app.tellev.ui.theme`，含 import 和 14 个 `internal val`——必须是 `internal`，因为 `Theme.kt` 的 `when` 要跨文件引用它们，`private` 编译不过）。

**B-2 `ui/theme/Theme.kt`**
1. `enum class ThemeAccent`（约 187 行）追加 7 个值，顺序：`Mono, Sakura, Forest, Ocean, Lavender, Amber, Midnight`，每个一行 KDoc 写中文名。
2. `fun ThemeAccent.lightColors()`（约 195 行）和 `darkColors()`（约 200 行）的 `when` 各补 7 个分支，指向 `XxxLight` / `XxxDark`。`when` 是穷尽的，漏写编译不过。
3. `parseThemeAccent` 不用改（`ThemeAccent.valueOf`）。

**B-3 `feature/settings/controller/AppearanceSettingsController.kt`**
`private fun ThemeAccent.displayName()`（约 82 行）补 7 个分支，用新的 `S.setappctl_accent_<name>` 常量（见 2.5）。

**B-4 `feature/settings/SettingsAppearanceSection.kt`**
1. 删除 `AccentOption`（约 82–135 行，全仓库只有本文件用它）。
2. 新增 `ThemeCard`：

```kotlin
@Composable
internal fun ThemeCard(
    accent: ThemeAccent,
    label: String,
    selected: Boolean,
    dark: Boolean,          // 预览跟随当前明暗模式
    onClick: () -> Unit,
)
```

   - 外框：`Modifier.height(88.dp)`，`RoundedCornerShape(14.dp)`，`border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)`。
   - 内部底色 = `scheme.background`，`clip` 同一圆角。
   - 迷你预览（上半部，高约 48dp）：左边一条「对方气泡」`Box(Modifier.width(40.dp).height(14.dp).background(scheme.surfaceVariant, RoundedCornerShape(4.dp)))`，右下一条「我的气泡」同尺寸、颜色 `scheme.primaryContainer`；两行高低错开，各距边 8dp。
   - 名称：卡片底部居中，`labelMedium`，颜色 `scheme.onBackground`。
   - 选中标记：右上角 16dp 的 `Icons.Default.Check`，`tint = scheme.primary`，底一个 14dp 的 `scheme.background` 圆。
3. 改 `appearanceSectionItems`（约 194–221 行）：
   - 现在的 bug：`accent_label` 只在经典界面显示，但 `accent_options` 在 DSH 界面下也显示（选了没有效果）。改成 **label 和 options 都包在 `if (state.interfaceStyle == InterfaceStyle.Classic)` 里**。
   - `accent_options` 这个 item 内：`val dark = state.themeMode.isDarkTheme(isSystemInDarkTheme())`，然后 `ThemeAccent.entries.chunked(3).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { Box(Modifier.weight(1f)) { ThemeCard(...) } } ; 不足 3 个补空 Box(Modifier.weight(1f)) } }`，行间距 10dp，左右各留 16dp。9 个主题 = 3 行 × 3 列。
   - 不要用 `LazyVerticalGrid`（它嵌在 `LazyColumn` 里需要固定高度，容易出问题）。

**B-5 i18n**（见 2.5）。

**B-6 清理死代码：`ui/dsh/DshTheme.kt` 文件末尾（约 288–349 行）**
有一整套没人引用的重复定义，包名是 `app.tellev.ui.dsh`，与 `ui/theme/Theme.kt` 里的同名定义重复：
`fun DshTheme(...)`、`private fun SystemBarAppearance(...)`、`enum class ThemeMode`、`fun ThemeMode.isDarkTheme(...)`、`fun parseThemeMode(...)`。
删除前先确认无引用：`grep -rn "DshTheme(\|ui\.dsh\.ThemeMode\|ui\.dsh\.parseThemeMode" app/src` 应只剩该文件自身。删完后清掉不再用到的 import。

### 2.4 测试

新建 `app/src/test/java/app/tellev/ui/theme/ThemeAccentTest.kt`（仿照同目录 `ThemeModeTest.kt` 的风格）：

| 用例 | 断言 |
|---|---|
| 解析持久化名 | 9 个名字各自解析回对应枚举；`parseThemeAccent("Midnight")` 在实现前是未知值——注意实现后它变成合法值，测试用 `"Solarized"`、`""`、`null` 验证回落到 `Warm` |
| 枚举名快照 | `ThemeAccent.entries.map { it.name }` 等于 `listOf("Warm","Classic","Mono","Sakura","Forest","Ocean","Lavender","Amber","Midnight")` |
| 明暗正确 | 每个主题：`lightColors().background` 相对亮度 > 0.7；`darkColors().background` < 0.06 |
| 对比度 | 每个主题、亮暗各一遍：`onPrimary/primary`、`onPrimaryContainer/primaryContainer`、`onBackground/background`、`onSurface/surface`、`onSurfaceVariant/surfaceVariant` ≥ 4.5 |
| 主题互不相似 | 9 套亮色两两比较：`primary`、`background`、`surfaceVariant` 三个颜色的 RGB 欧氏距离**之和** > 50（实测最小是 暖橘–樱粉 的 67），保证没有两套看起来一样。单看主色不行：暖橘和樱粉的主色相近，靠背景和气泡面区分 |
| 旧主题颜色未变 | `ThemeAccent.Warm.lightColors().primary == Color(0xFF9E5843)`、`ThemeAccent.Classic.lightColors().primary == Color(0xFF2364AA)` |

对比度算法写进测试文件（相对亮度 → `(L1+0.05)/(L2+0.05)`），不要引第三方库。

### 2.5 i18n 文案

改一条（四语言都改文本，key 不变）：

| key | zh | en | ja | ko |
|---|---|---|---|---|
| `setapp_accent_label` | 配色主题 | Color theme | カラーテーマ | 색상 테마 |

新增 14 条。`setapp_accent_*`（界面卡片名）放 `_i18n/a4_settings_sections2.tsv`，`setappctl_accent_*`（切换提示用的名字）同样放该文件（`setappctl_accent_switched` 已在里面）：

| key | zh | en | ja | ko |
|---|---|---|---|---|
| `setapp_accent_mono` / `setappctl_accent_mono` | 墨黑 | Mono | モノクロ | 모노 |
| `setapp_accent_sakura` / `setappctl_accent_sakura` | 樱粉 | Sakura | サクラ | 사쿠라 |
| `setapp_accent_forest` / `setappctl_accent_forest` | 森绿 | Forest | フォレスト | 포레스트 |
| `setapp_accent_ocean` / `setappctl_accent_ocean` | 海青 | Ocean | オーシャン | 오션 |
| `setapp_accent_lavender` / `setappctl_accent_lavender` | 薰衣草 | Lavender | ラベンダー | 라벤더 |
| `setapp_accent_amber` / `setappctl_accent_amber` | 琥珀 | Amber | アンバー | 앰버 |
| `setapp_accent_midnight` / `setappctl_accent_midnight` | 夜幕 | Midnight | ミッドナイト | 미드나이트 |

### 2.6 验收清单

- [ ] 设置 → 外观：9 张色卡 3×3，点选即时生效，选中有描边和对勾
- [ ] 明暗模式切到深色后，色卡预览跟着变成暗色
- [ ] 界面风格选 DSH 时不再显示配色主题（DSH 有独立调色板，不吃主题）
- [ ] 杀进程重开，主题保持
- [ ] 聊天页气泡、顶栏、对话框、气泡内 HTML 卡片都跟着主题走；角色列表封面不受影响
- [ ] `grep -rn "DshTheme(" app/src/main` 无结果；`ThemeAccentTest` 全绿
- [ ] 发版时按 `AGENTS.md` 的门禁同步更新四语言更新指引（`assets/guide/update/*.md`），本次施工不涉及发版，不用改

---

## 3. 工作包 A：会话管理面板

### 3.1 目标（用户可见行为）

1. 点顶栏「会话」打开一个全高面板，列出当前角色的全部会话：**标题、消息条数、文件大小、创建时间、最后活动时间**，当前会话有标记。
2. 面板里可搜索、可排序。
3. 行尾菜单可**重命名**会话（现在没有这个功能，且 tellev 新建的会话标题全是「和 XX 的聊天」，根本分不清）。
4. 「管理」进入多选模式：复选框 + 全选 + 一次删多个。**删除确认后面板不关闭**，可以继续删。
5. 消息条数**不是每次列会话都扫文件**：写入时顺手记下来持久化，列表只读缓存；只有从没统计过的（ST 导入的旧会话）才扫一次。

### 3.2 现状

```
ChatSessionSummary（会话列表每行的数据，core/model/ChatSessionSummary.kt）
├─ id（会话 id = 文件名）                      ← 删除/切换用它
├─ title（标题）                               ← jsonl 首行 chat_metadata.title，没有则用 id
└─ lastMessageAtMillis（最后一条消息时间）      ← 从文件尾部倒读第一条有效消息
```

| 问题 | 代码位置 |
|---|---|
| 经典界面只有标题 | `ChatScreen.kt` 的 `ChatContentScreen`：`showSessionMenu` + `DropdownMenu`（约 409–447 行） |
| 点删除菜单就关 | 同上，删除图标先 `showSessionMenu = false` 再 `sessionPendingDelete = session` |
| DSH 抽屉也只有标题+时间，删除先关抽屉 | `ui/dsh/DshDrawer.kt` 的 `DshSessionRow`；`ChatScreen.kt` 里 `onDeleteSession = { closeDrawerThen { sessionPendingDelete = it } }` |
| 没有重命名 | 全仓库无 `renameSession` |
| UI 路径的会话列表读的是「首行+尾部」摘要 | `StDataStore.listChatSessionSummaries` → `FileStDataStore` → `ChatRepository.listChatSessionSummaries` → `ChatSessionSummaryReader.read`。**注意** `StDataStore` 接口里的默认实现是全量解析再 `toSummary()`，只给测试里的假 store 用 |

其它相关事实：
- `state.sessions`（`ChatUiState.sessions`）只在选角色、新建会话、删除后重新拉取（`ChatViewModel.kt` 约 491、629、1026、1088 行）。另外选角色时，当前会话那一条是用 `session.toSummary()` 现拼的（约 508 行），它的 `fileSizeBytes` 是 0——面板刚打开时这一行暂时不显示大小，`onRefresh` 回来后补上，可以接受。面板打开时要重新拉一次。
- `deleteSession(sessionId)`（`ChatViewModel.kt` 约 999–1110 行）是一段带大量错误分支的级联逻辑，批量删除要在它基础上重构，不能另写一份。
- `ChatSessionInit.createSessionForCharacter` 新建会话时首行只有 `user_name` / `character_name`，**没有写 `create_date`**；标题写死为 `"和 ${character.name} 的聊天"`。
- SillyTavern 1.19.0（本机 `F:\silly`）的会话首行是 `{chat_metadata, user_name:'unused', character_name:'unused'}`，也没有 `create_date`；ST 创建会话时把创建时间写进了**文件名**（`角色 - 2026-12-6@16h 30m 30s 500ms.jsonl`）。旧版 ST 的首行带顶层 `create_date`，格式 `2024-1-15 @10h 30m 30s 500ms`。

### 3.3 数据层

#### A-1 `core/model/ChatSessionSummary.kt` 扩展三个字段

```kotlin
data class ChatSessionSummary(
    val id: String,
    val title: String,
    val lastMessageAtMillis: Long,
    /** 创建时间；0 = 未知 */
    val createdAtMillis: Long = 0L,
    /** 会话 jsonl 里的消息行数；-1 = 尚未统计 */
    val messageCount: Int = -1,
    /** 会话 jsonl 的字节数；0 = 未知 */
    val fileSizeBytes: Long = 0L,
)

fun ChatSession.toSummary() = ChatSessionSummary(
    id = id,
    title = title,
    lastMessageAtMillis = messages.lastOrNull()?.createdAtMillis ?: 0L,
    createdAtMillis = messages.firstOrNull()?.createdAtMillis ?: 0L,
    messageCount = messages.size,
)
```

`toSummary()` 不知道文件大小，所以 `fileSizeBytes` 留 0。带默认值是为了不破坏按位置传参的旧调用（目前没有，防御性的）。

#### A-2 新建 `core/storage/repository/SessionSummaryParts.kt`（纯函数，可单测）

```kotlin
internal object SessionSummaryParts {
    /** 数出非空行数；每条消息是压成一行的 JSON，原始 0x0A 字节只会是行分隔符 */
    fun countMessageLines(input: InputStream): Int

    /** ISO / 纯数字毫秒走 ChatJsonlCodec.parseDateStringToMillis；否则按 ST 的 humanized 格式解析 */
    fun parseStDate(text: String?): Long

    fun createdAtMillis(
        headerDate: String?,              // 首行顶层 create_date
        metadataDate: JsonElement?,       // chat_metadata.create_date
        fileName: String,                 // 不含扩展名
        firstMessageMillis: Long,         // 第一条消息的 send_date
    ): Long
}
```

- `countMessageLines`：按 64KB 块读字节，逐字节找 0x0A；记录「当前行是否出现过非 `\r`/`\n`/空格 的字节」，只有出现过的行才计数；文件非空且最后一个字节不是 0x0A 时最后一行也要判。
- `parseStDate`：先 `ChatJsonlCodec.parseDateStringToMillis(text)`（处理 ISO 和毫秒字符串，`ChatJsonlCodec` 是 `internal object`，同模块可用）；得到 0 再用正则
  `(\d{4})-(\d{1,2})-(\d{1,2})\s*@\s*(\d{1,2})h\s*(\d{1,2})m\s*(\d{1,2})s\s*(\d{1,3})ms`
  取年月日时分秒毫秒，按系统默认时区转毫秒；都不行返回 0。新旧两种 ST 写法（带空格 / 不带空格）都要过。
- `createdAtMillis` 按下面的顺序取第一个大于 0 的：

| 顺序 | 来源 | 覆盖谁 |
|---|---|---|
| 1 | 首行顶层 `create_date` | 旧版 ST 建的会话 |
| 2 | `chat_metadata.create_date`（数字或字符串） | 其它客户端 |
| 3 | 文件名里的 ST 时间戳（用同一条正则 `find`） | ST 1.x 建的会话 |
| 4 | 第一条消息的 `send_date` | tellev 建的会话（开场白时间 = 创建时间） |
| — | 以上都没有 → 0（界面不显示「创建于」） | |

不取文件系统的创建时间：备份恢复、ST 导入都会让它变成「导入那天」，是个误导性的日期。

#### A-3 新建 `core/storage/repository/SessionStatsCache.kt`（消息条数的持久化缓存）

```
session-stats.json（st-data 根目录下，tellev 自有状态文件，不是 ST 格式）
└─ sessions（按会话 id 索引的表）
   └─ "<sessionId>"（一个会话一条）
      ├─ size（统计时的文件字节数）  ← 用来判断缓存是否还有效
      ├─ mtime（统计时的文件修改时间）← 同上
      └─ count（消息行数）           ← 列表直接显示它
```

```kotlin
@Serializable
internal data class SessionStatEntry(val size: Long, val mtime: Long, val count: Int)

@Serializable
internal data class SessionStatsFile(val v: Int = 1, val sessions: Map<String, SessionStatEntry> = emptyMap())

internal class SessionStatsCache(private val file: Path) {
    fun count(id: String, size: Long, mtime: Long): Int   // 命中且 size、mtime 都相等 → count，否则 -1
    fun record(id: String, size: Long, mtime: Long, count: Int)
    fun forget(id: String)
    fun retainOnly(ids: Set<String>)                       // 清掉已不存在的会话
    fun flushIfDirty()
}
```

实现要求：
- 所有方法 `synchronized` 一个内部锁；`entries` 首次使用时才读文件（`Json { ignoreUnknownKeys = true }`，解析失败当空表）。
- `record` / `forget` / `retainOnly` 只改内存并置 `dirty`。
- `flushIfDirty`：写临时文件 `session-stats.json.tmp` 再 `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)`；**不 fsync、不进 journal**——它只是缓存，丢了重算即可。全程 `runCatching` 吞错，失败时删掉临时文件。
- 路径：给 `StDirectoryLayout` 加一个带默认值的参数
  `val sessionStats: Path = root.resolve("session-stats.json")`，注释照抄同文件里 `worldInfoActivation` 的写法（「tellev 自有、单文件、不进 allDirectories」）。带默认值是为了不破坏直接按名字构造 `StDirectoryLayout` 的测试。
- 新的 `@Serializable` 类不用改 `proguard-rules.pro`（已有 `-keep,includedescriptorclasses class app.tellev.**$$serializer { *; }` 通配）。

#### A-4 `ChatSessionSummaryReader.kt`

构造函数加参数：`ChatSessionSummaryReader(json: Json, stats: SessionStatsCache? = null)`。`read(path)` 的步骤改成：

1. `Files.readAttributes(path, BasicFileAttributes)` 取 `size()`、`lastModifiedTime().toMillis()`。
2. 用 `bufferedReader` 读**前两个非空行**（跳过空行，和现有的首行读取一致）：第一行解析首行（是否含 `user_name` 决定有没有 header），有 header 时第二行就是第一条消息；没有 header 时第一行就是第一条消息。
3. 标题：沿用现有逻辑（`chat_metadata.title`，否则 id）。
4. 最后活动时间：沿用现有的 `reverseLines` 倒读。
5. 消息数：`stats?.count(id, size, mtime) ?: -1`；为 -1 时 `countMessageLines(Files.newInputStream(path))`，再减去 header 的 1 行，然后 `stats?.record(...)`。
6. 创建时间：`SessionSummaryParts.createdAtMillis(...)`。
7. 返回带全部六个字段的 `ChatSessionSummary`。

空文件：全部为 0 / -1。文件中途被删：照旧由调用方的 `runCatching` 处理（现有行为）。

#### A-5 `ChatRepository.kt`

1. 构造函数加 `statsCache: SessionStatsCache`；`FileStDataStore.kt` 里构造 `ChatRepository` 的地方（约 107 行）传 `SessionStatsCache(layout.sessionStats)`。
2. `listChatSessionSummaries`：把 `statsCache` 传给 reader；循环结束后，如果是无过滤的全量列举（`characterId == null && groupId == null`），调 `statsCache.retainOnly(结果 id 集合)`；最后 `statsCache.flushIfDirty()`。
3. `writeChatSession`（非 suspend 的那个，所有写入都走它）：`durableFiles.write` 拿到 receipt 之后，重新采样文件 `size` / `mtime`，调 `statsCache.record(session.id, size, mtime, effective.messages.size)` 和 `flushIfDirty()`。用 `effective.messages.size` 是因为它就是要写进文件的行数。
4. `readJsonlChatCached`：这是「自愈」——任何绕过 `writeChatSession` 的文件改动（比如读路径把生成图搬进画廊后重写文件），在读全量时被纠正。做法：在函数已有的「解析期间没有并发写」的分支里（`after != null && before != null && after == before`，函数本来就在这个条件下才把会话放进 `sessionCache`）追加 `statsCache.record(session.id, before.size, before.mtimeMillis, session.messages.size)`。**必须用这个条件**，否则会把「旧内容的条数」配上「新文件的 size/mtime」记成一个看起来有效其实是错的缓存。这里**不要** flush。
5. `deleteChatSession`：`durableFiles.delete(path)` 之后加 `statsCache.forget(id)`。

缓存判定的已知边界：`size + mtime` 都相同才会命中。写入走 journal 的「临时文件 + 改名」，每次写入 mtime 必然变化；「同一毫秒内重写且大小不变」在 `/data`（ext4/f2fs，纳秒级 mtime，取毫秒）上实际发生不了。真发生也只是条数偏差几条，下次写入自愈。

#### A-6 `ChatSessionInit.kt`（顺手补 ST 兼容的创建时间）

`createSessionForCharacter` 的 `rawHeader` 加一行 `put("create_date", ChatJsonlCodec.formatMillisToIso(now))`，其中 `now` 是函数开头取的一次 `System.currentTimeMillis()`，第一条消息的 `createdAtMillis` 也用它（现在是另取的 `System.currentTimeMillis()`）。`serializeChatSessionJsonl` 会原样回写 `rawHeader` 的键，不需要改 codec。这样即使用户删掉开场白，创建时间也不会漂移。

### 3.4 ViewModel（`ChatViewModel.kt`）

新增三个函数：

```kotlin
fun refreshSessions()
fun renameSession(sessionId: String, title: String)
fun deleteSessions(sessionIds: Collection<String>)
fun deleteSession(sessionId: String) = deleteSessions(listOf(sessionId))   // 保留旧入口
```

**`refreshSessions()`**：`viewModelScope.launch { sessionRuntime.sessionTransitions.withLock { … } }`。**要持锁**：否则一次先于重命名启动的刷新可能后到，把旧标题写回 `sessions`。锁内取 `selectedCharacter`（没有就返回），`runCatching { dataStore.listChatSessionSummaries(characterId = it.id) }`，成功且 `selectedCharacter.id` 没变时更新 `sessions`；失败不报错（面板只是刷新）。

**`renameSession()`**：`title.trim()` 为空直接返回。`viewModelScope.launch`，持有 `sessionRuntime.sessionTransitions` 锁：
- 是当前会话：`sessionRuntime.persistSessionMutation(current, current.copy(title = trimmed)) { updated -> _uiState.update { if (it.currentSession?.id == updated.id) it.copy(currentSession = updated) else it } }`（走写入协调器，和消息编辑同一条路）。
- 是后台会话：`val loaded = dataStore.readChatSession(id)`，`dataStore.commitChatMutation(loaded, loaded.copy(title = trimmed))`。`applyChatSessionMutation` 对 `title` 有专门的标量合并（`ChatSessionMutation.kt` 约 114 行 `title = scalar(...)`），标题改动能正确落盘。持着 `sessionTransitions` 锁调 `persistSessionMutation` 是现有做法（`selectMemoryMode` 就这么干），不会死锁。
- 成功后把 `state.sessions` 里对应项的 `title` 换掉；失败 → `error = UiStrings.get(S.chatvm_rename_session_failed, e.message)`。

**`deleteSessions()`**：把现有 `deleteSession` 的函数体（约 999–1110 行）重构成下面这样。原函数的每一个错误分支在下表都有对应，实现时对照着搬，不要丢掉任何一个 `chatvm_*` 文案。

```
val ids = sessionIds.distinct()
viewModelScope.launch { sessionRuntime.sessionTransitions.withLock {
  isLoading = true
  character = selectedCharacter；currentId = currentSession?.id
  deletingCurrent = currentId != null && currentId in ids
  ① 有在途生图且属于 ids 中任一会话 → stopImageGeneration()            （原逻辑）
  ② deletingCurrent → retireSessionRuntime()                           （原逻辑，只做一次）
  ③ 逐个删除，分三个桶记账（lastError: Throwable? = null）：
       gone           // jsonl 已删除、级联也完成
       failed         // 删除失败且文件仍在：什么都没动
       cleanupFailed  // jsonl 已不在，但删除调用抛错（半提交）或级联抛错
       for (id in ids) {
           val deleteError = runCatching { dataStore.deleteChatSession(id) }.exceptionOrNull()
           // journal 半提交可能抛错但文件已消失：以文件存在性为准（原逻辑的 stillExists）
           val stillExists = if (deleteError == null) false
                             else runCatching { dataStore.chatSessionExists(id) }.getOrDefault(true)
           if (stillExists) { failed += id; lastError = deleteError; continue }
           val cascadeError = runCatching {
               mediaCoordinator.deleteSessionMedia(id)
               onSessionDeleted?.invoke(id)
           }.exceptionOrNull()
           if (deleteError == null && cascadeError == null) gone += id
           else { cleanupFailed += id; lastError = cascadeError ?: deleteError }
       }
  ④ 恢复当前会话的写入口 —— 只看「当前会话还在不在」，与 gone 是否为空无关：
       if (deletingCurrent && currentId in failed) {
           // 当前会话没删掉，但它的写入环境在 ② 被退役了。不重新拉起的话，
           // 之后每一次写入都会抛「会话写入环境尚未初始化」（ChatSessionRuntime 的 requireNotNull）。
           currentSession 非空 且 sessionRuntime.currentRuntimeToken(currentId) == null →
               val token = sessionRuntime.activateSessionWrites(currentSession)
               更新 runtimeGeneration = token.generation
           character?.let { reloadCharacterTavernHelperScripts(it) }     // retire 时角色脚本被卸载了
       }
  ⑤ 刷新列表 + 切换（整段包在 runCatching 里，失败记为 listError）：
       remaining = character?.let { listChatSessionSummaries(it.id) } ?: emptyList()
       when {
           !deletingCurrent || currentId in failed → sessions = remaining      // 当前会话没删：只刷新列表
           remaining.isEmpty()                  → clearToNoSession()；emit CHAT_CHANGED("")
           else → 加载 remaining.first()：withCharacterGreetingSwipes / withProcessedGreeting、
                  有变化则 commitChatMutation、activateSessionWrites、更新 state（runtimeGeneration、
                  currentSession、messages、chatBackgroundFile、sessions、generatedImages = empty）、
                  reloadCharacterTavernHelperScripts、refreshGeneratedImages、emit CHAT_CHANGED 和渲染事件
                  ——这一段原样搬原函数
       }
     失败时（原逻辑）：当前会话已经删掉（currentId 在 gone 或 cleanupFailed 里）→ clearToNoSession() +
       emit CHAT_CHANGED("") + chatvm_deleted_refresh_failed(e.message)；否则只报 chatvm_deleted_refresh_failed
  ⑥ 提示。ChatUiState 只有 error 这一个提示通道（ChatScreen 把它显示成 snackbar，后到的会顶掉先到的），
     所以只发一条，按严重程度取第一个命中的：
       failed 非空             → chatvm_delete_sessions_failed(failed.size, lastError?.message)
       否则 cleanupFailed 非空 → chatvm_deleted_cleanup_failed(lastError?.message)   // 现有文案
       否则 gone 非空          → chat_sessions_deleted(gone.size)
  finally isLoading = false
}}
```

原函数错误分支的对应关系：

| 原分支（`deleteSession` 的 catch） | 现在 |
|---|---|
| 没删成、文件还在、删的是当前会话 → 重新激活写入环境 + 重载脚本 + `delete_session_failed` | ④ + ⑥（failed） |
| 没删成、文件还在、删的是后台会话 → 只报错 | ⑥（failed） |
| 抛错但文件已没了、后台会话 → 尽力刷新列表 + `deleted_cleanup_failed` | cleanupFailed → ⑤ 正常刷新 + ⑥ |
| 抛错但文件已没了、当前会话 → `clearToNoSession` + `deleted_cleanup_failed` | cleanupFailed → ⑤（remaining 为空时 clear）+ ⑥ |
| 删成了、后台会话、列表刷新失败 → `deleted_refresh_failed` | ⑤ 的 listError |
| 删成了、当前会话、切换失败 → `clearToNoSession` + `deleted_refresh_failed` | ⑤ 的 listError |

与原函数唯一的有意差别：原函数在 `deleteChatSession` 抛错时直接跳过了媒体记录清理和 `onSessionDeleted`（会留下孤儿数据）；现在只要 jsonl 已经不在，就照常尽力做这两步（各包在 `runCatching` 里），失败归入 `cleanupFailed`。

### 3.5 UI

#### 新建 `feature/chat/ChatSessionPanel.kt`

```kotlin
internal enum class SessionSort { RECENT, CREATED, TITLE }

/** 纯函数，便于单测 */
internal fun List<ChatSessionSummary>.arrange(query: String, sort: SessionSort): List<ChatSessionSummary>

@Composable
internal fun ChatSessionSheet(
    sessions: List<ChatSessionSummary>,
    currentSessionId: String?,
    busy: Boolean,
    onOpenSession: (String) -> Unit,
    onRenameSession: (id: String, title: String) -> Unit,
    onDeleteSessions: (ids: List<String>) -> Unit,
    onNewSession: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
)
```

`arrange`：`query.trim()` 非空时按标题 `contains(ignoreCase = true)` 过滤；排序键：`RECENT` → `lastMessageAtMillis` 降序，`CREATED` → `createdAtMillis` 降序，`TITLE` → `title` 的 `compareBy` 升序（用 `Collator` 不必要，直接字符串比较）。

**面板线框（浏览模式 / 管理模式）**

```
浏览模式                                              管理模式
┌────────────────────────────────────────┐   ┌────────────────────────────────────────┐
│ 会话  共 12 个          [⇅] [管理] [＋] │   │ 已选 3 个        [全选] [完成]          │
│ 🔍 搜索会话                             │   │ 🔍 搜索会话                             │
├────────────────────────────────────────┤   ├────────────────────────────────────────┤
│ 和小樱的聊天 [当前]            2小时 ⋮ │   │ ☑ 和小樱的聊天 [当前]          2小时  │
│   32 条消息 · 184 KB · 创建于 2026-12-01│   │ ☐ 修仙之旅                           昨天 │
│ 修仙之旅                       昨天 ⋮ │   │ ☑ 测试                              12-03 │
│   128 条消息 · 1.2 MB · 创建于 12-03    │   │                                        │
│ …                                      │   │ …                                      │
└────────────────────────────────────────┘   ├────────────────────────────────────────┤
                                               │ [全选]            [   删除（2）   ]  │
                                               └────────────────────────────────────────┘
```

实现要求（Material 3 组件，跟随 App 主题）：
- 容器：`ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), dragHandle = null)`，内容 `Modifier.fillMaxHeight(0.92f)`。
- `LaunchedEffect(Unit) { onRefresh() }`：打开即刷新列表（先显示旧的 `state.sessions`，刷新后自动更新）。
- 内部状态（`rememberSaveable`）：`query`、`sort`、`manageMode`、`selected: Set<String>`、`renamingId: String?`；普通 `remember`：`pendingDelete: List<String>`、排序菜单展开标志。
- `LaunchedEffect(sessions)`：把 `selected` 里已不存在的 id 去掉。
- 头部（高 56dp，左右 16dp）：标题 `stringResource(R.string.chat_sessions)`（`titleLarge`）+ 数量 `chat_session_count(sessions.size)`（`labelMedium`，`onSurfaceVariant`）；右侧依次：排序 `IconButton`（`Icons.AutoMirrored.Filled.Sort`，contentDescription `chat_session_sort`，下拉 3 项，当前项打勾）、`TextButton(chat_session_manage)`、新建 `IconButton(Icons.Default.Add)`（contentDescription 复用 `chat_new_session`）。
  管理模式下标题换成 `chat_session_selected(selected.size)`，右侧换成 `TextButton(chat_session_select_all)` 和 `TextButton(chat_session_done)`。
- 搜索框：M3 `TextField`（填充色 `surfaceContainerHigh`，圆角 12dp，单行），前导 `Icons.Default.Search`，占位文字复用 `chat_drawer_search_sessions`。
- 列表：`LazyColumn`。
- 行（`heightIn(min = 72.dp)`，左右 16dp，上下 10dp，`combinedClickable`）：

```
会话行
├─ [复选框]（管理模式才显示）      ← Checkbox，右侧留 12dp
├─ 文字列（weight 1）
│   ├─ 标题（titleMedium，单行省略） ← 当前会话用 colorScheme.primary
│   └─ 元信息行（bodySmall，onSurfaceVariant）
│       ├─ [当前] 标记              ← 仅当前会话：labelSmall，primary 色，底色 primaryContainer，圆角 6dp，水平 6dp 内边距
│       └─ "32 条消息 · 184 KB · 创建于 2026-12-01"   ← 未知项直接省略，用 " · " 连接
└─ 右侧列
    ├─ 最后活动时间（labelMedium，onSurfaceVariant）  ← 复用 ui/dsh/DshDrawer.kt 的 dshCompactTime()（刚刚/N小时/N天/yyyy/M/d）
    ├─ 未读/待回复无                                  ← （会话没有这个概念，不显示）
    └─ ⋮ 菜单（浏览模式）             ← DropdownMenu：重命名会话 / 删除会话
```

  - 浏览模式：点击 → `onOpenSession(id)`；长按 → 进入管理模式并勾选该行。
  - 管理模式：点击 → 切换勾选；不显示 ⋮。
  - 元信息：条数 `chat_session_meta_messages(count)`（`count < 0` 时省略）；大小 `android.text.format.Formatter.formatShortFileSize(context, size)`（`size <= 0` 时省略）；创建 `chat_session_meta_created(日期)`，日期用 `java.time` 格式化 `yyyy-MM-dd`（`createdAtMillis <= 0` 时省略）。
- 空状态：居中 `Icons.Outlined.Forum` + `chat_drawer_no_sessions`。
- `busy` 为 true 时在头部下方放一条 `LinearProgressIndicator`（`state.isLoading`）。
- 管理模式底部栏：`Surface(tonalElevation = 3.dp)` + `navigationBarsPadding()`，`Row(padding 16dp)`：左 `TextButton(chat_session_select_all)`（全部已选时显示「全不选」可以直接用取消勾选逻辑：再点一次清空），右 `Button`，文字 `chat_session_delete_selected(selected.size)`，`colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)`，`selected.isEmpty()` 时禁用。
- 重命名对话框：留在面板文件里，用 M3 `AlertDialog`：标题 `chat_rename_session`，正文说明 `chat_rename_session_hint` + `OutlinedTextField`（预填原标题，单行），确认按钮 `chat_session_save`（空文本禁用），取消复用 `chat_cancel`。确认 → `onRenameSession(id, text)` 并关闭。
- 删除不在面板里弹确认，而是 `onDeleteSessions(selected.toList())` 交给外层（见下），面板本身不关闭、清空 `selected`、留在管理模式。

#### `ChatScreen.kt` 接线（`ChatContentScreen`）

1. 删掉 `showSessionMenu` 变量和整段 `DropdownMenu`（约 190、409–447 行）。
2. 新增 `var showSessionPanel by rememberSaveable { mutableStateOf(false) }`。
3. 经典界面顶栏动作：把原来带 `!useDsh && state.sessions.isNotEmpty()` 条件的 `TextButton` 改成只保留 `!useDsh` 条件（**不要**做成无条件：DSH 界面的顶栏已有抽屉按钮，它的入口在抽屉的「会话管理」行），`onClick = { showSessionPanel = true }`，文字仍是 `chat_sessions`。
4. `sessionPendingDelete: ChatSessionSummary?` 改成 `sessionsPendingDelete: List<ChatSessionSummary>`（`remember`）。确认对话框：1 个 → 文案 `chat_delete_session_message(title)`（现有）；多个 → `chat_delete_sessions_message(size)`。确认 → `viewModel.deleteSessions(it.map { s -> s.id })` 并清空。
5. DSH 抽屉：`DshDrawer` 增加参数 `onManageSessions: () -> Unit`，在底部「设置」行上方加一行同款式的「会话管理」（图标 `Icons.Default.ManageSearch`，文字 `chat_drawer_manage_sessions`）。`ChatScreen` 传 `closeDrawerThen { showSessionPanel = true }`。抽屉里原有的单条删除保持不变，只是现在走 `sessionsPendingDelete = listOf(session)`。
6. 渲染面板（放在 `DshDrawer` 调用之后、与其它对话框同级）：

```kotlin
if (showSessionPanel) {
    ChatSessionSheet(
        sessions = state.sessions,
        currentSessionId = state.currentSession?.id,
        busy = state.isLoading,
        onOpenSession = { id -> showSessionPanel = false; if (id != state.currentSession?.id) viewModel.switchSession(id) },
        onRenameSession = viewModel::renameSession,
        onDeleteSessions = { ids -> sessionsPendingDelete = state.sessions.filter { it.id in ids } },
        onNewSession = { showSessionPanel = false; viewModel.createNewSession() },
        onRefresh = viewModel::refreshSessions,
        onDismiss = { showSessionPanel = false },
    )
}
```

   顶栏的「＋ 新建会话」图标按钮保留。
7. 删除当前会话导致 `remaining` 为空时，`clearToNoSession()` 会把 `selectedCharacter` 置空，`ChatScreen` 自动切到角色选择页，`ChatContentScreen` 离开组合树，面板随之销毁，不用特殊处理。

### 3.6 i18n 文案

`chat_*` 放 `_i18n/chat_ui.tsv`，`chatvm_*` 放 `_i18n/a10_chat_core.tsv`（`chatvm_delete_session_failed` 就在那里）。

注意：工作区里有个未提交的 `_i18n/a13_synced_from_strings_xml.tsv`，个别旧 key（`chat_drawer_no_sessions`）只存在于它里面。那是别人工作区里的同步文件，**不要动它**；你新增的 key 一律放进各自的模块文件。

| key | zh | en | ja | ko |
|---|---|---|---|---|
| `chat_session_count` | 共 %1$d 个 | %1$d in total | 計 %1$d 件 | 총 %1$d개 |
| `chat_session_manage` | 管理 | Manage | 管理 | 관리 |
| `chat_session_done` | 完成 | Done | 完了 | 완료 |
| `chat_session_selected` | 已选 %1$d 个 | %1$d selected | %1$d 件選択中 | %1$d개 선택됨 |
| `chat_session_select_all` | 全选 | Select all | すべて選択 | 전체 선택 |
| `chat_session_delete_selected` | 删除（%1$d） | Delete (%1$d) | 削除（%1$d） | 삭제 (%1$d) |
| `chat_session_current` | 当前 | Current | 現在 | 현재 |
| `chat_session_meta_messages` | %1$d 条消息 | %1$d messages | %1$d 件のメッセージ | 메시지 %1$d개 |
| `chat_session_meta_created` | 创建于 %1$s | Created %1$s | 作成 %1$s | 생성 %1$s |
| `chat_session_sort` | 排序方式 | Sort by | 並び順 | 정렬 기준 |
| `chat_session_sort_recent` | 最近活动 | Recent activity | 最近の活動 | 최근 활동 |
| `chat_session_sort_created` | 创建时间 | Created time | 作成日時 | 생성 시간 |
| `chat_session_sort_title` | 名称 | Name | 名前 | 이름 |
| `chat_session_more` | 更多操作 | More actions | その他の操作 | 추가 작업 |
| `chat_rename_session` | 重命名会话 | Rename session | セッション名を変更 | 세션 이름 변경 |
| `chat_rename_session_hint` | 新名称只显示在会话列表里，不影响聊天内容。 | The new name only shows in the session list; the chat itself is unchanged. | 新しい名前はセッション一覧にのみ表示され、チャット内容は変わりません。 | 새 이름은 세션 목록에만 표시되며 채팅 내용은 바뀌지 않습니다. |
| `chat_session_save` | 保存 | Save | 保存 | 저장 |
| `chat_delete_sessions_message` | 将永久删除选中的 %1$d 个会话及其全部消息、图片与聊天背景，无法恢复。 | This permanently deletes the %1$d selected sessions with all their messages, images and chat backgrounds. This cannot be undone. | 選択した %1$d 件のセッションと、そのメッセージ・画像・チャット背景を完全に削除します。元に戻せません。 | 선택한 세션 %1$d개와 모든 메시지, 이미지, 채팅 배경이 영구 삭제됩니다. 복구할 수 없습니다. |
| `chat_sessions_deleted` | 已删除 %1$d 个会话 | Deleted %1$d sessions | %1$d 件のセッションを削除しました | 세션 %1$d개를 삭제했습니다 |
| `chat_drawer_manage_sessions` | 会话管理 | Manage sessions | セッション管理 | 세션 관리 |
| `chatvm_delete_sessions_failed` | %1$d 个会话删除失败：%2$s | Failed to delete %1$d sessions: %2$s | %1$d 件のセッションを削除できませんでした：%2$s | 세션 %1$d개 삭제 실패: %2$s |
| `chatvm_rename_session_failed` | 重命名会话失败：%1$s | Failed to rename session: %1$s | セッション名を変更できませんでした：%1$s | 세션 이름 변경 실패: %1$s |

菜单项「删除会话」复用现有 `chat_delete_session`；「新建会话」复用 `chat_new_session`；「取消」复用 `chat_cancel`；空列表复用 `chat_drawer_no_sessions`。

### 3.7 测试

| 文件 | 内容 |
|---|---|
| `app/src/test/java/app/tellev/core/storage/ChatSessionSummaryTest.kt`（改） | 第 26、30、114 行用数据类整体相等来比较 `toSummary()` 和 reader 结果。加字段后 `fileSizeBytes` 必然不等（reader 有真值，`toSummary` 是 0）。改成比较 `id / title / lastMessageAtMillis / createdAtMillis / messageCount` 五个字段，另加断言 `summary.fileSizeBytes > 0`。**不要**为了让测试过而把 reader 的大小返回 0 |
| 同上（加） | ① 消息数：写入 3 条消息的会话 → `messageCount == 3`；往 jsonl 末尾手工追加一行合法消息 → 再列举得到 4（说明缓存过期后会重扫）；② 创建时间：首行 `create_date` 为 ISO、为 ST humanized 格式（带空格和不带空格各一）、文件名带 ST 时间戳、只有第一条消息有 `send_date`，四种文件各断言结果；③ 首行无 header 的老文件：`messageCount` 不多减 1，`createdAtMillis` 取第一条消息 |
| `SessionSummaryPartsTest.kt`（新，`core/storage/`） | `countMessageLines`：空流、无结尾换行、`\r\n`、含空行、含 UTF-8 多字节字符（0x0A 不得出现在多字节序列里被误判）；`parseStDate`：ISO、毫秒字符串、两种 humanized、非法 → 0；`createdAtMillis` 的五级回退顺序 |
| `SessionStatsCacheTest.kt`（新） | record 后 flush → 文件存在；新建一个 cache 实例读同一文件 → 命中；size 或 mtime 变了 → -1；forget / retainOnly；文件内容损坏 → 当空表不抛
| `ChatSessionPanelLogicTest.kt`（新，`feature/chat/`） | `arrange` 的三种排序、空查询、大小写不敏感过滤、组合 |
| `ChatSessionManagementTest.kt`（新，`feature/chat/`） | 照 `ChatWriteLifecycleTest` 的搭法（真 `FileStDataStore` + 真 `ChatViewModel`，`Dispatchers.setMain` 单线程）。用例见下 |

`ChatSessionManagementTest` 用例：
1. 选中角色 a（3 个会话 s1 s2 s3，当前是最新活动的 s3）。`deleteSessions(listOf("s1", "s2"))` → 等到 `!isLoading`：`currentSession.id == "s3"`、消息未变、`sessions` 只剩 s3、两个 jsonl 文件不存在。
2. `deleteSessions(listOf("s3", "s1"))`（当前会话在批量里）→ 当前会话切到剩余最新的那个，`runtimeGeneration` 更新，文件都删了。
3. 删除全部 → `currentSession == null`、`selectedCharacter == null`。
4. `renameSession("s1", "  新名字 ")`（后台会话）→ `disk.readChatSession("s1").title == "新名字"`，`sessions` 里标题已更新。
5. `renameSession(<当前 id>, "改名")` → 磁盘上的标题变了，`currentSession.title` 变了，消息条数不变。
6. 空标题的 `renameSession` → 什么都不发生。

### 3.8 验收清单

- [ ] 经典界面顶栏「会话」打开面板：每行有标题、条数、大小、创建日期、最后活动时间；当前会话有「当前」标记
- [ ] 排序三种都生效；搜索按标题过滤
- [ ] 行尾 ⋮ → 重命名 → 面板里标题立即变；退出角色再进、杀进程重开，标题还在；聊天气泡和提示词不受影响
- [ ] 管理 → 勾 3 个 → 删除 → 确认 → **面板还在**，列表只剩其它会话，出现「已删除 3 个会话」
- [ ] 批量里包含当前会话：删完自动切到剩余最新的会话；全删则回到角色选择页
- [ ] 删除会话时它的图片、聊天背景、微信手机数据一起没（现有级联没被破坏）
- [ ] ST 导入的老会话（文件名带时间戳）第一次打开面板后就有条数；第二次打开不重新扫（看 `session-stats.json` 里有它）
- [ ] DSH 界面风格：抽屉多一行「会话管理」，能打开同一个面板
- [ ] 单测全绿，且相对基线没有新增失败

---

## 4. 工作包 C：微信 UI 重做

### 4.1 现状与根因

布局和色值大体对，但组件是 Material 3 拼的。差距按显眼程度：

| 类别 | 现状 | 应该是 |
|---|---|---|
| 底部 tab | **纯文字没有图标**，11sp（`WechatScreen.kt` 的 `WechatBottomBar`） | 图标在上、文字在下，选中绿 |
| 顶栏 | M3 `TopAppBar` 约 64dp | 44dp，17sp 半粗标题，右侧一个「+」 |
| 会话行 | 头像 48、左右边距 16、行高约 68；未读红点在右侧时间下方；群头像是绿底数字 | 左边距 12、行高 64；未读红点压在头像右下角；群头像是成员九宫格 |
| 「我」/设置 | 纯文字行，无图标，分组之间没有规范的分割线 | 每行有彩色图标，白底分组，组内 hairline 分割线，组间灰底间隔 |
| 通讯录 | 直接列群和联系人 | 顶部搜索框 + 功能入口行（带图标）+ 分组标题 |
| 气泡 | 无尾巴，最大宽写死 260dp，正文 15sp，**「我」这一侧头像位置是空的**（`WechatChatWindow.kt` 的 `WechatMessageRow` 对 `mine` 只放了一个空 `Box(40.dp)`） | 有小尾巴，宽度按屏宽 72%，正文 17sp，两侧都有圆角方形头像 |
| 输入栏 | M3 `OutlinedTextField` + 一个发送图标 | 语音键 + 白色圆角输入框 + 表情键 +「＋」；有字时出现绿色「发送」 |
| 时间分隔 | 统一 `yyyy-MM-dd HH:mm`，每段回复下方还多一行 | 「下午 3:20」「昨天 3:20」「12月5日」分级 |
| 对话框/表单 | M3 `AlertDialog` + 带外框和浮动 label 的输入框 + 实心紫/绿按钮 | 灰白居中对话框、底部两个文字按钮上下有分割线；表单是白底分组 |
| 朋友圈 | 封面纯色块；点赞评论是两个散图标 | 封面渐变 + 右下头像昵称；点赞评论是「··· ♡」小条 + 浅灰评论块 |
| 状态栏 | 微信页强制浅色，但状态栏颜色跟 App 主题 → 深色模式下深色状态栏紧贴浅灰标题栏，有色差 | 状态栏贴 `#EDEDED`，离开页面时恢复 |

### 4.2 规格来源

| 来源 | 用到的值 |
|---|---|
| WeUI 2.4 官方样式表 `https://res.wx.qq.com/open/libs/weui/2.4.0/weui.min.css`（Tencent，MIT） | 全部颜色 token、单元格、tab 栏、对话框、按钮、搜索栏、徽标的尺寸和字号 |
| 微信小程序设计指南 `https://developers.weixin.qq.com/miniprogram/design/` | 字号：22 / 17 / 15 / 14 / 12；点击热区 7–9mm；375 基准宽 |
| WeChat DESIGN.md `https://www.uiskillbook.com/design-md/wechat`（第三方整理，iOS pt 值，**仅作参考**） | 会话行 64、分组行 56、tab 图标 26、气泡 6pt 圆角带尾巴、最大宽 72%、头像圆角方形 |
| WeUI Icon v1.0.0 `https://res.wx.qq.com/open/libs/weui-icon/1.0.0/weui-icon.css`（Tencent，MIT） | 图标 path，已提取进 `docs/design-appendix/WxIcons.kt.txt` |

腾讯官方没有公开安卓客户端的逐项标注；WeUI 是「同微信原生视觉体验一致」的官方库，是能拿到的最权威依据。**不要自己临摹微信的图标素材**（版权问题），全部用附录里的 WeUI 图标。

### 4.3 Token：新建 `feature/wechat/WxTokens.kt`

仿照仓库里 DSH 的做法（`ui/dsh/DshTheme.kt` 的 `DshPalette` + `LocalDshPalette` + `object Dsh`）：

```kotlin
@Immutable
data class WxPalette(...)
val WxLightPalette = WxPalette(...)
val WxDarkPalette = WxPalette(...)          // 可选批次 D 才接线，但先把值写全
val LocalWxPalette = staticCompositionLocalOf { WxLightPalette }

/** 取色门面，全部 @Composable 只读属性 */
object Wx {
    val brand: Color @Composable @ReadOnlyComposable get() = LocalWxPalette.current.brand
    // …每个颜色一个同名的小写属性
}

/** 尺寸与字号常量 */
object WxDim { const val TOP_BAR = 44; const val TAB_ICON = 26; … }
```

**颜色（亮色全部来自 WeUI；暗色来自 WeUI 的 `data-weui-theme=dark`）**

```
WxPalette（微信调色板）
├─ isDark（是否暗色）                      ← 决定用哪套值
├─ brand（品牌绿 #07C160）                 ← 选中的 tab、发送按钮、确认按钮、开关
├─ brandPressed（按下态 #06AE56 / 暗 #06AE56）
├─ link（链接蓝 #576B95 / 暗 #7D90A9）     ← 朋友圈昵称、文字按钮
├─ red（红 #FA5151）                       ← 未读数、红点、危险操作
├─ orange（橙 #FA9D3B / 暗 #C87D2F）       ← 待回复标记、部分入口图标
├─ fg0（主文字 #1A1A1A / 暗 白 80%）       ← 即 WeUI FG-0 = rgba(0,0,0,.9)
├─ fg1（次要文字 #888888 / 暗 白 50%）     ← 摘要、时间、说明    （WeUI FG-1）
├─ fg2（弱文字 #B2B2B2 / 暗 白 30%）       ← 占位符、箭头          （WeUI FG-2）
├─ fg3（更弱 #CCCCCC / 暗 白 20%）         ← 禁用
├─ line（分割线，黑 10% / 暗 白 10%）      ← WeUI FG-3，画在任意底色上都对
├─ lineStrong（实线 #D9D9D9 / 暗 白 30%）  ← 输入框边线
├─ bg0（页面底 #EDEDED / 暗 #111111）      ← 顶栏、聊天背景、列表页底  （WeUI BG-0）
├─ bg1（次级底 #F7F7F7 / 暗 #1E1E1E）      ← tab 栏、输入栏、评论块     （WeUI BG-1）
├─ bg2（单元格底 #FFFFFF / 暗 #191919）    ← 列表行、对方气泡、对话框   （WeUI BG-2）
├─ active（按下态 #ECECEC / 暗 #373737）
├─ pinned（置顶会话行底 #F2F2F2 / 暗 #262626）
├─ bubbleMine（我的气泡 #95EC69 / 暗 #3EB575）  ← WeUI LIGHTGREEN，不是品牌绿
├─ menuBg（长按菜单底 #4C4C4C / 暗 #404040）
├─ menuFg（菜单文字 #FFFFFF）
├─ warnBg（提示条底 #FFF7E6 / 暗 #2E2716）
├─ warnInk（提示条文字 #8A6A12 / 暗 #E6B84C）
├─ redpacketTop / redpacketBottom（红包 #FFB27A / #F25B45）  ← 沿用现有渐变
├─ transferBg / transferCoin（转账卡 #F8D648 / #F2A93B）    ← 沿用
├─ coverTop / coverBottom（朋友圈封面占位 #3B4A5A / #15191E）
├─ moments（发现页「朋友圈」入口图标 #3F7DD5）  ← 亮暗同值
├─ tabInactive（未选中 tab 的图标和文字 #999999 / 暗 白 55%）  ← WeUI tabbar 项颜色
└─ blue / purple / green / coral（「我」和通讯录入口图标 #10AEFF / #6467F0 / #3CC51F / #EB6F6F）  ← 亮暗同值
```

带透明度的直接用 `Color(0x1A000000)` 这种写法（10% 黑）。暗色文字按 WeUI 的写法用白色加透明度（`0xCCFFFFFF` / `0x80FFFFFF` / `0x4DFFFFFF` / `0x33FFFFFF`）。

**微信页内部仍然包一层 `MaterialTheme`**（现有做法，让 M3 组件在微信页里不吃 App 主题），但改成由调色板生成：

```kotlin
internal fun WxPalette.toMaterialScheme(): ColorScheme =
    (if (isDark) darkColorScheme() else lightColorScheme()).copy(
        primary = brand, onPrimary = Color.White,
        primaryContainer = brand.copy(alpha = 0.12f), onPrimaryContainer = brand,
        secondary = link, onSecondary = Color.White, secondaryContainer = bg1, onSecondaryContainer = fg0,
        tertiary = orange, onTertiary = Color.White, tertiaryContainer = orange.copy(alpha = 0.12f), onTertiaryContainer = orange,
        background = bg0, onBackground = fg0, surface = bg2, onSurface = fg0,
        surfaceVariant = bg1, onSurfaceVariant = fg1, surfaceDim = bg0, surfaceBright = bg2,
        surfaceContainerLowest = bg2, surfaceContainerLow = bg1, surfaceContainer = bg1,
        surfaceContainerHigh = active, surfaceContainerHighest = active,
        outline = lineStrong, outlineVariant = line,
        error = red, onError = Color.White, errorContainer = red.copy(alpha = 0.12f), onErrorContainer = red,
    )
```

这样页面里残留的 `Checkbox` / `Switch` / `CircularProgressIndicator` / `DropdownMenu` / `pull-to-refresh` 自动变绿、变灰白。

**尺寸与字号**

| 名称 | 值 | 说明 |
|---|---|---|
| 顶栏高 | 44dp + 状态栏 inset | 底 `bg0`，底部 hairline（透明样式下不画） |
| tab 栏 | 图标 26dp + 间距 2dp + 文字 10sp（行高 14sp）+ 上下各 6dp = 54dp + 导航栏 inset | 底 `bg1`，顶部 hairline；选中 `brand`，未选 `tabInactive` |
| 单元格 | 最小高 56dp，左右 16dp，标题 17sp/24sp `fg0`，说明 14sp/20sp `fg1` | 组内行间 hairline（从文字起点开始缩进），组上下各一条 hairline |
| 分组标题 | 14sp/20sp `fg1`，上 16dp 下 8dp，左右 16dp | |
| 会话行 | 高 64dp，左边距 12dp，头像 48dp，头像与文字间距 12dp，分割线从 64dp 开始 | 名称 17sp/22sp；摘要 14sp/20sp `fg1`；时间 12sp `fg2` |
| 头像 | 圆角方形，圆角 6dp | 消息里 40dp，列表 48dp，「我」资料行 56dp，朋友圈封面 60dp |
| 气泡 | 圆角 6dp，内边距 横 12 / 纵 9，正文 17sp/24sp `fg0`，最大宽 = 列表可用宽 × 72% | 消息间距：同一人连续 4dp，换人 12dp |
| 输入栏 | 底 `bg0`，左右 8dp 上下 7dp；图标 26dp `fg0`，点击区 44dp；输入框 `bg2` 圆角 6dp 最小高 40dp，文字 17sp | 「发送」按钮 `brand` 底、白字 16sp 半粗、圆角 4dp、高 36dp |
| 徽标 | `brand`→`red` 底、白字 11sp 半粗、最小宽 18dp、高 18dp、圆角 9dp；超过 99 显示 `99+` | |
| 对话框 | 宽 300dp（屏幕不足时左右留 24dp），圆角 12dp，底 `bg2` | 标题区 上 32 / 左右 24 / 下 16，17sp 半粗；正文左右 24 下 32；按钮行高 56，顶部 hairline，按钮间竖 hairline，文字 17sp 半粗 |
| 按钮 | 主按钮：`brand` 底白字 17sp 半粗，高 48dp 圆角 8dp；文字按钮：16sp `link` | |
| 输入框（表单） | `bg1` 底圆角 4dp，最小高 40dp，左右内边距 10dp，文字 17sp，占位 `fg2` | 不再有外框和浮动 label |
| 长按菜单 | 底 `menuBg`，圆角 8dp，每项高 52dp，左右 20dp，文字 17sp `menuFg` | 竖向列表（安卓微信就是竖向） |
| 圆角体系 | 发送键 4 / 气泡·输入框·头像·图标底 6 / 主按钮·菜单·红包卡 8 / 对话框·半屏面板 12 | 微信不用大圆角胶囊 |

### 4.4 图标：新建 `feature/wechat/WxIcons.kt`

把 `docs/design-appendix/WxIcons.kt.txt` 原样拷入（已是 `package app.tellev.feature.wechat`，文件头含 WeUI 的 MIT 许可全文）。35 个图标都是 24×24 视口、按名称取用、`tint` 由调用方给：

| 用途 | 图标 val |
|---|---|
| 四个 tab（未选 / 选中） | `WxIcChats` / `WxIcChatsFilled`、`WxIcContacts` / `WxIcContactsFilled`、`WxIcDiscover` / `WxIcDiscoverFilled`、`WxIcMe` / `WxIcMeFilled` |
| 顶栏 | `WxIcBack`、`WxIcAdd`、`WxIcMore`、`WxIcClose`、`WxIcSearch` |
| 输入栏 | `WxIcVoice`、`WxIcSticker`、`WxIcKeyboard`、`WxIcAdd` |
| 通讯录 / 我 / 发现 的入口行 | `WxIcAddFriends`、`WxIcGroup`、`WxIcTag`、`WxIcMoments`、`WxIcLink`、`WxIcNote`、`WxIcFolder`、`WxIcTime`、`WxIcSetting`、`WxIcQrCode` |
| 聊天窗口 / 朋友圈 | `WxIcLocation`、`WxIcTransfer`、`WxIcCamera`、`WxIcRefresh`、`WxIcDelete`、`WxIcPencil`、`WxIcLike`、`WxIcLikeFilled`、`WxIcComment` |

用法：`Icon(WxIcChats, contentDescription = null, tint = Wx.brand, modifier = Modifier.size(26.dp))`。

关于 tab 图标：WeUI 只有一个**单**气泡的 `comment` 图标，拿它当「微信」tab 的选中态会变成一块实心方泡，不像微信。所以 `WxIcChats` / `WxIcChatsFilled` 是**原创绘制**的双气泡（两个带尾巴的对话气泡加四个圆点，文件里有注释说明），已在线性/实心两种形态下目视核对过。`WxIcComment` 才是 WeUI 的实心单气泡，给朋友圈的评论键用。`WxIcClose`、`WxIcKeyboard`、`WxIcTag` 现在的规格里没有用到，留作备用。

### 4.5 原子组件：新建 `feature/wechat/WxKit.kt`

全部用上面的 token，**函数体里不许出现 `Color(0x...)`**（颜色只许出现在 `WxTokens.kt`）。

| 组件 | 签名与要点 |
|---|---|
| `WxTopBar` | `(title: String, modifier, onBack: (() -> Unit)? = null, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}, overlay: Boolean = false)`。44dp；`statusBarsPadding()` 写在 `background` **之后**（让底色延伸到状态栏下面）；标题居中 17sp 半粗 `fg0`；有返回键时左侧 44dp 点击区放 `WxIcBack`（24dp）；`subtitle` 非空时标题 17sp + 副标题 11sp `fg1` 两行居中。`overlay = true` 给朋友圈用：透明底、白字白图标 |
| `WxTabBar` | `(items: List<WxTabSpec>, selected: Int, onSelect: (Int) -> Unit, badge: (index: Int) -> Int = { 0 })`，其中 `data class WxTabSpec(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)`。Column：hairline、Row（54dp，每项 `weight(1f)`，点击区 ≥48dp，Column{ 图标 26dp（选中用 `selectedIcon`）；文字 10sp，选中 `brand` 半粗，未选 `tabInactive` }，`badge(index) > 0` 时在图标右上角叠 `WxBadge(count, dot = index != 0)`——微信 tab 显示数字，发现 tab 显示圆点）、底部补 `WindowInsets.navigationBars` 的高度 |
| `WxCellsGroup` | `(modifier, content: @Composable ColumnScope.() -> Unit)`。`Column(bg2)`，顶部和底部各一条 hairline；**组与组之间由调用方插入 8dp 的 `bg0` 间隔** |
| `WxCell` | `(title: String, modifier, onClick: (() -> Unit)? = null, leading: (@Composable () -> Unit)? = null, desc: String? = null, trailing: (@Composable () -> Unit)? = null, showDivider: Boolean = true, dividerInset: Dp? = null)`。`heightIn(56.dp)`、左右 16dp；`leading` 后留 12dp；`desc` 在标题下 14sp `fg1`；有 `onClick` 时右侧自动放 12×24dp 的 `Icons.AutoMirrored.Filled.KeyboardArrowRight`（`fg2`）且 `trailing` 在箭头左边 16dp；`onClick` 时按下态 `active`（用 `collectIsPressedAsState` 改底色）；hairline 在底部，`dividerInset` 为空时从 `leading` 的右缘开始（WeUI 的做法），没有 leading 时从 16dp 开始 |
| `WxIconChip` | `(icon: ImageVector, tint: Color, size: Dp = 28.dp)`。圆角 6dp、`tint.copy(alpha = 0.12f)` 底，图标 20dp |
| `WxSectionTitle` | `(text: String)`。14sp `fg1`，上 16 下 8，左右 16 |
| `WxSearchBar` | `(query: String, onQueryChange: (String) -> Unit, modifier, placeholder: String)`。外层 `bg0` 上下 8dp 左右 12dp；框 `bg2` 高 34dp 圆角 6dp，左侧 `WxIcSearch` 16dp `fg2`，`BasicTextField` 14sp；右侧清除键 |
| `WxBadge` | `(count: Int, modifier, dot: Boolean = false)`。`red` 底白字 11sp 半粗，最小宽 18dp、高 18dp、圆角 9dp；`count > 99` 显示 `99+`；`dot = true` 时画 8dp 的实心圆；`count <= 0` 不画 |
| `WxAvatar` | `(file: File?, name: String, size: Dp, modifier, corner: Dp = 6.dp)`。自己写（不要复用 `ui/CharacterAvatar.kt`，它的占位底色取 `primaryContainer`）：`clip(RoundedCornerShape(corner)).background(bg1)`，有文件用 `SubcomposeAsyncImage`，失败或无文件显示首字（`fg1`，字号随 size：40dp→18sp，48dp→20sp，56dp→24sp） |
| `WxGroupAvatar` | `(data: WechatData, chat: WxChat, size: Dp)`。白底圆角方形，`chat.memberIds.take(9)` 排成 3×3，格间距 2dp，每格是 `WxAvatar(corner = 0.dp)`（联系人的头像或首字）。不满 9 个时左上对齐 |
| `WxMeAvatar` | `(viewModel: WechatViewModel, data: WechatData, size: Dp)`。**「我」的唯一头像来源**：有绑定的角色卡用卡图，否则 `brand` 底白字首字。现在「我」页用卡图、聊天窗口却是绿底首字、消息右侧干脆是空的，三处统一成它 |
| `WxPrimaryButton` | `(text: String, onClick: () -> Unit, modifier, enabled: Boolean = true, destructive: Boolean = false)`。48dp 圆角 8dp，`brand`（destructive 用 `red`），按下 `brandPressed` |
| `WxTextButton` | `(text: String, onClick: () -> Unit, color: Color = Wx.link)`。16sp，44dp 点击区 |
| `WxTextField` | `(value: String, onValueChange: (String) -> Unit, modifier, placeholder: String? = null, singleLine: Boolean = false, minLines: Int = 1, maxLines: Int = Int.MAX_VALUE, enabled: Boolean = true)`。`bg1` 底圆角 4dp 最小高 40dp，`BasicTextField` 17sp `fg0`，占位 `fg2`，光标 `brand` |
| `WxDialog` | `(onDismiss: () -> Unit, title: String? = null, text: String? = null, content: (@Composable () -> Unit)? = null, confirmText: String? = null, onConfirm: (() -> Unit)? = null, dismissText: String? = null, onDismissConfirm: (() -> Unit)? = null, destructive: Boolean = false)`。用 `androidx.compose.ui.window.Dialog` + `Surface(shape 12dp, color bg2)`；按钮并排各 `weight(1f)`，中间竖 hairline，上方横 hairline；确认字色 `brand`（destructive 为 `red`），取消字色 `fg0`；点击有 `active` 底色 |
| `WxDarkMenu` | `(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit)`。保留 M3 `DropdownMenu`（定位、关闭行为现成），只换皮：`MaterialTheme(colorScheme = 调色板.toMaterialScheme().copy(surface = menuBg, surfaceContainer* = menuBg, onSurface = menuFg))` + `DropdownMenu(shape = RoundedCornerShape(8.dp), containerColor = menuBg)`；菜单项统一 52dp / 17sp / `menuFg` |
| `WxNoticeBar` | `(text: String, actionText: String?, onAction: (() -> Unit)?, onSecondary: (() -> Unit)?, secondaryText: String?)`。`warnBg` 底，文字 13sp `warnInk`，右侧 `WxTextButton` |
| `WxSystemBars` | `(palette: WxPalette, restoreStatusBar: Color, restoreNavBar: Color, restoreDark: Boolean)`。`DisposableEffect(Unit)`：把 `window.statusBarColor` 设成 `palette.bg0`、`navigationBarColor` 设成 `bg1`、图标明暗随 `palette.isDark`（照 `ui/theme/Theme.kt` 的 `SystemBarAppearance` 写）；`onDispose` 恢复成传入的 App 主题颜色。恢复值在 `WechatScreen` 最外层（包 `MaterialTheme` 之前）用 `MaterialTheme.colorScheme.background` / `surfaceContainerLow` 取 |
| `wxBubbleShape` | `(mine: Boolean): Shape`。`GenericShape`（lambda 自带 `Density`，`dp.toPx()` 可直接用；composable 里 `remember(mine) { wxBubbleShape(mine) }`）。几何：令 `r = 6dp`（圆角）、`tail = 6dp`（三角伸出的长度和高度）、`top = 14dp`（尾巴上沿距气泡顶部）。`mine` 时主体是一整块圆角 `r` 的矩形，占 `[0, w − tail]` 的宽度；尾巴是贴在主体右缘外侧的实心三角：`(w − tail, top)` → `(w, top + tail)` → `(w − tail, top + 2·tail)`。对方气泡左右镜像：主体占 `[tail, w]`，三角指向左边。主体用 `RoundRect` + `addPath` 画，三角用 `moveTo / lineTo / close` 画。不做 RTL 镜像 |

### 4.6 逐页改动

**通用**：`feature/wechat/` 下现有的 `object WechatTheme` 删除，全部引用换成 `Wx.*`；`Color(0xFF...)` 字面量全部清除；`TopAppBar` 全部换成 `WxTopBar`；`HorizontalDivider(color = WechatTheme.RowDivider)` 换成 1dp（或 `Dp.Hairline`）的 `HorizontalDivider(color = Wx.line)`；页面底色 `bg0`、行底色 `bg2`。

#### 批次 C1：框架 + 列表（最显眼，先做）

| 文件 | 改动 |
|---|---|
| `WechatScreen.kt` · `WechatScreen` | 外层读 App 的 `MaterialTheme.colorScheme.background.luminance()` 判断 App 是否深色（可选批次 D 才用它选暗色调色板，现在固定 `WxLightPalette`）。`CompositionLocalProvider(LocalWxPalette provides palette) { MaterialTheme(colorScheme = palette.toMaterialScheme()) { … } }`。加 `WxSystemBars` |
| `WechatScreen.kt` · `WechatScreenContent` | `Scaffold(containerColor = Wx.bg0, contentWindowInsets = WindowInsets(0, 0, 0, 0))`；`topBar = WxTopBar(title = 当前 tab 名, actions = { 微信/通讯录 tab 放 `WxIcAdd`，点击区 44dp，打开 `WechatChatListMenu` })`；`bottomBar = WxTabBar(...)`，`badge` 的传法见下面单独一行 |
| `WechatScreen.kt` · 删除 `WechatBottomBar` | 由 `WxTabBar` 取代 |
| `WechatScreen.kt` · `WechatChatListPage` | LazyColumn 底 `bg0`；第一项是 `WxSearchBar`（按 `data.chatDisplayName` 过滤，状态放页面内 `rememberSaveable`）；「手机时间」行 `WechatClockHeader` 保留功能，样式改成居中 12sp `fg2`、上下 6dp，底 `bg0`；行与行之间分割线从 64dp 起 |
| `WechatScreen.kt` · `WechatChatRow` | 套 `WxCell` 的规格但自己写（三段式）：左边距 12、高 64；头像用 `WxAvatarBox`（群 → `WxGroupAvatar`，单聊 → `WxAvatar` 48dp）；`chat.pinned` 为 true 时行底 `pinned`；**未读数徽标叠在头像右下角**（`Box(avatar) { …; WxBadge(Modifier.align(BottomEnd).offset(x = 4.dp, y = 2.dp)) }`）；名称 17sp；摘要 14sp `fg1`；右列：时间 12sp `fg2`、「待回复 N」11sp `orange` |
| `WechatScreen.kt` · `formatChatListTime` | 换成 `WechatTimeFormat.listTime(...)`（见 C2 的时间格式，**C1 就先把 `WechatTimeFormat` 建好**，因为列表先用） |
| `WechatScreen.kt` · `NewMessageBanner` | 白底圆角 12dp、阴影 8dp 保留，文字色换 token |
| `WechatScreen.kt` · `WxAvatarBox` | 群头像改九宫格；`WxContactAvatar` 改调 `WxAvatar` |
| `WechatScreen.kt` · 底部栏 badge | `WxTabBar` 的 `badge`：微信 tab 传未读总数，发现 tab 传 `data.momentsUnread`（圆点），其余 0 |
| `WechatScreen.kt` · `WechatTimeBanner` | 改用 `WxNoticeBar` |
| `WechatContactsPages.kt` · `WechatContactsPage` | 结构改成：`bg0` → `WxSearchBar` → 功能入口组 `WxCellsGroup`（两行：`WxIcAddFriends`（橙）「添加联系人」→ 现有的 `newContact` 流程；`WxIcGroup`（绿）「发起群聊」→ 现有的建群对话框）→ 8dp 间隔 → 有群时 `WxSectionTitle("群聊")` + `WxCellsGroup`（群行：九宫格 40dp + 名称）→ `WxSectionTitle("联系人")` + `WxCellsGroup`（联系人行：头像 40dp、名称、关系说明、「已屏蔽」红字）。原顶栏「+」菜单保留 |
| `WechatMePages.kt` · `WechatDiscoverPage` | `bg0`；8dp 间隔；一组 `WxCellsGroup`：`WxIconChip(WxIcMoments, Wx.moments)` + 「朋友圈」+ 未读徽标 + 箭头（这个蓝色加进 `WxPalette`，命名 `moments`） |
| `WechatMePages.kt` · `WechatMePage` | `bg0`；资料行（白底，56dp 头像 `WxMeAvatar`、昵称 20sp 半粗、下一行「绑定的会话标题 / 未绑定聊天会话」14sp `fg1`、右侧 `WxIcQrCode` `fg2`，点击改昵称）→ 8dp 间隔 → 组 1：`WxIcAddFriends`（橙）「AI 生成联系人」+ 说明 → 8dp 间隔 → 组 2（四行，组内 hairline）：`WxIcLink`（`Wx.blue`）API 设置、`WxIcNote`（`Wx.purple`）提示词设置、`WxIcFolder`（`Wx.green`）世界书设置、`WxIcTime`（`Wx.coral`）剧情上下文 → 12dp → 底部说明 14sp `fg2` |
| `WechatMePages.kt` · 删除 `SettingsRow` | 由 `WxCell` 取代 |

C1 完成后：`grep -n "WechatTheme" app/src/main -r` 应只剩还没改的聊天窗口/朋友圈/对话框文件（C2、C3 处理）。

#### 批次 C2：聊天窗口

| 文件 | 改动 |
|---|---|
| 新建 `core/wechat/WechatTimeFormat.kt` | 纯函数、只用 `java.time`：`listTime(millis, nowMillis, locale, yesterdayLabel)`：同一天 → 本地短时间（`DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)`）；昨天 → `yesterdayLabel`；6 天内 → 星期几（`ofPattern("EEE")`）；同年 → `ofPattern("MMMd")`；否则 `ofPattern("yMMMd")`。`separator(...)`：同上但后面都跟短时间（昨天 → 「昨天 3:20」）。`fullDateTime(millis, locale)`：`yyyy-MM-dd HH:mm`（只给「每段回复下方那行时间」用）。**「现在」一律传手机的共享时钟 `timeSync.clockMillis`，不用系统时间**（未同步时退回 `System.currentTimeMillis()`）。放 core 是为了能 JVM 单测 |
| `WechatChatWindow.kt` · 顶栏 | `WxTopBar(title = 会话名, subtitle = 微信时间 / 未同步提示, onBack, actions = { ⋯ 菜单 })`。⋯ 菜单（`WxDarkMenu` 或普通 `DropdownMenu`）：单聊有「联系人资料」（复用 `ContactEditDialog`，它是 `internal`，同包可用）；都有「设置手机时间」（`onSetTime`）和「删除该聊天」（确认后 `viewModel.deleteChat(chat.id)` 再 `onBack()`——这个 VM 函数早就有，一直没有界面入口） |
| `WechatChatWindow.kt` · 根布局 | 聊天窗口不在 `Scaffold` 里，inset 要自己处理：根 `Column` 现在只有 `.imePadding()`，改成 `.navigationBarsPadding().imePadding()`（输入栏才会抬到系统导航栏之上，键盘弹出时由 `imePadding` 接管）；顶栏的状态栏 inset 由 `WxTopBar` 负责 |
| `WechatChatWindow.kt` · 列表 | 底 `bg0`，左右 12dp；消息间距：与上一条同一侧 4dp，换侧 12dp（现在是统一 10dp） |
| `WechatChatWindow.kt` · 时间标签 | 居中 12sp `fg2`，文字用 `WechatTimeFormat.separator`；「每段回复下方的时间行」是功能需要（`docs/WECHAT_MODULE.md` 里有记载），保留，但改成同样的 12sp `fg2`、靠左缩进 56dp |
| `WechatChatWindow.kt` · 头像 | 对方：`WxAvatar` 40dp 圆角 6；**「我」那一侧补上 `WxMeAvatar` 40dp**（替换现在的空 `Box`）。删除 `WxMessageAvatar` 里的绿底首字分支 |
| `WechatChatWindow.kt` · 文字气泡 `WechatTextBubble` / `WxBubble` | 形状 `wxBubbleShape(mine)`；底色 `bubbleMine` / `bg2`；内边距横 12 纵 9；正文 17sp/24sp `fg0`；`widthIn(max = (LocalConfiguration.current.screenWidthDp - 24).dp * 0.72f)` |
| `WechatChatWindow.kt` · 其它气泡 | `WxVoiceBubble`：宽 = `(60 + 6 * durationSec).coerceIn(60, 160)`dp，图标 `WxIcVoice`（「我」的镜像翻转）；`WxQuoteBubble`、`WxLocationBubble`（图标 `WxIcLocation`）改用 `wxBubbleShape` 和新字号；`WxRedpacketBubble` / `WxTransferBubble` **只统一圆角（8dp）和阴影（1dp）**，造型不动；`WxSystemNotice` 去掉灰底，纯文字 12sp `fg1` 居中；媒体气泡失败/排队占位的图标换 `WxIcRefresh` |
| `WechatChatWindow.kt` · 长按菜单 | 换 `WxDarkMenu`；两个文件里各有一份 `WxMenuItem`，合并成 `WxKit.kt` 里的一个 |
| `WechatChatWindow.kt` · 待回复条 | 改 `WxNoticeBar`，主操作文字用现有 `wx_generate_reply` |
| `WechatChatWindow.kt` · 「对方正在输入…」 | 居中 12sp `fg2`（文字用现有 `wx_typing_indicator`） |
| `WechatChatWindow.kt` · 输入栏（抽成 `WxInputBar`，放 `WxKit.kt`） | Row（底 `bg0`，左右 8 上下 7）：`WxIcVoice`（点击 → `viewModel.reportError(UiStrings.get(S.wx_voice_unsupported))`）→ 输入框（`bg2` 圆角 6dp 最小高 40dp，`BasicTextField` 17sp，`maxLines = 4`，`imePadding`）→ 有字时：`WxIcSticker` + 「发送」绿色小按钮（`wx_send`）；无字时：`WxIcSticker` + `WxIcAdd`（点击 → `wx_plus_unsupported` 提示）。`WxIcSticker` 点击展开/收起表情面板：输入栏上方一块 `bg1` 底的面板，8 列 × 6 行共 48 个常用 emoji（用 Unicode 字符常量数组，不要图片资源），点击追加到输入框末尾 |
| `WechatChatWindow.kt` · 引用栏 | 文字色换 token，其余不动 |

#### 批次 C3：对话框 + 表单 + 朋友圈

| 文件 | 改动 |
|---|---|
| 5 个 UI 文件 | 13 处 `AlertDialog` 调用（分布在 11 个对话框 composable 里）换成 `WxDialog`：`WechatTimeDialog`（`WechatScreen.kt`）；`ContactEditDialog`、`NewGroupDialog`（`WechatContactsPages.kt`）；编辑消息、删除消息（`WechatChatWindow.kt`）；`NicknameDialog`、`AiContactsDialog` 的三个状态（`WechatMePages.kt`）；删除动态、删除评论、`TextEditDialog`、`PublishDialog`（`WechatMomentsPage.kt`）。删除类确认的 `destructive = true`。`OutlinedTextField` 全部换 `WxTextField` |
| `WechatMePages.kt` · `WechatSubPage` 及使用它的 6 个页面（API / 提示词 / 世界书 / 剧情 4 个一级页，加世界书条目页、剧情预览页） | `WxTopBar`；内容底 `bg0`；每个子页的字段装进 `WxCellsGroup`（左右 16dp 内边距），说明文字用 `WxSectionTitle` 的样式放在组下方；标签 14sp `fg1`、输入 17sp；`RadioButton` / `Switch` / `Checkbox` 保留 M3（颜色已被包着的 `colorScheme` 变绿），行高 48dp；底部「保存」用 `WxPrimaryButton`，左右 16dp |
| `WechatMomentsPage.kt` · 页面骨架与顶栏 | 改成两层 `Box`：底层 `Column { 时间提示横幅（仅 S0/S1，见下）；PullToRefreshBox { LazyColumn { 封面；动态… } } }`；顶层是 `overlay = true` 的 `WxTopBar`（返回、`WxIcCamera` 发布，白色），`align(Alignment.TopCenter)`。顶栏用 `derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 封面可见余量 }` 判断是否已滚过封面：没滚过是透明底白图标，滚过后切成 `bg0` 底 + 居中标题「朋友圈」`fg0` + 深色图标。因为顶栏是浮层，底层内容要自己留出顶部空间：`LazyColumn` 的 `contentPadding` 顶部留 0（封面自带渐变底，直接画到状态栏下面，高度 270dp 里包含状态栏高度），横幅则加 `Modifier.statusBarsPadding().padding(top = 44.dp)` |
| `WechatMomentsPage.kt` · `MomentsCover` | 高 = 270dp + 状态栏高度（`WindowInsets.statusBars` 转 dp），底色 `Brush.verticalGradient(coverTop, coverBottom)`；右下角（距右 16dp、距底 16dp）：昵称 17sp 半粗白字 + `WxMeAvatar` 60dp（外面 2dp 白边，圆角 8dp） |
| `WechatMomentsPage.kt` · `MomentPostCard` | 内边距 左右 16 上下 14；头像 40dp；昵称 15sp 半粗 `link`；正文 17sp/24sp `fg0`；时间 13sp `fg2`；右侧操作条：`bg1` 底圆角 4dp 的 Row，两个 20dp 图标（`WxIcComment`、`WxIcLike` / 已赞 `WxIcLikeFilled` + `link` 色），中间竖 hairline；下方点赞评论块 `bg1` 圆角 4dp、内边距 8/6，点赞行 `WxIcLikeFilled` 13dp + 昵称 `link` 15sp，评论每行用 `AnnotatedString`：昵称 `link`、「回复 X」`link`、冒号之后的正文 `fg0`（现在整行都是蓝的） |
| `WechatMomentsPage.kt` · `MomentImageGrid` | 每行最多 3 张，边长 =（屏宽 − 32 − 头像 40 − 间距 10 − 两个 4dp 间距）/ 3，正方形，间距 4dp |
| `WechatMomentsPage.kt` · `CommentInputBar` / `DarkMenu` | 输入框换 `WxTextField`，发送用 `WxPrimaryButton` 的紧凑版（高 40dp）；根 `Column` 的 `.imePadding()` 改成 `.navigationBarsPadding().imePadding()`；`DarkMenu` 删除，改用 `WxDarkMenu` |

#### 批次 D（可选，做完 C1–C3 后由用户决定是否做）：暗色

`WechatScreen` 里按外层 `MaterialTheme.colorScheme.background.luminance() < 0.5f` 选 `WxDarkPalette`，`WxSystemBars` 跟随。真微信有暗色模式；不做的话微信页保持现在的「始终浅色」。

### 4.7 i18n 文案（`_i18n/wechat.tsv` + `translations.tsv`）

| key | zh | en | ja | ko |
|---|---|---|---|---|
| `wx_search` | 搜索 | Search | 検索 | 검색 |
| `wx_time_yesterday` | 昨天 | Yesterday | 昨日 | 어제 |
| `wx_more` | 更多 | More | その他 | 더보기 |
| `wx_menu_delete_chat` | 删除该聊天 | Delete this chat | このチャットを削除 | 이 채팅 삭제 |
| `wx_delete_chat_confirm` | 将删除「%1$s」的全部聊天记录，联系人会保留。 | All messages in "%1$s" will be deleted; the contact is kept. | 「%1$s」のメッセージをすべて削除します。連絡先は残ります。 | "%1$s"의 메시지가 모두 삭제됩니다. 연락처는 유지됩니다. |
| `wx_voice_unsupported` | 这部手机不支持语音输入，请用键盘打字 | Voice input isn't available on this phone; type with the keyboard | この携帯は音声入力に対応していません。キーボードで入力してください | 이 휴대폰은 음성 입력을 지원하지 않습니다. 키보드로 입력하세요 |
| `wx_plus_unsupported` | 暂时只能发送文字和表情 | Only text and emoji can be sent for now | 現在送れるのはテキストと絵文字だけです | 지금은 텍스트와 이모지만 보낼 수 있습니다 |
| `wx_emoji_panel` | 表情 | Emoji | 絵文字 | 이모지 |

复用：`wx_contact_edit`（联系人资料）、`wx_time_set_manually`（设置时间）、`wx_delete`、`wx_cancel`、`wx_send`、`wx_save`、`wx_typing_indicator`、`wx_generate_reply`、`wx_media_failed`、`wx_msg_quote` / `wx_msg_edit` / `wx_msg_delete`。

### 4.8 测试

| 文件 | 内容 |
|---|---|
| `app/src/test/java/app/tellev/core/wechat/WechatTimeFormatTest.kt`（新） | `listTime`：同一天、昨天、本周、同年、跨年、`millis = 0` → 空串；`separator` 同上；用固定 `nowMillis`，locale 传 `Locale.SIMPLIFIED_CHINESE` 和 `Locale.ENGLISH` 各验一遍输出包含预期片段（如 zh「昨天」、en「PM」或「AM」）。**断言不要写死完整字符串**（JDK 的 CLDR 版本会变） |
| 现有 8 个微信测试类（114 个用例；`docs/WECHAT_MODULE.md` 写的 111 是旧数） | 必须保持全绿——本包不改 `core/wechat/` 里任何解析/合并逻辑 |

UI 没有 JVM 单测，靠下面的验收。

### 4.9 验收清单

- [ ] 四个 tab 都有图标，选中变绿；tab 栏不被系统导航栏遮住（三键导航和手势导航各看一次）
- [ ] 顶栏 44dp、「+」在右侧；会话行未读数在头像右下角；群头像是九宫格；置顶会话行是灰底
- [ ] 通讯录：搜索框 + 两个带图标的入口行 + 「群聊」「联系人」分组标题，行间有分割线
- [ ] 发现：朋友圈一行带彩色图标和红点
- [ ] 「我」：资料行 + 两组带图标的白底列表，组内有分割线、组间有灰底间隔
- [ ] 聊天窗口：两侧都有头像；气泡有尾巴、17sp；时间分隔是「下午 3:20 / 昨天 …」；输入栏是 语音-输入框-表情-＋ 的布局，有字时出现绿色「发送」；表情面板能插入 emoji；⋯ 菜单能删聊天
- [ ] 长按气泡：深灰圆角菜单
- [ ] 所有对话框是灰白居中、底部文字按钮带上下分割线；表单输入框没有外框和浮动 label
- [ ] 朋友圈：透明顶栏盖在封面渐变上，滚过后变实底；点赞评论是「··· ♡」小条；评论正文是黑字
- [ ] App 切深色主题后进微信页：状态栏颜色与标题栏一致，没有色差；退出微信页后状态栏恢复
- [ ] `grep -rn "WechatTheme" app/src/main` 无结果；`grep -n "Color(0x" app/src/main/java/app/tellev/feature/wechat/*.kt` 只在 `WxTokens.kt`；`grep -c "AlertDialog\|OutlinedTextField" …/feature/wechat/*.kt` 全为 0
- [ ] 每个页面在模拟器上截图，对照 4.3 的尺寸表逐项量
- [ ] 更新 `docs/WECHAT_MODULE.md` 第 1 节文件地图：加 `WxTokens.kt` / `WxIcons.kt` / `WxKit.kt` 三行，`core/wechat/` 加 `WechatTimeFormat.kt`

---

## 5. 不要做的事

- 不要改 `Warm` / `Classic` 的任何颜色值和枚举名。
- 不要把会话条数写进 ST 的 jsonl（`chat_metadata` 或首行）——tellev 私有数据不进 ST 格式，这是 `ChatJsonlCodec.kt` 里写明的纪律；缓存只能放 `session-stats.json`。
- 不要让列会话去全量解析 jsonl；也不要让「打开面板」触发全部会话的文件扫描（扫描只对没有缓存项的会话各发生一次）。
- 不要在微信页里临摹微信的图标或 logo，用附录里的 WeUI 图标；不要删 `WxIcons.kt` 文件头的 MIT 许可声明。
- 不要改 `core/wechat/` 下的解析、合并、提示词代码（`WechatTimeFormat.kt` 是新增的纯函数文件，除外）。
- 不要为了过测试把摘要的大小字段写成 0。

---

## 6. 复核记录

写完后做了一轮复核：先用脚本核对文中引用的全部文件路径、i18n key（复用的都已存在、新增的 key 都未占用）、两个附录文件的语法要素；再由一个独立的只读评审对照代码逐条查验。查出并已修正的问题：

| # | 问题 | 处理 |
|---|---|---|
| 1 | `ThemePalettes.kt.txt` 里 14 个配色是 `private val`，`Theme.kt` 跨文件引用编译不过 | 附录改成 `internal val` |
| 2 | 批量删除：当前会话在批量里但它自己没删掉时，写入环境被退役后没有重新拉起，之后每次写入都抛错 | 3.4 增加步骤 ④，恢复只看「当前会话是否在 failed 里」 |
| 3 | 批量删除丢了原来的「已删除但清理未完成」分支，部分成功时不报失败 | 3.4 改成三桶记账（gone / failed / cleanupFailed）+ 严重度优先的单条提示 |
| 4 | 级联清理的异常会打断循环且不报错；切换到下一个会话失败没有映射 | 3.4 ③ 逐个 `runCatching`，⑤ 整段包起来并写明失败映射 |
| 5 | 创建时间的第 5 级回退（文件系统创建时间）会让现有测试夹具不相等，且备份恢复后是误导日期 | 删掉第 5 级，未知就返回 0 |
| 6 | 「5 个设置子页」数目不对 | 改成「使用 `WechatSubPage` 的 6 个页面」 |
| 7 | 「会话」按钮做成无条件会在 DSH 顶栏和抽屉按钮重复 | 只去掉 `sessions.isNotEmpty()` 条件，保留 `!useDsh` |
| 8 | `refreshSessions` 没持切换锁，可能把重命名前的旧标题刷回去 | 改为持锁 |
| 9 | 「读前两行」没说跳过空行 | 改成「前两个非空行」 |
| 10 | 没提当前会话那一条摘要是 `toSummary()` 现拼的、没有大小 | 3.2 补充说明 |
| 11 | 对话框数量（写成 11，实际 13 处调用）、微信测试数（写成 111，实际 114） | 已更正 |
| 12 | 气泡形状的尺寸描述自相矛盾；页面行里直接写了十六进制颜色；`WxBadge` 的圆点参数重复说明 | 重写该行；入口色进调色板（`Wx.moments` 等）；删重复说明 |
| 13 | 「微信」tab 的选中态图标是 WeUI 的实心单气泡，不像微信 | 换成原创绘制的双气泡，附录已更新并目视核对 |
| 14 | i18n 说明里把 `wx_typing_indicator` 误说成只在未提交的 a13 文件里 | 更正（它也在 `wechat.tsv`） |
