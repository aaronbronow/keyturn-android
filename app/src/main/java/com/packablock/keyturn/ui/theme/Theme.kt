package com.packablock.keyturn.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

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
 * Whisper-quiet diagonal pinstripe backdrop inspired by the Zune 30GB radio tile.
 */
@Composable
fun ZunePinstripeBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ZuneBlack),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawLine(
                color = ZuneMagenta.copy(alpha = 0.14f),
                start = Offset(w * 0.15f, 0f),
                end = Offset(w, h * 0.48f),
                strokeWidth = 2f,
            )
            drawLine(
                color = ZuneCobalt.copy(alpha = 0.14f),
                start = Offset(0f, h * 0.12f),
                end = Offset(w, h * 0.72f),
                strokeWidth = 2f,
            )
            drawLine(
                color = ZuneOrange.copy(alpha = 0.10f),
                start = Offset(0f, h * 0.38f),
                end = Offset(w * 0.85f, h),
                strokeWidth = 1.5f,
            )
            drawLine(
                color = Color.White.copy(alpha = 0.05f),
                start = Offset(w * 0.45f, 0f),
                end = Offset(w, h * 0.30f),
                strokeWidth = 1f,
            )
        }
        content()
    }
}
