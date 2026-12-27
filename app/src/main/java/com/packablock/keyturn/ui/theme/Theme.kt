package com.packablock.keyturn.ui.theme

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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

val ZuneBlack = Color(0xFF050507)
val ZuneSurface = Color(0xFF111318)
val ZuneHairline = Color(0xFF20242E)
val ZuneInkPrimary = Color(0xFFFFFFFF)
val ZuneInkMuted = Color(0xFF757B87)
val ZuneMagenta = Color(0xFFE4007C)
val ZuneOrange = Color(0xFFFF5A1F)
val ZuneCobalt = Color(0xFF2563EB)
val ZuneAllowGreen = Color(0xFF16A34A)
val ZuneDenyRed = Color(0xFFDC2626)

// Optical prism dispersion spectrum stops + coherent incident grey-white beam
private val PrismIncidentLight = Color(0xFFD8DEE9)
private val PrismViolet = Color(0xFF3A36F0)
private val PrismCyan = Color(0xFF00CCFF)
private val PrismEmerald = Color(0xFF22EA62)
private val PrismAmber = Color(0xFFFFDA1A)
private val PrismFlame = Color(0xFFFF450A)

val ZuneGradientBrush = Brush.verticalGradient(
    colors = listOf(ZuneMagenta, ZuneOrange),
)

private val ZuneColorScheme = darkColorScheme(
    primary = ZuneMagenta,
    onPrimary = ZuneInkPrimary,
    primaryContainer = ZuneSurface,
    onPrimaryContainer = ZuneInkPrimary,
    secondary = ZuneOrange,
    onSecondary = ZuneInkPrimary,
    error = ZuneDenyRed,
    onError = ZuneInkPrimary,
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFEE2E2),
    background = ZuneBlack,
    onBackground = ZuneInkPrimary,
    surface = ZuneSurface,
    onSurface = ZuneInkPrimary,
    surfaceVariant = Color(0xFF181B22),
    onSurfaceVariant = ZuneInkMuted,
    outline = ZuneHairline,
)

private val ZuneShapes = Shapes(
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(2.dp),
    large = RoundedCornerShape(2.dp),
    extraLarge = RoundedCornerShape(2.dp),
)

@Composable
fun KeyturnTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = ZuneColorScheme,
        shapes = ZuneShapes,
        content = content,
    )
}

private data class PrismRaySpec(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val coreWidthDp: Float,
    val baseAlpha: Float,
    val phaseOffset: Float,
    val driftScale: Float,
    val depth: Float,
    val warmFirst: Boolean,
)

// Concentric Gaussian width multipliers and alpha weights (100% GPU-native, no BlurMaskFilter)
private val GaussianLayers = listOf(
    3.80f to 0.045f,
    2.90f to 0.065f,
    2.15f to 0.095f,
    1.55f to 0.135f,
    1.08f to 0.185f,
    0.70f to 0.240f,
    0.38f to 0.310f,
)

/**
 * Horizontally flipped (left-leaning `\`) narrow optical prism caustics + faint midground
 * refractions. Each ray carries a parallax depth weight so swiping across tabs opens the
 * aperture and spreads the caustics smoothly apart.
 */
