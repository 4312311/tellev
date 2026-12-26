# 微信世界书设置 / 附近的人五项修正设计

- 状态：待实装（2026-12-26 用户拍板）
- 基线：`master` @ `8fa9590`（工作区干净，只剩无关的 `bash.exe.stackdump`，不要提交它）
- 执行方式：新会话按本文逐项实装；每项独立提交，i18n 词条随功能走
- 本文自包含，实装前不需要再读聊天记录

## 0. 一页总览

| # | 改动 | 一句话 | 主要文件 |
|---|---|---|---|
| 1 | 去脚本开关加破限警告 | 开关下方加一行**橙色**警告 | `WechatMePages.kt` + i18n |
| 2 | 条目重置按钮 | 每本书一个「重置为世界书原状」，清排除/强带记录 | `WechatMePages.kt`、`WechatViewModel.kt` |
| 3 | 附近的人头像回落 | 出图失败/没引擎/文字版 → 借关联联系人的头像 | `WxNearbyModule.kt` |
| 4 | 刷新心情可选重生成头像 | 弹窗里**折叠**的勾人区，用现有提示词重出图 | `WechatNearbyPage.kt`、`WxNearbyModule.kt` |
| 5 | 世界书未变化先确认 + 空结果文案拆分 | 指纹没变弹确认（可继续）；「没角色」和「没新角色」分开说 | `WxNearbyModule.kt`、`WechatNearbyPage.kt`、`WechatNearbyScan.kt` |
| 6 | 关联时统一档案 | 附近档案写回 `contact.profile`，让头像/关系提示词也读新档 | `WechatContactMerge.kt` |

## 1. 已确认的决策与不做的事

- **触发模式（关键词）下，微信里没勾选的条目不会被关键词触发**。勾选是唯一资格门槛，关键词是资格之上的第二道；代码现状即如此（`WechatPromptKit.keyedWorldEntries` 先按勾选过滤再进扫描器），**不要改**。唯一例外是转正世界书角色的强制条目（`WechatModuleHooks.forcedWorldEntries`），不看勾选也不看关键词。
- **重置只重置条目勾选**：不动「选了哪些书」、不动「全部注入/触发模式」、不动字数上限。目标状态 = 书里 `enabled` 的条目全勾、`enabled = false` 的全不勾。
- **头像回落是「失败才借」**：先试世界书/附近档案自己的新头像，失败了才借联系人的；不要一关联就拷，否则新头像永远不生成。
- **重生成头像用现有 `avatarPrompt`**，不重写提示词、不换镜头（镜头轮换是联系人批量头像那套，附近的人不搞）。旧头像保留到新图成功。
- **世界书没变化的确认框可以继续**，不是拦截。
- **不做**：联系人/附近的人两条记录合成一条（读取侧已统一，合并是大改）；`mergeAiContacts` 重生成联系人时覆盖 `contact.profile` 的既有行为（见 §8 遗留）。
- 不改版本号、不打包、不 push。

## 2. 逐项规格

### 2.1 去脚本开关的破限警告（纯文案 + 颜色）

**现状**：`WechatMePages.kt` 的 `WechatWorldSettingsPage` 里，「去除条目内的脚本」开关的说明（`wx_worlds_strip_scripts_hint`）只解释开/关各发生什么，没有破限风险提示。开关默认开（`WechatSettings.worldBookStripScripts = true`）。

**改法**：在该开关 Row 的 `Column` 内、hint 文本下面加一行橙色警告：

```kotlin
Text(
    stringResource(R.string.wx_worlds_strip_scripts_warn),
    fontSize = 12.sp,
    lineHeight = 17.sp,
    color = Wx.orange,
)
```

**验收**：开关下方出现橙色警告行；四语言齐全；`python tools/i18n_consolidate.py` 通过。

### 2.2 条目重置按钮

**现状**：`WechatWorldEntriesPage` 只能逐条勾/取消，没有批量重置；勾选状态存在会话设置的 `worldBookExcludedEntries` / `worldBookExtraEntries` 里（`WechatViewModel.setWorldEntryChecked`，约 3633 行）。

**改法**：

1. `WechatViewModel` 新增：

```kotlin
/** 「重置为世界书原状」：清掉本书在微信里的排除/强带记录，勾选回到书里 enabled 的状态。 */
fun resetWorldEntries(bookId: String) {
    updateSessionSettings { own ->
        own.copy(
            worldBookExcludedEntries = own.worldBookExcludedEntries - bookId,
            worldBookExtraEntries = own.worldBookExtraEntries - bookId,
        )
    }
}
```

