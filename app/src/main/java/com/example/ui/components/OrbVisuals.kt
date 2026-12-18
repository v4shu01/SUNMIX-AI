package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.OrbPreset
import com.example.ui.theme.SunmixThemeTokens
import kotlin.math.min

/**
 * Glowing rounded-square gradient emblem used in Top Header (34dp),
 * Settings Hero Card (46dp), and Auth Screen (68dp).
 */
@Composable
fun GlowingEmblem(
    size: Dp,
    orb: OrbPreset = SunmixThemeTokens.orb,
    cornerRadius: Dp = size * 0.28f,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "emblem_spin")
    val spin by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "emblem_angle"
    )

    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = if (size >= 40.dp) 18.dp else 12.dp,
                shape = RoundedCornerShape(cornerRadius),
                ambientColor = orb.orbGlow,
                spotColor = orb.orbGlow,
            )
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    colors = listOf(orb.orbA, orb.orbB),
                    start = Offset.Zero,
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                )
            )
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.35f),
                shape = RoundedCornerShape(cornerRadius),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(size * 0.16f)) {
            val d = min(this.size.width, this.size.height)
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            rotate(degrees = spin, pivot = center) {
                drawOval(
                    color = Color.White.copy(alpha = 0.85f),
                    topLeft = Offset(center.x - d * 0.46f, center.y - d * 0.2f),
                    size = Size(d * 0.92f, d * 0.4f),
                    style = Stroke(width = d * 0.085f),
                )
            }
            rotate(degrees = -spin * 0.7f + 60f, pivot = center) {
                drawOval(
                    color = Color.White.copy(alpha = 0.55f),
                    topLeft = Offset(center.x - d * 0.46f, center.y - d * 0.2f),
                    size = Size(d * 0.92f, d * 0.4f),
                    style = Stroke(width = d * 0.06f),
                )
            }
            drawCircle(
                color = Color.White,
                radius = d * 0.16f,
                center = center,
            )
        }
    }
}

/**
 * Interactive centerpiece with 3 animated rings (2 rotating elliptical rings +
 * 1 dashed spinning ring) around a glowing radial core, tap-to-toggle live listening pulse.
 */
@Composable
fun OrbitalHeroStage(
    isListening: Boolean,
    isGenerating: Boolean,
    activeTone: String,
    isSpeaking: Boolean = false,
    orb: OrbPreset = SunmixThemeTokens.orb,
    onToggleListening: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = SunmixThemeTokens.palette
    val infinite = rememberInfiniteTransition(label = "hero_orb")
    val speedFactor = if (isListening || isGenerating || isSpeaking) 0.55f else 1f

    val ringOneAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween((12000 * speedFactor).toInt(), easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring_one",
    )
    val ringTwoAngle by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween((16000 * speedFactor).toInt(), easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring_two",
    )
    val dashedAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween((22000 * speedFactor).toInt(), easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring_dashed",
    )
    val pulse by infinite.animateFloat(
        initialValue = if (isListening) 0.90f else 0.94f,
        targetValue = if (isListening) 1.14f else 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isListening) 720 else 2200,
                easing = FastOutSlowInEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "core_pulse",
    )

    val statusText = when {
        isListening -> "LISTENING LIVE • ${activeTone.uppercase()}"
        isSpeaking -> "SPEAKING • ${activeTone.uppercase()}"
        isGenerating -> "THINKING • ${activeTone.uppercase()}"
        else -> "READY TO ASSIST • ${activeTone.uppercase()}"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(214.dp)
                .testTag("hero_orb_stage")
                .semantics {
                    contentDescription = when {
                        isListening -> "Listening active. Tap to stop."
                        isSpeaking -> "Speaking. Tap to interrupt and listen."
                        else -> "Tap to start continuous voice conversation"
                    }
                }
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = false, color = orb.accent),
                    onClick = onToggleListening,
                )
                .drawBehind {
                    val glowRadius = size.minDimension * 0.48f * pulse
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                orb.orbGlow.copy(alpha = if (palette.isDark) 0.36f else 0.28f),
                                orb.orbB.copy(alpha = if (palette.isDark) 0.14f else 0.10f),
                                Color.Transparent,
                            ),
                            center = center,
                            radius = glowRadius,
                        ),
                        radius = glowRadius,
                        center = center,
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val d = min(size.width, size.height)
                val c = Offset(size.width / 2f, size.height / 2f)

                // Ring 1: Dashed spinning outer ring
                rotate(degrees = dashedAngle, pivot = c) {
                    drawCircle(
                        color = orb.orbA.copy(alpha = if (isListening) 0.85f else 0.48f),
                        radius = d * 0.44f,
                        center = c,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
                            cap = StrokeCap.Round,
                        ),
                    )
                }

                // Ring 2: Rotating tilted elliptical ring A
                rotate(degrees = ringOneAngle + 28f, pivot = c) {
                    drawOval(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                orb.orbA.copy(alpha = 0.92f),
                                orb.orbB.copy(alpha = 0.18f),
                                orb.orbA.copy(alpha = 0.65f),
                            )
                        ),
                        topLeft = Offset(c.x - d * 0.40f, c.y - d * 0.21f),
                        size = Size(d * 0.80f, d * 0.42f),
                        style = Stroke(width = 2.2.dp.toPx()),
                    )
                }

                // Ring 3: Counter-rotating tilted elliptical ring B
                rotate(degrees = ringTwoAngle - 34f, pivot = c) {
                    drawOval(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                orb.orbB.copy(alpha = 0.88f),
                                orb.orbGlow.copy(alpha = 0.22f),
                                orb.orbA.copy(alpha = 0.72f),
                            )
                        ),
                        topLeft = Offset(c.x - d * 0.36f, c.y - d * 0.18f),
                        size = Size(d * 0.72f, d * 0.36f),
                        style = Stroke(width = 1.8.dp.toPx()),
                    )
                }

                // Subtle inner crisp halo
                drawCircle(
                    color = orb.orbGlow.copy(alpha = 0.26f),
                    radius = d * 0.24f * pulse,
                    center = c,
                    style = Stroke(width = 1.dp.toPx()),
                )

                // Glowing radial core
                val coreRadius = d * 0.20f * pulse
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.96f),
                            orb.orbA,
                            orb.orbB.copy(alpha = 0.92f),
                        ),
                        center = Offset(c.x - coreRadius * 0.22f, c.y - coreRadius * 0.22f),
                        radius = coreRadius * 1.25f,
                    ),
                    radius = coreRadius,
                    center = c,
                )

                // Soft specular arc on core
                drawCircle(
                    color = Color.White.copy(alpha = 0.38f),
                    radius = coreRadius * 0.32f,
                    center = Offset(c.x - coreRadius * 0.26f, c.y - coreRadius * 0.28f),
                )
            }

            if (isListening) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = "Listening",
                    tint = if (orb.orbA.luminance() > 0.5f) Color(0xFF06101B) else Color.White,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = orb.name,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.2.sp,
            ),
            color = palette.textPrimary,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = statusText,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 10.5.sp,
                letterSpacing = 1.4.sp,
            ),
            color = if (isListening || isSpeaking || isGenerating) orb.accent else palette.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Animated mini Orb preview used inside the 4-column Live Orb Studio grid in Settings.
 */
