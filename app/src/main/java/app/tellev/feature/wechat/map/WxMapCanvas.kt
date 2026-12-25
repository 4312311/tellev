package app.tellev.feature.wechat.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Text
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tellev.R
import app.tellev.core.wechat.WechatData
import app.tellev.core.wechat.WechatGreetingOps
import app.tellev.core.wechat.WechatRoutine
import app.tellev.core.wechat.WX_GENDER_FEMALE
import app.tellev.core.wechat.WX_GENDER_MALE
import app.tellev.core.wechat.WxContact
import app.tellev.core.wechat.WxMapData
import app.tellev.core.wechat.WxNearbyPerson
import app.tellev.core.wechat.WxPlace
import app.tellev.core.wechat.map.WxDistrictShape
import app.tellev.core.wechat.map.WxFootprint
import app.tellev.core.wechat.map.WxMapPlaceTypes
import app.tellev.core.wechat.map.WxMapLayout
import app.tellev.core.wechat.map.WxPlacedPin
import app.tellev.core.wechat.map.WxPoint
import app.tellev.feature.wechat.WxAvatar
import app.tellev.feature.wechat.WxIcon
import app.tellev.feature.wechat.WxIconData
import app.tellev.feature.wechat.WxIcContacts
import app.tellev.feature.wechat.WxIcNearby
import app.tellev.feature.wechat.WxMeAvatar
import app.tellev.feature.wechat.WxMapBaseColors
import app.tellev.feature.wechat.WxMapColors
import app.tellev.feature.wechat.Wx
import app.tellev.feature.wechat.wxMapBaseColorsFor
import app.tellev.feature.wechat.wxMapColors
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

// ----------------------------------------------------------------------
// 纯函数：视口 / 命中 / 人形模型（JVM 可测，设计纪要 §17.1）
// ----------------------------------------------------------------------

/** 画布视口：缩放 + 平移（transformOrigin 固定左上，数学才好逆推）。 */
internal data class WxMapViewState(
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

/** 捏合缩放的上下限（设计纪要任务包：0.6 ~ 3.0）与首次进入时的默认比例（地图画大一点）。 */
internal const val WX_MAP_MIN_SCALE = 0.6f
internal const val WX_MAP_MAX_SCALE = 3.0f
internal const val WX_MAP_DEFAULT_SCALE = 1.12f

internal fun wxMapClampScale(scale: Float, min: Float = WX_MAP_MIN_SCALE, max: Float = WX_MAP_MAX_SCALE): Float =
    scale.coerceIn(min, max)

/**
 * 以画布上的某点（归一化坐标）为中心、按 [scale] 缩放后的视口；「回到我的位置」与首次进入共用。
 * scale ≥ 1 时把内容边缘钳住（不许露出画布外的空白）；scale < 1 时整张图居中。
 */
internal fun wxMapViewCenteredOn(
    nx: Float,
    ny: Float,
    width: Float,
    height: Float,
    scale: Float = WX_MAP_DEFAULT_SCALE,
): WxMapViewState {
    val s = wxMapClampScale(scale)
    if (width <= 0f || height <= 0f) return WxMapViewState(scale = s)
    val x = nx.coerceIn(0f, 1f)
    val y = ny.coerceIn(0f, 1f)
    val offsetX = (width / 2f - x * width * s).let { if (s >= 1f) it.coerceIn(width * (1f - s), 0f) else (width - width * s) / 2f }
    val offsetY = (height / 2f - y * height * s).let { if (s >= 1f) it.coerceIn(height * (1f - s), 0f) else (height - height * s) / 2f }
    return WxMapViewState(scale = s, offsetX = offsetX, offsetY = offsetY)
}

/**
 * 一次手势（缩放 + 拖动）落到视口上：以手势质心为锚点——先算质心下的内容点，
 * 换新缩放后把该内容点拉回质心，再叠加拖动量。缩放被 clamp。
 */
internal fun wxMapApplyGesture(
    state: WxMapViewState,
    centroidX: Float,
    centroidY: Float,
    gestureZoom: Float,
    panX: Float,
    panY: Float,
    min: Float = WX_MAP_MIN_SCALE,
    max: Float = WX_MAP_MAX_SCALE,
): WxMapViewState {
    val newScale = wxMapClampScale(state.scale * gestureZoom, min, max)
    val safeOld = if (state.scale <= 0f) 1f else state.scale
    val anchorX = (centroidX - state.offsetX) / safeOld
    val anchorY = (centroidY - state.offsetY) / safeOld
    return WxMapViewState(
        scale = newScale,
        offsetX = centroidX - newScale * anchorX + panX,
        offsetY = centroidY - newScale * anchorY + panY,
    )
}

/** 归一化画布坐标（0..1）→ 视口像素。 */
internal fun wxMapNormToPx(nx: Float, ny: Float, width: Float, height: Float, view: WxMapViewState): Offset =
    Offset(nx * width * view.scale + view.offsetX, ny * height * view.scale + view.offsetY)

/** 视口像素 → 归一化画布坐标（[wxMapNormToPx] 的逆）。 */
internal fun wxMapPxToNorm(x: Float, y: Float, width: Float, height: Float, view: WxMapViewState): Offset {
    val s = if (view.scale <= 0f) 1f else view.scale
    val w = if (width <= 0f) 1f else width
    val h = if (height <= 0f) 1f else height
    return Offset((x - view.offsetX) / s / w, (y - view.offsetY) / s / h)
}

/** 一个可点击目标：key 是 hit kind + id 的组合，content 坐标是内容层像素（未乘视口变换）。 */
internal data class WxMapHitTarget(
    val key: String,
    val contentX: Float,
    val contentY: Float,
    /** 命中半径（视口像素，不随缩放变小）。 */
    val radiusPx: Float,
)

/** 触达半径的手指余量系数（2026-12-25 五期：1.4 → 1.15，「我」的命中圈不再盖住整圈扩散波）。 */
internal const val WX_MAP_HIT_MARGIN = 1.15f

/**
 * 命中检测：视口坐标转回内容坐标后，触达半径内的候选里按**归一化距离**（d / radiusPx）取最近者。
 * 建筑与人物同等权限（2026-12-25 五期）：各自图标大小归一化后比距离，不再「人物恒优先」——
 * 否则挨着的建筑点不中；分数并列时 person / me 优先。雾团只有在没有任何其它候选时才被选中。
 * [WxMapHitTarget.radiusPx] 定义在视口像素；放大时目标本身在屏幕上也跟着变大，所以触达半径
 * 取 max(半径, 半径×缩放) 再乘 [WX_MAP_HIT_MARGIN] 手指余量。
 */
internal fun wxMapPickTarget(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    view: WxMapViewState,
    targets: List<WxMapHitTarget>,
): WxMapHitTarget? {
    val norm = wxMapPxToNorm(x, y, width, height, view)
    val cx = norm.x * width
    val cy = norm.y * height
    val s = if (view.scale <= 0f) 1f else view.scale
    var bestPlace: WxMapHitTarget? = null
    var bestPlaceScore = Float.MAX_VALUE
    var bestPerson: WxMapHitTarget? = null
    var bestPersonScore = Float.MAX_VALUE
    var fog: WxMapHitTarget? = null
    for (t in targets) {
        val d = hypot(cx - t.contentX, cy - t.contentY)
        // 视口触达半径（px）：至少原半径，放大跟着放大，再加手指余量；换回内容空间比较。
        val reachPx = t.radiusPx * kotlin.math.max(1f, s) * WX_MAP_HIT_MARGIN
        if (d > reachPx / s) continue
        when (wxMapHitKind(t.key)) {
            "fog" -> if (fog == null) fog = t
            "person", "me" -> {
                val score = d / t.radiusPx
                if (score < bestPersonScore) {
                    bestPersonScore = score
                    bestPerson = t
                }
            }
            else -> {
                val score = d / t.radiusPx
                if (score < bestPlaceScore) {
                    bestPlaceScore = score
                    bestPlace = t
                }
            }
        }
    }
    if (bestPerson == null && bestPlace == null) return fog
    // 分数几乎并列（±1e-4）时 person / me 优先。
    return if (bestPerson != null && bestPersonScore <= bestPlaceScore + 1e-4f) bestPerson else bestPlace
}

/** hit key 的拼装与拆解：`place:<id>` / `fog:<region>` / `person:<key>`。 */
internal fun wxMapHitKey(kind: String, id: String): String = "$kind:$id"

internal fun wxMapHitKind(key: String): String = key.substringBefore(':', "")
internal fun wxMapHitId(key: String): String = key.substringAfter(':', "")

/** 人物 key 的拼装（联系人 / 附近的人上图的 key 口径），渲染、命中、动画与页面共用。 */
internal fun wxMapNearbyPersonKey(id: String): String = wxMapHitKey("nearby", id)

/** 心情变化光环时长（ms）：页面清动画 key 与头像动画共用一个值。 */
internal const val WX_MAP_MOOD_WAVE_MS = 2400

/** 命中半径（dp）。人物头像堆最小、雾团最大。 */
internal val WX_MAP_HIT_PLACE = 26.dp
internal val WX_MAP_HIT_PERSON = 18.dp
internal val WX_MAP_HIT_FOG = 30.dp

/**
 * 雾团药丸中心在画布对应轴上的钳位：锚点贴边时整颗药丸仍完整落在画布内
 * （中心最多挪半个药丸长）。[topInsetPx] = 顶部筛选条高度（安全区，V7 §5.6：
 * 药丸中心至少在筛选条下缘以下）。渲染与命中检测共用这一份计算。
 */
internal fun wxMapFogPillCenterPx(
    anchorPx: Float,
    canvasLen: Float,
    pillLen: Float,
    topInsetPx: Float = 0f,
): Float {
    if (pillLen <= 0f || canvasLen <= 0f) return anchorPx
    val half = pillLen / 2f
    if (half >= canvasLen / 2f) return canvasLen / 2f
    val lo = half + topInsetPx
    val hi = canvasLen - half
    if (lo > hi) return canvasLen / 2f
    return anchorPx.coerceIn(lo, hi)
}

// ----------------------------------------------------------------------
// 安全区（V7 §5.6）：屏幕固定件占掉的可摆放区域（dp）
// ----------------------------------------------------------------------

/** 顶部筛选条高度（dp，chips 行 + 内边距）。 */
internal const val WX_MAP_TOP_BAR_DP = 46f
/** 左下图例 + 比例尺占掉的高度（dp）。 */
internal const val WX_MAP_BOTTOM_SAFE_DP = 76f

/** 屏幕固定件占位（dp 绝对坐标）：顶部一条、底部一条（图例 + 比例尺 + 回位钮）。 */
internal fun wxMapSafeAreaObstacles(widthPx: Float, heightPx: Float, pxPerDp: Float): List<WxMapLabelRect> {
    if (widthPx <= 0f || heightPx <= 0f || pxPerDp <= 0f) return emptyList()
    val wDp = widthPx / pxPerDp
    val hDp = heightPx / pxPerDp
    return listOf(
        WxMapLabelRect(0f, 0f, wDp, WX_MAP_TOP_BAR_DP),
        WxMapLabelRect(0f, hDp - WX_MAP_BOTTOM_SAFE_DP, wDp, hDp),
    )
}

// ----------------------------------------------------------------------
// 地点标签避让（纯函数：图钉几何 → 每个标签的中心偏移，JVM 可测）
// ----------------------------------------------------------------------

/** 图钉圆章半径 / 浮字与圆章间隙 / 名字浮字估算高度（9sp 字，无底）。 */
internal const val WX_MAP_PIN_RADIUS_DP = 12f
private const val WX_MAP_LABEL_GAP_DP = 2f
internal const val WX_MAP_LABEL_HEIGHT_DP = 16f

/** 默认标签中心相对图钉中心的偏移（dp）：正下方，圆章下缘 + 间隙 + 半个标签高。 */
internal val WX_MAP_LABEL_DEFAULT_CENTER: Offset =
    Offset(0f, WX_MAP_PIN_RADIUS_DP + WX_MAP_LABEL_GAP_DP + WX_MAP_LABEL_HEIGHT_DP / 2f)

/** 名字浮字估算宽度（dp）：每个全角字 9dp（半角约 0.6 字宽），无底药丸的内边距。 */
internal fun wxMapLabelWidthDp(text: String): Float {
    var units = 0f
    for (ch in text) units += if (ch.code <= 0x7F) 0.6f else 1f
    return 9f * units
}

/** dp 空间矩形（避让用，闭区间语义按开区间算重叠）。 */
internal data class WxMapLabelRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun overlapArea(other: WxMapLabelRect): Float {
        val w = minOf(right, other.right) - maxOf(left, other.left)
        val h = minOf(bottom, other.bottom) - maxOf(top, other.top)
        return if (w > 0f && h > 0f) w * h else 0f
    }
}