2. `WechatWorldEntriesPage` 的 summary 行（`wx_worlds_entries_summary`）下方加一个文字按钮：

```kotlin
Text(
    stringResource(R.string.wx_worlds_reset_entries),
    fontSize = 13.sp,
    color = Wx.link,
    modifier = Modifier.clickable { viewModel.resetWorldEntries(book.id) },
)
```

**验收**：书里 10 条、前 5 条 enabled；微信里取消了前 5 条中的 3 条 → 点重置后前 5 条全勾、后 5 条不勾；已选书、注入模式、字数上限都不变。

### 2.3 附近的人头像回落（失败才借联系人头像）

**现状**：`WxNearbyModule.generateAvatars`（约 1243 行）出图成功会走 `WechatContactMerge.withAvatarFromNearby` 把新图回写关联联系人（单向 附近→联系人）；**失败 / 没配生图引擎（函数开头直接 return）/ 文字版没有 `avatarPrompt`（循环里 continue）三种情况什么都不做**，附近的人就一直没头像、卡片显示首字占位，而关联联系人明明有头像。

**改法**：

1. 新增私有方法：

```kotlin
/** 附近的人没出过头像时借用关联联系人的头像（V5 §4.4 的反向兜底；联系人也没头像就保持占位）。 */
private suspend fun seedAvatarFromLinkedContact(person: WxNearbyPerson) {
    val contactId = person.promotedContactId ?: return
    if (person.avatarPath != null) return
    host.updatePhone { current ->
        val contactAvatar = current.contacts.firstOrNull { it.id == contactId }?.avatarPath
        if (contactAvatar.isNullOrBlank()) current
        else current.copy(
            nearbyPeople = current.nearbyPeople.map {
                if (it.id == person.id && it.avatarPath == null) it.copy(avatarPath = contactAvatar) else it
            },
        )
    }
}
```

2. `generateAvatars` 加 `force: Boolean = false` 参数（§2.4 要用），并补三条回落路径：

```kotlin
private suspend fun generateAvatars(people: List<WxNearbyPerson>, force: Boolean = false) {
    if (!runCatching { host.comms.imageGenerationReady() }.getOrDefault(false)) {
        // 没配生图引擎：头像全部回落到关联联系人的现有头像。
        people.forEach { seedAvatarFromLinkedContact(it) }
        return
    }
    val sessionId = host.sessionId.value ?: return
    var firstFailure: String? = null
    for (person in people) {
        if (!force && person.avatarPath != null) continue
        if (person.avatarPrompt.isBlank()) {
            seedAvatarFromLinkedContact(person)
            continue
        }
        val prompt = person.avatarPrompt
        runCatching { host.comms.generateAvatarImage(sessionId, person.id, prompt) }
            .onSuccess { result ->
                // ……现有成功分支原样保留（回写联系人那套不动）……
            }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                if (firstFailure == null) firstFailure = it.message
                seedAvatarFromLinkedContact(person)
            }
    }
    if (firstFailure != null) host.reportError(firstFailure)
}
```

**验收**：
- 断网/关掉生图引擎后扫世界书：附近卡片显示关联联系人的头像；联系人也from没头像时仍是首字占位。
- 生图成功时行为不变：附近的人用新图，并回写覆盖联系人头像。
- 非关联的附近的人（没 `promotedContactId`）失败后仍走原逻辑（首字占位 + 一条失败提示）。

### 2.4 刷新心情时可选重新生成头像（折叠勾选）

**现状**：`WechatNearbyPage.kt` 有两个入口会刷心情——`NearbyWorldbookDialog`（刷新世界书陌生人，带「同时刷新附近人状态」复选）和 `NearbyMoodOnlyDialog`（只刷新心情）。两者都没有头像选项。联系人侧已有可参考的勾人弹窗 `AiAvatarsDialog`（`WechatMePages.kt` 约 760 行）。

**改法**：

1. `WechatNearbyPage.kt` 新增折叠区（默认收起，点标题展开）：

