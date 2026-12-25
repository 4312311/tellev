# 微信地图七期改造 · 详细设计

> 状态：**2026-12-25 实装完毕**（四步各自提交、全量单测通过；用户已在模拟器过目，无明显问题）。
> 实施纪事、自行拍板的偏离点与遗留见 §10。
> 本文自包含：本文是契约，不要再重新讨论 §0 的已拍板决定。

---

## 0. 已拍板、不要再讨论的决定

1. **远方区域留在地图上，不钉死在屏幕上**。屏幕里看不到时，在屏幕边缘显示一个箭头指方向（游戏里"目标在屏幕外"的指示）。
2. **远方区域要少**：世界书/剧情里没提就不建；只收"明确提到、而且远到本地地图放不下"的区域，建议 0~3 个，可以是空数组。
3. **放大方案选 B**：地图纸不动，放大时只把图钉、文字、头像"缩回正常大小"；缩小到一定程度自动隐藏小地名和头像。
4. **主题先做 2~3 套**：现代暖调、古代水墨，各配一个夜间版；修仙/西幻先映射到最接近的那套，以后再补。
5. **心情色不跟主题变**：附近的人列表那几个心情小色点永远用微信原来那套颜色。
6. **温度不动**：地图任务不搞特殊，跟其他任务一样用预设里的温度。

---

## 1. 改完之后用户看到什么（验收标准）

**打开地图第一眼**

- 底色不再是一块死黑：现代是米白偏暖的纸面，古代是宣纸色，夜间换成对应的深色纸面。
- 能看到淡淡的街区轮廓、几条有名字的路、成片绿地和水系。
- 地点不再是一样大的彩色圆点：公园是一大片浅绿带小树，公寓小区是围起来的院块，商场/医院是明显的楼块，便利店只是路边一个小点。
- 道路不再是"从每个点拉出去的灰色直线蜘蛛网"，而是几条会拐弯、有粗细的主干道加支路。
- 头像围着地点点摆开（环形），人多的地方折成「+3」小气泡。

**双指放大**

- 地名和头像保持正常大小，不会变成巨大的糊字；地点之间距离拉开，密的地方能看清谁在哪。

**缩小看全城**

- 小店名字和头像自动隐藏，只留主要地点、片区名和主干道，不糊成一团。

**点一个地点**

- 卡片上多一行"离我约 1.2 km · 步行 15 分钟"（古代是"约 2 里 · 步行 1 刻钟"），左下角有小比例尺。

**远方区域**

- 还在地图上，按真实方位摆在地图边缘；屏幕里看不到时，屏幕边缘出现箭头 + 区域名，点箭头镜头自动移过去。

**换到古代/修仙世界**

- 整张纸变成水墨/宣纸质感，建筑图标换成宅院、客栈、衙门、宗门、洞府；靠海的世界东边真的有海。

---

## 2. 数据协议：只加字段，不破兼容

**这一步是干嘛的**：让 AI 多告诉我们几件事——这张图是什么画风、多大范围、有没有海/山、每个地方占多大、远方区域在哪个方向。老存档没有这些字段就自动用默认值，不会崩。

### 2.1 新增字段

| 位置 | 字段 | 取值 | 默认/兜底 |
|---|---|---|---|
| `WxMapData` | `theme` | `modern_warm` / `modern_dark` / `ancient_ink` / `xianxia_scroll` / `fantasy_parchment` | 空/非法 → `modern_warm` |
| `WxMapData` | `scale` | `neighborhood` / `district` / `city` / `region` | 空/非法 → `district` |
| `WxMapData` | `terrain` | 0~2 个 `{type, side}`，type ∈ `sea/river/mountain/forest`，side ∈ `N/NE/E/SE/S/SW/W/NW/C` | 空数组 = 不画地貌；非法项丢弃 |
| `WxPlace` | `size` | `S` / `M` / `L` | 空/非法 → 按 type 查默认表 |
| `WxDistrict` | `direction` | 罗盘方位（可 `C`） | 空 → 从 `side`/`description` 正则提取，再不行按片区质心推断 |
| `WxFogRegion` | `direction` | 罗盘方位（**禁止 C**） | 空 → 从 `description` 正则提取，再不行按空闲方位自动补 |

新增数据类：

```kotlin
@Serializable
data class WxTerrain(val type: String = "", val side: String = "")
```

### 2.2 完整 JSON（初始化/全量替换的输出协议）

```json
{
  "worldName": "世界/城市名",
  "style": "一句话风格（展示用）",
  "theme": "modern_warm",
  "scale": "district",
  "terrain": [{"type": "sea", "side": "E"}],
  "places": [
    {"name": "地点名", "type": "apartment", "size": "M",
     "x": 0.45, "y": 0.48, "road": "所在道路名，可为空串",
     "region": "", "description": "一句话描述"}
  ],
  "districts": [
    {"name": "片区名", "direction": "C", "side": "方位一句话", "places": ["地点名"]}
  ],
  "fogRegions": [
    {"name": "远方区域名", "direction": "E", "description": "一句话描述"}
  ],
  "contactDefaults": [
    {"contactId": "联系人 id", "home": "地点名", "work": "地点名", "hangouts": ["地点名"]}
  ],
  "myPlace": "我默认所在本地地点的名字",
  "myHomes": ["我的住处地点名（有明确住处时至少 1 个；仅设定明确无固定居所时可给空数组）"],
  "myFogRegion": ""
}
```