/**
 * 地点标签避让：给每个图钉挑一个标签中心偏移（dp，相对图钉锚点），让标签尽量
 * 不压别的图钉圆章、不压已放好的标签、也不被推出画布。候选按「下 → 上 → 右 → 左 →
 * 四个斜角」依次试，取重叠面积最小的（全零直接采用）。画布尺寸未知时退回默认位。
 */
internal fun wxMapPlaceLabelOffsets(
    places: List<WxPlacedPin>,
    labelOf: (String) -> String,
    widthPx: Float,
    heightPx: Float,
    pxPerDp: Float,
    /** 额外的不可压占位（dp 绝对坐标；「我」的头像 + 名牌、顶部筛选条等）。 */
    extraObstacles: List<WxMapLabelRect> = emptyList(),
): Map<String, Offset> {
    val out = LinkedHashMap<String, Offset>()
    if (places.isEmpty()) return out
    if (widthPx <= 0f || heightPx <= 0f || pxPerDp <= 0f) {
        for (p in places) out[p.placeName] = WX_MAP_LABEL_DEFAULT_CENTER
        return out
    }
    val wDp = widthPx / pxPerDp
    val hDp = heightPx / pxPerDp
    val canvasRect = WxMapLabelRect(0f, 0f, wDp, hDp)
    val anchors = places.map { Offset(it.x * wDp, it.y * hDp) }
    val obstacles = ArrayList<WxMapLabelRect>(places.size * 2 + extraObstacles.size)
    obstacles += extraObstacles
    // 图钉圆章占位：任何标签都不该盖住图钉。
    for (a in anchors) {
        obstacles += WxMapLabelRect(
            a.x - WX_MAP_PIN_RADIUS_DP,
            a.y - WX_MAP_PIN_RADIUS_DP,
            a.x + WX_MAP_PIN_RADIUS_DP,
            a.y + WX_MAP_PIN_RADIUS_DP,
        )
    }
    for ((i, pin) in places.withIndex()) {
        val label = labelOf(pin.placeName)
        val halfW = wxMapLabelWidthDp(label) / 2f
        val halfH = WX_MAP_LABEL_HEIGHT_DP / 2f
        val rx = WX_MAP_PIN_RADIUS_DP + WX_MAP_LABEL_GAP_DP + halfW
        val dy = WX_MAP_PIN_RADIUS_DP + WX_MAP_LABEL_GAP_DP + halfH
        val a = anchors[i]
        val candidates = listOf(
            WX_MAP_LABEL_DEFAULT_CENTER,
            Offset(0f, -dy),
            Offset(rx, 0f),
            Offset(-rx, 0f),
            Offset(rx * 0.72f, dy * 0.72f),
            Offset(-rx * 0.72f, dy * 0.72f),
            Offset(rx * 0.72f, -dy * 0.72f),
            Offset(-rx * 0.72f, -dy * 0.72f),
        )
        var best = WX_MAP_LABEL_DEFAULT_CENTER
        var bestScore = Float.MAX_VALUE
        for (c in candidates) {
            val cx = a.x + c.x
            val cy = a.y + c.y
            val rect = WxMapLabelRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            var score = 0f
            for (o in obstacles) score += rect.overlapArea(o)
            // 超出画布的标签部分也算代价，避免被推到看不见的地方。
            val inside = rect.overlapArea(canvasRect)
            val total = (rect.right - rect.left) * (rect.bottom - rect.top)
            score += total - inside
            if (score < bestScore - 1e-4f) {
                bestScore = score
                best = c
            }
            if (bestScore <= 1e-4f) break
        }
        out[pin.placeName] = best
        val cx = a.x + best.x
        val cy = a.y + best.y
        obstacles += WxMapLabelRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    }
    return out
}

/**
 * 片区名避让：片区名默认在片区多边形质心，但质心常被图钉 / 地点标签占住。
 * 在质心周围按「下→上→右→左→四斜角」由近到远试候选点，取与图钉圆章、地点标签、
 * 已放好的片区名重叠最少且不出画布的位置。返回 片区名 → 标签中心（dp，绝对坐标）。
 */
internal fun wxMapDistrictLabelCenters(
    districts: List<WxDistrictShape>,
    places: List<WxPlacedPin>,
    placeLabelOf: (String) -> String,
    placeOffsets: Map<String, Offset>,
    widthPx: Float,
    heightPx: Float,
    pxPerDp: Float,
    /** 额外的不可压占位（屏幕固定件的安全区，V7 §5.6）。 */
    extraObstacles: List<WxMapLabelRect> = emptyList(),
): Map<String, Offset> {
    val out = LinkedHashMap<String, Offset>()
    if (districts.isEmpty()) return out
    val wDp = if (pxPerDp > 0f) widthPx / pxPerDp else 0f
    val hDp = if (pxPerDp > 0f) heightPx / pxPerDp else 0f
    if (wDp <= 0f || hDp <= 0f) {
        for (d in districts) {
            val c = wxMapPolygonCentroid(d.polygon)
            out[d.name] = Offset(c.x * wDp, c.y * hDp)
        }
        return out
    }
    val anchors = places.map { Offset(it.x * wDp, it.y * hDp) }
    val obstacles = ArrayList<WxMapLabelRect>(extraObstacles)
    for (a in anchors) {
        obstacles += WxMapLabelRect(
            a.x - WX_MAP_PIN_RADIUS_DP,
            a.y - WX_MAP_PIN_RADIUS_DP,
            a.x + WX_MAP_PIN_RADIUS_DP,
            a.y + WX_MAP_PIN_RADIUS_DP,
        )
    }
    for ((i, pin) in places.withIndex()) {
        val off = placeOffsets[pin.placeName] ?: WX_MAP_LABEL_DEFAULT_CENTER
        val cx = anchors[i].x + off.x
        val cy = anchors[i].y + off.y
        val halfW = wxMapLabelWidthDp(placeLabelOf(pin.placeName)) / 2f
        val halfH = WX_MAP_LABEL_HEIGHT_DP / 2f
        obstacles += WxMapLabelRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    }
    val canvasRect = WxMapLabelRect(0f, 0f, wDp, hDp)
    val dirs = listOf(
        Offset(0f, 1f), Offset(0f, -1f), Offset(1f, 0f), Offset(-1f, 0f),
        Offset(0.7f, 0.7f), Offset(-0.7f, 0.7f), Offset(0.7f, -0.7f), Offset(-0.7f, -0.7f),
    )
    for (d in districts) {
        val centroid = wxMapPolygonCentroid(d.polygon)
        val base = Offset(centroid.x * wDp, centroid.y * hDp)
        val halfW = wxMapLabelWidthDp(d.name) / 2f
        val halfH = WX_MAP_LABEL_HEIGHT_DP / 2f
        val candidates = ArrayList<Offset>()
        candidates += base
        for (r in floatArrayOf(14f, 28f, 44f, 64f)) {
            for (dir in dirs) candidates += Offset(base.x + dir.x * r, base.y + dir.y * r)
        }
        var best = base
        var bestScore = Float.MAX_VALUE
        for (c in candidates) {
            val rect = WxMapLabelRect(c.x - halfW, c.y - halfH, c.x + halfW, c.y + halfH)
            var score = 0f
            for (o in obstacles) score += rect.overlapArea(o)
            val total = (rect.right - rect.left) * (rect.bottom - rect.top)
            score += total - rect.overlapArea(canvasRect)
            if (score < bestScore - 1e-4f) {
                bestScore = score
                best = c
            }
            if (bestScore <= 1e-4f) break
        }
        out[d.name] = best
        obstacles += WxMapLabelRect(best.x - halfW, best.y - halfH, best.x + halfW, best.y + halfH)
    }
    return out
}

