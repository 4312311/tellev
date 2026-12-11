# 详设：ComfyUI「连接」页配置档工具栏与「风格」页缩略图网格 + 裁剪

2026-12-10 确认稿。对照原版插件 `media-auto-generation`（`index.js` / `settings.html`）设计，
覆盖三个问题：连接页配置档行错位且不在顶部；风格页所有卡片逐条平铺、预览图传了看不到；
预览图上传缺少原版的裁剪步骤。

**非目标**：配置档自身预览图（`previewImage`）与缩略图网格、detail URL 导入、地址簿、
风格图改存文件（仍为 data URL 内联 settings.json）、生成管线改动、数据格式加字段。

## 1. 「连接」页（Tab 2）

布局置顶为「选档 → 连接 → 参数」：

```
配置档
┌────────────────────────────┬────┬────┬────┐
│ Preset 1 copy copy       ▾ │ ＋ │ ⧉ │ 🗑 │
└────────────────────────────┴────┴────┴────┘
ComfyUI 地址 … [连接]
连接鉴权（可选）
参数卡：配置档名称 / Model / … / 工作流 JSON
```

- 下拉触发器：readOnly `OutlinedTextField` + 透明点击层接管（本页 LazyColumn 对
  `ExposedDropdownMenuBox` 有吞点击前科，见 `MediaGenComboField` 注释）；菜单项当前档带 ✓。
- 新建：最小未占用「Preset n」并激活（plugin `createPreset` 去重语义；原「数量+1」在支持删除后会撞名）。
- 复制：现有 `duplicated()` 不变。
- 删除（新增，plugin `deletePreset`）：确认框 → 删除 → 激活指针回落剩余第一档。
  测试图按配置档名分库，不随档删除。
- 改名：仍在参数卡内直接改，走草稿——合法（trim 非空且不与其他档重名）即时落库并同步
  `activePresetName`；非法不落库只标错提示；失焦丢弃草稿回显已存名。
  同时修掉两个现有 bug：改名不同步激活指针（激活档非首位时改名会回落并写串档）、改名可重名。

`MediaGenEditState` 新增 `nameDraft`（null = 无进行中输入；切档/新建/复制/删除时清空）。

### 纯函数（MediaGenModels.kt）

```kotlin
fun MediaGenSettings.withNewPreset(): MediaGenSettings
fun MediaGenSettings.withoutPreset(name: String): MediaGenSettings
fun MediaGenSettings.withActivePresetRenamed(newName: String): MediaGenSettings  // 空名/重名原样返回
```

## 2. 「风格」页（Tab 3）

```
风格列表                          循环风格 (switch)
提示（随循环开关切换文案）
┌──────┬──────┬──────┬──────┐
│      │      │    ✓ │  ⊞   │   4 列正方形网格
│  图  │  图  │  图  │      │   ✓ = primary 描边 + 右上角徽标；⊞ = 无图占位
│日式彩漫│韩国彩漫│默认写实│日系自然│   底部名字条：半透明黑底白字单行省略
└──────┴──────┴──────┴──────┘
┌ 风格 3                    [⧉] [🗑] ┐   单编辑器：永远只渲染选中一条
│ ┌────────────────────┐ (↻)(🗑)  │   16:9 预览图；空态整块可点上传
│ │  预览图（点击放大）  │          │   换/删悬浮在右上角（plugin mag_style_img_actions）
│ 名称 / 前缀 / 后缀 / 负面 / 次数   │
└────────────────────────────────┘
[ ＋ 新增风格 ]
放大模型 / LoRA（不变）
```

- 点缩略图 = 设 `activeStyleIndex`，不引入独立「查看中」字段（plugin `renderStyleGallery` 同款）：
  循环关 = 直接切换生成用的风格；循环开 = 仅切换查看/编辑目标。
- 网格：`styles.chunked(4)` + `weight(1f)` + `aspectRatio(1f)`，末行补空位；不用嵌套 LazyVerticalGrid。
- 删除（plugin `mag_style_remove_btn` 规则）：确认框；选中条按新长度钳回；删中游标行 → 该行
  `styleCursorUsed` 清零；删游标前的行 → `styleCursorRow` 前移一位。取模/快进由
  `MediaPromptPipeline.pickPromptStyle` 二道自愈。
