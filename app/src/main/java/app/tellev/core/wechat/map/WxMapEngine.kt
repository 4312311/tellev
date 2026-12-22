package app.tellev.core.wechat.map

import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxMapIssue
import app.tellev.core.wechat.WxMapValidation
import app.tellev.core.wechat.WxPlace
import kotlin.random.Random

/**
 * 地图引擎（设计纪要 §14 / §18.4）：纯函数，数据进几何出。
 * [validate] 只挑错不改数据；[layout] 输出校验 + 兜底修正后的最终画布几何。
 * M3（UI）只依赖此接口对着 [WxMapEngineStub] 开发；M1 填 [WxMapEngineReal]。
 * 只计本地地点（region 为空的）；远方地点进雾团，不参与坐标布局。
 */
interface WxMapEngine {
    fun validate(map: WxMapData): WxMapValidation
    fun layout(map: WxMapData): WxMapLayout
}

/** [WxMapEngine.layout] 的产物；不入存档，仅供绘制。 */
data class WxMapLayout(
    /** 修正后的最终图钉坐标（本地地点全部在内）。 */
    val places: List<WxPlacedPin>,
    val roads: List<WxRoadPath>,
    /** 河带；null = 没有合法候选，不画河。 */
    val river: WxRiverPath?,
    val parks: List<WxParkShape>,
    /** 片区色块（只画 AI 给了名字的）。 */
    val districts: List<WxDistrictShape>,
    /** 雾团锚点：围绕「我」的位置分布在画布边缘，一远方区域一个。 */
    val fogAnchors: List<WxFogAnchor>,
    /** 有坐标被局部兜底修正过。 */
    val corrected: Boolean,
    /** 整图兜底（AI 坐标全部放弃）。 */
    val wholeFallback: Boolean,
)

/** 一个图钉的最终位置（归一化 0..1）。 */
data class WxPlacedPin(
    val placeId: String,
    val x: Float,
    val y: Float,
    val road: String,
)

/** 一条道路。[kind] ∈ main（同名成路）| link（连通补路）| alley（支路加密）。 */
data class WxRoadPath(
    val name: String,
    val points: List<WxPoint>,
    val kind: String,
)

/** 河带：中心线 + 归一化宽度。 */
data class WxRiverPath(
    val points: List<WxPoint>,
    val width: Float,
)

/** 一块绿地。 */
data class WxParkShape(
    val center: WxPoint,
    val radius: Float,
    val outline: List<WxPoint>,
)

/** 一个片区的展示多边形。 */
data class WxDistrictShape(
    val name: String,
    val polygon: List<WxPoint>,
)

/** 一个雾团的画布锚点（区域名对应 [app.tellev.core.wechat.WxFogRegion.name]）。 */
data class WxFogAnchor(
    val region: String,
    val cx: Float,
    val cy: Float,
)

/** 归一化画布坐标点。 */
data class WxPoint(val x: Float, val y: Float)

/** §14 的可调常量（画布归一化空间的比例）。 */
object WxMapRules {
    /** 重叠阈值：两点距 < 5% 画布即视为重叠。 */
    const val OVERLAP = 0.05f
    /** 本地地点上限（超过整图兜底）。 */
    const val MAX_LOCAL_PLACES = 16
    /** 非法坐标比例超过 1/3 → 整图兜底。 */
    const val ILLEGAL_RATIO = 1f / 3f
    /** 地点禁区半径。 */
    const val PLACE_BUFFER = 0.06f
    /** 道路禁区半径。 */
    const val ROAD_BUFFER = 0.03f
    /** 河离任意地点的最小距。 */
    const val RIVER_PLACE_BUFFER = 0.08f
    /** 支路加密：Delaunay 边长上限（画布比例）。 */
    const val ALLEY_MAX_EDGE = 0.20f
    /** 支路加密：短边抽取比例（约 1/5）。 */
    const val ALLEY_PICK_RATIO = 0.2f
    /** 避让网格边数。 */
    const val GRID = 12
    /** 画布边距。 */
    const val MARGIN = 0.02f
    /** 同名主路两端外延比例。 */
    const val ROAD_EXTEND = 0.08f
}

/** 地图 id → 随机种子（同图稳定；要素序号再加成）。 */
internal fun wxMapSeed(mapId: String, feature: Int): Int = mapId.hashCode() * 31 + feature

/**
 * 桩实现（契约阶段）：validate 永远无错；layout 原样输出有坐标的地点、无道路无环境。
 * 只为让 UI 先跑起来——M1 整文件重写 [WxMapEngineReal]。
 */
class WxMapEngineStub : WxMapEngine {
    override fun validate(map: WxMapData): WxMapValidation = WxMapValidation()

    override fun layout(map: WxMapData): WxMapLayout = WxMapLayout(
        places = map.places.filter { it.region.isEmpty() && it.x >= 0f && it.y >= 0f }
            .map { WxPlacedPin(it.id, it.x, it.y, it.road) },
        roads = emptyList(),
        river = null,
        parks = emptyList(),
        districts = emptyList(),
        fogAnchors = map.fogRegions.mapIndexed { i, fog ->
            // 桩：雾团沿上边缘排开。
            WxFogAnchor(fog.name, cx = 0.12f + 0.2f * i, cy = 0.06f)
        },
        corrected = false,
        wholeFallback = false,
    )
}

/** 真实现（M1 整文件重写）：同名成路 / Kruskal MST / Delaunay 抽边 / 避让 / 确定性种子。 */
class WxMapEngineReal : WxMapEngine {
    override fun validate(map: WxMapData): WxMapValidation {
        // M1: 逐地点检查 missingCoord / outOfBounds / overlap / tooMany / badRegion / badRoad，
        // 填 [WxMapIssue]，非法比例 > ILLEGAL_RATIO 或地点 > MAX_LOCAL_PLACES 时 severe = true。
        return WxMapValidation()
    }

    override fun layout(map: WxMapData): WxMapLayout {
        // M1: ① 局部兜底（越界夹边 / 重叠推开 / 缺坐标补位）或整图兜底；
        //     ② 同名成路（Catmull-Rom 过点 + 两端外延 ROAD_EXTEND）；
        //     ③ 连通补路（Kruskal MST）；④ 支路加密（Delaunay 短边抽 ALLEY_PICK_RATIO）；
        //     ⑤ 禁区网格上放河 / 公园 / 片区；⑥ 雾团锚点围绕「我」分布。
        // 全部随机从 Random(wxMapSeed(map.id, 序号)) 取，同图稳定。
        return WxMapEngineStub().layout(map)
    }
}
