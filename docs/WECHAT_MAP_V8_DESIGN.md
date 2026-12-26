# 微信地图八期改造 · 详细设计（主题跟明暗 + 占地可见 + 2.5D 楼体）

> 状态：**2026-12-26 设计定稿，未实装**。实装时把状态改成「实装完毕」并在 §9 写实施纪事。
> 本文自包含：§0 是已拍板的决定，不要再讨论。七期（`docs/WECHAT_MAP_V7_DESIGN.md`）已实装，
> 本文只改七期遗留的视觉问题，**不动**数据协议、提示词、铺开/间距算法、路网、i18n。

---

## 0. 已拍板、不要再讨论的决定

1. **地图主题只管「色相 / 画风」，明暗一律跟微信当前模式**（用户 2026-12-26 拍板，推翻七期 §5.1 的
   `modern_dark → 暗版` 映射）。理由：地图是给用户看的，AI 生成那一刻判的「夜景城市」跟用户什么时候打开
   无关；微信时间会流动、地图存档不会跟着变，「世界是夜晚」这个语义立不住。
   - `modern_warm` 暖米色；`modern_dark` 改为**冷调**（冷灰蓝的都市感）；`ancient_ink` / `xianxia_scroll` 水墨宣纸；
     `fantasy_parchment` 跟着明暗走（七期是强制浅色，同一个毛病）。
   - **不改协议**：`theme` 字段取值不变、提示词不变，AI 照旧可以选 `modern_dark`，只是它不再等于黑底。
2. **2.5D 楼体细节「放大才看见」**（用户 2026-12-26 拍板）：默认视角只看地块轮廓，双指放大到阈值以上才画楼体。
3. 心情色 / 图钉类别色仍是固定一套（七期决定不变）；**但地名文字在暗纸面上要提亮**（见 §3.2）。
4. 占地尺寸变大后，**点击命中按 S/M/L 扩一档**，仍然恒定屏幕像素（七期 §5.3 口径不变）。
5. 不写存档迁移、不 bump `mapSchema`：这期全是渲染/几何，存档字段一个不加。
6. 不为「横向挤压」（图钉间距按归一化算、手机画布又窄又长导致横向邻居只有 32dp）做引擎改造——留给九期。
   本文所有尺寸都受这条约束：默认视角下地块只能比图钉大一圈。

---

## 1. 改完之后用户看到什么（验收标准）

**打开地图（浅色微信）**

- 不再有「浅色外壳 + 黑画布」的割裂：任何主题都是浅纸面；`modern_dark` 是冷灰蓝的纸面，不是黑底。
- 每个地点脚下能看到一块**有边界的地盘**：公寓是院块、商场是楼块、公园是绿圆斑、小店是小方点——
  不再被 24dp 的图钉整个盖住。
- 地图上**没有无名的大绿块**了；绿色只出现在公园类地点脚下和地形「林」。
- 顶栏世界名不再撞「附近的人」按钮；顶部筛选胶囊下面有一层淡底，地名不再透在胶囊后面；
  左下比例尺是一条细线 + 数字，不是白卡片。

**打开地图（夜间微信）**

- 任何主题都是暗纸面，道路 / 地块 / 水面和纸面拉得开；地名是提亮后的类别色，看得清。

**放大到 1.6× 以上（双击一次就到）**

- 地块里出现楼体：公寓是几栋平行板楼、商场是 L / U 型大楼、学校有操场、宅院是回字形；每栋有微立体侧面和投影。
  缩小回去楼体消失，只剩地块轮廓。

**看有人的地点**

- 头像环离图钉中心 22dp，不再盖在圆章上。

---

## 2. 根因速查（为什么要改）