private val PrismRays = listOf(
    // Far-right warm flame-to-emerald caustic sweeping off the right edge
    PrismRaySpec(
        startX = 0.78f, startY = 0.06f,
        endX = 1.06f, endY = 0.50f,
        coreWidthDp = 7.5f, baseAlpha = 0.58f,
        phaseOffset = 0.0f, driftScale = 1.0f, depth = 1.35f, warmFirst = true,
    ),
    // Upper-left rainbow dispersion flare
    PrismRaySpec(
        startX = 0.20f, startY = 0.08f,
        endX = 0.52f, endY = 0.36f,
        coreWidthDp = 6.5f, baseAlpha = 0.48f,
        phaseOffset = 1.7f, driftScale = 0.85f, depth = 1.10f, warmFirst = true,
    ),
    // Far-left steep cobalt-cyan lens beam
    PrismRaySpec(
        startX = -0.05f, startY = 0.02f,
        endX = 0.28f, endY = 0.37f,
        coreWidthDp = 7.5f, baseAlpha = 0.54f,
        phaseOffset = 3.1f, driftScale = 0.9f, depth = 1.25f, warmFirst = false,
    ),
    // Lower-left hero prism rainbow caustic
    PrismRaySpec(
        startX = 0.16f, startY = 0.61f,
        endX = 0.57f, endY = 1.00f,
        coreWidthDp = 8.0f, baseAlpha = 0.64f,
        phaseOffset = 4.6f, driftScale = 1.1f, depth = 1.40f, warmFirst = true,
    ),
    // Distant midground optical micro-glints (low depth so they stay anchored far back)
    PrismRaySpec(
        startX = 0.41f, startY = 0.53f,
        endX = 0.51f, endY = 0.66f,
        coreWidthDp = 4.5f, baseAlpha = 0.40f,
        phaseOffset = 2.4f, driftScale = 0.40f, depth = 0.24f, warmFirst = true,
    ),
    PrismRaySpec(
        startX = 0.64f, startY = 0.55f,
        endX = 0.72f, endY = 0.70f,
        coreWidthDp = 4.0f, baseAlpha = 0.32f,
        phaseOffset = 5.2f, driftScale = 0.35f, depth = 0.20f, warmFirst = false,
    ),
    PrismRaySpec(
        startX = 0.71f, startY = 0.76f,
        endX = 0.81f, endY = 0.87f,
        coreWidthDp = 4.5f, baseAlpha = 0.30f,
        phaseOffset = 0.9f, driftScale = 0.45f, depth = 0.28f, warmFirst = true,
    ),
)

/**
 * Obsidian backdrop with whisper-quiet diagonal pinstripes enhanced by narrow,
 * left-leaning optical prism dispersion streaks rendered with 100% GPU-native
 * concentric Gaussian feathering (no BlurMaskFilter, reliable on all Android HWUI GPUs).
 *
 * On app start, waits for initial UI frames to render cleanly, then eases a single
 * solid grey-white beam extending beyond the viewport through a brief optical bloom
 * into the dispersed prism caustics.
 *
 * [scrollProgressProvider] supplies continuous HorizontalPager tab progress (0f..3f)
 * read purely inside Canvas DrawScope: swiping between tabs drives a parallax +
 * aperture zoom effect that smoothly spreads the caustics further apart.
 */
@Composable
fun ZunePinstripeBackground(
    modifier: Modifier = Modifier,
    scrollProgressProvider: () -> Float = { 0f },
    content: @Composable () -> Unit,
) {
    // 0f = single solid grey-white beam; 1f = fully dispersed prism caustics
    val introProgress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        // Let initial Compose frames + window transition finish cleanly before animating
        withFrameNanos { }
        withFrameNanos { }
        delay(160L)
        introProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = 1_150,
                easing = FastOutSlowInEasing,
            ),
        )
    }

    val transition = rememberInfiniteTransition(label = "prism_dispersion")
    val driftPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 20_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "prism_drift_phase",
    )
    val shimmerPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 13_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "prism_shimmer_phase",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ZuneBlack),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val intro = introProgress.value.coerceIn(0f, 1f)
            val phaseA = driftPhase
            val phaseB = shimmerPhase
            val pageProgress = scrollProgressProvider().coerceIn(0f, 3f)

            // 1. Subtle diagonal Zune pinstripe hairlines (fade in as the beam disperses)
            val pinstripeAlphaScale = ((intro - 0.25f) / 0.75f).coerceIn(0f, 1f)
            if (pinstripeAlphaScale > 0.01f) {
                val pinstripeParallax = -pageProgress * (w * 0.03f)
                drawLine(
                    color = ZuneMagenta.copy(alpha = 0.07f * pinstripeAlphaScale),
                    start = Offset(w * 0.15f + pinstripeParallax, 0f),
                    end = Offset(w + pinstripeParallax, h * 0.48f),
                    strokeWidth = 1.2f,
                )
                drawLine(
                    color = ZuneCobalt.copy(alpha = 0.08f * pinstripeAlphaScale),
                    start = Offset(pinstripeParallax, h * 0.12f),
                    end = Offset(w + pinstripeParallax, h * 0.72f),
                    strokeWidth = 1.2f,
                )
                drawLine(
                    color = ZuneOrange.copy(alpha = 0.06f * pinstripeAlphaScale),
                    start = Offset(pinstripeParallax, h * 0.38f),
                    end = Offset(w * 0.85f + pinstripeParallax, h),
                    strokeWidth = 1.0f,
                )
            }

            // 2. Startup solid grey-white beam extending past viewport that blooms & splits
            if (intro < 0.58f) {
                drawIncidentWhiteBeam(intro = intro)
            }

            // 3. Dispersed narrow left-leaning optical prism caustics with aperture parallax
            if (intro > 0.06f) {
                for (ray in PrismRays) {
                    drawPrismDispersionRay(
                        ray = ray,
                        intro = intro,
                        driftPhase = phaseA,
                        shimmerPhase = phaseB,
                        pageProgress = pageProgress,
                    )
                }
            }
        }
        content()
    }
}

