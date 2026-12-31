package com.localfm.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Loading "fourRotatingDots": 4 chấm tròn quay quanh tâm (giống hiệu ứng của gói
 * loading_animation_widget bên Flutter). Dùng màu [color], mặc định là trắng.
 */
@Composable
fun FourRotatingDotsLoader(
    modifier: Modifier = Modifier.size(40.dp),
    color: Color = Color.White,
    periodMillis: Int = 1400
) {
    val t = rememberInfiniteTransition(label = "four-dots")
    val angle by t.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(periodMillis, easing = LinearEasing)),
        label = "four-dots-angle"
    )
    Canvas(modifier) {
        val orbit = size.minDimension * 0.27f
        val dotRadius = size.minDimension * 0.09f
        val c = center
        for (i in 0 until 4) {
            val a = Math.toRadians((angle + i * 90.0)).toFloat()
            drawCircle(color, dotRadius, Offset(c.x + orbit * cos(a), c.y + orbit * sin(a)))
        }
    }
}