### 2.3 解析与兜底规则

- 解析全部宽容：字段缺失给默认、枚举非法归默认、坐标非法置 -1（现有逻辑保留）。
- `theme`/`scale` 归一化函数放在 `WxMapPlaceTypes` 旁边（新建 `WxMapTheme` / `WxMapScale` 两个小 object，纯函数可测）。
- `size` 非法 → 按 type 默认表：S = cafe/bar/teahouse/shop/clinic/stage/alchemy/spring/pavilion；M = apartment/house/work/school/restaurant/courtyard/inn/temple/hotel/gym/cinema/yamen；L = park/market/hospital/station/sect/arena/square/cave。
- `direction` 非法 → 上面表格的兜底链。
- **不需要迁移器、不需要 bump `mapSchema`**：老档字段自动补默认；老图 `theme=""` 渲染时按 `modern_warm` 处理。用户想给老图补新字段，重新规划一次即可。
- **增量协议也要跟上**：`add`/`update` 支持 `size`；`districts` 增量支持 `direction`；`theme`/`scale`/`terrain` 增量不改（只能全量替换时变）。
- `fallbackMap` 补 `theme="modern_warm"`、`scale="district"`，几个地点补 `size`。

**改哪里**：`WechatMapModels.kt:29/62/102/114`、`WxMapGenerator.kt:212/419/447/468/514`、`WechatMapOps.kt:233`、`WxMapPlaceTypes.kt`。

---

## 3. 提示词：完整替换稿

**这一步是干嘛的**：把上面新字段教给 AI，顺手修掉现有提示词的三处自相矛盾（规则编号重复、"可重划远方区域"和"沿用远方区域"打架、myHomes"至少 1 个"和"可空数组"打架）。

### 3.1 角色段（替换 `WxMapGenerator.SYSTEM_PROMPT`，`WxMapGenerator.kt:43`）

```text
你是微信「地图」功能的世界观地理编辑。你的任务是根据用户给到的世界观材料与正文剧情，整理并合理扩展出一份结构化的地点词典 JSON，供程序在可缩放画布上自动渲染平面地图。材料里明确写到的地方必须收录；材料里提到的地点较少时，要在世界观框架内合理扩展出街区、道路与日常场所，但不得与既有设定冲突，也不要引入世界观之外的东西。只输出一个合法的 JSON 对象，不要输出解释、markdown 之外的任何文字。
```

### 3.2 输出协议（替换 `appendInitOutput`，`WxMapGenerator.kt:147`）

见 §2.2 的 JSON，逐字放进提示词。

### 3.3 枚举说明段（接在输出协议后）

```text
【地图主题（theme 只能取以下值）】
* modern_warm：现代日常、微暖沿海/内陆都会、校园与社区生活
* modern_dark：现代暗黑、赛博朋克、悬疑都市夜景
* ancient_ink：古代城镇、武侠江湖、民国旧城
* xianxia_scroll：修仙宗门、仙侠秘境、洞天福地
* fantasy_parchment：西幻城镇、异世界、中世纪奇幻

【地图尺度（scale 只能取以下值）】
* neighborhood：单一街区/校园/村镇级（步行生活圈）
* district：现代多片区城区/中小城镇级（默认最常用）
* city：大型完整城市级
* region：修仙大宗门群/郡县广域级

【自然地貌（terrain）】
* 仅当世界观明确包含靠海、临江、依山、森林等地理特征时给 1~2 个；无明显地貌给空数组 []。
* side 方位需与远方区域和片区方位自洽（例如东侧沿海临港区，则给 {"type":"sea","side":"E"}）。

【地点类型】type 只描述【建筑形态】……（保留现有清单，一字不改）

【占地规模（size）】
* S：小型门店或单点设施（便利店、咖啡馆、小店、酒吧、茶楼、亭台）
* M：中型建筑或普通社区（公寓楼、普通小区、写字楼、独栋宅院、客栈、医馆、影院）
* L：大型公共设施或广阔场地（公园、大型购物中心、三甲医院、枢纽车站、大型广场、宗门主区）
```

### 3.4 硬性规则（替换 `appendInitRules`，`WxMapGenerator.kt:182`）