private fun DrawScope.drawIncidentWhiteBeam(intro: Float) {
    val w = size.width
    val h = size.height
    // Extend well past the top and bottom viewport edges for a continuous solid beam
    val start = Offset(w * 0.14f, -h * 0.14f)
    val end = Offset(w * 0.86f, h * 1.14f)

    // 0.0 -> 0.58: swells outward into a soft Gaussian bloom while fading as caustics split off
    val breakup = (intro / 0.58f).coerceIn(0f, 1f)
    val fadeOut = (1f - breakup * breakup).coerceIn(0f, 1f)
    val baseWidthPx = (3.5f + breakup * 14f).dp.toPx()

    val beamLayers = listOf(
        4.6f to 0.07f,
        3.2f to 0.11f,
        2.0f to 0.18f,
        1.2f to 0.30f,
        0.55f to 0.62f,
    )
    for ((widthMult, weight) in beamLayers) {
        val color = if (widthMult <= 0.6f) Color.White else PrismIncidentLight
        drawLine(
            color = color.copy(alpha = (weight * fadeOut).coerceIn(0f, 0.85f)),
            start = start,
            end = end,
            strokeWidth = baseWidthPx * widthMult,
            cap = StrokeCap.Butt,
            blendMode = BlendMode.Screen,
        )
    }
}