| 现象 | 根因 | 位置 |
|---|---|---|
| 建筑只是个图标、没有范围 | 占地层存在但全宽 13~27dp，图钉直径 24dp，整个被盖住；暗色板里占地色与纸面色差 < 5% | `WxMapRules.FOOTPRINT_*`、`WxMapLayoutMath.footprint`、`WxMapBaseModernWarmDark` |
| 正中间孤立大绿块 | 七期之前的 `parks` 层：按「干净网格簇」找空地放，不绑任何地点 | `WxMapEngineReal.layout` ④、`drawBaseMap` 的 parks 段 |
| 浅色外壳配黑画布 | `modern_dark` 分支不看 `isDark` | `wxMapBaseColors` |
| 深蓝/暗紫地名看不清 | 地名直接用类别色当字色，类别色是按白底调的 | `WxMapPin` → `WxMapPlaceLabel(tint = tint)` |
| 副标题撞右侧按钮 | `WxTopBar` 标题列整条居中、不避让两端 | `WxKit.kt` `WxTopBar` |
| 胶囊透明、地名透出来 | 胶囊行没底板；安全区只算 46dp | `WxMapCanvas` chips Row、`WX_MAP_TOP_BAR_DP` |
| 头像压图钉 | 环半径 17dp < 图钉半径 12 + 头像半径 12 | `WX_MAP_AVATAR_RING_RADIUS_DP` |

---

## 3. P0 改动明细（第一个提交）

### 3.1 色板：全主题跟微信明暗 + 冷调一对 + 暗色板拉对比

文件：`app/src/main/java/app/tellev/feature/wechat/WxTokens.kt`

**(a) `wxMapBaseColors(theme, isDark)` 改成：**

```kotlin
fun wxMapBaseColors(theme: String, isDark: Boolean): WxMapBaseColors = when (WxMapTheme.normalize(theme)) {
    WxMapTheme.MODERN_DARK -> if (isDark) WxMapBaseModernCoolDark else WxMapBaseModernCoolLight
    WxMapTheme.ANCIENT_INK, WxMapTheme.XIANXIA_SCROLL ->
        if (isDark) WxMapBaseAncientInkDark else WxMapBaseAncientInkLight
    WxMapTheme.FANTASY_PARCHMENT -> if (isDark) WxMapBaseAncientInkDark else WxMapBaseAncientInkLight
    else -> if (isDark) WxMapBaseModernWarmDark else WxMapBaseModernWarmLight
}
```

同步改函数上的 KDoc（删掉「modern_dark → modern_warm 暗版」「fantasy_parchment → 明版」）和
`WxMapTheme.MODERN_DARK` 的注释（「冷调」）。

**(b) 新增冷调一对（放在 ModernWarm 两套后面）：**

| 字段 | ModernCoolLight | ModernCoolDark |
|---|---|---|
| paper | `0xFFF2F4F6` | `0xFF181A1D` |
| block | `0xFFE6EAEE` | `0xFF22262A` |
| blockLine | `0xFFC9D1D8` | `0xFF3E454C` |
| roadCase | `0xFFDCE1E5` | `0xFF2E343A` |
| roadFill | `0xFFFFFFFF` | `0xFF525A62` |
| water | `0xFFC9DDF0` | `0xFF1C2E3D` |
| waterEdge | `0xFFADC7DD` | `0xFF2A4558` |
| park | `0xFFD8E8D4` | `0xFF203024` |
| parkTree | `0xFFA6C4A1` | `0xFF314838` |
| fog | `0xCCF2F5F7` | `0xB3141618` |
| pinBg | `0xFFFFFFFF` | `0xFF22262A` |
| labelBg | `0xF2FFFFFF` | `0xCC1E2124` |
| labelFg | `0xFF1A1D20` | `0xE6FFFFFF` |

**(c) 现有四套只改下面这些值，其余字段一律不动：**

| 字段 | ModernWarmDark 旧 → 新 | AncientInkDark 旧 → 新 | ModernWarmLight 旧 → 新 | AncientInkLight 旧 → 新 |
|---|---|---|---|---|
| block | `26231F` → `2E2A25` | `232220` → `282623` | 不动 | 不动 |
| blockLine | `332F29` → `4A433A` | `34312B` → `45413A` | `DFD7C8` → `D2C8B6` | `D8CEB8` → `CCBFA6` |
| roadCase | `3A352D` → `403A31` | 不动 | 不动 | 不动 |
| roadFill | `443E35` → `5E564A` | `59534A` → `6E675C` | 不动 | 不动 |
| water | `1D3242` → `20394D` | `1E2E32` → `22383C` | 不动 | 不动 |
| waterEdge | `27455A` → `2E5470` | `2B4146` → `325256` | 不动 | 不动 |
| park | `22331F` → `2A4026` | `23291F` → `2B3324` | 不动 | 不动 |
| parkTree | `2F462B` → `3E5A38` | `39422F` → `45503A` | 不动 | 不动 |
| pinBg | `2C2A26` → `1D1B18` | `2B2926` → `1A1917` | 不动 | 不动 |
| labelFg | `CCFFFFFF` → `E6FFFFFF` | `CCF2EBDD` → `E6F2EBDD` | 不动 | 不动 |