```text
【硬性规则】
1. 本地地点（region 为空串）10~16 个，不超过 16。材料里明确写到的本地地点必须全部收录；
   除材料地名外，无论材料多少，都要补齐该世界观下的公共地标与日常场所——
   现代城市参考：医院、公园、商场/超市、写字楼、酒吧、车站、酒店；古代城镇参考：衙门、客栈、集市、
   寺庙、书院、医馆；修仙门派参考：宗门、坊市、丹房、演武场、灵泉、客栈。按城市规模与世界观取用，
   没有世界观依据的不要硬塞，也不要与既有设定矛盾。
   每个本地地点给 x/y ∈ 0.08..0.92，用于表达真实相对方位与邻近度（例如公寓楼下的便利店应紧邻该公寓），
   整体尽量舒展分布到画布各象限，两两点距 ≥ 0.06，不许重叠、越界、缺坐标。
2. 地点最小单位是「一座独立建筑或一个独立场所」。禁止建筑内部空间（走廊、房间、客厅、大厅等）；
   同一栋公寓的多户共用同一个地点。地点名用建筑/场所名。
3. 地点名全图唯一。同类场所用「道路或片区 + 类型」区分（梧桐街咖啡店 / 滨江路咖啡店）。
4. 远方地点的 region 填对应区域名、坐标 x/y 均填 -1，不占本地名额、不进主图。
5. 同一条道路上的地点写同一个 road 名，每条路至少 2 个地点；同路地点的 x/y 尽量呈合理连贯走向。
6. districts 给 1~4 个片区，places 精确引用本地地点名，direction 给明确罗盘方位
   （主角核心活动片区优先放 C），且必须与片区内地点的实际坐标方位一致。
7. fogRegions：**可以给空数组**。只收录世界观/剧情里明确提到、而且远到本地地图放不下的区域，
   建议 0~3 个；每个必须给明确且互不冲突的 direction（禁止 C），并与 description 中的方位严格一致。
   不要为了凑数硬造远方区域。
8. contactDefaults 精确引用地点名；同楼住户 home 指向同一个公寓地点。myPlace 必须是某个本地地点名。
9. type 只能取【地点类型】列出的值，不要自造类型；拿不准就用 other。
10. 必须把「我」放到地图上：myPlace 写我此刻所在的本地地点名——优先按【我的身份】与正文判断
    （在我的住处、工作地，或剧情里我正在的地方）；myHomes 写我的住处（本地地点名）：
    有明确住处时至少 1 个，可以和 myPlace 相同；**仅当设定明确无固定居所时才可给空数组**。
    正文没有明确说明我在远方时，myFogRegion 留空串。
11. 住宅类地点按阶层金字塔给：高档 1 个（大平层/府邸/洞府这类少数人独占的）、
    中产 2~3 个（小区/普通宅院/宗门居所）、普通与低收入 2~3 个（公寓/城中村/长住酒店/客栈/坊市陋巷），
    按世界观时代取对应形态；总数 5~7 个，类型照【地点类型】的住宅形态取。
12. 独栋（府邸/别墅/宅院/洞府）的数量：世界观设定里写明的按设定全出、名字照抄，几处就是几处；
    设定里没有的，现代都市最多 1 处，古代/修仙最多 2 处；其余住宅一律是公寓楼/小区/客栈/宗门
    这类多家混住的形态。独栋仍算高档住宅，不增加住宅总数。
```

### 3.5 重新规划模式追加（替换 `buildFullPrompt` 末尾，`WxMapGenerator.kt:95-97`）

```text
【重新规划模式追加规则（仅在重新规划时拼接）】
13. 材料里明确出现的地名、以及带 ★ 标记的用户自定义名称必须保留，不可删改；
    已带坐标的既有地点尽量沿用其大致方位，保持空间记忆连续性。
14. 若材料中已给出【已有远方区域】，默认沿用原名并补齐其 direction 字段，
    仅在世界观出现重大扩展时可新增；不要为了凑数创建远方区域。
```

同时把全量任务段里的"重新划分片区与远方区域"改成"重新划分片区；远方区域默认沿用，重大扩展才新增"，消掉和材料段的冲突。

### 3.6 增量提示词（`buildIncrementalPrompt`，`WxMapGenerator.kt:278`）

- `add`/`update` 的 JSON 示例加 `"size"`；
- `districts` 示例加 `"direction"`；
- 规则 4 的点距下限同步成 0.06；
- 规则里补一句"新地点按【占地规模】给 size"。

---

## 4. 引擎改造（纯函数，JVM 可测）

**这一步是干嘛的**：让程序把 AI 给的坐标摆得更开、路网更像真路、远方区域按真实方位站边、地貌和占地能画出来、还能算距离。

### 4.1 自适应铺开（等比，不变形）

- 取所有本地图钉的包围盒，**等比缩放**（长宽取同一个比例）再居中，塞进 `0.12..0.88`。
- 不要 x/y 各拉各的——会把"公寓楼下的便利店"这种邻近关系拉变形。
- 顺序：夹边距 → 等比铺开 → 推开拥挤 → 再夹边距。
- 常量调整：`MARGIN 0.02 → 0.04`、`PLACE_GAP 0.075 → 0.09`（先补 16 点最坏情况测试再定最终值）。

### 4.2 路网：删蜘蛛网，留骨架

- **删掉** Kruskal 连通补路（`KIND_LINK`）和 Delaunay 支路（`KIND_ALLEY`）——这两级就是"蜘蛛网"的来源（`WxMapEngine.kt:333-385`）。
- **保留**同名道路的 Catmull-Rom 主路（`KIND_MAIN`），这是最像真路的部分。
- **新增 1~2 条主干道**：只连片区质心（最多 4 个点），对这些质心做最小生成树，取最长的 1~2 条边，每条用 Catmull-Rom 过两个质心（中点可加一点种子偏移），两端略外延。`kind = "trunk"`，`name = ""` 或"主干道"。
- 单地点路名的小段路保留。
- 路名标注（沿路切线的小字）作为可选加分项，优先级最低。

### 4.3 远方区域按方位站边

