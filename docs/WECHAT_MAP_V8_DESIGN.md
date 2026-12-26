# 微信地图八期改造 · 详细设计（主题跟明暗 + 占地可见 + 2.5D 楼体 + 回复气泡 + 世界外扩）

> 状态：**实装完毕（2026-12-26，四提交全落地，纪事见 §9）**。
> 本文自包含：§0 是已拍板的决定，不要再讨论。七期（`docs/WECHAT_MAP_V7_DESIGN.md`）已实装，
> 本文只改七期遗留的视觉/体验问题，**不动**数据协议、提示词、铺开/间距算法、i18n。
> 四个提交按顺序做：§3 → §4 → §4A → §4B。前一个没落地别开下一个。

---

## 0. 已拍板、不要再讨论的决定

1. **地图主题只管「色相 / 画风」，明暗一律跟微信当前模式**（用户 2026-12-26 拍板，推翻七期 §5.1 的
   `modern_dark → 暗版` 映射）。理由：地图是给用户看的，AI 生成那一刻判的「夜景城市」跟用户什么时候打开
   无关；微信时间会流动、地图存档不会跟着变，「世界是夜晚」这个语义立不住。
   - `modern_warm` 暖米色；`modern_dark` 改为**冷调**（冷灰蓝的都市感）；`ancient_ink` / `xianxia_scroll` 水墨宣纸；
     `fantasy_parchment` 跟着明暗走（七期是强制浅色，同一个毛病）。
   - **不改协议**：`theme` 字段取值不变、提示词不变，AI 照旧可以选 `modern_dark`，只是它不再等于黑底。
2. **楼体是「近景才画」**（用户 2026-12-26 拍板「放大才看见」，同日随决定 7 调整阈值）：
   缩放 ≥ 1.5× 画楼体，< 1.5× 只剩地块轮廓。默认视角 1.8×（决定 7），所以**打开地图默认就能看到楼**，
   缩小看全城时楼消失。
3. 心情色 / 图钉类别色仍是固定一套（七期决定不变）；**但地名文字在暗纸面上要提亮**（见 §3.2）。
4. 占地尺寸变大后，**点击命中按 S/M/L 扩一档**，仍然恒定屏幕像素（七期 §5.3 口径不变）。
5. 不写存档迁移、不 bump `mapSchema`：这期全是渲染/几何，存档字段一个不加。
6. 不为「横向挤压」（图钉间距按归一化算、手机画布又窄又长导致横向邻居只有 32dp）做引擎改造——留给九期。
   本文所有尺寸都受这条约束。
7. **默认视角改成「贴身」**：打开地图以「我」为中心、缩放 1.8×，像高德打开就在你身边、能看见楼；
   缩小才看全城（用户 2026-12-26 拍板）。配套：**世界比屏幕大**——内容区外一圈「郊区」渐隐进雾里，
   拖到头有阻尼回弹，不再一拖就是空白（§4B）。
8. **附近的人的未读回复用漫画对话框**：头像上方冒一个带小尾巴的气泡，里面是回复的前十几个字，点气泡直接进
   打招呼会话（用户 2026-12-26 拍板）。
   - **不设同屏数量上限**，有未读就都显示（用户明确否决了「最多 2~3 个」）；
   - **未读期间常驻**，已读即收，不做「几秒后自动收起」（用户明确否决了定时收起）；
   - 只给附近的人冒泡，联系人的未读不冒（联系人未读多，会炸屏）。

---

## 1. 改完之后用户看到什么（验收标准）

**打开地图（浅色微信）**

- 镜头以「我」为中心、放大到 1.8×：眼前是几块**有边界、有楼**的地盘——公寓是几栋板楼、商场是 L 型大楼、
  学校有操场、公园是带树的绿圆斑；每栋楼有微立体侧面和投影。缩到 1.5× 以下楼消失，只剩地块轮廓。
- 不再有「浅色外壳 + 黑画布」的割裂：任何主题都是浅纸面；`modern_dark` 是冷灰蓝的纸面，不是黑底。
- 地图上**没有无名的大绿块**了；绿色只出现在公园类地点脚下和地形「林」。
- 顶栏世界名不再撞「附近的人」按钮；顶部筛选胶囊下面有一层淡底，地名不再透在胶囊后面；
  左下比例尺是一条细线 + 数字，不是白卡片。

**有人回复我**

- 头像上方冒出漫画气泡，里面是回复的前十几个字，小尾巴指着头像；同地点几个人都有未读就上下叠成一摞。
- 点气泡直接进那个人的打招呼会话；看完回来气泡就没了。一直不看，气泡一直在。

**拖到地图边上**

- 内容区外面还有一圈「郊区」：路继续往外延伸、越来越淡，零星的树丛和田块越来越稀，最后化进雾里。
- 拖到雾的边上手指觉得「拖不动了」（有阻力），松手轻柔回弹；不再是一拖就一片空白。
- 双击 / 捏合缩小：楼没了、小地名没了，整座城连着郊区像一座雾里的岛。

**打开地图（夜间微信）**

