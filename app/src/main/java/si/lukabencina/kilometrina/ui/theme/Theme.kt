package si.lukabencina.kilometrina.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

private val Navy = Color(0xFF0D1A33)
private val Blue = Color(0xFF2456D6)

// The page is pale blue and every container is a white tile on it. The tertiary container is the
// dark tile, used once per screen for the month or the main secondary action.
private val LightColors = lightColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC9D8FA),
    onPrimaryContainer = Navy,
    inversePrimary = Color(0xFF8FB1FF),
    secondary = Color(0xFF3D5A9E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E4FC),
    onSecondaryContainer = Navy,
    tertiary = Navy,
    onTertiary = Color.White,
    tertiaryContainer = Navy,
    onTertiaryContainer = Color.White,
    background = Color(0xFFE9EEF8),
    onBackground = Navy,
    surface = Color(0xFFE9EEF8),
    onSurface = Navy,
    surfaceVariant = Color(0xFFDFE7F6),
    onSurfaceVariant = Color(0xFF55627A),
    surfaceTint = Blue,
    inverseSurface = Navy,
    inverseOnSurface = Color.White,
    outline = Color(0xFF7A879E),
    outlineVariant = Color(0xFFD5DDEC),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFDCE3F0),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFDFE7F6),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FB1FF),
    onPrimary = Color(0xFF0A1C46),
    primaryContainer = Color(0xFF2A4180),
    onPrimaryContainer = Color(0xFFE1E9FF),
    inversePrimary = Blue,
    secondary = Color(0xFFB3C6F2),
    onSecondary = Color(0xFF12234D),
    secondaryContainer = Color(0xFF2A3B66),
    onSecondaryContainer = Color(0xFFE1E9FF),
    tertiary = Color(0xFFEEF2FB),
    onTertiary = Navy,
    tertiaryContainer = Color(0xFF26365F),
    onTertiaryContainer = Color(0xFFF2F5FD),
    background = Color(0xFF0C1220),
    onBackground = Color(0xFFEEF2FB),
    surface = Color(0xFF0C1220),
    onSurface = Color(0xFFEEF2FB),
    surfaceVariant = Color(0xFF2A3757),
    onSurfaceVariant = Color(0xFFA7B3CA),
    surfaceTint = Color(0xFF8FB1FF),
    inverseSurface = Color(0xFFEEF2FB),
    inverseOnSurface = Navy,
    outline = Color(0xFF8391AB),
    outlineVariant = Color(0xFF2F3C5C),
    surfaceBright = Color(0xFF2A3757),
    surfaceDim = Color(0xFF0C1220),
    surfaceContainerLowest = Color(0xFF18223A),
    surfaceContainerLow = Color(0xFF18223A),
    surfaceContainer = Color(0xFF18223A),
    surfaceContainerHigh = Color(0xFF1F2B47),
    surfaceContainerHighest = Color(0xFF2A3757),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(14.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val AppFont: FontFamily = FontFamily.Default

private fun heading(size: Int, line: Int, spacing: TextUnit) = TextStyle(
    fontFamily = AppFont, fontWeight = FontWeight.SemiBold, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing,
)

private val AppTypography = Typography().run {
    fun TextStyle.plain() = copy(fontFamily = AppFont, letterSpacing = 0.sp)
    Typography(
        displayLarge = heading(60, 64, (-0.045).em),
        displayMedium = heading(46, 50, (-0.045).em),
        displaySmall = heading(34, 38, (-0.04).em),
        headlineLarge = heading(32, 38, (-0.03).em),
        headlineMedium = heading(28, 34, (-0.03).em),
        headlineSmall = heading(24, 30, (-0.025).em),
        titleLarge = heading(21, 27, (-0.02).em),
        titleMedium = heading(16, 21, 0.em),
        titleSmall = heading(14, 19, 0.em),
        bodyLarge = bodyLarge.plain(),
        bodyMedium = bodyMedium.plain(),
        bodySmall = bodySmall.plain().copy(fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = labelLarge.plain().copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
        labelMedium = labelMedium.plain().copy(fontSize = 13.sp, lineHeight = 17.sp),
        labelSmall = labelSmall.plain().copy(fontSize = 12.sp),
    )
}

@Composable
fun KilometrinaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        val window = (view.context as Activity).window
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
    }

    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = AppShapes,
        typography = AppTypography,
        content = content,
    )
}