- 方位 → 角度：N=-90°、NE=-45°、E=0°、SE=45°、S=90°、SW=135°、W=180°、NW=-135°。
- 从地图中心（或"我"的位置）沿该角度打射线到边缘（复用 `rayToCanvasBorder`，`WxMapLayoutMath.kt:36`），得到锚点。
- `direction` 缺失：先从 `description` 正则提取"东南西北"，再不行按 N/E/S/W/NE/SE/SW/NW 顺序挑没用过的方位。
- 同方位撞车：在扇区内按 ±15° 错开，保证锚点不重合。
- **顶部留白**：N/NE/NW 的锚点往下让出顶部筛选条的高度（画布侧做钳位，见 §5.6），避免默认视角被按钮压住。
- 现有 `fogAnchors` 的随机基准角逻辑（`WxMapEngine.kt:498-513`）整体替换。

### 4.4 地形

- 新增纯函数：给 `terrain` + 图钉包围盒，输出可绘制的形状（海岸带、河流曲线、山脊折线、树林点阵）。
- 海：沿 `side` 画一条带波浪的海岸线，向内 0.10~0.18 的水深带；波浪形状用 `map.id` 做种子，同图稳定。
- 河：一条 Bezier 从一边穿到另一边，宽 0.03~0.05。
- 山：靠边 3~5 个三角形山脊，只画线不填充。
- 林：靠边一片小圆点。
- **避让**：带的深度不能碰到图钉包围盒（留 0.04 缓冲）；实在放不下就跳过这条地貌，不报错。

### 4.5 占地

- 新增纯函数：`size + type` → 归一化半径/半宽半高（S≈0.018、M≈0.030、L≈0.050），**上限 = 最近邻图钉距离 × 0.42**，防止占地互相盖住。
- 输出 `WxFootprint(placeName, center, halfW, halfH, shape)` 挂在 `WxMapLayout` 上，画布直接画。
- 形状：公园=圆角 blob；公寓/宅院/客栈=圆角矩形（院块）；商场/医院/车站/宗门=更大的矩形；小店=小方块。

### 4.6 距离与比例尺

- `scale` → 每个归一化单位多少米：`neighborhood 600`、`district 2500`、`city 10000`、`region 40000`（示意图，不求真实）。
- 距离 = 归一化欧氏距离 × 上述米数。
- 步行时间按 4.5 km/h；古代/修仙主题用"里"（1 里 = 500 米）和"刻钟"（1 刻钟 = 15 分钟），现代用 km/分钟。
- 比例尺：选一个 60~120dp 长的整数刻度（100/200/500/1000/2000/5000 米），左下角画一条线 + 文字。

---

## 5. 画布改造

**这一步是干嘛的**：把上面算出来的东西画好看，并解决"放大后字巨大、缩小后糊成一团、远方区域找不到"。

### 5.1 皮肤（只换底图，不换图钉）

- 把 `WxMapColors`（`WxTokens.kt:264`）拆成两组：
  - **底图色板**（随主题变）：纸面、街区块、路、水、绿地、雾带、标签底。
  - **语义色**（固定）：心情五档、品牌色、「我」的红、我的家黄。
- 新增 `wxMapBaseColors(theme, isDark)`；`wxMapColors()` 保留给附近的人卡片取心情色（`WxNearbyCards.kt:66`），内部改读固定的语义色，不再跟主题。
- 一期色板：`modern_warm` 明/暗、`ancient_ink` 明/暗。其余主题映射：`modern_dark→modern_warm 暗版`、`xianxia_scroll→ancient_ink`、`fantasy_parchment→ancient_ink 明版`（留 TODO 注释，二期补）。
- **图钉类别色、心情色、标签字色不随主题变**，保证辨识度。

### 5.2 绘制层级（从底到顶）

1. 纸面底色（按主题）
2. 地形（海/河/山/林）
3. 片区淡色块 + 区名水印
4. 占地（公园/院块/楼块）
5. 道路（主干道 > 主路 > 支路，圆角折线，不再有直连蜘蛛线）
6. 图钉 + 环形头像 + 地名
7. 「我」的标记
8. 四边雾带
9. 远方区域药丸（在地图层里，按方位贴地图边缘）
10. **屏幕固定层**（不随缩放）：顶部筛选条、左下心情图例、左下比例尺、右下回位钮、**屏幕边缘远方箭头**

### 5.3 放大方案 B：图钉反向缩放

- 现在整层用 `graphicsLayer` 缩放（`WxMapCanvas.kt:888-897`），文字头像跟着变大。
- 改法：给图钉、地名、头像、「我」的标记各加一层 `graphicsLayer { scaleX = scaleY = 1/view.scale }`，抵消父层缩放——地图该放大还是放大，贴在地图上的小件保持正常大小。
- 命中半径同步改成**恒定屏幕像素**：现在 `reachPx = radiusPx * max(1, s) * margin`（`WxMapCanvas.kt:211`），放大时会变大；改成不随 s 变。
- 名字避让：只在缩放档位变化时重算（`derivedStateOf` 量化档位），避免每帧重算。

### 5.4 缩小自动隐藏（LOD）

- 档位阈值（先按这个调，真机看了再改）：
  - `s < 0.75`：隐藏所有地点名和头像，只留图钉点 + 片区名 + 主干道。
  - `0.75 ≤ s < 1.0`：只显示 L 级地点和公园/车站/商场的名字，头像折成「+N」。
  - `s ≥ 1.0`：全显示。
- 用 `derivedStateOf { wxMapLodLevel(view.scale) }` 驱动，不每帧重组。

### 5.5 头像环形排布 + 「+N」

