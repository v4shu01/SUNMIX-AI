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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.ui.theme.SunmixThemeMode
import kotlinx.coroutines.delay
import kotlin.math.min

/**
 * Premium opening splash overlay with a transparent Golden Energy Orb, rotating golden energy
 * rings, soft radial glow, "SUNMIX AI" branding, and "BEYOND INTELLIGENCE" tagline.
 * Uses White & Gold on first launch and respects the saved theme on subsequent launches.
 */
@Composable
fun SunmixSplashOverlay(
    themeMode: SunmixThemeMode,
    onFinished: () -> Unit,
) {
    val isDark = themeMode == SunmixThemeMode.BLACK
    val bgTop = if (isDark) Color(0xFF070709) else Color(0xFFFDFBF6)
    val bgBottom = if (isDark) Color(0xFF100E09) else Color(0xFFF4EFE2)
    val titleColor = if (isDark) Color(0xFFFDF8EB) else Color(0xFF18140C)
    val taglineColor = if (isDark) Color(0xFFCBB686) else Color(0xFF7A6330)

    val goldLight = Color(0xFFFDE68A)
    val goldMid = Color(0xFFF59E0B)
    val goldDeep = Color(0xFFD97706)

    val entrance = remember { Animatable(1f) }
    val exitAlpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        // Show orb + SUNMIX AI + BEYOND INTELLIGENCE immediately on frame 0 without blank/logo-only fade delay
        delay(820L)
        exitAlpha.animateTo(0f, animationSpec = tween(260, easing = FastOutSlowInEasing))
        onFinished()
    }

    val infinite = rememberInfiniteTransition(label = "splash_orb")
    val ringA by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "splash_ring_a",
    )
    val ringB by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(5600, easing = LinearEasing), RepeatMode.Restart),
        label = "splash_ring_b",
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "splash_pulse",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = exitAlpha.value }
            .background(Brush.verticalGradient(listOf(bgTop, bgBottom))),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.graphicsLayer {
                val scale = 0.97f + 0.03f * entrance.value
                scaleX = scale
                scaleY = scale
                alpha = entrance.value
            },
        ) {
            // Transparent Golden Energy Orb (no square box!)
            Canvas(modifier = Modifier.size(196.dp)) {
                val d = min(size.width, size.height)
                val c = Offset(size.width / 2f, size.height / 2f)

                // Ambient golden radial glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            goldMid.copy(alpha = if (isDark) 0.42f else 0.30f),
                            goldDeep.copy(alpha = if (isDark) 0.14f else 0.08f),
                            Color.Transparent,
                        ),
                        center = c,
                        radius = d * 0.50f * pulse,
                    ),
                    radius = d * 0.50f * pulse,
                    center = c,
                )

                // Outer dashed golden orbit
                rotate(degrees = ringA * 0.5f, pivot = c) {
                    drawCircle(
                        color = goldMid.copy(alpha = 0.58f),
                        radius = d * 0.43f,
                        center = c,
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
                            cap = StrokeCap.Round,
                        ),
                    )
                }

                // Rotating elliptical energy ring 1
                rotate(degrees = ringA + 28f, pivot = c) {
                    drawOval(
                        brush = Brush.linearGradient(
                            listOf(goldLight, goldMid.copy(alpha = 0.25f), goldDeep)
                        ),
                        topLeft = Offset(c.x - d * 0.40f, c.y - d * 0.20f),
                        size = Size(d * 0.80f, d * 0.40f),
                        style = Stroke(width = 2.6.dp.toPx()),
                    )
                }

                // Counter-rotating elliptical energy ring 2
                rotate(degrees = ringB - 34f, pivot = c) {
                    drawOval(
                        brush = Brush.linearGradient(
                            listOf(goldDeep.copy(alpha = 0.9f), goldLight.copy(alpha = 0.3f), goldMid)
                        ),
                        topLeft = Offset(c.x - d * 0.35f, c.y - d * 0.17f),
                        size = Size(d * 0.70f, d * 0.34f),
                        style = Stroke(width = 2.0.dp.toPx()),
                    )
                }

                // Golden Energy Orb core
                val coreR = d * 0.22f * pulse
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFFFFBEB),
                            Color(0xFFFACC15),
                            goldMid,
                            goldDeep,
                        ),
                        center = Offset(c.x - coreR * 0.24f, c.y - coreR * 0.24f),
                        radius = coreR * 1.28f,
                    ),
                    radius = coreR,
                    center = c,
                )

                // Soft specular glint
                drawCircle(
                    color = Color.White.copy(alpha = 0.48f),
                    radius = coreR * 0.30f,
                    center = Offset(c.x - coreR * 0.25f, c.y - coreR * 0.28f),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "SUNMIX AI",
                style = TextStyle(
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 30.sp,
                    letterSpacing = 2.2.sp,
                    color = titleColor,
                ),
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "BEYOND INTELLIGENCE",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.sp,
                    letterSpacing = 3.2.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = taglineColor,
            )
        }
    }
}