// ----------------------------------------------------------------------
// 地图上的人（联系人 + 附近的人统一成一个形状，供图钉堆 / 卡片 / 偶遇共用）
// ----------------------------------------------------------------------

/**
 * 地图上的一个人。[key] 同时是命中 key：`contact:<id>` / `nearby:<id>`；
 * [placeName] 非空 = 在本地主城该地点；否则 [region] 非空 = 在远方雾团；两者都空 = 不上图。
 */
internal data class WxMapPerson(
    val key: String,
    /** 正式联系人的 id；附近的人未转正为 null。 */
    val contactId: String?,
    val nearbyId: String?,
    val name: String,
    val avatarFile: File?,
    /** 心情档次（愉悦 / 平静 / 低落 / 烦躁 / 戒备）；null = 没有心情数据。 */
    val mood: String?,
    val statusText: String,
    val placeName: String,
    val region: String,
    /** 正式好友实线描边；未互动附近的人虚线。 */
    val friend: Boolean,
    /** 一句话档案（联系人 relation / 附近的人 identity+bio）。 */
    val profile: String,
    /** 最近小动态（附近的人）。 */
    val recentNotes: List<String>,
    /** 性别（男 / 女 / 空 = 未知）。 */
    val gender: String = "",
    val identity: String = "",
    val appearance: String = "",
    val figure: String = "",
    val personality: String = "",
    val speechStyle: String = "",
    val relations: String = "",
    /** 与「我」的关系（明面字段）。 */
    val relationToMe: String = "",
    val bio: String = "",
    /** 人群深浅（none / gray / dark；联系人取其关联的附近档案）。 */
    val shade: String = "",
    /** 心情动画的命中 key（`nearby:<id>`）：联系人没有自己的心情层，跟关联的附近档案对齐；空 = 用 [key]。 */
    val moodAnimKey: String = "",
)

/**
 * 把存档里的联系人 + 附近的人解析成地图上的人：联系人经 [WechatRoutine.effectivePlace]
 * 解析（剧情 / 微信标签新鲜用标签，过期或没有回落作息表）；附近的人直读字段
 * （placeName 非空用 placeName，否则 region）。
 */
internal fun wxMapResolvePeople(
    data: WechatData,
    root: File,
): List<WxMapPerson> = buildList {
    for (c in data.contacts) {
        val resolved = WechatRoutine.effectivePlace(data, c, data.nowMillis)
        val placeName = resolved?.first.orEmpty()
        val region = if (placeName.isEmpty()) resolved?.second.orEmpty().trim() else ""
        if (placeName.isEmpty() && region.isEmpty()) continue
        val linked = WechatGreetingOps.linkedNearbyPerson(data, c)
        val linkedProfile = linked?.profile
        add(
            WxMapPerson(
                key = "contact:${c.id}",
                contactId = c.id,
                nearbyId = null,
                name = c.displayName(),
                avatarFile = wxMapAvatarFile(c.avatarPath, c.characterId, root),
                // 转正联系人的心情存在关联的附近档案上（懒刷新统一维护）。
                mood = linked?.mood?.mood?.takeIf { it.isNotBlank() },
                statusText = "",
                placeName = placeName,
                region = region,
                friend = true,
                profile = WechatGreetingOps.contactRelationText(data, c),
                recentNotes = emptyList(),
                gender = when (c.gender) {
                    WX_GENDER_MALE -> "男"
                    WX_GENDER_FEMALE -> "女"
                    else -> ""
                },
                identity = linkedProfile?.identity.orEmpty(),
                appearance = linkedProfile?.appearance.orEmpty(),
                figure = linkedProfile?.figure.orEmpty(),
                personality = linkedProfile?.personality.orEmpty(),
                speechStyle = linkedProfile?.speechStyle.orEmpty(),
                relations = linkedProfile?.relations.orEmpty(),
                relationToMe = WechatGreetingOps.contactRelationText(data, c),
                bio = WechatGreetingOps.contactPersonaText(data, c),
                shade = linked?.shade.orEmpty(),
                moodAnimKey = linked?.let { wxMapNearbyPersonKey(it.id) }.orEmpty(),
            ),
        )
    }
    for (p in data.nearbyPeople) {
        // 已转正且联系人还在档：统一只画联系人那条（同一人不再重复出现两个头像）。
        if (p.promotedContactId != null && data.contact(p.promotedContactId) != null) continue
        // V4 §2.3：心情档过期且有作息表 → 位置与状态文案一起按作息回落（UI 呈现层，
        // 提示词组装仍直读存档值）。
        val effective = WechatRoutine.effectiveNearby(data, p, data.nowMillis)
        val placeName = (effective?.first ?: p.placeName).trim()
        val region = if (placeName.isEmpty()) p.region.trim() else ""
        if (placeName.isEmpty() && region.isEmpty()) continue
        add(
            WxMapPerson(
                key = wxMapNearbyPersonKey(p.id),
                contactId = p.promotedContactId,
                nearbyId = p.id,
                name = p.name,
                avatarFile = p.avatarPath?.takeIf { it.isNotBlank() }
                    ?.let { File(root, it).takeIf { f -> f.isFile } },
                mood = p.mood?.mood?.takeIf { it.isNotBlank() },
                statusText = effective?.second ?: p.statusText,
                placeName = placeName,
                region = region,
                friend = p.interacted || p.promotedContactId != null,
                profile = p.profile.identity,
                recentNotes = p.recentNotes,
                gender = p.gender,
                identity = p.profile.identity,
                appearance = p.profile.appearance,
                figure = p.profile.figure,
                personality = p.profile.personality,
                speechStyle = p.profile.speechStyle,
                relations = p.profile.relations,
                relationToMe = p.profile.relationToMe,
                bio = p.profile.bio,
                shade = p.shade,
            ),
        )
    }
}

/** 联系人头像：上传头像文件优先，回落绑定的角色卡文件（与 rememberWxAvatarFile 同规则）。 */
internal fun wxMapAvatarFile(avatarPath: String, characterId: String, root: File): File? {
    avatarPath.takeIf { it.isNotBlank() }?.let {
        val f = File(root, it)
        if (f.isFile) return f
    }
    characterId.takeIf { it.isNotBlank() }?.let {
        // 与 ChatSessionAssets.characterCardFile 同规则：png / webp / json 三种扩展名。
        for (ext in listOf("png", "webp", "json")) {
            val f = File(root, "characters/$it.$ext")
            if (f.isFile) return f
        }
    }
    return null
}

/** 图钉上人物堆的归属：本地按地点名分组，远方按区域名分组。 */
internal fun wxMapPeopleAtPlace(people: List<WxMapPerson>, placeName: String): List<WxMapPerson> =
    people.filter { it.placeName == placeName }

internal fun wxMapPeopleInRegion(people: List<WxMapPerson>, region: String): List<WxMapPerson> =
    people.filter { it.region == region }

/** 住宅形态（回落到「我」的位置时优先挑这些；home 只为旧档兼容）。 */
private val WX_MAP_HOME_TYPES = setOf("house", "apartment", "courtyard", "cave", "home")

/**
 * 「我」在画布上的地点名（已做回落）：myPlace 必须是已上图的本地地点；否则依次回落 myHomes →
 * 第一处住宅类地点。都没有返回空串（不画「我」；老档不追溯强画）。
 */
internal fun wxMapMePlaceName(map: WxMapData, layout: WxMapLayout): String {
    val painted = layout.places.mapTo(HashSet()) { it.placeName }
    if (map.myPlace.isNotBlank() && map.myPlace in painted) return map.myPlace
    map.myHomes.firstOrNull { it in painted }?.let { return it }
    return map.places
        .firstOrNull { it.planned && it.region.isEmpty() && it.name in painted && it.type in WX_MAP_HOME_TYPES }
        ?.name.orEmpty()
}

// ----------------------------------------------------------------------
// 配色映射（纯函数：色值都来自 WxMapColors，不出现字面量）
// ----------------------------------------------------------------------

/** 地点类型 → 图钉类别色（按「居住 / 工作 / 餐饮住宿 / 学习 / 公园 / 医疗 / 商业 / 生活娱乐」分族）。 */
internal fun wxMapPinColor(type: String, c: WxMapColors): Color = when (type) {
    // 居住。
    "house", "apartment", "courtyard", "cave", "home" -> c.pinHome
    // 工作 / 行政 / 交通。
    "work", "yamen", "station" -> c.pinWork
    // 餐饮与住宿。
    "cafe", "restaurant", "bar", "teahouse", "inn", "hotel" -> c.pinCafe
    // 学习。
    "school" -> c.pinSchool
    // 公园 / 灵泉。
    "park", "spring" -> c.pinPark
    // 医疗。
    "hospital", "clinic" -> c.pinHospital
    // 商业。
    "shop", "market" -> c.pinShop
    // 生活娱乐 / 文化 / 门中场所。
    "cinema", "gym", "square", "stage", "temple", "sect", "alchemy", "arena", "pavilion" -> c.pinLife
    else -> c.pinOther
}