（值都带 `0xFF` / `0xCC` / `0xE6` 前缀按表现有写法。）

### 3.2 地名在暗纸面上提亮（纯函数，JVM 可测）

文件：`WxTokens.kt`（放在 `wxMapBaseColorsFor` 后面）

```kotlin
/**
 * 地名文字色（V8 §3.2）：类别色是按白底调的，暗纸面上直接用会看不清——纸面暗时向白提亮 45%，
 * 类别辨识不丢；浅纸面原样返回。图钉圆章本身不提亮（仍是 [WxMapColors] 的类别色）。
 */
fun wxMapLabelTint(tint: Color, paper: Color): Color =
    if (paper.luminance() < 0.35f) lerp(tint, Color.White, 0.45f) else tint
```

（`luminance()` 与 `lerp` 都是 `androidx.compose.ui.graphics` 包里的扩展函数，`WxTokens.kt` 现在只 import 了
`Color`，要补这两行 import。）

文件：`app/src/main/java/app/tellev/feature/wechat/map/WxMapCanvas.kt`，`WxMapPin`：

- `val tint = wxMapPinColor(place.type, mc)` 保留给圆章 / 角标 / 头像环；
- 名字浮字改成 `WxMapPlaceLabel(text = place.displayName, tint = wxMapLabelTint(tint, base.paper), halo = base.pinBg, …)`。
  `halo` 不变（暗纸面配深描边，提亮后的字压在深描边上才读得出）。

### 3.3 占地尺寸上调

文件：`app/src/main/java/app/tellev/core/wechat/map/WxMapEngine.kt`，`WxMapRules`：

| 常量 | 旧 | 新 | 说明 |
|---|---|---|---|
| `FOOTPRINT_S` | 0.018 | **0.030** | 小店方点全宽 ≈ 21.6dp（360dp 画布） |
| `FOOTPRINT_M` | 0.030 | **0.044** | 院块全宽 ≈ 31.7dp |
| `FOOTPRINT_L` | 0.050 | **0.060** | 楼块全宽 ×1.15 ≈ 62dp（稀疏图才到得了） |
| `FOOTPRINT_NEIGHBOR_CAP` | 0.42 | **0.46** | 相邻两块占地各占距离的 46%，中间留 8% 的缝 |

`WxMapLayoutMath.footprint` 的逻辑不改（形状表 `SHAPE_BLOB / YARD / BLOCK / DOT` 不变）。
已知限制：横向邻居最近只有 0.09（≈ 32dp），密的地方 L 也会被 cap 到 ≈ 30dp 宽——这是 §0.6 的约束，不是 bug。

**别家的占地是地名障碍，自家的不是**：地块变大后，别的地点的名字不该压在这块地上；但自己的名字
允许压在自家地块上（默认位就在图钉正下方 22dp，地块半高能到 28dp，把自己的地当障碍会把所有名字推得到处飞）。

`wxMapPlaceLabelOffsets` 加一个可选参数 `parcelOf: (String) -> WxMapLabelRect? = { null }`（地点名 → 它的占地矩形，dp 绝对坐标）：

- 函数开头按 `places` 顺序预计算 `parcels: List<WxMapLabelRect?>`；
- 打分时（现在是对 `obstacles` 求重叠面积）再对 `j != i` 的 `parcels[j]` 累加重叠面积；**不要**把占地放进
  `obstacles` 列表（那个列表不区分是谁的，而且会被后面已放好的标签复用）。

`WxMapCanvas` 里算 `labelOffsets` 的 `remember` 块传：

