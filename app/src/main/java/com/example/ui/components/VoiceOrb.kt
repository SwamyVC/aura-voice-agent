package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.data.model.VoiceState
import com.example.ui.theme.AmbientEmerald
import com.example.ui.theme.BrightMagenta
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.GlowingPurple
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.WarmAmber
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun VoiceOrb(
    state: VoiceState,
    amplitude: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    orbSizeDp: Float = 148f
) {
    val infiniteTransition = rememberInfiniteTransition(label = "orb_hud")

    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "hud_rotation"
    )

    val fastRotation by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fast_rotation"
    )

    val idlePulse by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "idlePulse"
    )

    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    val animatedAmp = remember { Animatable(0f) }
    LaunchedEffect(amplitude) {
        animatedAmp.animateTo(
            targetValue = amplitude.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 90, easing = FastOutSlowInEasing)
        )
    }

    val (primaryGlow, secondaryGlow) = when (state) {
        VoiceState.IDLE -> NeonCyan to ElectricBlue
        VoiceState.REQUESTING_PERMISSION -> WarmAmber to NeonCyan
        VoiceState.LISTENING -> NeonCyan to AmbientEmerald
        VoiceState.TRANSCRIBING -> ElectricBlue to GlowingPurple
        VoiceState.PLANNING -> GlowingPurple to NeonCyan
        VoiceState.PROCESSING -> GlowingPurple to BrightMagenta
        VoiceState.AWAITING_APPROVAL -> WarmAmber to CrimsonRed
        VoiceState.SPEAKING -> AmbientEmerald to NeonCyan
        VoiceState.ERROR -> CrimsonRed to BrightMagenta
    }

    val desc = when (state) {
        VoiceState.IDLE -> "Tap to speak to Aura"
        VoiceState.LISTENING -> "Listening. Tap to stop."
        VoiceState.SPEAKING -> "Speaking. Tap to interrupt."
        VoiceState.AWAITING_APPROVAL -> "Approval required"
        else -> "Processing request"
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(orbSizeDp.dp)
            .clip(CircleShape)
            .semantics { contentDescription = desc }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = primaryGlow),
                onClick = onClick
            )
            .testTag("voice_orb_button")
    ) {
        Canvas(modifier = Modifier.size((orbSizeDp - 6f).dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.width * 0.30f

            val dynamicScale = when (state) {
                VoiceState.LISTENING -> 1.0f + (animatedAmp.value * 0.28f)
                VoiceState.SPEAKING -> 1.0f + (animatedAmp.value * 0.20f) + ((idlePulse - 1f) * 0.5f)
                VoiceState.IDLE -> idlePulse
                else -> 1.0f
            }

            // Concentric JARVIS HUD outer radial ticks
            rotate(degrees = if (state == VoiceState.IDLE) rotation else fastRotation, pivot = center) {
                val tickRadius = size.width * 0.45f
                val tickCount = 24
                for (i in 0 until tickCount) {
                    val angle = (i * (360f / tickCount)) * (PI / 180.0)
                    val isMajor = i % 6 == 0
                    val innerR = tickRadius - (if (isMajor) 7.dp.toPx() else 3.5.dp.toPx())
                    val start = Offset(
                        center.x + (cos(angle) * innerR).toFloat(),
                        center.y + (sin(angle) * innerR).toFloat()
                    )
                    val end = Offset(
                        center.x + (cos(angle) * tickRadius).toFloat(),
                        center.y + (sin(angle) * tickRadius).toFloat()
                    )
                    drawLine(
                        color = primaryGlow.copy(alpha = if (isMajor) 0.72f else 0.28f),
                        start = start,
                        end = end,
                        strokeWidth = if (isMajor) 2.dp.toPx() else 1.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            // Outer ambient halo
            val outerRadius = baseRadius * 1.48f * dynamicScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = if (state == VoiceState.LISTENING) 0.46f else 0.24f),
                        secondaryGlow.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = outerRadius
                ),
                radius = outerRadius,
                center = center
            )

            // Segmented tactical HUD arc ring
            val arcRadius = baseRadius * 1.24f
            rotate(degrees = fastRotation, pivot = center) {
                for (seg in 0..2) {
                    drawArc(
                        color = primaryGlow.copy(alpha = 0.55f),
                        startAngle = seg * 120f + 12f,
                        sweepAngle = 72f,
                        useCenter = false,
                        topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                        size = Size(arcRadius * 2f, arcRadius * 2f),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            // Core glowing orb
            val coreRadius = baseRadius * dynamicScale
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = 0.92f),
                        secondaryGlow.copy(alpha = 0.78f),
                        Color(0xFF070C17)
                    ),
                    center = center,
                    radius = coreRadius
                ),
                radius = coreRadius,
                center = center
            )

            // Thin crisp inner ring
            drawCircle(
                color = Color.White.copy(alpha = 0.35f),
                radius = coreRadius,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )

            // Active waveform curves
            val waveWidth = size.width * 0.58f
            val startX = center.x - (waveWidth / 2f)
            val waveAmp = when (state) {
                VoiceState.LISTENING -> 12.dp.toPx() * (0.35f + animatedAmp.value * 0.65f)
                VoiceState.SPEAKING -> 10.dp.toPx() * idlePulse
                VoiceState.PLANNING, VoiceState.PROCESSING, VoiceState.TRANSCRIBING -> 6.dp.toPx()
                VoiceState.AWAITING_APPROVAL -> 4.dp.toPx()
                VoiceState.IDLE -> 3.dp.toPx()
                else -> 2.dp.toPx()
            }

            for (w in 0 until 2) {
                val wavePath = Path()
                val offsetPhase = wavePhase + (w * PI.toFloat() / 2f)
                val points = 30
                for (i in 0..points) {
                    val progress = i.toFloat() / points
                    val x = startX + (progress * waveWidth)
                    val envelope = sin(progress * PI.toFloat())
                    val y = center.y + (sin((progress * 4 * PI.toFloat()) + offsetPhase) * waveAmp * envelope)
                    if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                }
                drawPath(
                    path = wavePath,
                    color = if (w == 0) Color.White.copy(alpha = 0.92f) else primaryGlow.copy(alpha = 0.8f),
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }
    }
}