/** 心情档次 → 小色点；未知 / 空 = 平静灰。 */
internal fun wxMapMoodColor(mood: String?, c: WxMapColors): Color = when (mood) {
    "愉悦" -> c.moodJoy
    "低落" -> c.moodLow
    "烦躁" -> c.moodAnnoy
    "戒备" -> c.moodGuard
    null, "" -> c.moodCalm
    else -> c.moodCalm
}

/** 道路种类 → 线宽（dp）：主干道最宽、同名主路次之；其余（旧 link / alley 档）一律细线兜底。 */
internal fun wxMapRoadWidthDp(kind: String): Float = when (kind) {
    "trunk" -> 8.5f
    "main" -> 6.5f
    else -> 1.5f
}

// ----------------------------------------------------------------------
// 画布
// ----------------------------------------------------------------------

/**
 * 地图画布（设计纪要 §15.1）：底层 Canvas 按「纸面 → 片区 → 公园 → 河 → 道路」绘制，
 * 上层 Compose 画图钉 / 人物头像堆 / 雾团 / 「我」；最顶再压一层四边羽化雾带。
 * 手势：捏合缩放（0.6~3.0，质心锚定）+ 拖动 + 双击放大 + 单击命中检测（图钉 / 头像 / 雾团）。
 * 右下悬浮钮回到「我」的位置（重置视口）。
 */
