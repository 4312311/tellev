package app.tellev.feature.tts

import android.content.Context
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.tellev.R
import app.tellev.core.tts.TTS_DEFAULT_CFG
import app.tellev.core.tts.TTS_DEFAULT_TIMESTEPS
import app.tellev.core.tts.TTS_EMOTION_LEVELS
import app.tellev.core.tts.TTS_MAX_CFG
import app.tellev.core.tts.TTS_MAX_TIMESTEPS
import app.tellev.core.tts.TTS_MIN_CFG
import app.tellev.core.tts.TTS_MIN_TIMESTEPS
import app.tellev.core.tts.TTS_STEP_CFG
import app.tellev.core.tts.TtsErrorKind
import app.tellev.core.tts.TtsException
import app.tellev.core.tts.emotionLevelIndex
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Small animated sound-wave bars shown while a TTS clip is playing. Caller sizes it via
 * [modifier] (e.g. `Modifier.size(18.dp)`) and supplies the contrasting [color].
 */
@Composable
fun TtsWaveBars(color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "tts-wave")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "tts-wave-progress",
    )
    Canvas(modifier) {
        val barCount = 3
        val gap = size.width * 0.14f
        val barWidth = (size.width - gap * (barCount - 1)) / barCount
        for (i in 0 until barCount) {
            val phase = (progress + i * 0.27f) % 1f
            val fraction = 0.32f + 0.68f * (1f - abs(phase * 2f - 1f))
            val height = size.height * fraction
            drawRoundRect(
                color = color,
                topLeft = Offset(i * (barWidth + gap), (size.height - height) / 2f),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

/** Localized label of the emotion stop nearest to [emotion]. */
@Composable
fun ttsEmotionLabel(emotion: Double): String {
    val labels = listOf(
        R.string.tts_emotion_off,
        R.string.tts_emotion_slight,
        R.string.tts_emotion_medium,
        R.string.tts_emotion_strong,
        R.string.tts_emotion_intense,
    )
    return stringResource(labels[emotionLevelIndex(emotion)])
}

/** Five-stop emotion slider with its labels underneath (shared by settings and the chat ⋯ menu). */
@Composable
fun TtsEmotionSlider(
    emotion: Double,
    onEmotionChange: (Double) -> Unit,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    val emotionIndex = emotionLevelIndex(emotion)
    val labels = listOf(
        R.string.tts_emotion_off,
        R.string.tts_emotion_slight,
        R.string.tts_emotion_medium,
        R.string.tts_emotion_strong,
        R.string.tts_emotion_intense,
    )
    Column(modifier = modifier) {
        Slider(
            value = emotionIndex.toFloat(),
            onValueChange = { raw ->
                val next = raw.roundToInt().coerceIn(0, TTS_EMOTION_LEVELS.lastIndex)
                if (next != emotionIndex) onEmotionChange(TTS_EMOTION_LEVELS[next])
            },
            valueRange = 0f..TTS_EMOTION_LEVELS.lastIndex.toFloat(),
            steps = TTS_EMOTION_LEVELS.size - 2,
            colors = SliderDefaults.colors(
                thumbColor = activeColor,
                activeTrackColor = activeColor,
                inactiveTrackColor = inactiveColor,
                activeTickColor = activeColor,
                inactiveTickColor = inactiveColor,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            labels.forEachIndexed { index, label ->
                Text(
                    text = stringResource(label),
                    style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                    color = if (index == emotionIndex) activeColor else inactiveColor,
                    fontWeight = if (index == emotionIndex) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

/**
 * VoxCPM2 的两个滑块（风格贴合强度 cfg_value / 合成精细度 inference_timesteps），设置页、聊天 ⋯
 * 菜单、联系人语音设置三处共用。
 *
 * 不用 Slider 的 `steps` 离散刻度：离散滑条 + 每帧回写状态的组合在拖动时会抖动、拇指乱飘、
 * 点按不落位。改用连续滑条自己取整：拖动跟手，状态按 0.1（cfg）/ 1（steps）取整落档；
 * 默认值做半格磁吸（进入默认值两侧半格范围就直接吸上去）并在轨道上画出默认值刻度线，
 * 吸附到默认值那一刻补一下较强震动确认。三处参数含义一致：cfg ∈ [0,5] 步进 0.1 默认 2.0，
 * steps ∈ [1,20] 步进 1 默认 10。
 */
@Composable
fun TtsVoxCpm2Sliders(
    cfgValue: Double,
    timesteps: Int,
    onCfgChange: (Double) -> Unit,
    onTimestepsChange: (Int) -> Unit,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val defaultTag = stringResource(R.string.tts_value_is_default)
    val sliderColors = SliderDefaults.colors(
        thumbColor = activeColor,
        activeTrackColor = activeColor,
        inactiveTrackColor = inactiveColor,
    )
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        // ── 风格贴合强度（cfg_value，0~5，0.1 一步，默认 2.0） ──
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.tts_cfg_header),
                    style = MaterialTheme.typography.labelMedium,
                    color = activeColor,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    String.format(Locale.US, "%.1f", cfgValue) + if (cfgValue == TTS_DEFAULT_CFG) defaultTag else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = inactiveColor,
                )
            }
            // 轨道上的默认值刻度线：细竖线标出 2.0 在 0~5 里的位置（40%）。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val x = size.width * (TTS_DEFAULT_CFG - TTS_MIN_CFG).toFloat() /
                            (TTS_MAX_CFG - TTS_MIN_CFG).toFloat()
                        val y = size.height / 2f
                        val half = 8.dp.toPx()
                        drawLine(
                            color = activeColor.copy(alpha = 0.5f),
                            start = Offset(x, y - half),
                            end = Offset(x, y + half),
                            strokeWidth = 2.dp.toPx(),
                        )
                    },
            ) {
                Slider(
                    value = cfgValue.toFloat(),
                    onValueChange = { raw ->
                        val snapped = (raw * 10).roundToInt() / 10.0
                        // 磁吸：进入默认值两侧一格半的范围就直接吸到 2.0（比取整更"粘"），
                        // 再往外 1.8 / 2.2 仍可停留，不牺牲邻近刻度。
                        val next = if (abs(raw - TTS_DEFAULT_CFG) <= TTS_STEP_CFG * 1.5) TTS_DEFAULT_CFG
                        else snapped.coerceIn(TTS_MIN_CFG, TTS_MAX_CFG)
                        if (next == TTS_DEFAULT_CFG && cfgValue != TTS_DEFAULT_CFG) {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        if (next != cfgValue) onCfgChange(next)
                    },
                    valueRange = TTS_MIN_CFG.toFloat()..TTS_MAX_CFG.toFloat(),
                    colors = sliderColors,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                text = stringResource(
                    when {
                        cfgValue > 3.0 -> R.string.tts_cfg_hint_high
                        cfgValue < 1.0 -> R.string.tts_cfg_hint_low
                        else -> R.string.tts_cfg_hint_mid
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = inactiveColor,
            )
        }
        // ── 合成精细度（inference_timesteps，1~20，1 一步，默认 10） ──
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.tts_timesteps_header),
                    style = MaterialTheme.typography.labelMedium,
                    color = activeColor,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    timesteps.toString() + if (timesteps == TTS_DEFAULT_TIMESTEPS) defaultTag else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = inactiveColor,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val x = size.width * (TTS_DEFAULT_TIMESTEPS - TTS_MIN_TIMESTEPS).toFloat() /
                            (TTS_MAX_TIMESTEPS - TTS_MIN_TIMESTEPS).toFloat()
                        val y = size.height / 2f
                        val half = 8.dp.toPx()
                        drawLine(
                            color = activeColor.copy(alpha = 0.5f),
                            start = Offset(x, y - half),
                            end = Offset(x, y + half),
                            strokeWidth = 2.dp.toPx(),
                        )
                    },
            ) {
                Slider(
                    value = timesteps.toFloat(),
                    onValueChange = { raw ->
                        val next = if (abs(raw - TTS_DEFAULT_TIMESTEPS) <= 0.5f) TTS_DEFAULT_TIMESTEPS
                        else raw.roundToInt().coerceIn(TTS_MIN_TIMESTEPS, TTS_MAX_TIMESTEPS)
                        if (next == TTS_DEFAULT_TIMESTEPS && timesteps != TTS_DEFAULT_TIMESTEPS) {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        if (next != timesteps) onTimestepsChange(next)
                    },
                    valueRange = TTS_MIN_TIMESTEPS.toFloat()..TTS_MAX_TIMESTEPS.toFloat(),
                    colors = sliderColors,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                text = stringResource(
                    when {
                        timesteps > TTS_DEFAULT_TIMESTEPS -> R.string.tts_timesteps_hint_high
                        timesteps < TTS_DEFAULT_TIMESTEPS -> R.string.tts_timesteps_hint_low
                        else -> R.string.tts_timesteps_hint_mid
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = inactiveColor,
            )
        }
    }
}

/** Localized user-facing message for any TTS failure (client errors map to specific hints). */
fun ttsErrorMessage(context: Context, error: Throwable): String {
    val ttsError = error as? TtsException
    if (ttsError == null) {
        val detail = error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName
        return context.getString(R.string.tts_error_unknown, detail)
    }
    return when (ttsError.kind) {
        TtsErrorKind.NETWORK -> context.getString(R.string.tts_error_network)
        TtsErrorKind.TIMEOUT -> context.getString(R.string.tts_error_timeout)
        TtsErrorKind.AUTH -> context.getString(R.string.tts_error_auth)
        TtsErrorKind.NOT_FOUND -> context.getString(R.string.tts_error_voice_missing)
        TtsErrorKind.LOADING -> context.getString(R.string.tts_error_loading)
        TtsErrorKind.BAD_REQUEST -> context.getString(
            R.string.tts_error_bad_request,
            ttsError.detail.ifBlank { "HTTP ${ttsError.httpCode}" },
        )
        TtsErrorKind.SERVER -> context.getString(
            R.string.tts_error_server,
            ttsError.detail.ifBlank { "HTTP ${ttsError.httpCode}" },
        )
        TtsErrorKind.EMPTY_AUDIO -> context.getString(R.string.tts_error_empty_audio)
        TtsErrorKind.EMPTY_TEXT -> context.getString(R.string.tts_error_empty_text)
        TtsErrorKind.NOT_CONNECTED -> context.getString(R.string.tts_error_not_connected)
        TtsErrorKind.UNKNOWN -> context.getString(
            R.string.tts_error_unknown,
            ttsError.detail.ifBlank { "UNKNOWN" },
        )
    }
}