```kotlin
parcelOf = { name ->
    layout.footprints.firstOrNull { it.placeName == name }?.let { fp ->
        WxMapLabelRect(
            (fp.center.x - fp.halfW) * canvasPx.x / pxPerDp,
            (fp.center.y - fp.halfH) * canvasPx.y / pxPerDp,
            (fp.center.x + fp.halfW) * canvasPx.x / pxPerDp,
            (fp.center.y + fp.halfH) * canvasPx.y / pxPerDp,
        )
    }
},
```

（`halfW` 按画布宽、`halfH` 按画布高换算，和 `drawBaseMap` 画占地时一致。）

### 3.4 删掉老的 `parks` 层

绿色只归公园类地点的占地（`SHAPE_BLOB`）和地形 `forest`，不再有「找空地随机放的无名绿块」。

删的范围（都在 `WxMapEngine.kt` / `WxMapLayoutMath.kt` / `WxMapCanvas.kt`）：

- `WxMapLayout.parks` 字段、`WxParkShape` 数据类、`WxMapRules.PARK_RADIUS_MIN / PARK_RADIUS_MAX / PARK_MAX_COUNT`、
  `FEATURE_PARK`；
- `WxMapEngineReal.layout` 里「公园：干净格连续 ≥2 格的簇…」整段 `run { … }`，以及它上面只为它服务的
  `val grid = WxMapLayoutMath.forbiddenGrid(pins, roadPolylines)`（`roadPolylines` 若因此没人用也删）；
- `WxMapEngineStub.layout` 里的 `parks = emptyList()`；
- `WxMapLayoutMath.forbiddenGrid` / `cleanCellClusters`（只有 parks 用它们）；
- `drawBaseMap` 里「公园：圆角绿地 + 小树点」整段。

树点改到公园占地里：`SHAPE_BLOB` 分支现在是「圆 + 描边」，加回 4 颗小树点（沿用被删那段的角度 `i * 1.7f`、
半径 `hw * 0.5f`、2dp 圆点、`base.parkTree`），视觉上和原来的公园一致，只是现在钉在地点脚下。

测试：`WxMapEngineTest` 删 `parks keep a distance from the pins`。

### 3.5 HUD 三件

**(a) 顶栏副标题避让右侧按钮**——文件 `app/src/main/java/app/tellev/feature/wechat/WxKit.kt`，`WxTopBar`：

- 加可选参数 `avoidActions: Boolean = false`（**默认 false，其它页面行为一个字节不变**）；
- `actions` 那个 `Row` 加 `.onSizeChanged { actionsWidthPx = it.width }`（`remember { mutableStateOf(0) }`）；
- 中间标题列的 `Modifier` 在 `avoidActions` 为 true 时追加
  `.padding(start = if (onBack != null) WxDim.TOP_BAR.dp else 0.dp, end = with(LocalDensity.current) { actionsWidthPx.toDp() })`；
- 副标题 `Text` 加 `maxLines = 1, overflow = TextOverflow.Ellipsis`（对所有页面安全）。

`WechatMapPage.kt` 调 `WxTopBar` 的地方传 `avoidActions = true`。

**(b) 筛选胶囊行加淡底 + 安全区加高**——文件 `WxMapCanvas.kt`：

- `WX_MAP_TOP_BAR_DP` 46f → **56f**（测试用的是常量符号，自动跟随）；
- chips 那个 `if (filterTypes.size > 1 || …) { Row(…) }` 里，在 `Row` 之前先放一块底板：
  ```kotlin
  Box(
      Modifier
          .align(Alignment.TopStart)
          .fillMaxWidth()
          .height(64.dp)
          .background(Brush.verticalGradient(0f to Wx.bg0.copy(alpha = 0.92f), 1f to Wx.bg0.copy(alpha = 0f))),
  )
  ```
  （底板和 chips 在同一个 `Box` 作用域里，先声明的在下面。）

**(c) 比例尺减重**——`WxMapScaleBarView`：去掉 `.background(Wx.bg2.copy(alpha = 0.92f), …)` 和
`.border(…)`，只留 `.padding(horizontal = 8.dp, vertical = 4.dp)`；数字 `9.sp` → `10.sp`、颜色 `Wx.fg2` → `Wx.fg1`。
位置（`bottom = 50.dp`、`start = 12.dp`）不动。