@Composable
internal fun WxMapCanvas(
    map: WxMapData,
    layout: WxMapLayout,
    people: List<WxMapPerson>,
    /** 微信「我」的手机资料（头像 / 资料卡）；null = 只按 myPlace 画一个品牌色圆点。 */
    me: WechatData? = null,
    /** 正文会话的角色卡 id（「我」没上传头像时回落角色卡图）。 */
    meCharacterId: String? = null,
    /** 「我」在地图上的地点名（已做回落；空 = 不上图）。 */
    mePlaceName: String = "",
    /** 心情刚变、正在播光环动画的人（`nearby:<id>` / `contact:<id>`）。 */
    animatedMoodKeys: Set<String> = emptySet(),
    /** 有未读消息 / 未看敲门的人（同 key 口径）：头像播呼吸圈。 */
    unreadKeys: Set<String> = emptySet(),
    /** 本批新刷出来、还没看过档案 / 会话的附近的人（`nearby:<id>`）：心情色扩散水波。 */
    newKeys: Set<String> = emptySet(),
    /** 有新回复 / 未看敲门的附近的人（同 key 口径）：心情色原地呼吸描边环。 */
    replyKeys: Set<String> = emptySet(),
    modifier: Modifier = Modifier,
    onPlaceTap: (WxPlace) -> Unit = {},
    onFogTap: (String) -> Unit = {},
    onPersonTap: (WxMapPerson) -> Unit = {},
    onMeTap: () -> Unit = {},
    onBlankTap: () -> Unit = {},
) {
    val mc = wxMapColors()
    // 底图皮肤随地图 theme（V7 §5.1）：纸面 / 路 / 水 / 绿地 / 雾带 / 标签底。
    val base = wxMapBaseColorsFor(map.theme)
    val density = LocalDensity.current
    var view by remember(map.id) { mutableStateOf(WxMapViewState(scale = WX_MAP_DEFAULT_SCALE)) }
    var canvasPx by remember { mutableStateOf(IntOffset(0, 0)) }
    // 视口对准「我」：首次拿到画布尺寸、或「我」的地点 / 坐标变了（重新生成地图）时重新对准。
    var centeredKey by remember(map.id) { mutableStateOf<String?>(null) }
    // 顶部筛选：typeFilter = 类型筛选；peopleOnly = 只留当前有人的地点；homeOnly = 只看我的家
    // （V6 §2.3，myHomes 非空时才有这一项）；三者互斥。
    var typeFilter by rememberSaveable(map.id) { mutableStateOf<String?>(null) }
    var peopleOnly by rememberSaveable(map.id) { mutableStateOf(false) }
    var homeOnly by rememberSaveable(map.id) { mutableStateOf(false) }

    val placesByName = remember(map) { map.places.associateBy { it.name } }
    // 筛选后仍要上台面的图钉：不合条件的连人带标签一起隐藏（「我」不受筛选影响）。
    val visiblePins = remember(layout, placesByName, typeFilter, peopleOnly, homeOnly, map.myHomes, people) {
        when {
            homeOnly -> layout.places.filter { it.placeName in map.myHomes }
            typeFilter != null -> layout.places.filter { placesByName[it.placeName]?.type == typeFilter }
            peopleOnly -> layout.places.filter { wxMapPeopleAtPlace(people, it.placeName).isNotEmpty() }
            else -> layout.places
        }
    }
    // 顶部 chips 的类型清单：当前图里出现的类型，按数量降序（other 不占位）。
    val filterTypes = remember(layout, placesByName) {
        val counts = LinkedHashMap<String, Int>()
        for (pin in layout.places) {
            val type = placesByName[pin.placeName]?.type ?: continue
            if (type == WxMapPlaceTypes.OTHER) continue
            counts[type] = (counts[type] ?: 0) + 1
        }
        counts.entries.sortedByDescending { it.value }.map { it.key }
    }
    LaunchedEffect(canvasPx, mePlaceName, layout) {
        if (canvasPx.x <= 0 || canvasPx.y <= 0) return@LaunchedEffect
        val pin = layout.places.firstOrNull { it.placeName == mePlaceName }
        val key = pin?.let { "${it.placeName}:${it.x}:${it.y}" } ?: "none"
        if (centeredKey == key) return@LaunchedEffect
        view = if (pin != null) {
            wxMapViewCenteredOn(pin.x, pin.y, canvasPx.x.toFloat(), canvasPx.y.toFloat(), WX_MAP_DEFAULT_SCALE)
        } else {
            WxMapViewState(scale = WX_MAP_DEFAULT_SCALE)
        }
        centeredKey = key
    }
    // 地点标签避让：同一张底图 + 画布尺寸下偏移固定，只在布局/尺寸变化时重算。
    val labelOffsets = remember(visiblePins, placesByName, canvasPx, density, mePlaceName, layout, people) {
        val extra = ArrayList<WxMapLabelRect>()
        val pxPerDp = density.density
        if (canvasPx.x > 0 && canvasPx.y > 0 && pxPerDp > 0f) {
            // 「我」的头像（20dp，图钉左下角）+ 呼吸圈：占位略放大，免得地点名压上来。
            if (mePlaceName.isNotBlank()) {
                layout.places.firstOrNull { it.placeName == mePlaceName }?.let { mePin ->
                    val center = wxMapMeCenterDp()
                    val ax = mePin.x * canvasPx.x / pxPerDp + center.x
                    val ay = mePin.y * canvasPx.y / pxPerDp + center.y
                    extra += WxMapLabelRect(ax - 16f, ay - 16f, ax + 16f, ay + 16f)
                }
            }
            // 每个地点右上角的人物头像堆（全员露出，含折行）也别让名字压上去。
            val half = WX_MAP_AVATAR_SIZE_DP / 2f
            for (pin in visiblePins) {
                val n = wxMapPeopleAtPlace(people, pin.placeName).size
                for (i in 0 until n) {
                    val c = wxMapStackCenterDp(i)
                    val ax = pin.x * canvasPx.x / pxPerDp + c.x
                    val ay = pin.y * canvasPx.y / pxPerDp + c.y
                    extra += WxMapLabelRect(ax - half, ay - half, ax + half, ay + half)
                }
            }
            // 屏幕固定件的安全区（V7 §5.6）：顶部筛选条 / 底部图例 + 比例尺也不许压。
            extra += wxMapSafeAreaObstacles(canvasPx.x.toFloat(), canvasPx.y.toFloat(), pxPerDp)
        }
        wxMapPlaceLabelOffsets(
            places = visiblePins,
            labelOf = { name -> placesByName[name]?.displayName.orEmpty() },
            widthPx = canvasPx.x.toFloat(),
            heightPx = canvasPx.y.toFloat(),
            pxPerDp = density.density,
            extraObstacles = extra,
        )
    }
    // 片区名避让：默认质心常压在图钉/地点标签下，按同一套障碍物挪到空处。
    val districtCenters = remember(layout.districts, labelOffsets, visiblePins, placesByName, canvasPx, density) {
        wxMapDistrictLabelCenters(
            districts = layout.districts,
            places = visiblePins,
            placeLabelOf = { name -> placesByName[name]?.displayName.orEmpty() },
            placeOffsets = labelOffsets,
            widthPx = canvasPx.x.toFloat(),
            heightPx = canvasPx.y.toFloat(),
            pxPerDp = density.density,
            // 片区名同样避开顶部筛选条与底部图例 / 比例尺（V7 §5.6）。
            extraObstacles = wxMapSafeAreaObstacles(canvasPx.x.toFloat(), canvasPx.y.toFloat(), density.density),
        )
    }
    // 雾团药丸实测尺寸：渲染贴边钳位与命中目标中心共用（尺寸出来前按锚点原位置）。
    val fogPillSizes = remember { mutableStateMapOf<String, IntSize>() }
    val fogPillSizesSnapshot = fogPillSizes.toMap()
    // 命中目标：图钉 + 每个头像 + 雾团（内容层像素 = 归一化 × 画布 + 头像堆偏移）。
    val targets = remember(visiblePins, mePlaceName, people, canvasPx, density, fogPillSizesSnapshot) {
        val w = canvasPx.x.toFloat()
        val h = canvasPx.y.toFloat()
        if (w <= 0f || h <= 0f) {
            emptyList()
        } else {
            buildList {
                val placeR = with(density) { WX_MAP_HIT_PLACE.toPx() }
                val personR = with(density) { WX_MAP_HIT_PERSON.toPx() }
                val fogR = with(density) { WX_MAP_HIT_FOG.toPx() }
                for (pin in visiblePins) {
                    add(WxMapHitTarget(wxMapHitKey("place", pin.placeName), pin.x * w, pin.y * h, placeR))
                    for ((i, person) in wxMapPeopleAtPlace(people, pin.placeName).withIndex()) {
                        val center = wxMapStackCenterDp(i)
                        add(
                            WxMapHitTarget(
                                wxMapHitKey("person", person.key),
                                pin.x * w + with(density) { center.x.dp.toPx() },
                                pin.y * h + with(density) { center.y.dp.toPx() },
                                personR,
                            ),
                        )
                    }
                }
                // 「我」的头像在所属图钉左下角：命中圆心与渲染几何同源（wxMapMeCenterDp），点击优先级高于图钉。
                if (mePlaceName.isNotBlank()) {
                    layout.places.firstOrNull { it.placeName == mePlaceName }?.let { pin ->
                        val center = wxMapMeCenterDp()
                        val meR = with(density) { (WX_MAP_ME_AVATAR_DP / 2f + 6f).dp.toPx() }
                        add(
                            WxMapHitTarget(
                                wxMapHitKey("me", "me"),
                                pin.x * w + with(density) { center.x.dp.toPx() },
                                pin.y * h + with(density) { center.y.dp.toPx() },
                                meR,
                            ),
                        )
                    }
                }
                val topBarPx = with(density) { WX_MAP_TOP_BAR_DP.dp.toPx() }
                for (anchor in layout.fogAnchors) {
                    val size = fogPillSizesSnapshot[anchor.region]
                    val cx = wxMapFogPillCenterPx(anchor.cx * w, w, size?.width?.toFloat() ?: 0f)
                    val cy = wxMapFogPillCenterPx(anchor.cy * h, h, size?.height?.toFloat() ?: 0f, topBarPx)
                    add(WxMapHitTarget(wxMapHitKey("fog", anchor.region), cx, cy, fogR))
                    for ((i, person) in wxMapPeopleInRegion(people, anchor.region).withIndex()) {
                        val center = wxMapStackCenterDp(i)
                        add(
                            WxMapHitTarget(
                                wxMapHitKey("person", person.key),
                                cx + with(density) { center.x.dp.toPx() },
                                cy + with(density) { center.y.dp.toPx() },
                                personR,
                            ),
                        )
                    }
                }
            }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { canvasPx = IntOffset(it.width, it.height) }
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    view = wxMapApplyGesture(view, centroid.x, centroid.y, gestureZoom, pan.x, pan.y)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { pos ->
                        val w = canvasPx.x.toFloat()
                        val h = canvasPx.y.toFloat()
                        val hit = if (w > 0f && h > 0f) wxMapPickTarget(pos.x, pos.y, w, h, view, targets) else null
                        if (hit == null) {
                            onBlankTap()
                            return@detectTapGestures
                        }
                        when (wxMapHitKind(hit.key)) {
                            "place" -> placesByName[wxMapHitId(hit.key)]?.let(onPlaceTap) ?: onBlankTap()
                            "fog" -> onFogTap(wxMapHitId(hit.key))
                            "person" -> people.firstOrNull { it.key == wxMapHitId(hit.key) }?.let(onPersonTap)
                                ?: onBlankTap()
                            "me" -> onMeTap()
                            else -> onBlankTap()
                        }
                    },
                    onDoubleTap = { pos ->
                        view = wxMapApplyGesture(view, pos.x, pos.y, 1.6f, 0f, 0f)
                    },
                )
            },
    ) {
        // 变换层：底图 + 图钉三层 + 雾，全部随捏合缩放平移（左上原点，数学与命中检测一致）。
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = view.scale,
                    scaleY = view.scale,
                    translationX = view.offsetX,
                    translationY = view.offsetY,
                    transformOrigin = TransformOrigin(0f, 0f),
                ),
        ) {
            Canvas(Modifier.fillMaxSize()) { drawBaseMap(layout, base) }
            // 片区名（AI 给了才画；位置按避让结果落点）。淡淡的水印感，不再压一层白药丸。
            layout.districts.forEach { d ->
                val c = districtCenters[d.name] ?: return@forEach
                WxMapDistrictLabel(
                    text = d.name,
                    base = base,
                    modifier = Modifier.graphicsLayer {
                        translationX = c.x.dp.toPx() - size.width / 2f
                        translationY = c.y.dp.toPx() - size.height / 2f
                    },
                )
            }
            // 地点图钉（含人物头像堆）；按顶部筛选只画命中的类型。
            visiblePins.forEach { pin ->
                val place = placesByName[pin.placeName] ?: return@forEach
                WxMapPin(
                    place = place,
                    people = wxMapPeopleAtPlace(people, pin.placeName),
                    mc = mc,
                    base = base,
                    meHere = pin.placeName == mePlaceName,
                    // 「我的家」黄色小房子角标（V6 §2.2）：placeName ∈ myHomes。
                    isHome = pin.placeName in map.myHomes,
                    animatedMoodKeys = animatedMoodKeys,
                    unreadKeys = unreadKeys,
                    newKeys = newKeys,
                    replyKeys = replyKeys,
                    labelCenter = labelOffsets[pin.placeName] ?: WX_MAP_LABEL_DEFAULT_CENTER,
                    modifier = Modifier.offset {
                        IntOffset((pin.x * canvasPx.x).roundToInt(), (pin.y * canvasPx.y).roundToInt())
                    },
                )
            }
            // 「我」标记：本地地点图上是头像 + 「我」名牌；在远方时贴雾团（药丸里画小头像）。
            if (mePlaceName.isNotBlank()) {
                layout.places.firstOrNull { it.placeName == mePlaceName }?.let { pin ->
                    WxMapMeMarker(
                        me = me,
                        characterId = meCharacterId,
                        mc = mc,
                        modifier = Modifier.offset {
                            IntOffset((pin.x * canvasPx.x).roundToInt(), (pin.y * canvasPx.y).roundToInt())
                        },
                    )
                }
            }
            // 四边羽化雾带压在地图与图钉上、雾团药丸之下（贴边的雾团不能被雾带糊暗）。
            Canvas(Modifier.fillMaxSize()) { drawFogBand(base) }
            // 雾团药丸（一远方区域一团：☁ + 区域名 + 该区域的人）；锚点贴边时整颗向内钳住。
            layout.fogAnchors.forEach { anchor ->
                WxMapFogPill(
                    region = anchor.region,
                    people = wxMapPeopleInRegion(people, anchor.region),
                    meHere = mePlaceName.isBlank() && map.myFogRegion == anchor.region,
                    me = me,
                    characterId = meCharacterId,
                    mc = mc,
                    base = base,
                    anchorNormX = anchor.cx,
                    anchorNormY = anchor.cy,
                    canvasWidthPx = canvasPx.x.toFloat(),
                    canvasHeightPx = canvasPx.y.toFloat(),
                    animatedMoodKeys = animatedMoodKeys,
                    unreadKeys = unreadKeys,
                    newKeys = newKeys,
                    replyKeys = replyKeys,
                    onSize = { fogPillSizes[anchor.region] = it },
                    modifier = Modifier.offset {
                        IntOffset((anchor.cx * canvasPx.x).roundToInt(), (anchor.cy * canvasPx.y).roundToInt())
                    },
                )
            }
        }

        // 右下悬浮钮：回到我的位置（把「我」的图钉居中到默认比例；不在变换层里，不跟着缩放跑）。
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .size(44.dp)
                .background(Wx.bg2, CircleShape)
                .border(1.dp, Wx.line, CircleShape)
                .pointerInput(mePlaceName, layout.places) {
                    detectTapGestures {
                        val pin = layout.places.firstOrNull { it.placeName == mePlaceName }
                        view = if (pin != null && canvasPx.x > 0 && canvasPx.y > 0) {
                            wxMapViewCenteredOn(
                                pin.x, pin.y, canvasPx.x.toFloat(), canvasPx.y.toFloat(), WX_MAP_DEFAULT_SCALE,
                            )
                        } else {
                            WxMapViewState(scale = WX_MAP_DEFAULT_SCALE)
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            WxIcon(WxIcNearby, contentDescription = stringResource(R.string.wx_map_recenter), tint = Wx.fg1, modifier = Modifier.size(20.dp))
        }
        // 顶部类型筛选 chips：全部 / 有人 N / 家（V6 §2.3，myHomes 非空时才有）/ 各类型（横滑）。
        if (filterTypes.size > 1 || typeFilter != null || peopleOnly || map.myHomes.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                WxMapTypeChip(
                    label = stringResource(R.string.wx_map_filter_all),
                    icon = null,
                    tint = Wx.brand,
                    selected = typeFilter == null && !peopleOnly && !homeOnly,
                    onClick = {
                        typeFilter = null
                        peopleOnly = false
                        homeOnly = false
                    },
                )
                WxMapTypeChip(
                    label = stringResource(R.string.wx_map_filter_people_count, people.size),
                    icon = WxIcContacts,
                    tint = Wx.brand,
                    selected = peopleOnly,
                    onClick = {
                        peopleOnly = !peopleOnly
                        if (peopleOnly) {
                            typeFilter = null
                            homeOnly = false
                        }
                    },
                )
                // 「家」chip（V6 §2.3）：只看我的家，黄色小房子。
                if (map.myHomes.isNotEmpty()) {
                    WxMapTypeChip(
                        label = stringResource(R.string.wx_map_filter_home),
                        icon = wxMapTypeIcon("house"),
                        tint = mc.pinHomeMark,
                        selected = homeOnly,
                        onClick = {
                            homeOnly = !homeOnly
                            if (homeOnly) {
                                typeFilter = null
                                peopleOnly = false
                            }
                        },
                    )
                }
                for (type in filterTypes) {
                    WxMapTypeChip(
                        label = stringResource(wxMapTypeLabelRes(type)),
                        icon = wxMapTypeIcon(type),
                        tint = wxMapPinColor(type, mc),
                        selected = typeFilter == type,
                        onClick = {
                            typeFilter = if (typeFilter == type) null else type
                            peopleOnly = false
                            homeOnly = false
                        },
                    )
                }
            }
        }
        if (layout.corrected || layout.wholeFallback) {
            // 横幅是提示不是常驻装饰：4 秒后自动收起（2026-12-25 之前它跟着 layout 的派生布尔常驻）。
            // key 带上地点序列与兜底类型：换了地图 / 从局部修正变整图兜底会再提示一次。
            val bannerKey = "${layout.wholeFallback}|${layout.places.joinToString(",") { it.placeName }}"
            var bannerVisible by remember(bannerKey) { mutableStateOf(true) }
            LaunchedEffect(bannerKey) {
                delay(4000)
                bannerVisible = false
            }
            if (bannerVisible) {
                WxFloatingLabel(
                    text = stringResource(if (layout.wholeFallback) R.string.wx_map_fallback_whole else R.string.wx_map_fallback_fixed),
                    bg = base.labelBg,
                    fg = base.labelFg,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                )
            }
        }
        // 底部心情图例：圈圈颜色 ↔ 心情档次（左下角；与右下回位按钮错开）。
        WxMapMoodLegend(
            mc = mc,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 14.dp),
        )
    }
}