- 任何主题都是暗纸面，道路 / 地块 / 水面和纸面拉得开；地名是提亮后的类别色，看得清。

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
| 新回复只有头像跳 | `replyKeys` 只驱动呼吸环，没有文本预览 | `WechatMapPage` `replyKeys` → `WxMapPersonAvatar` |
| 一拖就啥也没有 | 拖动无边界（`wxMapApplyGesture` 不夹）；底图 Canvas 与视口同大、在缩放层里，拖出去露父容器底色；雾带只画在内容区内侧 10% | `wxMapApplyGesture`、`WxMapCanvas` 变换层、`drawFogBand` |
| 打开就是全图、啥都小 | 默认缩放 1.12×，16 个点塞一屏 | `WX_MAP_DEFAULT_SCALE` |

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
默认视角 1.8× 下这些尺寸在屏幕上再乘 1.8。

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
          .background(Brush.verticalGradient(0f to base.paper.copy(alpha = 0.92f), 1f to base.paper.copy(alpha = 0f))),
  )
  ```
  （底板和 chips 在同一个 `Box` 作用域里，先声明的在下面；用地图纸面色 `base.paper` 而不是 `Wx.bg0`，
  这样胶囊带和底图是一张纸。）

**(c) 比例尺减重**——`WxMapScaleBarView`：去掉 `.background(Wx.bg2.copy(alpha = 0.92f), …)` 和
`.border(…)`，只留 `.padding(horizontal = 8.dp, vertical = 4.dp)`；数字 `9.sp` → `10.sp`、颜色 `Wx.fg2` → `Wx.fg1`。
位置（`bottom = 50.dp`、`start = 12.dp`）不动。

### 3.6 头像环半径加大

文件 `WxMapCanvas.kt`：`WX_MAP_AVATAR_RING_RADIUS_DP` 17f → **22f**。
渲染 / 命中 / 标签避让三处都读 `wxMapAvatarRingCenterDp`，不用再改别处；函数注释「半径约 17dp」同步改 22。

---

## 4. P1 改动明细（第二个提交）：2.5D 楼体，近景才画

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

`WxMapLayoutMath.parcels(footprints, typeOf: (String) -> String, sizeOf: (String) -> String, seed: Int): List<WxParcel>`
（`typeOf` / `sizeOf` 按地点名取原始 type / size，楼型表内部自己 normalize），引擎里调用时传
`seed = wxMapSeed(map.id, FEATURE_PARCEL)`：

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

### 4.3 画布：近景才画楼体

新文件：`app/src/main/java/app/tellev/feature/wechat/map/WxMapParcelCanvas.kt`，一个
`internal fun DrawScope.drawParcels(layout: WxMapLayout, base: WxMapBaseColors, scale: Float)`，
从 `drawBaseMap` 的占地段调用（替换掉现在那段 `for (fp in layout.footprints) { … }`）。
画布在缩放层里，`scale` 只用来让立面厚度和投影保持**恒定屏幕 dp**：偏移量 = `n.dp.toPx() * scale`。

- 阈值：`WxMapCanvas.kt` 加 `internal const val WX_MAP_BUILDING_MIN_SCALE = 1.5f` 和
  `internal fun wxMapShowsBuildings(scale: Float): Boolean = scale >= WX_MAP_BUILDING_MIN_SCALE`。
  默认视角 `WX_MAP_DEFAULT_SCALE = 1.8`（§4B 改）→ 默认就画楼；缩到 1.5 以下不画。
- `drawBaseMap` 签名加 `scale: Float`；调用处传 `view.scale`（捏合过程中每帧重画，纯矢量、十几个地块，开销可忽略）。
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

`targets` 构建里每个图钉用它算自己的 `placeR`——**注意 `WxMapHitTarget.radiusPx` 是像素**，
现有写法是 `with(density) { WX_MAP_HIT_PLACE.toPx() }`，新函数返回的是 dp 数值，要
`with(density) { wxMapPlaceHitRadiusDp(size, type).dp.toPx() }`（`WX_MAP_HIT_PERSON / WX_MAP_HIT_FOG` 不变）。
「+N」气泡命中半径沿用该地点的值。

---

## 4A. P2 改动明细（第三个提交）：未读回复的漫画对话框

### 4A.1 数据：人 → 预览一句话（纯函数，JVM 可测）

文件：`WxMapCanvas.kt`（和其它纯函数放一起）

```kotlin
/** 气泡最多显示的字数（按字符数，超出截断加「…」）。 */
internal const val WX_MAP_REPLY_PREVIEW_CHARS = 14

/** 一句话预览：换行/连续空白压成单空格，超过 [WX_MAP_REPLY_PREVIEW_CHARS] 个字符截断加「…」；空白返回 ""。 */
internal fun wxMapReplyPreview(raw: String): String

/**
 * 每个有未读的附近的人 → 气泡文本。key = wxMapNearbyPersonKey(personId)（与 replyKeys 同口径）。
 * 只收 !knockSeen 或 unreadOf(personId) > 0 的会话——和页面 replyKeys 的条件完全一致。
 * 优先级：① 未读范围里对方发的最后一条文字消息（read = readMessageCount，-1 视为全部已读）；
 *        ② 没有就取未看敲门（!knockSeen）的 knockReason；③ 都没有 → 不出现在结果里。
 */
internal fun wxMapReplyPreviews(views: List<WxGreetingChat>, unreadOf: (String) -> Int): Map<String, String>
```

「对方发的」= `senderId != WX_ME`；文字消息 = `type == WX_MSG_TEXT && text.isNotBlank()`（三个常量都在
`core/wechat/WechatModels.kt`）。① 只看 `messages.drop(read)`：未读的那条是图片就不往前翻旧文字
（会显示一条早就看过的话），直接走 ②。结果值都先过 `wxMapReplyPreview`，空串的丢掉。

`WechatMapPage.kt` 在 `replyKeys` 旁边加：

```kotlin
val replyPreviews = remember(data.chats) {
    wxMapReplyPreviews(NearbyChatStore.views(data)) { WechatGreetingOps.unreadGreetingCount(data, it) }
}
```

传给 `WxMapCanvas(replyPreviews = replyPreviews, onReplyTap = { person -> person.nearbyId?.let { greetingPersonId = it }; selection = null })`
（`onReplyTap` 是 `WxMapCanvas` 的新参数，默认空实现；语义 = 直接进打招呼会话，不看档案卡）。

### 4A.2 几何（纯函数，JVM 可测）

```kotlin
/** 气泡高 / 小尾巴高 / 与头像的间隙（dp）。 */
internal const val WX_MAP_BUBBLE_HEIGHT_DP = 26f
internal const val WX_MAP_BUBBLE_TAIL_DP = 6f
internal const val WX_MAP_BUBBLE_GAP_DP = 3f
internal const val WX_MAP_BUBBLE_ROW_GAP_DP = 4f
internal const val WX_MAP_BUBBLE_MAX_WIDTH_DP = 150f
/** 气泡宽度的估算（dp，避让 / 落位 / 命中共用）：11sp 字全角 11dp、半角 6.6dp，加左右内边距 16dp，封顶 150。 */
internal fun wxMapBubbleWidthDp(text: String): Float = minOf(16f + 11f * 全角数 + 6.6f * 半角数, WX_MAP_BUBBLE_MAX_WIDTH_DP)

