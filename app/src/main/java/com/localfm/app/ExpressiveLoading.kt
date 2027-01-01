package com.localfm.app

import kotlin.math.abs
import kotlin.math.floor
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/*
 * Loading kiểu Material 3 Expressive: đường sóng và vòng tròn gợn sóng xoay.
 * Vẽ bằng Canvas nên không phụ thuộc phiên bản Material 3 (không cần nâng BOM).
 * progress < 0 = đang chờ (chạy liên tục); 0..1 = theo tiến trình.
 */

private const val TWO_PI_F = 6.2831855f
private const val WAVES = 6f

/** Thanh sóng ngang. */
@Composable
fun ExpressiveLinearProgress(
    progress: Float = -1f,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = color.copy(alpha = 0.24f),
    strokeWidth: Dp = 4.dp
) {
    val transition = rememberInfiniteTransition(label = "wavy-linear")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = TWO_PI_F,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
        label = "phase"
    )
    Canvas(modifier.fillMaxWidth().height(12.dp)) {
        val w = size.width
        val h = size.height
        val mid = h / 2f
        val amp = h * 0.32f
        val strokePx = strokeWidth.toPx()
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)

        fun wave(end: Float): Path {
            val p = Path()
            p.moveTo(0f, mid)
            var x = 0f
            while (x < end) {
                p.lineTo(x, mid + amp * sin(x / w * WAVES * TWO_PI_F + phase))
                x += 3f
            }
            p.lineTo(end, mid + amp * sin(end / w * WAVES * TWO_PI_F + phase))
            return p
        }

        drawLine(trackColor, Offset(0f, mid), Offset(w, mid), strokeWidth = strokePx, cap = StrokeCap.Round)
        val end = if (progress < 0f) w else w * progress.coerceIn(0f, 1f)
        drawPath(wave(end), color, style = stroke)
    }
}

/**
 * Loading kiểu Material You: khối tròn biến đổi liên tục giữa các hình và xoay.
 * Kích thước lấy từ [modifier] (mặc định 40 dp). Khi có [progress] (0..1) thì hiện vòng tiến độ.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveCircularProgress(
    modifier: Modifier = Modifier.size(40.dp),
    progress: Float = -1f,
    color: Color = MaterialTheme.colorScheme.primary,
    strokeWidth: Dp = 4.dp
) {
    if (progress >= 0f) {
        ExpressiveProgressArc(progress, modifier, color, strokeWidth)
        return
    }
    // Loading mặc định: Material 3 Expressive LoadingIndicator (official)
    LoadingIndicator(modifier = modifier, color = color)
    return
    val transition = rememberInfiniteTransition(label = "morph-loader")
    val rot by transition.animateFloat(
        initialValue = 0f,
        targetValue = TWO_PI_F,
        animationSpec = infiniteRepeatable(tween(4000, easing = LinearEasing)),
        label = "morph-rot"
    )
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = MORPH_SHAPES.size.toFloat(),
        animationSpec = infiniteRepeatable(tween(1800 * MORPH_SHAPES.size, easing = LinearEasing)),
        label = "morph-phase"
    )
    Canvas(modifier.defaultMinSize(24.dp, 24.dp)) {
        val n = MORPH_SHAPES.size
        val base = floor(phase).toInt() % n
        val frac = phase - floor(phase)
        // Giữ hình 1 nửa chu kỳ, rồi chuyển sang hình kế tiếp nửa còn lại (mượt, có easing)
        val k = ((frac - 0.5f) / 0.5f).coerceIn(0f, 1f)
        val blend = k * k * (3f - 2f * k)
        val a = MORPH_SHAPES[base]
        val b = MORPH_SHAPES[(base + 1) % n]
        val r = (minOf(size.width, size.height) / 2f) * 0.78f
        val steps = 180
        val path = Path()
        for (i in 0..steps) {
            val t = i.toFloat() / steps * TWO_PI_F
            val rr = r * (a(t) * (1f - blend) + b(t) * blend)
            val x = center.x + rr * cos(t + rot)
            val y = center.y + rr * sin(t + rot)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, color)
    }
}

@Composable
private fun ExpressiveProgressArc(progress: Float, modifier: Modifier, color: Color, strokeWidth: Dp) {
    Canvas(modifier.defaultMinSize(24.dp, 24.dp)) {
        val r = (minOf(size.width, size.height) / 2f) * 0.70f
        val steps = 160
        val last = (steps * progress.coerceIn(0f, 1f)).toInt()
        val path = Path()
        for (i in 0..last) {
            val t = i.toFloat() / steps * TWO_PI_F
            val x = center.x + r * cos(t)
            val y = center.y + r * sin(t)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        rotate(-90f) {
            drawPath(path, color, style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round))
        }
    }
}

/** Các hình mà loading biến đổi qua lại: tròn, vuông bo, ngũ giác, cookie, tia, lục giác. */
private fun morphPolygon(n: Int): (Float) -> Float = { t ->
    val sector = TWO_PI_F / n
    val a = ((t % sector) + sector) % sector - sector / 2f
    val poly = cos(sector / 2f) / cos(a)
    0.55f * poly + 0.45f
}

private fun morphCookie(t: Float): Float = 0.85f + 0.15f * cos(9f * t)

private fun morphBurst(t: Float): Float = 0.75f + 0.25f * abs(cos(4f * t))

private val MORPH_SHAPES: List<(Float) -> Float> = listOf(
    { _: Float -> 1f },
    morphPolygon(4),
    morphPolygon(5),
    ::morphCookie,
    ::morphBurst,
    morphPolygon(6)
)