```kotlin
@Composable
private fun NearbyAvatarRegenSection(
    people: List<WxNearbyPerson>,      // 已经过滤：avatarPrompt 非空的附近的人
    checked: Set<String>,
    onToggle: (String, Boolean) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
        ) {
            Text(stringResource(R.string.wx_nearby_avatar_regen), fontSize = 14.sp, color = Wx.fg0, modifier = Modifier.weight(1f))
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null, tint = Wx.fg1,
            )
        }
        if (expanded) {
            Text(stringResource(R.string.wx_nearby_avatar_regen_hint), fontSize = 12.sp, lineHeight = 17.sp, color = Wx.fg1)
            if (people.isEmpty()) {
                Text(stringResource(R.string.wx_nearby_avatar_regen_empty), fontSize = 13.sp, color = Wx.fg2)
            } else {
                Column(
                    Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                ) {
                    people.forEach { person ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clickable { onToggle(person.id, person.id !in checked) }
                                .padding(vertical = 2.dp),
                        ) {
                            Checkbox(checked = person.id in checked, onCheckedChange = { onToggle(person.id, it) })
                            Spacer(Modifier.width(8.dp))
                            Text(person.name, fontSize = 14.sp, color = Wx.fg0, maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.wx_nearby_avatar_regen_count, checked.size), fontSize = 13.sp, color = Wx.fg1)
        }
    }
}
```

2. 两个弹窗接入：
   - `NearbyWorldbookDialog` 增加 `people: List<WxNearbyPerson>` 参数与 `regenChecked` 状态；**仅当 `refreshMoodsToo` 勾选时**在心情复选行下方显示 `NearbyAvatarRegenSection`；`onConfirm` 变为 `(Long, Boolean, Set<String>) -> Unit`，第三参传勾选 id。
   - `NearbyMoodOnlyDialog` 增加 `people` 参数，始终显示该区；`onConfirm` 变为 `(Long, Set<String>) -> Unit`。
   - `WechatNearbyPage` 调用处传 `data.nearbyPeople.filter { it.avatarPrompt.isNotBlank() }`，并把 id 集合透传给模块。

3. `WxNearbyModule` 签名与实现：

```kotlin
fun refreshWorldbooks(
    elapsedMinutes: Long = WX_NEARBY_DEFAULT_ELAPSED_MINUTES,
    refreshMoodsToo: Boolean = true,
    regenAvatarIds: Set<String> = emptySet(),
) = launchBusy { /* 现有逻辑；心情刷新成功（moodResult != null）后调 regenerateAvatars(regenAvatarIds) */ }

fun refreshMoodsOnly(elapsedMinutes: Long = 0L, regenAvatarIds: Set<String> = emptySet()) = launchBusy {
    /* 现有逻辑；刷新成功后调 regenerateAvatars(regenAvatarIds) */
}

/** 「同时重新生成头像」：勾选的人用现有 avatarPrompt 强制重出图（旧头像保留到新图成功）。 */
private suspend fun regenerateAvatars(personIds: Set<String>) {
    if (personIds.isEmpty()) return
    val people = host.data.value.nearbyPeople.filter { it.id in personIds && it.avatarPrompt.isNotBlank() }
    if (people.isEmpty()) return
    launchMediaWork { generateAvatars(people, force = true) }
}
```

注意：`refreshWorldbooks` 在 `refreshMoodsToo = false` 时忽略 `regenAvatarIds`（该区根本不显示）；刷新失败（`moodResult == null`）不触发重生成。串行/并发两条分支都要接上。

**验收**：
- 折叠区默认收起；展开后能勾人；世界书弹窗里不勾「同时刷新附近人状态」时不显示该区。
- 确认后：心情刷新完成 → 后台重出图（不占 busy）；出图前旧头像还在；转正者新图按现有单向规则同步联系人。
- 文字版（`avatarPrompt` 全空）：列表为空，显示空态文案。

### 2.5 世界书未变化先确认 + 空结果文案拆分

**现状**：
- `refreshWorldbooks` 点了就发请求。指纹（`data.worldBookScans[bookId]` 的 `fingerprint` + `pendingIds`）只用于按钮闪烁（`refreshWorldbookDirty`，约 867 行），点击后无条件清掉（`finally`，约 461 行）。
- 提示词要求 AI 不输出已建档角色，`WechatNearbyScan.parseReply` 也硬过滤（`excludedEntryIds` / `excludedNames`）；世界书没变时 AI 返回空 → `changed == 0` → 统一弹 `wx_nearby_scan_empty`「这次扫描没有发现可用的角色条目」，把「书里没角色」和「角色都已在档」混成一个意思。

**改法**：

1. `WxNearbyModule` 新增（与 `refreshWorldbookDirty` 同一套判定，但**现算**，不吃缓存的 `_worldbookDirty`——点击失败后那个标志已被清掉，不可靠）：