// ----------------------------------------------------------------------
// 画布内的自绘小件
// ----------------------------------------------------------------------

/**
 * 底图（V7 §5.2 绘制层级）：纸面 → 地形 → 片区色块 → 公园 → 占地 → 河 → 道路（case 宽一档 + fill）。
 * 颜色全部来自 [WxMapBaseColors]（随地图 theme 换皮肤）；图钉类别色 / 心情色不在这里。
 */
private fun DrawScope.drawBaseMap(layout: WxMapLayout, base: WxMapBaseColors) {
    drawRect(base.paper)
    // 地形（V7 §4.4）：海 = 海岸带多边形；河 = 岸线 + 水色；山 = 山脊线；林 = 树点阵。
    for (terrain in layout.terrain) {
        when (terrain.type) {
            "sea" -> {
                val path = wxMapPolygonPath(terrain.points, size.width, size.height)
                drawPath(path, base.water)
                drawPath(path, base.waterEdge, style = Stroke(1.dp.toPx()))
            }
            "river" -> {
                val w = (terrain.width * size.width).coerceAtLeast(2.dp.toPx())
                val path = wxMapPolylinePath(terrain.points, size.width, size.height)
                drawPath(path, base.waterEdge, style = Stroke(w + 2.dp.toPx(), cap = StrokeCap.Round))
                drawPath(path, base.water, style = Stroke(w, cap = StrokeCap.Round))
            }
            "mountain" -> {
                val path = wxMapPolylinePath(terrain.points, size.width, size.height)
                drawPath(
                    path,
                    base.labelFg.copy(alpha = 0.30f),
                    style = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            "forest" -> {
                val r = (terrain.width * size.width).coerceAtLeast(1.5.dp.toPx())
                for (p in terrain.points) drawCircle(base.parkTree, r, Offset(p.x * size.width, p.y * size.height))
            }
        }
    }
    // 片区色块 + 细描边。
    for (d in layout.districts) {
        val path = wxMapPolygonPath(d.polygon, size.width, size.height)
        drawPath(path, base.block)
        drawPath(path, base.blockLine, style = Stroke(1.dp.toPx()))
    }
    // 公园：圆角绿地 + 小树点。
    for (p in layout.parks) {
        val center = Offset(p.center.x * size.width, p.center.y * size.height)
        drawCircle(base.park, p.radius * size.width, center)
        if (p.outline.isNotEmpty()) {
            drawPath(
                wxMapPolygonPath(p.outline, size.width, size.height),
                base.parkTree,
                alpha = 0.6f,
                style = Stroke(1.dp.toPx()),
            )
        }
        // 小树点按确定性位置撒几颗（不引入随机，重算不跳）。
        for (i in 0 until 4) {
            val angle = i * 1.7f
            val rr = p.radius * size.width * 0.5f
            drawCircle(
                base.parkTree,
                2.dp.toPx(),
                Offset(center.x + rr * kotlin.math.cos(angle), center.y + rr * kotlin.math.sin(angle)),
            )
        }
    }
    // 占地（V7 §4.5）：公园圆斑 / 院块 / 楼块 / 小店方点，画在地点图钉下面。
    for (fp in layout.footprints) {
        val cx = fp.center.x * size.width
        val cy = fp.center.y * size.height
        val hw = (fp.halfW * size.width).coerceAtLeast(1.dp.toPx())
        val hh = (fp.halfH * size.height).coerceAtLeast(1.dp.toPx())
        when (fp.shape) {
            WxFootprint.SHAPE_BLOB -> {
                drawCircle(base.park, hw, Offset(cx, cy))
                drawCircle(base.parkTree, hw, Offset(cx, cy), style = Stroke(1.dp.toPx()))
            }
            WxFootprint.SHAPE_YARD -> {
                val topLeft = Offset(cx - hw, cy - hh)
                val box = Size(hw * 2f, hh * 2f)
                val corner = CornerRadius(3.dp.toPx())
                drawRoundRect(base.block, topLeft = topLeft, size = box, cornerRadius = corner)
                drawRoundRect(base.blockLine, topLeft = topLeft, size = box, cornerRadius = corner, style = Stroke(1.dp.toPx()))
            }
            WxFootprint.SHAPE_BLOCK -> {
                val topLeft = Offset(cx - hw, cy - hh)
                val box = Size(hw * 2f, hh * 2f)
                drawRoundRect(base.blockLine, topLeft = topLeft, size = box, cornerRadius = CornerRadius(2.dp.toPx()))
            }
            else -> {
                val topLeft = Offset(cx - hw, cy - hh)
                val box = Size(hw * 2f, hh * 2f)
                drawRoundRect(base.blockLine, topLeft = topLeft, size = box, cornerRadius = CornerRadius(1.dp.toPx()))
            }
        }
    }
    // 河：岸线宽一档，再压水色；交点处道路后画自然成桥。
    layout.river?.let { river ->
        val width = (river.width * size.width).coerceAtLeast(2.dp.toPx())
        val path = wxMapPolylinePath(river.points, size.width, size.height)
        drawPath(path, base.waterEdge, style = Stroke(width + 2.dp.toPx(), cap = StrokeCap.Round))
        drawPath(path, base.water, style = Stroke(width, cap = StrokeCap.Round))
    }
    // 道路：主干道 > 主路；先全量画描边层，再全量画路面，接缝不留痕。
    for (road in layout.roads) {
        val path = wxMapPolylinePath(road.points, size.width, size.height)
        val w = wxMapRoadWidthDp(road.kind).dp.toPx()
        drawPath(path, base.roadCase, style = Stroke(w + 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    for (road in layout.roads) {
        val path = wxMapPolylinePath(road.points, size.width, size.height)
        val w = wxMapRoadWidthDp(road.kind).dp.toPx()
        drawPath(path, base.roadFill, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** 四边羽化雾带：两层半透明矩形近似羽化（内层淡、外层浓）。 */
private fun DrawScope.drawFogBand(base: WxMapBaseColors) {
    val fog = base.fog
    val deep = fog.copy(alpha = (fog.alpha + 0.35f).coerceAtMost(1f))
    val thin = size.height * 0.10f
    val wide = size.height * 0.05f
    val thinX = size.width * 0.10f
    // 内层淡。
    drawRect(Brush.verticalGradient(0f to fog, 1f to Color.Transparent, startY = 0f, endY = thin))
    drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to fog, startY = size.height - thin, endY = size.height))
    drawRect(Brush.horizontalGradient(0f to fog, 1f to Color.Transparent, startX = 0f, endX = thinX))
    drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to fog, startX = size.width - thinX, endX = size.width))
    // 外层浓。
    drawRect(Brush.verticalGradient(0f to deep, 1f to Color.Transparent, startY = 0f, endY = wide))
    drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to deep, startY = size.height - wide, endY = size.height))
    drawRect(Brush.horizontalGradient(0f to deep, 1f to Color.Transparent, startX = 0f, endX = wide))
    drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to deep, startX = size.width - wide, endX = size.width))
}