/**
 * 一个图钉上所有气泡的中心（dp，**相对图钉锚点**），下标与 [texts] 对应；[texts] 按people顺序传入。
 * 默认在头像环上方叠成一摞（第 0 行最靠近头像），整摞的顶端低于顶部安全区时整摞翻到图钉下方
 * （那里有地名，地名会让位，见 4A.3）。水平方向夹在画布 [4dp, wDp - 4dp] 内。
 * [pinXDp] / [pinYDp] = 图钉在画布上的 dp 坐标。
 */
internal fun wxMapReplyBubbleCentersDp(
    texts: List<String>,
    pinXDp: Float,
    pinYDp: Float,
    wDp: Float,
): List<Offset>
```

算法：

- 不翻转时第 k 行中心 y = `-(环半径 + 头像半径) - 尾巴 - 间隙 - 气泡高/2 - k × (气泡高 + 行距)`
  （按 §3.6 / §4A.2 的常量 = -56dp 起）；
  翻转时 y = `(地名默认中心 y + 地名半高 + 4) + 尾巴 + 间隙 + 气泡高/2 + k × (行高 + 行距)`；
- 翻转条件：`pinYDp + 第 (n-1) 行的顶端 y < WX_MAP_TOP_BAR_DP + 4`；
- x：`pinXDp`（整摞对着图钉中线，不对着头像槽——同地点多人时气泡对着各自槽位会左右打架），
  再按 `wxMapBubbleWidthDp(text) / 2` 夹进画布。

### 4A.3 画与点

新文件 `app/src/main/java/app/tellev/feature/wechat/map/WxMapReplyBubble.kt`：

```kotlin
@Composable
internal fun WxMapReplyBubble(text: String, tailDown: Boolean, modifier: Modifier = Modifier)
```

- `Wx.bg2` 底 + 1dp `Wx.line` 描边 + 1.5dp 阴影，圆角 8dp，内边距 8×5dp；文字 11sp `Wx.fg0`，单行省略，
  `widthIn(max = WX_MAP_BUBBLE_MAX_WIDTH_DP.dp)`；高度固定 `WX_MAP_BUBBLE_HEIGHT_DP`；
- 小尾巴：6dp 高的小三角，居中贴在气泡下缘（`tailDown = true`）或上缘（翻转到下方时）；
- 只有**第 0 行**（最靠近头像的那行）带尾巴，上面的行是同一摞的续行，不带。

中心和地名一样**由画布预算、再传进图钉**（`WxMapPin` 自己不知道图钉的 dp 坐标）。
`WxMapCanvas` 里**单独**加一个 `remember(visiblePins, people, replyPreviews, canvasPx, density, layout)` 算出
`replyBubbleCenters: Map<String, Map<String, Offset>>`（地点名 → personKey → 中心相对图钉的偏移 dp）：
对每个可见图钉取它在 `WX_MAP_AVATAR_RING_MAX` 个槽位里、有预览的人的文本（`people` 顺序），调
`wxMapReplyBubbleCentersDp`。这份表四处共用——① 名字避让的障碍矩形；② 片区名避让的障碍；
③ `targets` 的命中圈；④ 经 `WxMapPin` 的新参数 `replyBubbles: List<Pair<String, Offset>>` 传入渲染。
`WxMapPin` 用和地名一样的 `graphicsLayer { translationX/Y = 中心 - size/2 }` 落位（在图钉的 Box 里，自动反向缩放）。
不在前三个槽里的人没有头像，也不冒泡（已知限制）。

**气泡是地名的障碍**：`labelOffsets` 和 `districtCenters` 两个 `remember` 块的 `extra` / `extraObstacles` 里，
按 `replyBubbleCenters` 给每个气泡加矩形（中心 ± `wxMapBubbleWidthDp / 2`、± `WX_MAP_BUBBLE_HEIGHT_DP / 2`，
转成 dp 绝对坐标），两个块的 remember 键加上 `replyBubbleCenters`。地名自己的气泡也算障碍（翻转时地名会让位）。

**命中**：`targets` 里每个气泡加 `WxMapHitTarget(wxMapHitKey("reply", person.key), cx, cy, 气泡半宽 × 0.9)`
（半径是像素：`with(density) { 半宽.dp.toPx() }`；中心换回内容坐标：屏幕 dp × density × invScale 的那套换算和头像环一致）。
`wxMapPickTarget` 的 `when` 里把 `"reply"` 加进 `"person", "me"` 那一支（和人物同级优先，并列时压过地点）。
`targets` 的 `remember` 键要加上 `replyBubbleCenters`（它变了命中圈就得跟着变）。
点击 `when` 加 `"reply" -> people.firstOrNull { it.key == id }?.let(onReplyTap)`。

**常驻**：没有计时器。会话打开（已读）后 `replyPreviews` 自然不含这个人，气泡随重组消失。

---

## 4B. P3 改动明细（第四个提交）：世界外扩 + 默认贴身视角 + 阻尼边界

### 4B.1 常量与默认视角

| 常量 / 函数 | 位置 | 旧 → 新 |
|---|---|---|
| `WxMapRules.WORLD_MARGIN` | `WxMapEngine.kt` | **新增 0.35f**：内容区 [0,1] 外每侧的郊区带宽（归一化）；世界矩形 = [-m, 1+m] |
| `WX_MAP_DEFAULT_SCALE` | `WxMapCanvas.kt` | 1.12f → **1.8f** |
| `WX_MAP_BUILDING_MIN_SCALE` | `WxMapCanvas.kt`（§4.3） | 1.6f → **1.5f**（本文 §4.3 已按 1.5 写） |
| `wxMapViewCenteredOn` | `WxMapCanvas.kt` | 夹位范围从「内容区盖满视口」改成「世界矩形盖满视口」（用 4B.2 的 `wxMapPanBounds`） |

首次对准「我」的逻辑（`LaunchedEffect(canvasPx, mePlaceName, layout)`）不变，只是默认比例变了；
「我」不在本地地图时**改成** `wxMapViewCenteredOn(0.5f, 0.5f, w, h, WX_MAP_DEFAULT_SCALE)`（世界居中），
而不是现在的 `WxMapViewState(scale = …)` 偏移 0（那会把内容区左上角钉在屏幕左上）。

### 4B.2 拖动边界：阻尼 + 回弹（纯函数，JVM 可测）

```kotlin
internal data class WxMapPanBounds(val minX: Float, val maxX: Float, val minY: Float, val maxY: Float)