private fun DrawScope.drawPrismDispersionRay(
    ray: PrismRaySpec,
    intro: Float,
    driftPhase: Float,
    shimmerPhase: Float,
    pageProgress: Float,
) {
    val w = size.width
    val h = size.height
    val center = Offset(w * 0.5f, h * 0.5f)

    // Pure depth-weighted aperture / zoom-lens expansion: foreground (long) caustics
    // expand strongly outward as you swipe across tabs (0 -> 3), while distant (short)
    // micro-glints stay nearly anchored far back with zero opposing-axis cancellation.
    val apertureScale = 1f + pageProgress * 0.20f * ray.depth

    fun projectPoint(nxFrac: Float, nyFrac: Float): Offset {
        val raw = Offset(w * nxFrac, h * nyFrac)
        val fromCenter = raw - center
        return center + Offset(
            x = fromCenter.x * apertureScale,
            y = fromCenter.y * apertureScale,
        )
    }

    val targetP0 = projectPoint(ray.startX, ray.startY)
    val targetP1 = projectPoint(ray.endX, ray.endY)

    // Origin segment along the central grey-white incident beam so rays visibly fracture out of it
    val beamStart = Offset(w * 0.14f, -h * 0.14f)
    val beamEnd = Offset(w * 0.86f, h * 1.14f)
    val originP0 = lerp(beamStart, beamEnd, ((ray.startY + 0.14f) / 1.28f).coerceIn(0.05f, 0.90f))
    val originP1 = lerp(beamStart, beamEnd, ((ray.endY + 0.14f) / 1.28f).coerceIn(0.10f, 0.95f))

    val spreadT = ((intro - 0.08f) / 0.92f).coerceIn(0f, 1f)
    val p0 = lerp(originP0, targetP0, spreadT)
    val p1 = lerp(originP1, targetP1, spreadT)

    val dx = p1.x - p0.x
    val dy = p1.y - p0.y
    val len = hypot(dx, dy).coerceAtLeast(1f)

    val ux = dx / len
    val uy = dy / len
    val nx = -uy
    val ny = ux

    // Slow axial glide + micro lateral lens sway (blends in as intro completes)
    val axialGlide = sin(driftPhase + ray.phaseOffset) * (h * 0.028f) * ray.driftScale * spreadT
    val lateralSway = cos(driftPhase * 0.5f + ray.phaseOffset) * (w * 0.006f) * ray.driftScale * spreadT
    val shift = Offset(ux * axialGlide + nx * lateralSway, uy * axialGlide + ny * lateralSway)

    val start = p0 + shift
    val end = p1 + shift

    // Gentle out-of-phase optical breathing + smooth intro alpha ramp
    val breathe = 0.80f + 0.20f * sin(shimmerPhase + ray.phaseOffset * 1.3f)
    val introAlpha = ((intro - 0.06f) / 0.34f).coerceIn(0f, 1f)
    val alpha = (ray.baseAlpha * breathe * introAlpha).coerceIn(0.02f, 0.72f)

    // Color saturation emerges from grey-white incident light as the beam splits
    val chromaMix = ((intro - 0.14f) / 0.52f).coerceIn(0f, 1f)
    fun disperseColor(target: Color, weight: Float): Color {
        val mixed = lerp(PrismIncidentLight, target, chromaMix)
        return mixed.copy(alpha = (alpha * weight).coerceIn(0f, 1f))
    }

    val baseSpectrum = if (ray.warmFirst) {
        listOf(
            Color.Transparent,
            disperseColor(PrismFlame, 0.78f),
            disperseColor(ZuneOrange, 1.00f),
            disperseColor(PrismAmber, 0.96f),
            disperseColor(PrismEmerald, 0.92f),
            disperseColor(PrismCyan, 0.86f),
            disperseColor(ZuneCobalt, 0.78f),
            disperseColor(PrismViolet, 0.48f),
            Color.Transparent,
        )
    } else {
        listOf(
            Color.Transparent,
            disperseColor(PrismCyan, 0.92f),
            disperseColor(ZuneCobalt, 0.95f),
            disperseColor(PrismViolet, 0.72f),
            disperseColor(PrismEmerald, 0.45f),
            Color.Transparent,
        )
    }

    // Extra spread during initial breakup + subtle aperture bokeh widening across tabs
    val widthBoost = (1f + (1f - spreadT) * 1.15f) * (1f + pageProgress * 0.08f)
    val coreWidthPx = (ray.coreWidthDp * widthBoost).dp.toPx()

    // Draw concentric Gaussian-feathered spectral layers (100% GPU-native, zero BlurMaskFilter)
    for ((widthMult, layerWeight) in GaussianLayers) {
        val layerColors = baseSpectrum.map { c ->
            if (c.alpha == 0f) Color.Transparent else c.copy(alpha = (c.alpha * layerWeight).coerceIn(0f, 1f))
        }
        drawLine(
            brush = Brush.linearGradient(
                colors = layerColors,
                start = start,
                end = end,
            ),
            start = start,
            end = end,
            strokeWidth = coreWidthPx * widthMult,
            cap = StrokeCap.Round,
            blendMode = BlendMode.Screen,
        )
    }
}