### 3.6 头像环半径加大

文件 `WxMapCanvas.kt`：`WX_MAP_AVATAR_RING_RADIUS_DP` 17f → **22f**。
渲染 / 命中 / 标签避让三处都读 `wxMapAvatarRingCenterDp`，不用再改别处；函数注释「半径约 17dp」同步改 22。

---

## 4. P1 改动明细（第二个提交）：2.5D 楼体，放大才画

### 4.1 色板加 5 个字段

`WxMapBaseColors` 加：`parcelFill`（地块底）、`parcelLine`（地块描边 / 屋顶描边）、`roof`（屋顶）、
`wall`（立面侧面）、`shadow`（投影）。六套的值：

| 字段 | WarmLight | WarmDark | InkLight | InkDark | CoolLight | CoolDark |
|---|---|---|---|---|---|---|
| parcelFill | `EFE9DE` | `2E2A25` | `EBE3D2` | `282623` | `E6EAEE` | `22262A` |
| parcelLine | `C4B8A2` | `544C41` | `C2B599` | `4E4941` | `BBC5CD` | `464E56` |
| roof | `FFFFFF` | `6E6659` | `F2EAD6` | `7C7466` | `FFFFFF` | `707A82` |
| wall | `D5D1C8` | `464037` | `BBB097` | `4F4941` | `C7CED4` | `434A51` |
| shadow | `33000000` | `66000000` | `33000000` | `66000000` | `33000000` | `66000000` |

`parcelFill` 直接等于同套的 `block`（写的时候写成同值即可）。占地块（§3.3 的 `footprints`）改用
`parcelFill + parcelLine` 画，不再用 `block / blockLine / park + parkTree`——`SHAPE_BLOB`（公园）仍用 `park + parkTree`。

### 4.2 引擎：楼体几何（纯函数，JVM 可测）

文件：`app/src/main/java/app/tellev/core/wechat/map/WxMapEngine.kt`（数据类）+ `WxMapLayoutMath.kt`（几何）

```kotlin
/** 一栋楼：归一化中心 + 半宽半高（halfW 按画布宽、halfH 按画布高）+ 立面厚度档（1/2/3 → 3/5/7dp）。 */
data class WxBlock(val cx: Float, val cy: Float, val halfW: Float, val halfH: Float, val lift: Int)

/** 一个地点的地块内容：楼体若干（可为空）+ 树点若干（公园）+ 学校 L 级的操场标记。 */
data class WxParcel(
    val placeName: String,
    val blocks: List<WxBlock>,
    val trees: List<WxPoint>,
    /** 学校且 size = L：地块一角画一个椭圆操场轮廓。 */
    val track: Boolean = false,
)
```

`WxMapLayout` 加 `parcels: List<WxParcel> = emptyList()`（在 `footprints` 之后算）。
`WxMapEngine.kt` 底部的要素序号加 `private const val FEATURE_PARCEL = 10`（接在 `FEATURE_TRUNK = 9` 后面）。

`WxMapLayoutMath.parcels(footprints, typeOf: (String) -> String, seed: Int): List<WxParcel>`，
引擎里调用时传 `seed = wxMapSeed(map.id, FEATURE_PARCEL)`：

- 每个地块的随机源 `Random(seed * 31 + placeName.hashCode())`——**同图两次 layout 完全一致**；
  位置全在地块矩形向内缩 12% 的范围内，任何楼不许越出地块；
- 楼体全部轴对齐矩形（不旋转）。L / U / 回 字形 = 若干同厚度矩形的拼合。
- 按 `WxMapPlaceTypes.normalize(type)` + `WxMapPlaceSizes.of(size, type)` 查表：