- 新增/复制后自动选中目标格。
- 文案：`mediagen_style_image_*` 三条从「参考图」改为「预览图」（该图不进生成管线，仅预览）。

### 纯函数（MediaGenModels.kt）

```kotlin
fun MediaGenPreset.withStyleAdded(): MediaGenPreset
fun MediaGenPreset.withStyleDuplicated(index: Int): MediaGenPreset
fun MediaGenPreset.withStyleRemoved(index: Int): MediaGenPreset
```

## 3. 裁剪对话框（新文件 feature/settings/StyleCropDialog.kt）

流程：点上传/更换 → Photo Picker → `StyleCropDialog` → 确认裁剪/跳过 → data URL 入
`styles[idx].image` → 600ms 自动保存。取消/✕/点外部/返回键 = 不改。

```
┌ 裁剪风格图 ───────────── [自由] [1:1] ✕ ┐
│        图片 Fit 居中；框外压暗           │
│        选框：白描边 + 三分线 + 白把手     │
│ [跳过，用原图]      [取消]  [确认裁剪]    │
└─────────────────────────────────────────┘
```

照原版移植（`index.js` L2432-2669）：初始选框 = 居中 80% 正方形；最小边 24；自由 = 8 把手
（4 角 + 4 边），1:1 = 仅 4 角锁定正方形，切换时就地归正（短边为边长、左上角锚定）；
把手视觉 6dp / 触摸半径 20dp；比例选择会话内记忆（存 `MediaGenEditState`，默认自由）；
确认时显示坐标 → 位图坐标并钳边界；导出失败对话框内报错不关闭。解码长边上限 2048，
显示与导出共用；按用户决定不处理 EXIF 方向（原图什么顺序就什么顺序裁）。

几何纯函数在 `core/media/StyleCropGeometry.kt`（`CropRect` / `hitHandle` /
`computeCropResize` / `normalizeSquare` / `initialRect` / `toBitmapPixels`），配 JVM 单测。

`MediaStyleImage` 扩展：`decodeForCrop`（≤2048）、`encodeDataUrl`（≤512 / JPEG 80 /
沿用 40 万字符上限）、`cropToDataUrl`；既有 `decodeToDataUrl` 不动（「跳过，用原图」走它）。

## 4. 文案（四语言）

新增：`mediagen_preset_new` / `mediagen_preset_delete` / `mediagen_preset_delete_confirm` /
`mediagen_preset_empty` / `mediagen_preset_name_taken` / `mediagen_style_hint_fixed` /
`mediagen_style_hint_cycle` / `mediagen_style_unnamed` / `mediagen_style_add` /
`mediagen_style_empty` / `mediagen_style_delete` / `mediagen_style_delete_confirm` /
`mediagen_crop_title` / `mediagen_crop_free` / `mediagen_crop_skip` / `mediagen_crop_confirm` /
`mediagen_crop_failed`。
修改：`mediagen_style_image_upload/replace/remove`（参考图→预览图）、
`mediagen_no_preset_hint` 与 `mediagen_lora_no_list`（页签名「连接与预设」→「连接」）、
「新增风格」按钮从错用的 `mediagen_styles` 改挂 `mediagen_style_add`。
流程：改 `_i18n/media_gen.tsv` + `_i18n/translations.tsv` → `python tools/i18n_consolidate.py`。

## 5. 验证

- JVM 单测：preset/style 纯函数（新建取名、删除回落、改名同步、游标修复）+
  `StyleCropGeometryTest`（平移钳位、1:1 角把手、最小边、自由边独立、坐标映射、初始框）。
- 模拟器手测：长档名下拉、改名/重名、删除回落、网格换行、循环两态点格子、
  竖图/横图裁剪与跳过、四语言文案。

## 6. 已知限制

- 风格图仍以 data URL 内联 `settings.json`（单张 ≈≤40 万字符），风格多且复制多档后文件
  变大、每次改动整档重写；卡顿再改落文件。
- 按用户决定不做 EXIF 方向处理；手机竖拍原图在裁剪框里可能横躺。