```kotlin
/** 世界书自上次扫描后有没有变化：任一本书指纹不同或还有待装载条目 = 有变化；没扫过也算有变化。 */
suspend fun worldbookUnchanged(): Boolean {
    val sessionId = host.sessionId.value ?: return false
    val views = runCatching { host.comms.worldBookView(sessionId, host.data.value) }.getOrNull().orEmpty()
    if (views.isEmpty()) return false
    val scans = host.data.value.worldBookScans
    return views.all { (bookId, entries) ->
        val record = scans[bookId]
        record != null &&
            WechatNearbyScan.fingerprint(entries.map { it.id }) == record.fingerprint &&
            record.pendingIds.isNullOrEmpty()
    }
}
```

2. `WechatNearbyPage`：
   - `onRefreshWorldbook` 改为先判断：`worldbookUnchanged()` 为 true → 打开新增的确认弹窗；否则直接开原时间弹窗。页面需要 `rememberCoroutineScope()`（没有就加）。
   - 新增确认弹窗（用现有 `WxDialog`）：标题 `wx_nearby_worldbook_unchanged_title`，正文 `wx_nearby_worldbook_unchanged_body`，确认「继续」→ 关确认弹窗、开原时间弹窗；取消 → 关闭。

3. `WechatNearbyScan.ScanResult` 加字段，`parseReply` 统计因重复被丢弃的条数：

```kotlin
data class ScanResult(
    val characters: List<ScannedCharacter> = emptyList(),
    val removed: List<String> = emptyList(),
    /** 因「已在附近的人里 / 已是联系人在档」被丢弃的条数（空结果文案据此区分「没角色」和「没新角色」）。 */
    val duplicates: Int = 0,
)
```

`parseReply` 里 `entryId in excludedEntryIds`、`name in excluded`、`name in seenNames` 三种丢弃各计一次 `duplicates`；entryId 非法/解析失败不计。

4. `scanWorldBooks` 汇总 `duplicatesAll`，结尾：

```kotlin
if (changed == 0) {
    host.reportError(
        UiStrings.get(if (duplicatesAll > 0) S.wx_nearby_scan_no_new else S.wx_nearby_scan_empty),
    )
}
```

**验收**：
- 扫过一次、世界书没动 → 再点「刷新世界书陌生人」先弹确认；点继续进原弹窗；取消则什么都不发。
- 世界书改过（增删改条目）→ 不弹确认，直接进原弹窗。
- 全重复的空结果 → 新文案「这次没有新角色…」；书里本来就没有角色条目 → 旧文案。
- 首次扫描（没记录）不弹确认。

### 2.6 关联时统一档案（附近档案写回 contact.profile）

**现状**：读取侧大部分走 `WechatGreetingOps.contactProfile()`（优先附近档案），但至少两处**直接读 `contact.profile`**，关联后拿到的是旧档：
- 联系人头像生成提示词：`WechatPromptKit` 约 3258–3261 行（`c.profile.identity/relationToMe/bio`）；
- 关系/纪念日提示词：`WechatRelationship` 约 307/309/373/375 行（调用方传的 `resolvedContact` 只替换 relation/persona，不替换 profile）。

**改法**：三个关联入口里，两个补「附近档案有内容就写回 `contact.profile`」：

1. `WechatContactMerge.linkPersonToContact` 的 `updatedContact` 加：

```kotlin
profile = person.profile.takeIf { it.hasContent() } ?: contact.profile,
```

（`WechatGreetingOps.personAsContact` 的转正新建路径已经 `profile = person.profile`，不用动。）

2. `WechatContactMerge.linkWorldBookNearbyArchives`：仿照 `contactShades` 收集 `contactProfiles`，最终写回：

```kotlin
val contactProfiles = HashMap<String, WxNearbyProfile>()
// map 循环里：
if (person.profile.hasContent()) contactProfiles.putIfAbsent(contact.id, person.profile)
// 结尾的 when 多一个分支条件，contacts.copy 里加：
profile = contactProfiles[contact.id] ?: contact.profile
```

注意结尾 `if (!changed && contactRefs.isEmpty() && contactShades.isEmpty()) return data` 的短路条件要把 `contactProfiles.isEmpty()` 也算进去，否则只补档案时会被提前返回。