| 类型组 | 类型 | 楼体 |
|---|---|---|
| 园林 | park, square | 无楼；树点 3~6 颗（种子撒在地块内） |
| 板楼群 | apartment, inn, sect, hospital | S：1 栋；M：2 栋；L：3~4 栋。平行长条（半宽 ≈ 地块半宽 × 0.8，半高 ≈ 地块半高 ÷ 栋数 × 0.35），错落排开；lift 2 |
| 宅院 | house, courtyard, temple | house：1 栋 lift 1 + 1 小栋（偏一角）；courtyard：4 条围成回字 lift 1；temple：1 主栋 + 2 侧栋 lift 2 |
| 学府 | school | 2~3 栋工整板楼 lift 2；size L 时 `track = true` |
| 大楼 | work, market, station, cinema, gym, hotel, yamen, arena | 1 栋主楼占地块 70%；L：L 形（2 矩形）或 U 形（3 矩形，种子二选一）；lift 3 |
| 小铺 | restaurant, shop, cafe, bar, teahouse, clinic, stage, alchemy, spring, pavilion, cave, other 及未知 | 1 栋紧凑矩形 lift 1 |

### 4.3 画布：放大到阈值才画楼体

新文件：`app/src/main/java/app/tellev/feature/wechat/map/WxMapParcelCanvas.kt`，一个
`internal fun DrawScope.drawParcels(layout: WxMapLayout, base: WxMapBaseColors, scale: Float)`，
从 `drawBaseMap` 的占地段调用（替换掉现在那段 `for (fp in layout.footprints) { … }`）。
画布在缩放层里，`scale` 只用来让立面厚度和投影保持**恒定屏幕 dp**：偏移量 = `n.dp.toPx() * scale`。

- 阈值：`WxMapCanvas.kt` 加 `internal const val WX_MAP_BUILDING_MIN_SCALE = 1.6f` 和
  `internal fun wxMapShowsBuildings(scale: Float): Boolean = scale >= WX_MAP_BUILDING_MIN_SCALE`。
  默认视角 `WX_MAP_DEFAULT_SCALE = 1.12` 不画；双击一次 ×1.6 ≈ 1.79 → 画。
- `drawBaseMap` 签名加 `scale: Float`；`WxMapCanvas` 里改成 `Canvas(Modifier.fillMaxSize()) { drawBaseMap(layout, base, view.scale) }`
  （捏合过程中每帧重画，纯矢量、十几个地块，开销可忽略）。
- 绘制顺序（**三遍画**，避免后画的楼把先画的楼的屋顶盖住）：
  1. 地块：`parcelFill` 填充 + `parcelLine` 1dp 描边（公园 `SHAPE_BLOB` 仍 `park + parkTree`）；
  2. 全部楼的投影：`shadow`，偏移 `(+3dp, +4dp) × scale`（圆角 1dp）；
  3. 全部楼的立面：`wall`，原位（圆角 1dp）；
  4. 全部楼的屋顶：`roof`，向上偏移 `liftDp × scale`（lift 1/2/3 → 3/5/7dp；圆角 1dp），`parcelLine` 1dp 描边；
  5. 公园树点、学校操场（`track`：地块一角画一个 `parcelLine` 1.5dp 描边的椭圆，不填充）。
- 楼体不画（`wxMapShowsBuildings` 为 false）时只画第 1 步 + 树点 / 操场。
- 之后照旧画河、道路（道路压在地块上，和现在一致）。

### 4.4 命中半径按 S/M/L

`WxMapCanvas.kt`：

```kotlin
/** 地点命中半径（dp，恒定屏幕像素）：小店 / 普通 / 大型设施三档。 */
internal fun wxMapPlaceHitRadiusDp(size: String, type: String): Float = when (WxMapPlaceSizes.of(size, type)) {
    WxMapPlaceSizes.S -> WX_MAP_HIT_PLACE.value
    WxMapPlaceSizes.L -> 36f
    else -> 30f
}
```

`targets` 构建里每个图钉用它算自己的 `placeR`（`WX_MAP_HIT_PERSON / WX_MAP_HIT_FOG` 不变）。
「+N」气泡命中半径沿用该地点的值。

---

## 5. 测试清单

跑法：`.\gradlew.bat :app:testDebugUnitTest --tests "app.tellev.core.wechat.map.*" --tests "app.tellev.feature.wechat.WxMapUiTest"`
（根任务 `test` 不接受 `--tests`），完了再跑一遍全量 `:app:testDebugUnitTest`。

**P0**