/** 视口偏移允许范围：世界矩形 [-m, 1+m] 必须盖住视口；世界比视口还小时（缩很小）取居中值。 */
internal fun wxMapPanBounds(width: Float, height: Float, scale: Float): WxMapPanBounds {
    val m = WxMapRules.WORLD_MARGIN
    fun axis(len: Float): Pair<Float, Float> {
        val world = len * (1f + 2f * m) * scale
        val min = len - world
        val max = len * m * scale
        return if (min > max) ((min + max) / 2f) to ((min + max) / 2f) else min to max
    }
    val (minX, maxX) = axis(width)
    val (minY, maxY) = axis(height)
    return WxMapPanBounds(minX, maxX, minY, maxY)
}

/** 越界阻尼：超出部分按 1/3 走，最多越过 [maxOver]（屏幕像素）。 */
internal fun wxMapResist(value: Float, min: Float, max: Float, maxOver: Float): Float = when {
    value < min -> min - ((min - value) / 3f).coerceAtMost(maxOver)
    value > max -> max + ((value - max) / 3f).coerceAtMost(maxOver)
    else -> value
}

/** 松手 / 一切程序化落位后的硬夹位（无阻尼）。 */
internal fun wxMapClampToPanBounds(view: WxMapViewState, width: Float, height: Float): WxMapViewState
```

`WX_MAP_OVERSHOOT_MAX_DP = 80f`（越界上限，换像素乘 density）。

`wxMapApplyGesture` 加三个可选参数 `width: Float = 0f, height: Float = 0f, maxOver: Float = 0f`：
算完新缩放和新偏移后，**若 `width > 0 && height > 0`**，按**新缩放**取 `wxMapPanBounds(width, height, newScale)`，
对 x / y 各过一遍 `wxMapResist`。不传时行为和现在完全一样（老测试不动）。

### 4B.3 手势：带结束回调的变换手势

`WxMapCanvas` 的 `detectTransformGestures { … }` 换成手写的 `awaitEachGesture`（照 Compose
`detectTransformGestures` 源码的结构：`awaitFirstDown(requireUnconsumed = false)` → 循环 `awaitPointerEvent()`，
`calculateZoom / calculatePan / calculateCentroid`，过 touchSlop 才应用并 `consume`），**唯一区别是循环结束时
多调一次 `onGestureEnd`**：

```kotlin
// 手势结束时：硬夹位，320ms 动画回弹（和雾团箭头的动画一个写法）。
val target = wxMapClampToPanBounds(view, w, h)
if (target != view) scope.launch { animate(0f, 1f, tween(320)) { t, _ -> view = lerpView(view, target, t) } }
```

应用手势时传 `width = canvasPx.x.toFloat(), height = canvasPx.y.toFloat(), maxOver = 80dp × density`
（函数内部按新手势后的缩放算边界，调用方不用自己算）。

双击放大（`onDoubleTap`）和雾团箭头动画、回位钮都走 `wxMapViewCenteredOn` → 已经是新边界；
双击放大现在用的是 `wxMapApplyGesture(view, x, y, 1.6f, 0f, 0f)`，贴边双击会把镜头推出世界——
**双击后补一句 `view = wxMapClampToPanBounds(view, w, h)`**。

手写手势的两个注意点：① 和 Compose 原版一样**过了 touchSlop 才 consume 指针**，否则另一个
`pointerInput` 里的 `detectTapGestures` 收不到单击；② `PointerInputScope` 本身就是 `CoroutineScope`，
回弹直接 `launch { animate(…) { t, _ -> view = lerpView(view, target, t) } }`，`lerpView` = 缩放与两个偏移
各做线性插值（新加的小纯函数）。

### 4B.4 底图：画布挪出变换层，内容无限延伸

现在：外层 Box → 变换层 Box(graphicsLayer) → Canvas(drawBaseMap) + 片区名 + 图钉 + 雾带 + 雾团。
问题：Canvas 只有视口那么大，拖出去就是空的。

改法：

1. 把 `Canvas(Modifier.fillMaxSize()) { drawBaseMap(…) }` **挪到变换层 Box 之前**
   （外层 Box 的第一个子件），签名改成 `drawBaseMap(layout, base, view: WxMapViewState)`（P1 加的 `scale` 参数
   换成整个 `view`），在 draw 里手动套变换：
   ```kotlin
   drawRect(base.paper)                                   // 先铺满纸面（世界之外也是纸）
   withTransform({
       translate(view.offsetX, view.offsetY)
       scale(view.scale, view.scale, pivot = Offset.Zero)
   }) {
       // 原有全部绘制（drawParcels 传 view.scale）+ 4B.5 郊区 + 4B.6 延长路
   }
   drawWorldFog(base, view)                               // 4B.7 雾，屏幕空间
   ```
   `drawBaseMap` 里所有按归一化坐标 × `size.width / size.height` 的代码不用改。
   代价：捏合 / 拖动每帧重画底图（纯矢量，可接受）。变换层里的片区名、图钉、「我」、雾团不动。
2. **删掉** `drawFogBand`（内容区内侧 10% 的雾带）和它的调用——内容区边缘不再是世界边缘，
   雾改画在世界的最外沿（4B.7）。

### 4B.5 郊区肌理（纯函数出格子，画布只画）

新文件 `app/src/main/java/app/tellev/feature/wechat/map/WxMapOutskirts.kt`：

```kotlin
internal enum class WxOutskirtsKind { NONE, TREE, GROVE, FIELD }
internal data class WxOutskirtsCell(val cx: Float, val cy: Float, val kind: WxOutskirtsKind, val r: Float, val t: Float)