**验收**（JVM 单测 `WechatContactMergeTest`）：
- `linkPersonToContact` 后联系人的 `profile` 等于 nearby person 的 profile；person 档案为空时保留联系人原有 profile。
- `linkWorldBookNearbyArchives` 自动同名关联后同样写回；幂等（重跑不变）。

## 3. i18n 词条（四语言）

流程：**只追加** `_i18n/wechat.tsv`（`key<TAB>zh`）和 `_i18n/translations.tsv`（`key<TAB>en<TAB>ja<TAB>ko`），然后 `python tools/i18n_consolidate.py` 重新生成四套 `strings.xml` 与 `core/i18n/S.kt`。生成文件不要手改。改完 `git diff` 核对只有预期词条与生成物。

| key | zh | en | ja | ko |
|---|---|---|---|---|
| `wx_worlds_strip_scripts_warn` | 注意：破限内容写在条目脚本里时，开启可能削弱破限效果 | Note: when jailbreak content lives inside entry scripts, turning this on may weaken the jailbreak | 注意：破限の内容がエントリのスクリプト内にある場合、オンにすると破限が弱まる可能性があります | 주의: 해제 내용이 항목 스크립트 안에 있으면 켜면 해제 효과가 약해질 수 있습니다 |
| `wx_worlds_reset_entries` | 重置为世界书原状 | Reset to the world book's defaults | ワールドブックの既定状態に戻す | 월드북 기본 상태로 초기화 |
| `wx_nearby_worldbook_unchanged_title` | 世界书内容没有变化 | The world book has not changed | ワールドブックの内容は変わっていません | 월드북 내용이 변하지 않았습니다 |
| `wx_nearby_worldbook_unchanged_body` | 世界书内容没变化，重新扫描大概率不会出现新角色。仍要继续吗？ | The world book has not changed, so rescanning will most likely not surface new characters. Continue anyway? | ワールドブックの内容が変わっていないため、再スキャンで新しいキャラクターが見つかる可能性は低いです。続けますか？ | 월드북 내용이 변하지 않아 다시 스캔해도 새 캐릭터가 나올 가능성이 낮습니다. 계속할까요? |
| `wx_nearby_worldbook_unchanged_confirm` | 继续 | Continue | 続ける | 계속 |
| `wx_nearby_scan_no_new` | 这次没有新角色：世界书里的角色都已经在附近的人里 | No new characters this time: everyone in the world book is already in Nearby | 今回新しいキャラクターはいません：ワールドブックのキャラクターはすでに近くの人にいます | 이번엔 새 캐릭터가 없습니다: 월드북 캐릭터는 이미 근처 사람에 있습니다 |
| `wx_nearby_avatar_regen` | 同时重新生成头像 | Also regenerate avatars | 同時にアバターを再生成 | 아바타도 다시 생성 |
| `wx_nearby_avatar_regen_hint` | 勾选要重新出图的人（用现有头像提示词重新生成；旧头像保留到新图生成成功） | Pick whose avatars to regenerate (from their existing avatar prompts; the old avatar stays until the new image succeeds) | アバターを作り直す人を選びます（既存のアバタープロンプトで再生成。新しい画像が成功するまで旧アバターは残ります） | 아바타를 다시 만들 사람을 고르세요(기존 아바타 프롬프트로 재생성, 새 이미지가 성공할 때까지 기존 아바타 유지) |
| `wx_nearby_avatar_regen_empty` | 没有可重新生成头像的人 | No one can have their avatar regenerated | アバターを再生成できる人がいません | 아바타를 다시 생성할 수 있는 사람이 없습니다 |
| `wx_nearby_avatar_regen_count` | 已选 %1$d 人 | %1$d selected | %1$d 人を選択中 | %1$d명 선택 |

用词对齐既有词条：破限 = jailbreak / 破限 / 해제（见 `wx_prompt_jailbreak_label`、`wx_preset_mode_switch_hint`）；世界书 = world book / ワールドブック / 월드북。

## 4. 测试计划

JVM 单测（命令用 `:app:testDebugUnitTest --tests`，根任务 `test` 不接受 `--tests`）：

```bash
./gradlew :app:testDebugUnitTest --tests "app.tellev.core.wechat.WechatContactMergeTest"
./gradlew :app:testDebugUnitTest --tests "app.tellev.core.wechat.WechatNearbyScanTest"
./gradlew test   # 收尾全量；CreationViewModelPersistenceTest / ChatSessionManagementTest 偶发 flaky，单独重跑
```