- 1~3 人：围着图钉摆（半径约 17dp，集中在上半圈，避免压到下面的地名）。
- ≥4 人：只摆前 3 个 + 一个「+N」小气泡；点「+N」等同点这个地点（打开地点卡片看住客/在场的人）。
- 渲染、命中、标签避让三处共用同一份几何函数（现在的 `wxMapStackCenterDp` 换成新的环形版本），改一处必须同步三处。
- 相关测试：`WxMapUiTest` 里头像堆的两条断言改成环形版。

### 5.6 安全区

- 顶部筛选条、左下心情图例、左下比例尺都是屏幕固定件，占掉的高度/宽度要从"可摆放区域"里扣掉：
  - 地名避让、片区名避让、远方区域药丸钳位，都加一个顶部/底部障碍矩形。
  - 远方区域药丸中心至少在筛选条下缘以下（`wxMapFogPillCenterPx` 加上下界参数，`WxMapCanvas.kt:257`）。
- 这样默认视角下"临港区"不会再被「仅角色 7」那排按钮压住。

### 5.7 屏幕边缘远方箭头（游戏式指示）

**这一步是干嘛的**：远方区域还在地图上，但你放大或居中看别处时它在屏幕外；这时在屏幕边上放个箭头告诉你"那边还有个地方"，点一下镜头就过去。

- 在屏幕固定层里，对每个远方区域算屏幕坐标（`wxMapNormToPx`，`WxMapCanvas.kt:161`）。
- 在屏幕内（扣掉安全区）→ 正常显示地图上的药丸，不显示箭头。
- 在屏幕外 → 从屏幕中心朝该点方向射线，与安全区边框求交点，在交点画一个朝外的三角箭头 + 区域名小药丸。
- 同一条边多个箭头：按位置排序，保证药丸不重叠（最小间距 = 药丸宽 + 8dp）。
- 点箭头 → 视口动画居中到该远方区域（复用 `wxMapViewCenteredOn`，`WxMapCanvas.kt:119`）。
- 箭头是屏幕固定件，不随缩放变大。

### 5.8 地点卡片与比例尺

- 地点卡片（`WxMapCards.kt`）标题下加一行距离：现代"离我约 1.2 km · 步行 15 分钟"，古代"离我约 2 里 · 步行 1 刻钟"。
- 比例尺放左下角心情图例上方，一条线 + 刻度文字（"500 m" / "1 km" / "2 里"）。

---

## 6. 文件改动清单

| 文件 | 改什么 |
|---|---|
| `core/wechat/WechatMapModels.kt` | `WxMapData` 加 theme/scale/terrain；`WxPlace` 加 size；`WxDistrict`/`WxFogRegion` 加 direction；新增 `WxTerrain` |
| `core/wechat/map/WxMapPlaceTypes.kt` | 新增 `WxMapTheme`、`WxMapScale`、size 默认表、direction 归一化 |
| `core/wechat/map/WxMapGenerator.kt` | 替换提示词三段（§3）、解析新字段、增量 schema、fallbackMap |
| `core/wechat/map/WechatMapOps.kt` | `applyUpdate` 复制 size；districts 增量带 direction |
| `core/wechat/map/WxMapLayoutMath.kt` | 等比铺开、方位→角度、主干道曲线、地形/占地几何、距离换算 |
| `core/wechat/map/WxMapEngine.kt` | `WxMapLayout` 加 terrain/footprints；layout 改铺开/路网/雾团方位；常量调整 |
| `feature/wechat/WxTokens.kt` | 拆底图色板/语义色，新增 `wxMapBaseColors(theme, isDark)` |
| `feature/wechat/map/WxMapCanvas.kt` | 主题底图、地形、占地、路网绘制、反向缩放、LOD、环形头像、安全区、边缘箭头、比例尺 |
| `feature/wechat/map/WxMapCards.kt` | 地点卡片加距离行 |
| `feature/wechat/map/WechatMapPage.kt` | 透传 theme/scale；箭头点击的视口动画 |
| `_i18n/translations.tsv` / `_i18n/wechat.tsv` | 新词条（距离、单位、+N 等），四语言；跑 `python tools/i18n_consolidate.py` |
| `app/src/test/.../WxMapGeneratorTest.kt` 等 | 见 §8 |

---

## 7. 实施顺序与提交切分

> 每步都要能单独编译、单独过自己的测试再提交。工作区里地图文件现在有未提交改动，开工前先确认那些改动是谁的、先收口，别混在一起。

### 7.1 串行（默认，一个会话从头做到尾）

1. **契约提交**：模型字段 + 解析 + 提示词 + 生成器测试。只动 models/generator/ops/placeTypes + 对应测试。
2. **引擎提交**：铺开/路网/雾团方位/地形/占地/距离 + 引擎测试。只动 engine/layoutMath + 测试。
3. **底图提交**：主题色板 + 地形/占地/道路绘制 + 安全区钳位 + UI 测试。只动 tokens/canvas 的绘制部分。
4. **交互提交**：反向缩放 + LOD + 环形头像/+N + 边缘箭头 + 比例尺/距离 + i18n。
5. 每步结束在模拟器截图对照 §1 的验收标准；i18n 的 TSV 只由一个人写（并行会话时尤其注意）。

### 7.2 并发（可选，多 agent / 多会话）

**先说清楚三个串行瓶颈**，硬拆成四路同时改只会互相打架：

