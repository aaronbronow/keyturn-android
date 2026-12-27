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
import androidx.compose.ui.platform.LocalContext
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

/**
 * Obsidian backdrop with whisper-quiet diagonal pinstripes enhanced by narrow,
 * left-leaning optical prism dispersion streaks rendered with 100% GPU-native
 * concentric Gaussian feathering (no BlurMaskFilter, reliable on all Android HWUI GPUs).
 *
 * Driven by the shared canonical `prism-caustics.json` specification so beats, timing,
 * framing, and resolution-scaled stroke weights stay aligned across Android and iOS.
 */
@Composable
fun ZunePinstripeBackground(
    modifier: Modifier = Modifier,
    scrollProgressProvider: () -> Float = { 0f },
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val spec = remember(context) { PrismCausticsSpec.load(context) }

    // 0f = single solid grey-white beam; 1f = fully dispersed prism caustics
    val introProgress = remember { Animatable(0f) }

    LaunchedEffect(spec.beats.introSettleMs, spec.beats.introDurationMs) {
        // Let initial Compose frames + window transition finish cleanly before animating
        withFrameNanos { }
        withFrameNanos { }
        delay(spec.beats.introSettleMs.toLong())
        introProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = spec.beats.introDurationMs,
                easing = FastOutSlowInEasing,
            ),
        )
    }

    val transition = rememberInfiniteTransition(label = "prism_dispersion")
    val driftPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = spec.beats.driftPeriodMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "prism_drift_phase",
    )
    val shimmerPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = spec.beats.shimmerPeriodMs, easing = LinearEasing),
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
            val pFadeStart = spec.beats.pinstripeFadeStart
            val pinstripeAlphaScale = ((intro - pFadeStart) / (1f - pFadeStart).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            if (pinstripeAlphaScale > 0.01f) {
                val pinstripeParallax = -pageProgress * (w * spec.motion.pinstripeParallaxFrac)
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
            if (intro < spec.beats.beamFadeEnd) {
                drawIncidentWhiteBeam(spec = spec, intro = intro)
            }

            // 3. Dispersed narrow left-leaning optical prism caustics with aperture parallax
            if (intro > spec.beats.rayAppearStart) {
                for (ray in spec.rays) {
                    drawPrismDispersionRay(
                        spec = spec,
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

private fun DrawScope.drawIncidentWhiteBeam(spec: PrismCausticsSpec, intro: Float) {
    val w = size.width
    val h = size.height
    val beam = spec.incidentBeam
    // Extend well past the top and bottom viewport edges for a continuous solid beam
    val start = Offset(w * beam.startX, h * beam.startY)
    val end = Offset(w * beam.endX, h * beam.endY)

    // Swells outward into a soft Gaussian bloom while fading as caustics split off
    val breakup = (intro / spec.beats.beamFadeEnd.coerceAtLeast(0.01f)).coerceIn(0f, 1f)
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
    spec: PrismCausticsSpec,
    ray: PrismRaySpec,
    intro: Float,
    driftPhase: Float,
    shimmerPhase: Float,
    pageProgress: Float,
) {
    val w = size.width
    val h = size.height

    val projected = spec.projectRay(ray, pageProgress, w, h)
    val targetP0 = Offset(projected.x0, projected.y0)
    val targetP1 = Offset(projected.x1, projected.y1)

    // Origin segment along the central grey-white incident beam so rays visibly fracture out of it
    val beam = spec.incidentBeam
    val beamStart = Offset(w * beam.startX, h * beam.startY)
    val beamEnd = Offset(w * beam.endX, h * beam.endY)
    val spanY = (beam.endY - beam.startY).coerceAtLeast(0.01f)
    val originP0 = lerp(beamStart, beamEnd, ((ray.startY - beam.startY) / spanY).coerceIn(0.05f, 0.90f))
    val originP1 = lerp(beamStart, beamEnd, ((ray.endY - beam.startY) / spanY).coerceIn(0.10f, 0.95f))

    val spreadStart = spec.beats.raySpreadStart
    val spreadT = ((intro - spreadStart) / (1f - spreadStart).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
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
    val axialGlide = sin(driftPhase + ray.phaseOffset) * (h * spec.motion.axialGlideHeightFrac) * ray.driftScale * spreadT
    val lateralSway = cos(driftPhase * 0.5f + ray.phaseOffset) * (w * spec.motion.lateralSwayWidthFrac) * ray.driftScale * spreadT
    val shift = Offset(ux * axialGlide + nx * lateralSway, uy * axialGlide + ny * lateralSway)

    val start = p0 + shift
    val end = p1 + shift

    // Gentle out-of-phase optical breathing + smooth intro alpha ramp
    val breathe = 0.80f + 0.20f * sin(shimmerPhase + ray.phaseOffset * 1.3f)
    val introAlpha = ((intro - spec.beats.rayAppearStart) / spec.beats.rayAppearDuration.coerceAtLeast(0.01f)).coerceIn(0f, 1f)
    val alpha = (ray.baseAlpha * breathe * introAlpha).coerceIn(0.02f, 0.72f)

    // Color saturation emerges from grey-white incident light as the beam splits
    val chromaMix = ((intro - spec.beats.chromaMixStart) / spec.beats.chromaMixDuration.coerceAtLeast(0.01f)).coerceIn(0f, 1f)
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

    // Extra spread during initial breakup + subtle aperture bokeh widening across tabs + resolution scaling
    val widthBoost = (1f + (1f - spreadT) * spec.motion.breakupWidthBoost) * (1f + pageProgress * spec.motion.apertureBokehBoost)
    val minDimDp = minOf(w, h) / density
    val resScale = spec.resolutionWidthScale(minDimDp)
    val coreWidthPx = (ray.coreWidth * resScale * widthBoost).dp.toPx()

    // Draw concentric Gaussian-feathered spectral layers (100% GPU-native, zero BlurMaskFilter)
    for (layer in spec.gaussianLayers) {
        val layerColors = baseSpectrum.map { c ->
            if (c.alpha == 0f) Color.Transparent else c.copy(alpha = (c.alpha * layer.alphaWeight).coerceIn(0f, 1f))
        }
        drawLine(
            brush = Brush.linearGradient(
                colors = layerColors,
                start = start,
                end = end,
            ),
            start = start,
            end = end,
            strokeWidth = coreWidthPx * layer.widthMult,
            cap = StrokeCap.Round,
            blendMode = BlendMode.Screen,
        )
    }
}