@Composable
fun MiniOrbPreview(
    preset: OrbPreset,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "mini_orb_${preset.id}")
    val angle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "mini_spin",
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "mini_pulse",
    )

    Canvas(modifier = modifier.size(size)) {
        val d = min(this.size.width, this.size.height)
        val c = Offset(this.size.width / 2f, this.size.height / 2f)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(preset.orbGlow.copy(alpha = 0.34f), Color.Transparent),
                center = c,
                radius = d * 0.50f,
            ),
            radius = d * 0.50f,
            center = c,
        )

        rotate(degrees = angle, pivot = c) {
            drawCircle(
                color = preset.orbA.copy(alpha = 0.78f),
                radius = d * 0.41f,
                center = c,
                style = Stroke(
                    width = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f),
                ),
            )
        }

        val coreR = d * 0.25f * pulse
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color.White.copy(alpha = 0.9f), preset.orbA, preset.orbB),
                center = Offset(c.x - coreR * 0.2f, c.y - coreR * 0.2f),
                radius = coreR * 1.3f,
            ),
            radius = coreR,
            center = c,
        )
    }
}

/**
 * Elevated center Live Orb for the 5-slot Bottom Dock with spinning ring + pulsing core + mic icon.
 */
@Composable
fun DockCenterOrb(
    isListening: Boolean,
    orb: OrbPreset = SunmixThemeTokens.orb,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "dock_orb")
    val spin by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isListening) 2600 else 6500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "dock_spin",
    )
    val pulse by infinite.animateFloat(
        initialValue = if (isListening) 0.90f else 0.95f,
        targetValue = if (isListening) 1.12f else 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (isListening) 650 else 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dock_pulse",
    )

    val iconTint = if (orb.orbA.luminance() > 0.56f && orb.orbB.luminance() > 0.45f) {
        Color(0xFF04070D)
    } else {
        Color.White
    }

    Box(
        modifier = modifier
            .size(60.dp)
            .testTag("dock_center_orb")
            .semantics {
                contentDescription = if (isListening) "Stop voice input" else "Activate live voice orb"
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 34.dp, color = orb.accent),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val d = min(size.width, size.height)
            val c = Offset(size.width / 2f, size.height / 2f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orb.orbGlow.copy(alpha = if (isListening) 0.55f else 0.36f), Color.Transparent),
                    center = c,
                    radius = d * 0.50f * pulse,
                ),
                radius = d * 0.50f * pulse,
                center = c,
            )

            rotate(degrees = spin, pivot = c) {
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(orb.orbA, orb.orbB, orb.orbGlow.copy(alpha = 0.2f), orb.orbA)
                    ),
                    radius = d * 0.43f,
                    center = c,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }

            val coreR = d * 0.36f * pulse
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(orb.orbA, orb.orbB),
                    start = Offset(c.x - coreR, c.y - coreR),
                    end = Offset(c.x + coreR, c.y + coreR),
                ),
                radius = coreR,
                center = c,
            )
        }

        Icon(
            imageVector = Icons.Rounded.Mic,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(23.dp),
        )
    }
}