1. **契约必须先定**：字段名、解析、提示词必须一个人先做完并提交，否则引擎和画布各按各的理解写，最后对不上。
2. **`WxMapCanvas.kt` 是单文件**：底图绘制和交互逻辑都在里面，两个 agent 同时改合并必冲突。
3. **i18n 的 TSV 只能一个人写**：双方同时写会互相覆盖（本仓库实测过）。

**有效的并发是「1 先跑 → 3 并行 → 2 并行」**：

```
第 0 步（1 个 agent，必须先完成并提交）
  收口工作区脏改动 + 契约：模型字段 / 解析 / 提示词 / 增量协议
        │
        ├─ A 引擎（三路并行）
        │    WxMapLayoutMath.kt + WxMapEngine.kt + WxMapEngineTest.kt
        │
        ├─ B 色板与纯函数（三路并行）
        │    WxTokens.kt 拆色板 + 新文件放 LOD / 边缘箭头 / 距离的纯函数
        │    + 各自新建测试文件（别挤 WxMapUiTest.kt）
        │
        └─ C 画布底图绘制（三路并行）
             WxMapCanvas.kt 的“画”部分：主题纸面 / 地形 / 占地 / 道路 / 安全区钳位
             （不碰手势与交互逻辑）
        │
        ↓ A / B / C 合并后
        ├─ D 画布交互（两路并行）
        │    WxMapCanvas.kt 的“动”部分：反向缩放 / LOD 接线 / 环形头像 / 边缘箭头 / 比例尺
        │
        └─ E 卡片与页面（两路并行）
             WxMapCards.kt 距离行 + WechatMapPage.kt 透传 + i18n TSV（唯一写者）
```

**文件所有权表**（越界即冲突）：

| Agent | 只许改这些 | 不许碰 |
|---|---|---|
| 0 契约 | models / generator / ops / placeTypes + 生成器测试 | canvas、engine、tokens |
| A 引擎 | layoutMath / engine + 引擎测试 | canvas、tokens |
| B 色板纯函数 | tokens + 新建的纯函数文件 + 新测试文件 | canvas、engine |
| C 底图绘制 | canvas 的绘制函数（drawBaseMap 等） | canvas 的手势 / 交互函数 |
| D 画布交互 | canvas 的交互函数 | cards、page、TSV |
| E 卡片页面 | cards / page / TSV | canvas |

C 和 D 都动 canvas，但改的是不同函数，且 **C 先合并、D 再开工**，所以不冲突。不想冒这个险就把 C、D 合成一个 agent 串行做，少一路并发。

**让三路真正并发的关键技巧**：契约提交里要提前把「画布要用的空壳」定好——`WxMapLayout` 上的 `terrain` / `footprints` 数据类和字段先建出来（引擎那边先给空列表），`WxMapTheme` / `WxMapScale` 也先建。这样 C 不用等 A 把几何算完就能先写绘制代码，A 后面把数据填上即可。

**两种跑法**：

- **多开 Claude Code 会话 + 文件所有权**：本仓库实测有效的模式（契约先提交 → 按文件切分 → TSV 单一写者）。缺点是几个会话共用一个工作区，别人的半成品编译不过会卡住全量测试，只能跑 `--tests` 子集。
- **本会话 Agent 工具 + worktree 隔离**：每个 agent 一个独立 git worktree，互不干扰，最后按文件合并。更干净，但 worktree 是从已提交的 HEAD 分出去的，**工作区里那些未提交的地图改动不会带过去**——所以第 0 步必须先在主工作区把契约提交掉。

**并发注意事项**：

- 测试文件各用各的：A 用 `WxMapEngineTest.kt`，B 的新测试放新文件（`WxMapLodTest.kt`、`WxMapIndicatorTest.kt` 等），别都往 `WxMapUiTest.kt` 里挤。
- Gradle 别三个同时全量跑：各自只跑自己的 `--tests` 子集，全部合并后再跑一次全量。
- C 先合并、D 再开工；TSV 只有 E 写。

---

## 8. 测试清单

**新增**

- `WxMapGeneratorTest`：theme/scale/terrain/size/direction 解析与非法兜底；提示词含新段；规则编号无重复；myHomes 表述一致；full 模式不再输出重复的"【硬性规则】8."。
- `WxMapEngineTest`：
  - **16 点最坏情况推挤**（现在没有这个用例，必须补）：16 个合法坐标、两两距离卡在 0.06 附近，断言推开后 ≥ PLACE_GAP 且不越界。
  - 方位→锚点映射；顶部留白；同方位不撞车；direction 缺失时的兜底链。
  - 无 `KIND_LINK`/`KIND_ALLEY`；主干道 ≤2 条且连片区质心。
  - 等比铺开不改变相对方位（挑两个点的比值前后一致）。
  - 地形带不碰图钉；占地半径 ≤ 最近邻 × 0.42；距离换算四档。
- `WxMapUiTest`：
  - 环形头像几何（替换现有两条 stack 断言）。
  - 边缘箭头位置：屏幕内不显示、屏幕外落在安全区边框上、同边多箭头不重叠。
  - LOD 阈值；命中半径恒定屏幕像素；安全区钳位。

**修改**