/** 折线 / 多边形路径：归一化点列 → 像素 Path。 */
private fun wxMapPolylinePath(points: List<WxPoint>, w: Float, h: Float): Path = Path().apply {
    points.forEachIndexed { i, p ->
        val x = p.x * w
        val y = p.y * h
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
}

private fun wxMapPolygonPath(points: List<WxPoint>, w: Float, h: Float): Path = wxMapPolylinePath(points, w, h).apply { close() }

/** 多边形质心（点列平均即可，片区名标签用）。 */
internal fun wxMapPolygonCentroid(points: List<WxPoint>): Offset {
    if (points.isEmpty()) return Offset.Zero
    var sx = 0f
    var sy = 0f
    for (p in points) {
        sx += p.x
        sy += p.y
    }
    return Offset(sx / points.size, sy / points.size)
}

/**
 * 人物头像堆第 i 个头像**左上角**相对锚点（图钉 / 雾团锚点）的偏移（dp 值，正 y 向下）：
 * 贴右上角一排、允许相邻头像小部分重叠；超过 [WX_MAP_STACK_PER_ROW] 个折到下一行
 * （行高 14dp，第二行贴第一行下方），全员露出、每个都可点。
 */
internal fun wxMapStackOffsetDp(index: Int): Offset {
    val row = index / WX_MAP_STACK_PER_ROW
    val col = index % WX_MAP_STACK_PER_ROW
    return Offset(14f + col * 15f, -14f + row * 14f)
}

/** 头像堆每行个数：多出来的折下一行。 */
internal const val WX_MAP_STACK_PER_ROW = 5

/** 头像直径（dp）：命中中心 = 左上角偏移 + 半径，渲染与命中必须共用这一份几何。 */
internal const val WX_MAP_AVATAR_SIZE_DP = 24f

/** 第 i 个头像**中心**相对锚点的偏移（dp）：命中检测与绝对定位共用。 */
internal fun wxMapStackCenterDp(index: Int): Offset {
    val off = wxMapStackOffsetDp(index)
    val half = WX_MAP_AVATAR_SIZE_DP / 2f
    return Offset(off.x + half, off.y + half)
}

/** 心情动画的命中 key：联系人跟关联附近档案的 key 对齐，其余用自身 key。 */
internal fun wxMapMoodAnimKey(person: WxMapPerson): String = person.moodAnimKey.ifBlank { person.key }

// ----------------------------------------------------------------------
// 图钉三层（Compose 件，画在变换层里）
// ----------------------------------------------------------------------

/**
 * 地点图钉：24dp 类别色实心圆章 + 白色类型图标 + 轻阴影 + 名字浮字；人物头像堆贴右上。
 * [meHere] = 「我」在此：圆章描边换红色，与左下角的「我」头像同色呼应。
 * [isHome] = 我家（placeName ∈ myHomes，V6 §2.2）：圆章左上角叠 14dp 黄色圆角方章 + 白色小房子。
 * [labelCenter] 是标签中心相对锚点的偏移（dp），由 [wxMapPlaceLabelOffsets] 避让算出。
 */
@Composable
private fun WxMapPin(
    place: WxPlace,
    people: List<WxMapPerson>,
    mc: WxMapColors,
    base: WxMapBaseColors,
    meHere: Boolean = false,
    isHome: Boolean = false,
    animatedMoodKeys: Set<String> = emptySet(),
    unreadKeys: Set<String> = emptySet(),
    newKeys: Set<String> = emptySet(),
    replyKeys: Set<String> = emptySet(),
    labelCenter: Offset = WX_MAP_LABEL_DEFAULT_CENTER,
    modifier: Modifier = Modifier,
) {
    val tint = wxMapPinColor(place.type, mc)
    Box(modifier) {
        // 圆章中心落在锚点；实心类别色底 + 白色图标（other / 未知退回白点）。
        Box(
            Modifier
                .size((WX_MAP_PIN_RADIUS_DP * 2f).dp)
                .graphicsLayer {
                    translationX = -size.width / 2f
                    translationY = -size.height / 2f
                }
                .shadow(1.5.dp, CircleShape)
                .background(tint, CircleShape)
                .border(if (meHere) 2.5.dp else 1.5.dp, if (meHere) mc.pinHospital else Color.White, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val icon = wxMapTypeIcon(place.type)
            if (icon != null) {
                WxIcon(icon, tint = Color.White, modifier = Modifier.size(12.dp))
            } else {
                Box(Modifier.size(8.dp).background(Color.White, CircleShape))
            }
        }
        // 我的家角标（V6 §2.2）：14dp 黄色圆角方章（角 4dp）+ 1.5dp 白边 + 白色 9dp 小房子，
        // 方章中心落在圆章边缘外 3dp（左上 45° 对角线；左下是「我」头像、右上是人物堆，都不冲突）。
        if (isHome) {
            val homeIcon = wxMapTypeIcon("house")
            Box(
                Modifier
                    .size(14.dp)
                    .graphicsLayer {
                        val d = (WX_MAP_PIN_RADIUS_DP + 3f).dp.toPx()
                        val diag = d / kotlin.math.sqrt(2f)
                        translationX = -diag - size.width / 2f
                        translationY = -diag - size.height / 2f
                    }
                    .shadow(1.dp, RoundedCornerShape(4.dp))
                    .background(mc.pinHomeMark, RoundedCornerShape(4.dp))
                    .border(1.5.dp, Color.White, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (homeIcon != null) {
                    WxIcon(homeIcon, tint = Color.White, modifier = Modifier.size(9.dp))
                } else {
                    Box(Modifier.size(5.dp).background(Color.White, RoundedCornerShape(1.5.dp)))
                }
            }
        }
        // 名字浮字：按避让偏移落位（中心对齐）；描边 + 类型色实心字，没有白药丸底。
        WxMapPlaceLabel(
            text = place.displayName,
            tint = tint,
            halo = base.pinBg,
            modifier = Modifier.graphicsLayer {
                translationX = labelCenter.x.dp.toPx() - size.width / 2f
                translationY = labelCenter.y.dp.toPx() - size.height / 2f
            },
        )
        // 人物头像堆：全员露出（超出一行折行），每个头像独立可点。
        people.forEachIndexed { i, person ->
            val off = wxMapStackOffsetDp(i)
            WxMapPersonAvatar(
                person = person,
                mc = mc,
                moodChanged = wxMapMoodAnimKey(person) in animatedMoodKeys,
                unread = person.key in unreadKeys,
                isNew = person.key in newKeys,
                newReply = person.key in replyKeys,
                modifier = Modifier.offset { IntOffset(off.x.dp.roundToPx(), off.y.dp.roundToPx()) },
            )
        }
    }
}

/**
 * 24dp 圆头像 + 心情色描边环（画在头像外侧实线；颜色即心情档，底部图例对照）。
 * 动态层从内到外各归各的形态（2026-12-25 五期重排）：
 * [newReply] = 有新回复 / 未看敲门（附近的人）：**QQ 式弹跳**——头像整体上跳 4dp 再落回（约 500ms），
 * 停 1.2s 再跳，循环；心情环画在头像 drawBehind 里，随头像一起位移不错位；弹跳优先，新人波暂停；
 * [isNew] = 本批新人：**常驻循环扩散波**（从头像边缘外扩 12dp、alpha 0.6 渐隐，周期 1800ms，主题色，
 * 与「我」的红圈同画法颜色不同）；点头像即熄；
 * [moodChanged] = 心情刚变：播两次心情色光环（约 2.4s，不动）；
 * [unread] = 正式联系人私聊未读：琥珀色呼吸圈持续向外扩散（保留现状）。
 */
@Composable
private fun WxMapPersonAvatar(
    person: WxMapPerson,
    mc: WxMapColors,
    moodChanged: Boolean = false,
    unread: Boolean = false,
    isNew: Boolean = false,
    newReply: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val moodColor = wxMapMoodColor(person.mood, mc)
    // 取色必须在 Composable 作用域（Wx 色板是 Composable 取色，别在 drawBehind 里直接点）。
    val brand = Wx.brand
    // 头像本体 + 心情环：弹跳时整体位移，环不能和头像错位。
    val avatar: @Composable (Modifier) -> Unit = { base ->
        WxAvatar(
            file = person.avatarFile,
            name = person.name,
            size = 22.dp,
            corner = 11.dp,
            modifier = base
                .drawBehind {
                    // 心情色描边环画在头像**外侧**（半径 = 头像半径 + 环宽）：此前画在内侧，
                    // 被不透明头像整个盖住，地图上的头像看起来全是灰色（2026-12-25）。
                    val stroke = 1.5.dp.toPx()
                    drawCircle(
                        moodColor,
                        radius = size.minDimension / 2f + stroke / 2f + 0.5.dp.toPx(),
                        style = Stroke(width = stroke),
                    )
                },
        )
    }
    Box(modifier.size(WX_MAP_AVATAR_SIZE_DP.dp)) {
        // 新人：常驻循环扩散波；有未读弹跳时让位（弹跳优先）。
        if (isNew && !newReply) {
            val wave by rememberInfiniteTransition(label = "wx-map-new").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)),
                label = "wx-map-new-frac",
            )
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawCircle(
                            brand,
                            radius = size.minDimension / 2f + 12.dp.toPx() * wave,
                            alpha = (1f - wave) * 0.6f,
                            style = Stroke(2.dp.toPx()),
                        )
                    },
            )
        }
        if (newReply) {
            // QQ 式弹跳：500ms 上跳 4dp 再落回，停 1.2s 再跳，循环。
            val bounce by rememberInfiniteTransition(label = "wx-map-bounce").animateFloat(
                initialValue = 0f,
                targetValue = 0f,
                animationSpec = infiniteRepeatable(
                    keyframes {
                        durationMillis = 1700
                        0f at 0
                        -1f at 250 using FastOutSlowInEasing
                        0f at 500
                    },
                ),
                label = "wx-map-bounce-frac",
            )
            Box(Modifier.align(Alignment.Center).graphicsLayer { translationY = 4.dp.toPx() * bounce }) {
                avatar(Modifier)
            }
        } else {
            Box(Modifier.align(Alignment.Center)) {
                avatar(Modifier)
            }
        }
        // 心情变化光环：两波向外扩散后淡出。
        if (moodChanged) {
            val wave = remember { Animatable(0f) }
            // key 带心情值：窗口内再次变化（A→B→C）也会重新播。
            LaunchedEffect(wxMapMoodAnimKey(person), person.mood) {
                wave.snapTo(0f)
                wave.animateTo(1f, tween(WX_MAP_MOOD_WAVE_MS, easing = LinearEasing))
            }
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        if (wave.value >= 1f) return@drawBehind
                        val frac = (wave.value * 2f) % 1f
                        drawCircle(
                            moodColor,
                            radius = size.minDimension / 2f + 12.dp.toPx() * frac,
                            alpha = (1f - frac) * 0.75f,
                        )
                    },
            )
        }
        // 联系人私聊未读：琥珀色描边一圈圈向外扩散，持续循环（保留现状）。
        if (unread) {
            val pulse by rememberInfiniteTransition(label = "wx-map-unread").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
                label = "wx-map-unread-frac",
            )
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawCircle(
                            mc.pinCafe,
                            radius = size.minDimension / 2f + 9.dp.toPx() * pulse,
                            alpha = (1f - pulse) * 0.85f,
                            style = Stroke(2.dp.toPx()),
                        )
                    },
            )
        }
    }
}

/** 「我」的头像直径（dp）；标记与命中几何共用。比图钉（24dp）小，不再整颗盖住所在地图钉。 */
internal const val WX_MAP_ME_AVATAR_DP = 20f

/**
 * 「我」头像**圆心**相对所在图钉锚点的偏移（dp）：贴图钉左下角，图钉的类型图标照常露出；
 * 人物头像堆固定在图钉右上（x ≥ +2dp），两边结构上不会撞。
 */
