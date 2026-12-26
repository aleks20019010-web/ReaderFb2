package com.nightread.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal object CoverPulseEffect {
    const val CYCLE_DURATION_MS = 3000
    const val MIN_SCALE = 1.0f
    const val MAX_SCALE = 1.03f
    const val MIN_GLOW_ALPHA = 0.25f
    const val MAX_GLOW_ALPHA = 0.55f

    const val GLINT_START_PHASE = 0.39f
    const val GLINT_END_PHASE = 0.65f

    private fun wrapPhase(phase: Float): Float {
        val mod = phase % 1f
        return if (mod < 0f) mod + 1f else mod
    }

    fun normalizedWave(phase: Float): Float {
        val p = wrapPhase(phase)
        return ((1f - cos(2f * PI.toFloat() * p)) * 0.5f).coerceIn(0f, 1f)
    }

    fun pulseScale(phase: Float): Float {
        return MIN_SCALE + (MAX_SCALE - MIN_SCALE) * normalizedWave(phase)
    }

    fun glowAlpha(phase: Float): Float {
        return MIN_GLOW_ALPHA + (MAX_GLOW_ALPHA - MIN_GLOW_ALPHA) * normalizedWave(phase)
    }

    fun glintProgress(phase: Float): Float {
        val p = wrapPhase(phase)
        if (p < GLINT_START_PHASE || p > GLINT_END_PHASE) return -1f
        val linear = ((p - GLINT_START_PHASE) / (GLINT_END_PHASE - GLINT_START_PHASE)).coerceIn(0f, 1f)
        return linear * linear * (3f - 2f * linear)
    }

    fun glintEnvelope(progress: Float): Float {
        if (progress <= 0f || progress >= 1f) return 0f
        return sin(PI.toFloat() * progress).coerceIn(0f, 1f)
    }
}

@Composable
internal fun rememberCoverPulsePhase(): State<Float> {
    val infiniteTransition = rememberInfiniteTransition(label = "cover_pulse_transition")
    return infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = CoverPulseEffect.CYCLE_DURATION_MS,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "cover_pulse_phase"
    )
}

internal fun DrawScope.drawCoverPeakGlint(
    progress: Float,
    tint: Color = Color.White
) {
    if (progress !in 0f..1f) return
    val envelope = CoverPulseEffect.glintEnvelope(progress)
    if (envelope <= 0.005f) return

    val dx = 0.82f
    val dy = 0.57f
    val span = size.width * dx + size.height * dy
    if (span <= 0f) return

    val bandHalfWidth = maxOf(size.width, size.height) * 0.26f
    val travelStart = -bandHalfWidth
    val travelEnd = span + bandHalfWidth
    val centerDist = travelStart + (travelEnd - travelStart) * progress

    val startDist = centerDist - bandHalfWidth
    val endDist = centerDist + bandHalfWidth

    drawRect(
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.00f to Color.Transparent,
                0.25f to tint.copy(alpha = 0.08f * envelope),
                0.45f to tint.copy(alpha = 0.34f * envelope),
                0.50f to tint.copy(alpha = 0.50f * envelope),
                0.55f to tint.copy(alpha = 0.34f * envelope),
                0.75f to tint.copy(alpha = 0.08f * envelope),
                1.00f to Color.Transparent
            ),
            start = Offset(startDist * dx, startDist * dy),
            end = Offset(endDist * dx, endDist * dy)
        )
    )
}