- `every pin reaches the road network through main and link roads`（`WxMapEngineTest.kt:191`）→ 改成"主干道连片区质心、无 link/alley"。
- 现有雾团测试（`:324-370`）→ 改成按 direction 断言。
- `hit radius is defined in screen pixels not content pixels`（`WxMapUiTest.kt:217`）→ 改成恒定屏幕像素的新口径。

---

## 9. 风险与注意事项

- **16 点推挤可能不收敛**：现有推开循环 12 轮、每轮夹边距，间距调大后可能夹回去导致仍不达标。先补测试再定常量。
- **删路网会动现有测试**：是有意为之，按 §8 改断言，不要为了过测试把蜘蛛网加回来。
- **反向缩放 + 命中**：视觉恒定后命中半径也要恒定，`WxMapUiTest:217` 那条会红，按新口径改。
- **主题色板**：一期只做 2 套，别一次铺开 5 套；每套都要有夜间版，否则夜间微信下刺眼。
- **i18n**：新词条四语言同步，TSV 单一写者；`S.kt` 是生成文件不要手改。
- **视觉验收**：JVM 测试只能管几何/解析，好不好看必须模拟器截图看几轮。
- **并行会话**：按文件所有权切分，别两个人同时改 `WxMapCanvas.kt`；TSV 更不能双写。

---

## 10. 实施纪事（2026-12-25 实装完毕）

**提交**（`master`，按 §7.1 串行四步；每一步单独过自己的 `--tests` 子集）：

1. `4ebe89f` 契约：`WxMapData.theme/scale/terrain`、`WxPlace.size`、`WxDistrict`/`WxFogRegion.direction`、`WxTerrain`；
   `WxMapTheme` / `WxMapScale` / `WxMapPlaceSizes` / `WxMapDirection` 纯函数表；提示词三段替换；
   增量 `size`/`direction`；`fallbackMap`。
2. `b5045d2` 引擎：等比铺开 0.12..0.88、`MARGIN 0.04` / `PLACE_GAP 0.09`、删 link/alley、trunk 主干道、
   `fogAnchors` 按 direction、地形/占地几何、距离换算。
3. `51d5ea6` 底图：底图色板与语义色拆分、`wxMapBaseColors(theme, isDark)`、地形/占地/道路绘制、
   安全区障碍矩形（顶部筛选条 / 底部图例 / 比例尺）与雾团 `topInset` 钳位。
4. `cf5b0e9` 交互：反向缩放、LOD、环形头像 + 「+N」、屏幕边缘远方箭头、左下比例尺、地点卡距离行、四语言词条。

**测试**：全量 `:app:testDebugUnitTest` 2506 个用例通过；唯一红是既有 flaky
`CreationViewModelPersistenceTest`，单独重跑即绿（见 CLAUDE.md）。新增/扩的断言：16 点最坏推挤、
铺开保方位与距离比例、方位映射/同方位不撞车、地形避让与放不下跳过、占地最近邻封顶、距离四档、
LOD 阈值、边缘箭头（屏幕内不显示 / 同边不重叠）、命中半径恒定屏幕像素、环形头像与 「+N」、
安全区占位与雾团 `topInset`。

**用户验收**：模拟器过目，无明显问题（2026-12-25）。

### 实施时自行拍板 / 偏离设计的地方

| # | 事项 | 结论 |
|---|---|---|
| 1 | 海带深度放不下 `0.10~0.18` | 图钉等比铺开到 0.88 后，侧边可用深度只剩 `1 - 0.88 - 0.04 = 0.08`。实装取 `min(目标, 可用深度)`，**≥ 0.06 才画**、否则跳过该地貌——保留 §4.4 的 0.04 缓冲硬约束，牺牲一点带深 |
| 2 | 修仙 / 西幻色板 | `xianxia_scroll → ancient_ink`（明暗跟随微信）、`fantasy_parchment → ancient_ink 明版`；专属色板留 TODO（`wxMapBaseColors` 注释标明二期） |
| 3 | 主干道路名 | `name = ""`（不画路名），入画宽度 8.5dp > 主路 6.5dp；路名沿切线小字（§4.2 可选加分项）未做 |
| 4 | 命中半径 | 按 §5.3 改成恒定屏幕像素；内容空间里的触达圈 = 屏幕半径 × 手指余量 / scale，放大时反而变小 |
| 5 | 老档兼容 | `theme=""` / `scale=""` 渲染时归一成 `modern_warm` / `district`，**不写迁移、不 bump `mapSchema`**；terrain 空数组不画地貌 |
| 6 | 头像环几何 | 1~3 人：左上 150° / 正上 90° / 右上 30°，半径 17dp；≥4 人第 4 槽（右下 30°）放「+N」，点它等同点地点；渲染 / 命中 / 标签避让共用 `wxMapAvatarRingCenterDp` |
| 7 | 边缘箭头同边防重叠 | 沿边排序后按 110dp 最小间距推开、两端钳回安全区；药丸贴着边框往里放，向外只留箭头尖端 |
| 8 | 主题/地形要新图才可见 | 老图没有 theme/terrain，按默认渲染。本机模拟器无 API，theme/terrain 的**提示词与几何**由单测覆盖，**实际视觉效果**需用真实 API 重新规划一张新图后再看 |
| 9 | i18n 归属 | 5 条新词条（距离两档 + m/km/里）在实装期间被并行会话的提交顺手带上（词条已在 HEAD，无副作用）；本次四步提交里只有功能文件 |

---