新增用例：
- `WechatContactMergeTest`：
  - linking a person copies its profile onto the contact
  - auto link copies the nearby profile onto the same-name contact（幂等）
- `WechatNearbyScanTest`：
  - parse reply reports how many characters were dropped as already archived
- 现有用例全部保持通过（尤其 `parse reply dedupes same names and drops the excluded list`、`generated contacts link matching world book nearby archives`）。

`WxNearbyModule` / ViewModel 层没有单测基建，§2.3–2.5 的模块侧改动靠编译 + 手验。

手验清单（模拟器，用户操作或 adb）：
1. 世界书设置：去脚本开关下方橙色警告可见。
2. 条目页：10 条前 5 启用、微信里取消 3 条 → 重置 → 前 5 全勾。
3. 关掉生图引擎（或断网）扫世界书 → 同名联系人的附近卡显示联系人头像。
4. 刷新弹窗：折叠区默认收起、展开勾人、确认后心情刷新完成再后台出图、旧头像保留到新图成功。
5. 扫过一次后再点刷新 → 确认弹窗 → 继续进原弹窗；取消不发请求。
6. 全重复空结果 → 新文案；无角色条目的书 → 旧文案。
7. 关联后联系人资料页 / 头像生成 / 关系提示词读到的是附近档案（可查数据或抓请求）。

## 5. 提交切分（跑完自验后按 CLAUDE.md 自动提交规矩提交，不 push）

1. `feat(wechat): 世界书设置——去脚本破限警告 + 条目重置为世界书原状`（§2.1、§2.2 + 对应 i18n）
2. `feat(wechat): 附近的人——头像失败回落联系人 + 刷新可选重新生成头像`（§2.3、§2.4 + 对应 i18n）
3. `feat(wechat): 世界书扫描——未变化先确认 + 空结果文案区分无角色/无新角色`（§2.5 + 对应 i18n）
4. `feat(wechat): 关联时统一档案——附近档案写回联系人 profile`（§2.6 + 单测）

每条提交前 `git status` 确认只含本功能文件；`bash.exe.stackdump` 永远不提交。i18n 生成物（四套 strings.xml + S.kt）随对应功能提交。

## 6. 执行注意事项

- 先 `git log -1` 确认基线仍是 `8fa9590` 附近、工作区干净；若又出现别的会话的未提交改动，只提交自己的文件，别碰别人的。
- 行号是 `8fa9590` 时的参考，实装以符号名为准（`grep` 定位）。
- 新增序列化类/字段？本文不涉及；`ScanResult.duplicates` 是普通 data class 字段，不走 kotlinx-serialization。
- Compose 里 `rememberSaveable` 存 `Set<String>`：`Set` 不是可保存类型时改存 `List<String>` 或用 `mutableStateOf` + `remember`（勾选状态无需跨进程保存，`remember` 即可）。
- 弹窗参数变更后同步所有调用点（`WechatNearbyPage` 里 `refreshWorldbooks` / `refreshMoodsOnly` 的调用）。
- 改完 `python tools/i18n_consolidate.py`；它校验 key 语法、跨模块重复、代码引用与 TSV 对齐，报错就修到过。
- 不改版本号、不打包、不 push、不动 `docs/AI_TASKS.md` 以外的无关文档。

## 7. 验收口径（全部满足才算完）

- [ ] 六项改动全部落地，四项提交各自只含本功能文件
- [ ] `./gradlew test` 通过（flaky 例外单独重跑通过）
- [ ] `python tools/i18n_consolidate.py` 无报错，四语言词条齐全
- [ ] 手验清单 1–6 通过（7 可选，数据层验证）

## 8. 遗留 / 已知边界（不在本次范围）

- `mergeAiContacts` 在 AI 重新生成联系人时仍会用新结果覆盖 `contact.profile`（既有行为）。若该联系人已关联附近档案，读取侧仍以附近档案为准，但直接读 `contact.profile` 的那两处会拿到新结果——两边可能再次分叉。要彻底统一需改 `mergeAiContacts` 或把那两处读取改走 `contactProfile()`，另开任务。
- 附近的人重生成头像不做提示词重写/镜头轮换；要换提示词去资料页或重新扫描。
- 世界书「已生效字数」页面口径与请求的偏差（转正强制条目、聊天记录追加扫描、宏展开、引擎模式按书预算、不模拟裁剪、条目行原文长度）本文不处理，另见分析结论；其中条目行长度口径可顺手在 §2.2 一起修（行小字改为剥后长度，strip 开着时），不强求。