/**
 * 世界矩形 [-m, 1+m] 内、内容区 [0,1] 外的格子（步长 0.1）。cx / cy 归一化；
 * t = 离内容区的距离 / m（0 = 贴着内容区，1 = 世界边缘），越靠外越空。
 * 确定性：格子种类只由 (col, row) 的整数哈希决定，不含 Random、不依赖 map.id。
 */
internal fun wxMapOutskirtsCells(): List<WxOutskirtsCell>
```

哈希与密度：`h = (col * 73856093) xor (row * 19349663)`，`u = ((h ushr 1) % 1000) / 1000f`；
`density = 0.55f - 0.45f * t`；`u < density * 0.22f` → GROVE，`< density * 0.40f` → TREE，`< density` → FIELD，否则 NONE；
`r` = 0.012~0.03（再由哈希取），FIELD 用 `r × 3`。画法：TREE = 1 颗 `base.parkTree` 圆；GROVE = 3 颗错开；
FIELD = `base.block` 圆角矩形（alpha 0.6）；全部再乘 `(1f - 0.6f * t)` 的透明度。
`r` 是归一化、按 `size.width` 换算（和地形「林」的点一样跟着地图缩放，不反向缩放）。

### 4B.6 路继续往外延、渐隐

引擎：`WxMapLayout.feeders: List<WxRoadPath>`（`kind = KIND_FEEDER`，新常量）。对每条 main / trunk 路的两端，
**只有「端点离内容区边缘 < 0.15、且端点切向朝那个边缘」的才延长**（单地点的短路口随机方向乱延一条
0.3 长的路会横穿城区，不是郊区）：从端点沿切向延长，最多 0.30，终点夹在世界矩形 [-m, 1+m] 内；长度 < 0.05 不要。
无随机，确定性。

画布：道路之前画 feeders——不用 Stroke 纯色，用沿线渐变画笔：
`Brush.linearGradient(listOf(roadFill.copy(alpha = 0.9f), roadFill.copy(alpha = 0f)), start = 路端点像素, end = 延长端像素)`，
宽 4dp；描边层同法 `roadCase` alpha 0.6 → 0，宽 5dp。效果是路伸进郊区越来越淡。

### 4B.7 世界边缘的雾（屏幕空间）

`drawWorldFog(base, view)`：世界矩形四条边在屏幕上的位置
`left = offsetX - m·w·s`、`right = offsetX + (1+m)·w·s`、`top / bottom` 同理。对每条边，若雾带与视口相交就画：

- 雾带宽度：横向 `0.22 × w × s`、纵向 `0.22 × h × s`；
- 边以外：`base.fog` 实心矩形（只画落在视口内的部分）；边以内：从 `base.fog` 到透明的线性渐变。

浅色主题的 `fog` 本来就是米白、暗色深灰、水墨米黄，**不另做三套雾**。缩到世界比视口还小时，
四条边一起出现 → 一座雾里的岛，符合 §1 验收。

### 4B.8 不改的东西

雾团锚点（`FOG_EDGE_MARGIN` 0.06 贴内容区边）、屏幕边缘远方箭头、安全区障碍、标签避让、回位钮位置——都不动。

---

## 5. 测试清单

跑法：`.\gradlew.bat :app:testDebugUnitTest --tests "app.tellev.core.wechat.map.*" --tests "app.tellev.feature.wechat.WxMapUiTest"`
（根任务 `test` 不接受 `--tests`），每个提交跑一遍自己的用例，四个提交都完后跑一遍全量 `:app:testDebugUnitTest`。

**P0**

- `WxMapUiTest`
  - 新增 `label tint lightens category colours on dark paper and stays on light paper`：
    `wxMapLabelTint(Color(0xFF3F7DD5), Color(0xFF1D1B18))` 每通道 > 原值；用 `Color(0xFFF8F4EC)` 时 `==` 原值。
  - 新增 `base palette follows wechat mode for every theme`：五个 theme × isDark 两档，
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
  - `buildings appear only above the zoom threshold`：`wxMapShowsBuildings(1.4f)` false、`(1.5f)` true、
    `wxMapShowsBuildings(WX_MAP_DEFAULT_SCALE)` true（默认就看得到楼）。
  - `hit radius grows with place size`：S 26 / M 30 / L 36；`size = ""` 时按 type 默认表。
- 色板新字段：`WxMapUiTest` 里若有构造 `WxMapBaseColors` 的 fake（现在没有）要补字段。

**P2（气泡）**——`WxMapUiTest`

- `reply preview collapses whitespace and truncates to 14 characters`：换行压成空格；15 个字符 → 14 个 + 「…」；
  14 个字符不加；空白 → ""。
- `reply previews pick the last text from them, else the unseen knock reason`：三条会话：只有我发的 → 不出现；
  对方有文字 → 那条；没文字但 `!knockSeen` → `knockReason`；`knockSeen && unread == 0` → 不出现。
- `reply bubbles stack upwards and stay inside the canvas`：两条文本 → 两个中心 y 相差 ≥ 气泡高 + 行距，
  都在头像环上方；图钉贴左 / 右边时中心 x 的矩形不越出 `[4, wDp - 4]`。
- `reply bubbles flip below the pin when the stack would hit the top bar`：`pinY = 90dp`、两条 → y > 0。

**P3（外扩 / 视角 / 边界）**——`WxMapUiTest` + `WxMapEngineTest`

- `pan bounds let the viewport roam the whole world`：w 360 / h 780 / s 1.8：`minX = w - 1.7·w·s`、`maxX = 0.35·w·s`；
  s 0.5（世界比视口小）→ min == max（居中）。
- `drag past the edge is damped and capped`：越界 90px → 只越 30px；越界 900px → 只越 `maxOver`。
- `clamp returns an overshot view to the bounds`。
- `centered on a place never shows outside the world`：对若干 nx / ny / scale 验证偏移在 bounds 内。
- 既有 `pan moves the viewport without changing scale` / `scale is clamped between 0_6 and 3_0`：
  `wxMapApplyGesture` 不传 `width / height` 行为不变，应当仍绿。
- `apply gesture with a viewport damps the overshoot`：传 `width / height / maxOver` 后越界被阻尼（见下一条）。
- `outskirts cells are deterministic, outside the content area and sparser far away`：两次结果相等；
  没有 `0 ≤ cx ≤ 1 && 0 ≤ cy ≤ 1` 的格子；内半带（t < 0.5）非 NONE 的格子数 > 外半带。
- `feeders point outward and stay inside the world`：每条 feeder 的方向与原路端点切向一致，终点在 [-m, 1+m] 内；
  端点离内容区边缘 ≥ 0.15 的路**没有** feeder。

**视觉**：本机模拟器没有 API，theme / 地块 / 楼体 / 气泡 / 郊区的实际效果要真机 + 一张用真实 API 规划的新图；
验收对照 §1。

---

## 6. 文件改动清单

| 文件 | P0 | P1 | P2 | P3 |
|---|---|---|---|---|
| `feature/wechat/WxTokens.kt` | 色板映射、冷调一对、四套改值、`wxMapLabelTint` | `WxMapBaseColors` 加 5 字段 × 6 套 | — | — |
| `feature/wechat/WxKit.kt` | `WxTopBar` 加 `avoidActions` | — | — | — |
| `feature/wechat/map/WechatMapPage.kt` | 传 `avoidActions = true` | — | `replyPreviews`、`onReplyTap` | — |
| `feature/wechat/map/WxMapCanvas.kt` | 地名提亮、占地障碍、删 parks 绘制、公园树点、胶囊底板、`WX_MAP_TOP_BAR_DP`、比例尺减重、环半径 | `drawBaseMap(scale)`、阈值常量、命中半径、调用 `drawParcels` | `wxMapReplyPreview(s)`、气泡几何、`WxMapPin` 挂气泡、障碍、命中、`reply` 点击 | 默认 1.8×、`wxMapPanBounds / wxMapResist / wxMapClampToPanBounds`、`wxMapApplyGesture` 加视口参数、手势结束回调、Canvas 挪层 + `withTransform`、删 `drawFogBand`、feeders 渐隐、`drawWorldFog` |
| `feature/wechat/map/WxMapParcelCanvas.kt` | — | **新建** | — | — |
| `feature/wechat/map/WxMapReplyBubble.kt` | — | — | **新建** | — |
| `feature/wechat/map/WxMapOutskirts.kt` | — | — | — | **新建** |
| `core/wechat/map/WxMapEngine.kt` | 占地常量、删 parks | `WxBlock / WxParcel / parcels` 字段、`FEATURE_PARCEL` | — | `WORLD_MARGIN`、`feeders`、`KIND_FEEDER` |
| `core/wechat/map/WxMapLayoutMath.kt` | 删 `forbiddenGrid / cleanCellClusters` | `parcels()` | — | `feeders()` |
| `test/…/core/wechat/map/WxMapEngineTest.kt` | 删 parks 用例、补占地断言 | parcels 三条 | — | feeders |
| `test/…/feature/wechat/WxMapUiTest.kt` | 色板 / 提亮 / 避让 | 阈值 / 命中 | 预览 / 几何 / 翻转 | 边界 / 阻尼 / 郊区 |

**不动**：`WechatMapModels.kt`、`WxMapPlaceTypes.kt`、`WxMapGenerator.kt`（协议与提示词）、`WxMapCards.kt`、
`NearbyChatStore.kt` / `WechatGreetingOps.kt`（只读它们的现有函数）、`_i18n/*.tsv`（没有新词条）、
铺开 / 推开 / 地形 / 雾团算法、`WxMapSemantic`。

---

## 7. 实施顺序与提交

串行，四个提交，每个提交自己过自己的 `--tests` 子集；**前一个没落地别开下一个**（后者依赖前者的结构）：

1. `feat(wechat): 地图八期底图——主题跟微信明暗 + 冷调色板 + 占地可见 + 删无名绿地 + HUD 避让`（§3）
2. `feat(wechat): 地图八期楼体——2.5D 楼体近景才画 + 地块色板 + 命中按规模`（§4）
3. `feat(wechat): 地图八期气泡——附近的人未读回复漫画对话框（常驻、不限数、点开进会话）`（§4A）
4. `feat(wechat): 地图八期世界——默认贴身 1.8× + 郊区渐隐 + 路外延 + 阻尼回弹`（§4B）

P3 的默认缩放改成 1.8 后，楼体阈值 1.5 才「默认就画楼」——这是 §0.2 / §0.7 的组合结果，不要在 P1 就改默认缩放。
工作区若有别的会话的未提交改动，提交只挑上表文件。

---

## 8. 风险与注意事项

- `WxTopBar` 全微信共用：新参数必须默认 false，其它页面不能有任何视觉变化。
- 删 `parks` 会动 `WxMapEngineTest`，是有意的；不要为了过测试把 parks 加回来。
- 占地在密的图里仍会被 cap 到 ≈ 30dp 宽——横向挤压是九期的事，不要去改 `PLACE_GAP / SPREAD_*`。
- 色值是设计稿给的，真机看过若觉得暗色板某处仍偏灰，只调对应字段，不要改结构。
- `WxMapCanvas.kt` 已 2300+ 行：楼体 / 气泡 / 郊区绘制必须各放新文件，几何必须放 `core/wechat/map` 或
  画布文件顶部的纯函数区，别往 Composable 里塞算法。
- 气泡：**不要加计时器、不要加上限**（§0.8）；不同图钉的气泡之间不做互相避让（ rare，已知限制）。
- P3 的手势改造是画布结构性改动，碰 `pointerInput` 时保留 `detectTapGestures` 那个 `pointerInput` 不动；
  回弹动画和雾团箭头用同一个 `animate` 写法。
- `drawFogBand` 删除后别留死代码；`wxMapApplyGesture` 不传 `width / height` 的老行为必须不变。
- 并行会话：`WxMapCanvas.kt` / `WxTokens.kt` 这期只有一个人改。

---

## 9. 实施纪事

**四提交（2026-12-26）**：

1. `a31e5b7` feat(wechat): 地图八期底图——主题跟微信明暗 + 冷调色板 + 占地可见 + 删无名绿地 + HUD 避让（§3）
2. `09b7290` feat(wechat): 地图八期楼体——2.5D 楼体近景才画 + 地块色板 + 命中按规模（§4）
3. `904d905` feat(wechat): 地图八期气泡——附近的人未读回复漫画对话框（常驻、不限数、点开进会话）（§4A）
4. （本提交）feat(wechat): 地图八期世界——默认贴身 1.8× + 郊区渐隐 + 路外延 + 阻尼回弹（§4B）

测试：每步跑 `:app:testDebugUnitTest --tests "app.tellev.core.wechat.map.*" --tests "app.tellev.feature.wechat.WxMapUiTest"`
全绿后提交；四步完后跑过全量 `:app:testDebugUnitTest`（flaky 用例单独重跑）。

**自行拍板的偏离点**（设计稿没写死 / 设计稿自带矛盾处）：

- `wxMapPanBounds` 的居中条件：设计稿代码写 `min > max`，但按其自带用例 s=0.5（世界 306 < 视口 360）算出
  min=54 < max=63，条件永远不触发；按用例语义改成 **`min > 0`（世界比视口小 → 居中）**。
- 郊区密度系数：设计稿 `0.55 - 0.45t` 衰减太缓——外圈格子面积大，实测外半带非空格子（32）反而多于内半带（25），
  「越靠外越空」不成立；调成 **`max(0, 0.6 - 0.9t)`**（t≥0.67 后全空，化进雾里）。t 取两轴距离的最大值（角格 t=1）。
- feeder「切向朝那个边缘」量化为 **dot(tangent, 朝边方向) > 0.5**（夹角 60° 以内才算朝）；横着走的路不外延。
- `WxMapReplyBubble` 加了 `showTail` 参数：第 0 行带尾巴由调用方决定（渲染侧只有下标 0 传 true），
  设计稿签名没有这个口子。
- P1 时 `buildings appear only above the zoom threshold` 里 `WX_MAP_DEFAULT_SCALE` 仍是 1.12，
  该断言先写死 `1.8f`（§7 明确 P1 不改默认缩放），P3 改默认值后换回常量符号。
- `WxMapTheme` 的注释改动落在 `WxMapPlaceTypes.kt`（§6 把它列为「不动」指类型表 / 协议，§3.1 明确要求改注释，从 §3.1）。
- 老 parks 的 `roundedBlob` 随 parks 一起删（只有 parks 用它，§3.4 清单漏列）。
- 平台约束：DrawScope 里取不了 Composable 色（气泡尾巴颜色先 hoist）；`PointerInputScope` 不是
  CoroutineScope（回弹动画走 `rememberCoroutineScope`）——设计稿「回弹直接 launch」按此落地。

**实机验收（2026-12-26，模拟器 PixelTest + 真实 API 规划的白银市图，debug 包）**：

- 默认贴身 1.8×：打开地图即以「我」为中心、楼体直接可见；缩小时地块轮廓仍在。
- 气泡：未读回复漫画气泡冒在头像环上方、尾巴正对图钉中线；点气泡直接进打招呼会话；
  会话打开（已读）即收；贴右边缘的气泡被正确夹进画布内。
- 拖到世界边缘：边缘外是雾化纸面 + 郊区，不再露空白；松手回弹（单测覆盖几何）。
- 明暗跟微信：夜间模式 → 暗纸面 + 地名提亮；切经典微信 → 同一张图变暖米色纸面，
  楼体/投影/道路白墙全部随明暗换装——无「浅色外壳配黑画布」。
- HUD：副标题「白银市」不再撞「附近的人」胶囊；胶囊行有淡底；比例尺细线无卡片。

**验收中发现并已修**（第五个提交）：气泡落位错半个身位——`wxMapReplyBubbleCentersDp` 返回的 x
是画布绝对坐标，却被当「相对图钉偏移」用于渲染 / 命中 / 障碍三处；且 wrap 内容的 Box 在
graphicsLayer 里读 `size` 居中不可靠。修法：几何改回**两轴相对偏移**（贴边在函数内夹紧后折算），
渲染改**定尺寸外框 + 纯平移**（宽 = `wxMapBubbleWidthDp(text)`，与避让 / 命中共用同一估算）。

**遗留 / 已知限制**：

- 横向挤压（图钉间距归一化、画布又窄又长）照旧没动——九期的事（§0.6）。
- 气泡：不同图钉之间不做互相避让；不在前 3 槽位的人没有头像也不冒泡（§4A 已声明）。
- 视觉效果（theme 明暗、楼体、气泡、郊区）需真机 + 一张真实 API 规划的新图验收（§5 末条）。

---

## 附录 A. 给新会话的开工指令（可直接复制）

```text
你在 tellev（Android Kotlin + Jetpack Compose，Windows，Gradle 用 .\gradlew.bat）里实装「微信地图八期改造」。
设计文档：docs/WECHAT_MAP_V8_DESIGN.md ——先完整读一遍，§0 是已拍板的决定，照做，不要重新讨论。
四个提交按 §7 顺序做（§3 → §4 → §4A → §4B），前一个没提交完别开下一个。
再读这些代码文件（改动都在它们里面）：
- app/src/main/java/app/tellev/feature/wechat/WxTokens.kt（WxMapBaseColors / wxMapBaseColors / wxMapBaseColorsFor）
- app/src/main/java/app/tellev/feature/wechat/WxKit.kt（WxTopBar）
- app/src/main/java/app/tellev/feature/wechat/map/WechatMapPage.kt（WxTopBar 调用处 / replyKeys / WxMapCanvas 调用处）
- app/src/main/java/app/tellev/feature/wechat/map/WxMapCanvas.kt（WxMapCanvas / drawBaseMap / drawFogBand /
  WxMapPin / WxMapScaleBarView / chips Row / labelOffsets 的 remember 块 / targets / 手势 pointerInput /
  wxMapApplyGesture / wxMapViewCenteredOn / WX_MAP_DEFAULT_SCALE / WX_MAP_AVATAR_RING_RADIUS_DP / WX_MAP_TOP_BAR_DP）
- app/src/main/java/app/tellev/feature/wechat/map/WxMapCards.kt（只看 onPersonTap 的语义，不改）
- app/src/main/java/app/tellev/core/wechat/map/WxMapEngine.kt（WxMapRules / WxMapLayout / parks 段 / FEATURE_*）
- app/src/main/java/app/tellev/core/wechat/map/WxMapLayoutMath.kt（footprint / forbiddenGrid / cleanCellClusters）
- app/src/main/java/app/tellev/core/wechat/map/WxMapPlaceTypes.kt（类型表 / WxMapPlaceSizes）
- app/src/main/java/app/tellev/core/wechat/NearbyChatStore.kt、WechatGreetingOps.kt（只读 views / unreadGreetingCount）
- app/src/test/java/app/tellev/core/wechat/map/WxMapEngineTest.kt
- app/src/test/java/app/tellev/feature/wechat/WxMapUiTest.kt

背景一句话：七期地图在真机上看着「干巴巴」——占地层比图钉还小被盖住、无名的老 parks 绿块抢戏、
AI 选了 modern_dark 后画布强制黑底配浅色外壳、地名类别色在暗纸上看不清、顶栏副标题撞按钮、头像压图钉；
拖动没边界一出画布就空白、默认全图塞一屏啥都小；附近的人的新回复只有头像跳。
八期按四个提交修这些，不碰协议/提示词/铺开算法/i18n/存档字段。

下面这些都是用户明确否决过的旧做法，**不要保留、不要加回来**：
① 七期里 modern_dark 不看微信明暗、一律暗纸面（必须改成 §0.1：所有主题跟微信明暗）；
② 气泡的同屏数量上限；③ 气泡的定时自动收起；④ 无名的老 parks 绿块；⑤ 动 PLACE_GAP / SPREAD_*。

做法：严格按设计文档 §3 → §4 → §4A → §4B，每步补 §5 对应的测试。每步跑：
  .\gradlew.bat :app:testDebugUnitTest --tests "app.tellev.core.wechat.map.*" --tests "app.tellev.feature.wechat.WxMapUiTest"
四步都完后跑一遍 .\gradlew.bat :app:testDebugUnitTest（CreationViewModelPersistenceTest / ChatSessionManagementTest
偶发 flaky，单独重跑即绿）。每个提交只含自己改的文件；工作区里若有别人的未提交改动不要碰。
不用进计划模式，直接做；做完把 docs/WECHAT_MAP_V8_DESIGN.md 顶部状态改成「实装完毕」并在 §9 写实施纪事，
随第四个提交一起提。不要 push、不要打包、不要发 release。
```