internal fun wxMapMeCenterDp(): Offset = Offset(-WX_MAP_ME_AVATAR_DP / 2f - 4f, WX_MAP_ME_AVATAR_DP / 2f + 4f)

/**
 * 「我」的位置：微信「我」的头像（内置 / 上传 / 角色卡 / 首字兜底）+ 红色描边 +
 * 持续循环的红圈呼吸（一圈圈向外扩散，明显可辨）。锚点是所在图钉的锚点，头像圆心按 [wxMapMeCenterDp] 偏到左下。
 */
@Composable
private fun WxMapMeMarker(
    me: WechatData?,
    characterId: String?,
    mc: WxMapColors,
    modifier: Modifier = Modifier,
) {
    val pulse by rememberInfiniteTransition(label = "wx-map-me").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)),
        label = "wx-map-me-frac",
    )
    // 红色主题（不引新色：直接用地图像钉的医院红）。
    val red = mc.pinHospital
    val avatar = WX_MAP_ME_AVATAR_DP.dp
    val center = wxMapMeCenterDp()
    Box(
        modifier.graphicsLayer {
            translationX = center.x.dp.toPx() - avatar.toPx() / 2f
            translationY = center.y.dp.toPx() - avatar.toPx() / 2f
        },
    ) {
        // 持续呼吸：红圈一圈圈向外扩散，波与波相接不断。
        Box(
            Modifier
                .size(avatar)
                .drawBehind {
                    drawCircle(
                        red,
                        radius = size.minDimension / 2f + 12.dp.toPx() * pulse,
                        alpha = (1f - pulse) * 0.7f,
                        style = Stroke(2.5.dp.toPx()),
                    )
                },
        )
        // 头像裁成圆形 + 红色描边，和地图上其它人的头像同一形态。
        Box(
            Modifier
                .size(avatar)
                .clip(CircleShape)
                .border(2.5.dp, red, CircleShape),
        ) {
            if (me != null) {
                WxMeAvatar(me, characterId, avatar)
            } else {
                Box(Modifier.fillMaxSize().background(red, CircleShape))
            }
        }
    }
}

/**
 * 雾团药丸：☁ 云记号 + 区域名 + 「我」的点；人物头像按**绝对定位**画在药丸
 * 钳位后的中心旁（与命中检测同一份几何：中心 = 钳位中心 + [wxMapStackCenterDp]），
 * 这样缩放 / 贴边时头像的视觉位置和可点位置始终重合。
 */
@Composable
private fun WxMapFogPill(
    region: String,
    people: List<WxMapPerson>,
    meHere: Boolean,
    me: WechatData? = null,
    characterId: String? = null,
    mc: WxMapColors,
    base: WxMapBaseColors,
    anchorNormX: Float,
    anchorNormY: Float,
    canvasWidthPx: Float,
    canvasHeightPx: Float,
    animatedMoodKeys: Set<String> = emptySet(),
    unreadKeys: Set<String> = emptySet(),
    newKeys: Set<String> = emptySet(),
    replyKeys: Set<String> = emptySet(),
    onSize: (IntSize) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var pillSize by remember { mutableStateOf(IntSize(0, 0)) }
    val anchorX = anchorNormX * canvasWidthPx
    val anchorY = anchorNormY * canvasHeightPx
    val topBarPx = with(density) { WX_MAP_TOP_BAR_DP.dp.toPx() }
    Box(modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .onSizeChanged {
                    pillSize = IntSize(it.width, it.height)
                    onSize(IntSize(it.width, it.height))
                }
                .graphicsLayer {
                    // 锚点在画布边带上时把整颗药丸往画布内钳，避免被裁掉一半；
                    // 顶部还要让出筛选条高度（V7 §5.6，默认视角下不被按钮压住）。
                    val centerX = wxMapFogPillCenterPx(anchorX, canvasWidthPx, size.width)
                    val centerY = wxMapFogPillCenterPx(anchorY, canvasHeightPx, size.height, topBarPx)
                    translationX = centerX - anchorX - size.width / 2f
                    translationY = centerY - anchorY - size.height / 2f
                }
                .background(base.fog, RoundedCornerShape(14.dp))
                .border(1.dp, base.blockLine, RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            WxCloudGlyph(color = base.labelFg)
            Text(
                region,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = base.labelFg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp),
            )
            if (meHere) {
                // 「我」在远方：药丸里挂一张小头像，和本地标记同源。
                Box(
                    Modifier
                        .padding(start = 6.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, mc.meDot, CircleShape),
                ) {
                    if (me != null) {
                        WxMeAvatar(me, characterId, 18.dp)
                    } else {
                        Box(Modifier.fillMaxSize().background(mc.meDot, CircleShape))
                    }
                }
            }
        }
        // 头像堆：全员露出（折行），绝对定位在钳位后的药丸中心旁。
        val clampedCenterX = wxMapFogPillCenterPx(anchorX, canvasWidthPx, pillSize.width.toFloat())
        val clampedCenterY = wxMapFogPillCenterPx(anchorY, canvasHeightPx, pillSize.height.toFloat(), topBarPx)
        people.forEachIndexed { i, person ->
            val center = wxMapStackCenterDp(i)
            WxMapPersonAvatar(
                person = person,
                mc = mc,
                moodChanged = wxMapMoodAnimKey(person) in animatedMoodKeys,
                unread = person.key in unreadKeys,
                isNew = person.key in newKeys,
                newReply = person.key in replyKeys,
                modifier = Modifier.graphicsLayer {
                    translationX = clampedCenterX - anchorX + with(density) { center.x.dp.toPx() } - size.width / 2f
                    translationY = clampedCenterY - anchorY + with(density) { center.y.dp.toPx() } - size.height / 2f
                },
            )
        }
    }
}

/** 小云记号（不引 emoji：两个圆 + 底条拼一朵云）。 */
@Composable
private fun WxCloudGlyph(color: Color) {
    Canvas(Modifier.size(14.dp, 10.dp)) {
        drawCircle(color, radius = 3.4.dp.toPx(), center = Offset(size.width * 0.34f, size.height * 0.62f))
        drawCircle(color, radius = 4.4.dp.toPx(), center = Offset(size.width * 0.62f, size.height * 0.48f))
        drawRoundRect(
            color,
            topLeft = Offset(size.width * 0.16f, size.height * 0.62f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.66f, size.height * 0.3f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()),
        )
    }
}

/** 半透明白底药丸标签（图钉名 / 片区名 / +N）。 */
@Composable
private fun WxFloatingLabel(
    text: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 11.sp,
    fontWeight: FontWeight = FontWeight.Normal,
    paddingH: Dp = 6.dp,
    paddingV: Dp = 2.dp,
) {
    Box(
        modifier
            .background(bg, RoundedCornerShape(8.dp))
            .padding(horizontal = paddingH, vertical = paddingV),
    ) {
        Text(text, fontSize = fontSize, fontWeight = fontWeight, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 片区名：淡字 + 同纸面色细描边（水印感），不跟地点浮字抢注意力。 */
@Composable
private fun WxMapDistrictLabel(text: String, base: WxMapBaseColors, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val halo = with(density) { 1.2.dp.toPx() }
    val style = TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.5.sp)
    Box(modifier) {
        Text(
            text,
            style = style.copy(color = base.paper, drawStyle = Stroke(width = halo, join = StrokeJoin.Round)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text,
            style = style.copy(color = base.labelFg.copy(alpha = 0.50f)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 地点名浮字：类型色实心字 + 纸面色描边，像真实地图的 POI 名称（[halo] 来自底图色板）。 */
@Composable
private fun WxMapPlaceLabel(text: String, tint: Color, halo: Color, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val haloWidth = with(density) { 1.6.dp.toPx() }
    val style = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
    Box(modifier) {
        Text(
            text,
            style = style.copy(color = halo, drawStyle = Stroke(width = haloWidth, join = StrokeJoin.Round, cap = StrokeCap.Round)),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text,
            style = style.copy(color = tint),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 顶部类型筛选 chip：图标 + 名称；选中态用类型色描边 + 淡底。 */
@Composable
private fun WxMapTypeChip(
    label: String,
    icon: WxIconData?,
    tint: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) tint.copy(alpha = 0.16f) else Wx.bg2.copy(alpha = 0.94f))
            .border(1.dp, if (selected) tint else Wx.line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        if (icon != null) {
            WxIcon(icon, tint = tint, modifier = Modifier.size(13.dp))
        } else {
            Box(Modifier.size(7.dp).background(tint, CircleShape))
        }
        Text(
            label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = Wx.fg1,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/** 心情图例的五个档次（顺序与颜色 key 对齐 wxMapMoodColor）。 */
private val WX_MAP_LEGEND_MOODS = listOf("愉悦", "平静", "低落", "烦躁", "戒备")

/** 心情档次 → 图例文案（复用附近的人的心情词条）。 */
internal fun wxMapMoodLabelRes(mood: String): Int = when (mood) {
    "愉悦" -> R.string.wx_nearby_mood_joy
    "低落" -> R.string.wx_nearby_mood_low
    "烦躁" -> R.string.wx_nearby_mood_annoy
    "戒备" -> R.string.wx_nearby_mood_guard
    else -> R.string.wx_nearby_mood_calm
}

/** 地图左下角的心情图例：颜色点 + 心情名，解释头像外圈颜色。 */
@Composable
private fun WxMapMoodLegend(mc: WxMapColors, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = modifier
            .background(Wx.bg2.copy(alpha = 0.92f), RoundedCornerShape(10.dp))
            .border(1.dp, Wx.line, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        for (mood in WX_MAP_LEGEND_MOODS) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(wxMapMoodColor(mood, mc), CircleShape))
                Text(
                    stringResource(wxMapMoodLabelRes(mood)),
                    fontSize = 9.sp,
                    color = Wx.fg2,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }
    }
}
