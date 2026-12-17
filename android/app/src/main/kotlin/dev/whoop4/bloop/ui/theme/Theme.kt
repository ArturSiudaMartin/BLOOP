package dev.whoop4.bloop.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Typeface
import androidx.compose.ui.unit.sp

/**
 * Bloop palette, in the style of wearable-coach apps: a near-black, slightly blue-grey background, flat slate cards,
 * neon traffic-light colours for recovery, a blue for strain and a pale steel blue for sleep.
 */
object BloopColors {
    val Background = Color(0xFF080B0D)
    val BackgroundTop = Color(0xFF1A2429)      // top of the page gradient
    val Surface = Color(0xFF141B1F)
    val SurfaceHigh = Color(0xFF1F292E)
    val Outline = Color(0xFF26323A)
    val OnSurface = Color(0xFFF5F7F8)
    val Muted = Color(0xFF8A99A3)
    val Recovery = Color(0xFF16EC6A)   // high recovery / good
    val Caution = Color(0xFFFFDE1A)    // moderate
    val Gold = Color(0xFFE8B730)       // "tap this" highlight (save button ring)
    val Strain = Color(0xFFFF2D46)     // low recovery / warning red
    val Exertion = Color(0xFF1E9BFF)   // the strain score itself
    val Sleep = Color(0xFF8FB3CC)
    val Live = Color(0xFFFF5A4F)

    /** The page background: a soft slate glow at the top fading to black. */
    val PageBrush = Brush.verticalGradient(0f to BackgroundTop, 0.45f to Background, 1f to Background)
}

/** Condensed bold for big numbers and caps labels, like a sports display. */
val Condensed = FontFamily(Typeface(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)))

private val scheme = darkColorScheme(
    primary = BloopColors.Recovery,
    onPrimary = BloopColors.Background,
    secondary = BloopColors.Exertion,
    tertiary = BloopColors.Sleep,
    error = BloopColors.Strain,
    background = BloopColors.Background,
    onBackground = BloopColors.OnSurface,
    surface = BloopColors.Surface,
    onSurface = BloopColors.OnSurface,
    surfaceVariant = BloopColors.SurfaceHigh,
    onSurfaceVariant = BloopColors.Muted,
    surfaceContainer = BloopColors.Surface,
    outline = BloopColors.Outline,
)

private val typography = Typography(
    displayLarge = TextStyle(fontFamily = Condensed, fontSize = 64.sp, letterSpacing = (-1).sp),
    headlineMedium = TextStyle(fontFamily = Condensed, fontSize = 26.sp, letterSpacing = 0.5.sp),
    titleLarge = TextStyle(fontFamily = Condensed, fontSize = 22.sp, letterSpacing = 1.5.sp),
    titleMedium = TextStyle(fontFamily = Condensed, fontSize = 17.sp, letterSpacing = 0.6.sp),
    bodyLarge = TextStyle(fontFamily = Condensed, fontSize = 18.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelSmall = TextStyle(fontFamily = Condensed, fontSize = 12.sp, letterSpacing = 1.4.sp),
)

@Composable
fun BloopTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