- `WxMapUiTest`
  - 新增 `label tint lightens category colours on dark paper and stays on light paper`：
    `wxMapLabelTint(Color(0xFF3F7DD5), Color(0xFF1D1B18))` 每通道 > 原值；用 `Color(0xFFF8F4EC)` 时 `==` 原值。
  - 新增 `base palette follows wechat mode for every theme`：六个 theme × isDark 两档，
    `wxMapBaseColors(t, false).paper.luminance() > 0.5f`、`wxMapBaseColors(t, true).paper.luminance() < 0.2f`
    （含 `modern_dark` 与 `fantasy_parchment`）；`wxMapBaseColors("modern_dark", false) != wxMapBaseColors("modern_warm", false)`。
  - `avatar ring sits on the upper half around the pin`、`safe area reserves …` 用的是常量符号，不用改；
    跑一遍确认仍绿。
  - 标签避让加一条 `footprint rects of other places block labels but own footprint does not`。
- `WxMapEngineTest`
  - `footprints are sized by the table and capped by the nearest neighbour` 自动跟随新常量；
    补一条断言：三个相距很远的地点 `halfW` 分别等于 `FOOTPRINT_S / M / L`（× 形状系数）。
  - 删 `parks keep a distance from the pins`。
- `WxTopBar` 是 Compose，无 JVM 测试；真机看。

**P1**

- `WxMapEngineTest`
  - `parcels are deterministic for the same map`：同一 map 两次 `layout`，`parcels` 相等。
  - `building blocks stay inside their footprint`：每栋 `(cx ± halfW, cy ± halfH)` 落在地块矩形内。
  - `park parcels have trees and no blocks, shops have one small block, big venues have one tall block`。
- `WxMapUiTest`
  - `buildings appear only above the zoom threshold`：`wxMapShowsBuildings(1.12f)` false、`(1.6f)` true。
  - `hit radius grows with place size`：S 26 / M 30 / L 36；`size = ""` 时按 type 默认表。
- 色板新字段：`WxMapUiTest` 里若有构造 `WxMapBaseColors` 的 fake（现在没有）要补字段。

**视觉**：本机模拟器没有 API，theme / 地块 / 楼体的实际效果要真机 + 一张用真实 API 规划的新图；
验收对照 §1。

---

## 6. 文件改动清单

| 文件 | P0 | P1 |
|---|---|---|
| `feature/wechat/WxTokens.kt` | 色板映射、冷调一对、四套改值、`wxMapLabelTint` | `WxMapBaseColors` 加 5 字段 × 6 套 |
| `feature/wechat/WxKit.kt` | `WxTopBar` 加 `avoidActions` | — |
| `feature/wechat/map/WechatMapPage.kt` | 传 `avoidActions = true` | — |
| `feature/wechat/map/WxMapCanvas.kt` | 地名提亮、占地障碍、删 parks 绘制、公园树点、胶囊底板、`WX_MAP_TOP_BAR_DP`、比例尺减重、环半径 | `drawBaseMap(scale)`、阈值常量、命中半径、调用 `drawParcels` |
| `feature/wechat/map/WxMapParcelCanvas.kt` | — | **新建** |
| `core/wechat/map/WxMapEngine.kt` | 占地常量、删 parks | `WxBlock / WxParcel / parcels` 字段、`FEATURE_PARCEL` |
| `core/wechat/map/WxMapLayoutMath.kt` | 删 `forbiddenGrid / cleanCellClusters` | `parcels()` |
| `test/…/core/wechat/map/WxMapEngineTest.kt` | 删 parks 用例、补占地断言 | parcels 四条 |
| `test/…/feature/wechat/WxMapUiTest.kt` | 色板 / 提亮 / 避让 | 阈值 / 命中 |

**不动**：`WechatMapModels.kt`、`WxMapPlaceTypes.kt`、`WxMapGenerator.kt`（协议与提示词）、`WxMapCards.kt`、
`_i18n/*.tsv`（没有新词条）、铺开 / 推开 / 路网 / 地形 / 雾团算法、`WxMapSemantic`。

---

## 7. 实施顺序与提交

串行，两个提交，每个提交自己过自己的 `--tests` 子集：

1. `feat(wechat): 地图八期底图——主题跟微信明暗 + 冷调色板 + 占地可见 + 删无名绿地 + HUD 避让`
   （§3 全部）
