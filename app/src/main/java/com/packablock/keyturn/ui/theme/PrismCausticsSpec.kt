package com.packablock.keyturn.ui.theme

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PrismBeatsSpec(
    val introSettleMs: Int,
    val introDurationMs: Int,
    val beamFadeEnd: Float,
    val rayAppearStart: Float,
    val rayAppearDuration: Float,
    val raySpreadStart: Float,
    val chromaMixStart: Float,
    val chromaMixDuration: Float,
    val pinstripeFadeStart: Float,
    val driftPeriodMs: Int,
    val shimmerPeriodMs: Int,
)

@Serializable
data class PrismMotionSpec(
    val apertureScaleCoeff: Float,
    val pinstripeParallaxFrac: Float,
    val axialGlideHeightFrac: Float,
    val lateralSwayWidthFrac: Float,
    val breakupWidthBoost: Float,
    val apertureBokehBoost: Float,
    val referenceMinDimension: Float,
    val minWidthScale: Float,
    val maxWidthScale: Float,
)

@Serializable
data class IncidentBeamSpec(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
)

@Serializable
data class GaussianLayerSpec(
    val widthMult: Float,
    val alphaWeight: Float,
)

@Serializable
data class PrismRaySpec(
    val id: String,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val coreWidth: Float,
    val baseAlpha: Float,
    val phaseOffset: Float,
    val driftScale: Float,
    val depth: Float,
    val warmFirst: Boolean,
)

data class ProjectedSegment(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
)

@Serializable
data class PrismCausticsSpec(
    val version: String,
    val beats: PrismBeatsSpec,
    val motion: PrismMotionSpec,
    val incidentBeam: IncidentBeamSpec,
    val gaussianLayers: List<GaussianLayerSpec>,
    val rays: List<PrismRaySpec>,
) {
    fun resolutionWidthScale(minDimensionDp: Float): Float =
        (minDimensionDp / motion.referenceMinDimension).coerceIn(
            motion.minWidthScale,
            motion.maxWidthScale,
        )

    fun projectRay(
        ray: PrismRaySpec,
        pageProgress: Float,
        width: Float,
        height: Float,
    ): ProjectedSegment {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val apertureScale = 1f + pageProgress.coerceIn(0f, 3f) * motion.apertureScaleCoeff * ray.depth
        val x0 = cx + (width * ray.startX - cx) * apertureScale
        val y0 = cy + (height * ray.startY - cy) * apertureScale
        val x1 = cx + (width * ray.endX - cx) * apertureScale
        val y1 = cy + (height * ray.endY - cy) * apertureScale
        return ProjectedSegment(x0, y0, x1, y1)
    }

    /**
     * Liang-Barsky segment-vs-viewport intersection test against [0..width] x [0..height].
     */
    fun segmentIntersectsViewport(
        seg: ProjectedSegment,
        width: Float,
        height: Float,
    ): Boolean {
        val dx = seg.x1 - seg.x0
        val dy = seg.y1 - seg.y0
        var t0 = 0f
        var t1 = 1f
        val p = floatArrayOf(-dx, dx, -dy, dy)
        val q = floatArrayOf(seg.x0, width - seg.x0, seg.y0, height - seg.y0)
        for (i in 0 until 4) {
            if (p[i] == 0f) {
                if (q[i] < 0f) return false
            } else {
                val r = q[i] / p[i]
                if (p[i] < 0f) {
                    if (r > t1) return false
                    if (r > t0) t0 = r
                } else {
                    if (r < t0) return false
                    if (r < t1) t1 = r
                }
            }
        }
        return t0 <= t1
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        const val ASSET_NAME = "prism-caustics.json"

        val Default = PrismCausticsSpec(
            version = "1.0.0",
            beats = PrismBeatsSpec(
                introSettleMs = 160,
                introDurationMs = 1150,
                beamFadeEnd = 0.58f,
                rayAppearStart = 0.06f,
                rayAppearDuration = 0.34f,
                raySpreadStart = 0.08f,
                chromaMixStart = 0.14f,
                chromaMixDuration = 0.52f,
                pinstripeFadeStart = 0.25f,
                driftPeriodMs = 20000,
                shimmerPeriodMs = 13000,
            ),
            motion = PrismMotionSpec(
                apertureScaleCoeff = 0.14f,
                pinstripeParallaxFrac = 0.03f,
                axialGlideHeightFrac = 0.028f,
                lateralSwayWidthFrac = 0.006f,
                breakupWidthBoost = 1.15f,
                apertureBokehBoost = 0.08f,
                referenceMinDimension = 390.0f,
                minWidthScale = 0.85f,
                maxWidthScale = 1.85f,
            ),
            incidentBeam = IncidentBeamSpec(
                startX = 0.14f,
                startY = -0.14f,
                endX = 0.86f,
                endY = 1.14f,
            ),
            gaussianLayers = listOf(
                GaussianLayerSpec(3.80f, 0.045f),
                GaussianLayerSpec(2.90f, 0.065f),
                GaussianLayerSpec(2.15f, 0.095f),
                GaussianLayerSpec(1.55f, 0.135f),
                GaussianLayerSpec(1.08f, 0.185f),
                GaussianLayerSpec(0.70f, 0.240f),
                GaussianLayerSpec(0.38f, 0.310f),
            ),
            rays = listOf(
                PrismRaySpec("upper_right", 0.66f, 0.10f, 0.94f, 0.52f, 7.5f, 0.58f, 0.0f, 1.00f, 0.95f, true),
                PrismRaySpec("upper_left", 0.20f, 0.08f, 0.52f, 0.36f, 6.5f, 0.48f, 1.7f, 0.85f, 1.10f, true),
                PrismRaySpec("far_left", -0.05f, 0.02f, 0.28f, 0.37f, 7.5f, 0.54f, 3.1f, 0.90f, 1.25f, false),
                PrismRaySpec("lower_left", 0.16f, 0.61f, 0.57f, 1.00f, 8.0f, 0.64f, 4.6f, 1.10f, 1.40f, true),
                PrismRaySpec("mid_glint_1", 0.41f, 0.53f, 0.51f, 0.66f, 4.5f, 0.40f, 2.4f, 0.40f, 0.24f, true),
                PrismRaySpec("mid_glint_2", 0.64f, 0.55f, 0.72f, 0.70f, 4.0f, 0.32f, 5.2f, 0.35f, 0.20f, false),
                PrismRaySpec("mid_glint_3", 0.71f, 0.76f, 0.81f, 0.87f, 4.5f, 0.30f, 0.9f, 0.45f, 0.28f, true),
            ),
        )

        fun fromJson(raw: String): PrismCausticsSpec =
            json.decodeFromString(serializer(), raw)

        fun load(context: Context): PrismCausticsSpec =
            runCatching {
                context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use {
                    fromJson(it.readText())
                }
            }.getOrDefault(Default)
    }
}