## 附录 A. 给新会话的开工指令（可直接复制）

```text
你在 tellev（Android Kotlin + Jetpack Compose 微信模块）里实装「微信地图七期改造」。
设计文档：docs/WECHAT_MAP_V7_DESIGN.md（先完整读一遍，尤其 §0 已拍板决定）。
再读这些代码文件：
- app/src/main/java/app/tellev/core/wechat/WechatMapModels.kt
- app/src/main/java/app/tellev/core/wechat/map/WxMapPlaceTypes.kt
- app/src/main/java/app/tellev/core/wechat/map/WxMapGenerator.kt
- app/src/main/java/app/tellev/core/wechat/map/WechatMapOps.kt
- app/src/main/java/app/tellev/core/wechat/map/WxMapLayoutMath.kt
- app/src/main/java/app/tellev/core/wechat/map/WxMapEngine.kt
- app/src/main/java/app/tellev/feature/wechat/map/WxMapCanvas.kt
- app/src/main/java/app/tellev/feature/wechat/map/WxMapCards.kt
- app/src/main/java/app/tellev/feature/wechat/map/WechatMapPage.kt
- app/src/main/java/app/tellev/feature/wechat/WxTokens.kt
- app/src/test/java/app/tellev/core/wechat/map/ 与 app/src/test/java/app/tellev/feature/wechat/WxMapUiTest.kt

已拍板、不要再讨论：
1. 远方区域留在地图层（不钉屏幕）；屏幕外时在屏幕边缘显示箭头指方向，点击箭头视口居中过去。
2. 远方区域要少：0~3 个，可空数组；只收设定/剧情明确提到且远到本地地图放不下的区域。
3. 放大方案 B：地图层照常缩放，图钉/文字/头像/「我」用 graphicsLayer 反向缩放保持正常大小；命中半径改成恒定屏幕像素。
4. 缩小到阈值以下自动隐藏小地名和头像（LOD）：s<0.75 全隐藏，0.75≤s<1.0 只留 L 级地点名 + 头像折 +N，s≥1.0 全显示。
5. 主题先做 modern_warm、ancient_ink 各明/暗两套；其余主题映射到最接近的；心情色/图钉类别色不随主题变。
6. 温度不动，不搞特殊。

实施方式二选一（见设计文档 §7）：
- 串行（默认）：按 §7.1 四步走，每步单独提交、单独过自己的测试。
- 并发（本会话能派子 agent / 多会话时）：按 §7.2 切分——第 0 步契约必须单 agent 先提交；
  然后 A 引擎 / B 色板纯函数 / C 底图绘制 三路并行；合并后 D 画布交互 / E 卡片页面 两路并行。
  文件所有权严格按 §7.2 的表；i18n TSV 只由 E 写；测试文件各用各的，别挤 WxMapUiTest.kt；
  Gradle 各跑自己的 --tests 子集，合并后再跑全量。C 先合并、D 再开工。

第 1 步（契约）：WxMapData 加 theme/scale/terrain，WxPlace 加 size，WxDistrict/WxFogRegion 加 direction，
新增 WxTerrain；WxMapGenerator 解析新字段 + 替换提示词（修掉规则编号重复、myHomes 表述冲突、
全量模式“可重划远方区域”与“沿用”的冲突）；增量 add/update 支持 size、districts 支持 direction；
fallbackMap 补 theme/scale/size。补 WxMapGeneratorTest。
第 2 步（引擎）：等比自适应铺开到 0.12..0.88；MARGIN→0.04、PLACE_GAP→0.09（先补 16 点最坏情况测试）；
删 KIND_LINK 和 KIND_ALLEY，新增 1~2 条连片区质心的 trunk 主干道；fogAnchors 改成按 direction
打射线到地图边缘（direction 缺失时从 description 正则提取，再按空闲方位补）；新增地形几何
（sea/river/mountain/forest，避让图钉）与占地几何（size+type→半径，上限=最近邻×0.42）；
距离换算（scale→米/单位，古代用里/刻钟）。补 WxMapEngineTest。
第 3 步（底图）：拆 WxMapColors 为“底图色板（随主题）”和“语义色（固定）”，新增 wxMapBaseColors(theme, isDark)；
WxMapCanvas 按主题画纸面/地形/片区块/占地/道路；安全区：顶部筛选条、左下图例、比例尺占位
从可摆放区域扣掉（地名避让、片区名避让、远方药丸钳位都要加障碍矩形）。
第 4 步（交互）：反向缩放 + LOD + 头像环形排布（≤3 人环形，≥4 折 +N，点 +N 等同点地点）+
屏幕边缘远方箭头（屏幕固定层、安全区边框、同边不重叠、点击居中）+ 左下比例尺 +
地点卡片距离行；新增词条走 _i18n/translations.tsv 四语言，跑 python tools/i18n_consolidate.py。
最后：跑 ./gradlew :app:testDebugUnitTest --tests 相关用例，模拟器截图对照设计文档 §1 验收标准。

注意事项：
- 工作区里地图文件有未提交改动，先确认归属，不要把别人的半成品混进自己的提交。
- 不要为了过测试把蜘蛛网路加回来；删路网是有意的，按新口径改断言。
- S.kt 是生成文件不要手改；i18n TSV 只由一个人写。
- 不写迁移回落：老档缺字段直接用默认值，不崩即可。
```