2. `feat(wechat): 地图八期楼体——2.5D 楼体放大才画 + 地块色板 + 命中按规模`

P1 依赖 P0 的色板结构，不要并行。工作区若有别的会话的未提交改动，提交只挑上表文件。

---

## 8. 风险与注意事项

- `WxTopBar` 全微信共用：新参数必须默认 false，其它页面不能有任何视觉变化。
- 删 `parks` 会动 `WxMapEngineTest`，是有意的；不要为了过测试把 parks 加回来。
- 占地在密的图里仍会被 cap 到 ≈ 30dp 宽——横向挤压是九期的事，不要去改 `PLACE_GAP / SPREAD_*`。
- 色值是设计稿给的，真机看过若觉得暗色板某处仍偏灰，只调对应字段，不要改结构。
- `WxMapCanvas.kt` 已 2300+ 行：楼体绘制必须放新文件，几何必须放 `core/wechat/map`，别往画布里塞算法。
- 并行会话：`WxMapCanvas.kt` / `WxTokens.kt` 这期只有一个人改。

---

## 9. 实施纪事

（实装后填：提交号、测试结果、自行拍板的偏离点、真机验收。）

---

## 附录 A. 给新会话的开工指令（可直接复制）

```text
你在 tellev（Android Kotlin + Jetpack Compose，Windows，Gradle 用 .\gradlew.bat）里实装「微信地图八期改造」。
设计文档：docs/WECHAT_MAP_V8_DESIGN.md ——先完整读一遍，§0 是已拍板的决定，照做，不要重新讨论。
再读这些代码文件（改动都在它们里面）：
- app/src/main/java/app/tellev/feature/wechat/WxTokens.kt（WxMapBaseColors / wxMapBaseColors / wxMapBaseColorsFor）
- app/src/main/java/app/tellev/feature/wechat/WxKit.kt（WxTopBar）
- app/src/main/java/app/tellev/feature/wechat/map/WechatMapPage.kt（WxTopBar 调用处）
- app/src/main/java/app/tellev/feature/wechat/map/WxMapCanvas.kt（drawBaseMap / WxMapPin / WxMapScaleBarView /
  chips Row / labelOffsets 的 remember 块 / targets / WX_MAP_AVATAR_RING_RADIUS_DP / WX_MAP_TOP_BAR_DP）
- app/src/main/java/app/tellev/core/wechat/map/WxMapEngine.kt（WxMapRules / WxMapLayout / parks 段 / FEATURE_*）
- app/src/main/java/app/tellev/core/wechat/map/WxMapLayoutMath.kt（footprint / forbiddenGrid / cleanCellClusters）
- app/src/main/java/app/tellev/core/wechat/map/WxMapPlaceTypes.kt（类型表 / WxMapPlaceSizes）
- app/src/test/java/app/tellev/core/wechat/map/WxMapEngineTest.kt
- app/src/test/java/app/tellev/feature/wechat/WxMapUiTest.kt

背景一句话：七期地图在真机上看着「干巴巴」——占地层比图钉还小被盖住、无名的老 parks 绿块抢戏、
AI 选了 modern_dark 后画布强制黑底配浅色外壳、地名类别色在暗纸上看不清、顶栏副标题撞按钮、头像压图钉。
八期就是修这些，不碰协议/提示词/铺开算法/i18n。

做法：严格按设计文档 §3（第一个提交）→ §4（第二个提交）→ §5 补测试。每步：
  .\gradlew.bat :app:testDebugUnitTest --tests "app.tellev.core.wechat.map.*" --tests "app.tellev.feature.wechat.WxMapUiTest"
两步都完后跑一遍 .\gradlew.bat :app:testDebugUnitTest（CreationViewModelPersistenceTest / ChatSessionManagementTest
偶发 flaky，单独重跑即绿）。每个提交只含自己改的文件；工作区里若有别人的未提交改动不要碰。
不用进计划模式，直接做；做完把 docs/WECHAT_MAP_V8_DESIGN.md 顶部状态改成「实装完毕」并在 §9 写实施纪事，
随第二个提交一起提。不要 push、不要打包、不要发 release。
```
