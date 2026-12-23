package com.riyadm.codeclyra.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.riyadm.codeclyra.R
import com.riyadm.codeclyra.data.ThemeMode

// Green means "smaller, done, selected". Coral means "removed or wrong". Everything else stays neutral,
// so the user's own pictures are the most colourful thing on screen.
private val Light = lightColorScheme(
    primary = Color(0xFF00694F), onPrimary = Color.White, primaryContainer = Color(0xFFB9F2DD), onPrimaryContainer = Color(0xFF00382A),
    secondary = Color(0xFF4A635A), onSecondary = Color.White, secondaryContainer = Color(0xFFD7E8E0), onSecondaryContainer = Color(0xFF0A1F18),
    tertiary = Color(0xFF9C4230), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFDAD2), onTertiaryContainer = Color(0xFF3E0A02),
    background = Color(0xFFF7F9F8), onBackground = Color(0xFF171C1A), surface = Color(0xFFF7F9F8), onSurface = Color(0xFF171C1A),
    surfaceVariant = Color(0xFFDEE5E1), onSurfaceVariant = Color(0xFF46504C), outline = Color(0xFF76817C), outlineVariant = Color(0xFFD0D8D4),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F3F2), surfaceContainer = Color(0xFFEAEEEC),
    surfaceContainerHigh = Color(0xFFE4E9E6), surfaceContainerHighest = Color(0xFFDDE3E0), inverseSurface = Color(0xFF2B312E), inverseOnSurface = Color(0xFFEDF2EF),
    inversePrimary = Color(0xFF6FDDB8), error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF6FDDB8), onPrimary = Color(0xFF00382A), primaryContainer = Color(0xFF00513D), onPrimaryContainer = Color(0xFFB9F2DD),
    secondary = Color(0xFFB4CCC1), onSecondary = Color(0xFF20352D), secondaryContainer = Color(0xFF2E4139), onSecondaryContainer = Color(0xFFD7E8E0),
    tertiary = Color(0xFFFFB4A3), onTertiary = Color(0xFF5E1708), tertiaryContainer = Color(0xFF7D2C1B), onTertiaryContainer = Color(0xFFFFDAD2),
    background = Color(0xFF0F1311), onBackground = Color(0xFFE4E9E6), surface = Color(0xFF0F1311), onSurface = Color(0xFFE4E9E6),
    surfaceVariant = Color(0xFF3B4440), onSurfaceVariant = Color(0xFFB5BFBA), outline = Color(0xFF84908A), outlineVariant = Color(0xFF353D39),
    surfaceContainerLowest = Color(0xFF0A0D0C), surfaceContainerLow = Color(0xFF161B19), surfaceContainer = Color(0xFF1B201E),
    surfaceContainerHigh = Color(0xFF232927), surfaceContainerHighest = Color(0xFF2D3431), inverseSurface = Color(0xFFE4E9E6), inverseOnSurface = Color(0xFF2B312E),
    inversePrimary = Color(0xFF00694F), error = Color(0xFFF2B8B5), onError = Color(0xFF601410), errorContainer = Color(0xFF8C1D18), onErrorContainer = Color(0xFFF9DEDC),
)

private val Hanken = FontFamily(
    Font(R.font.hanken_400, FontWeight.Normal), Font(R.font.hanken_500, FontWeight.Medium),
    Font(R.font.hanken_600, FontWeight.SemiBold), Font(R.font.hanken_700, FontWeight.Bold),
)

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = Hanken, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.em, lineBreak = LineBreak.Paragraph,
)

private val Type = Typography(
    displayLarge = style(48, 52, FontWeight.Bold, -0.025), displayMedium = style(40, 44, FontWeight.Bold, -0.025), displaySmall = style(34, 40, FontWeight.Bold, -0.02),
    headlineLarge = style(30, 36, FontWeight.Bold, -0.02), headlineMedium = style(26, 32, FontWeight.Bold, -0.018), headlineSmall = style(22, 28, FontWeight.SemiBold, -0.012),
    titleLarge = style(20, 26, FontWeight.SemiBold, -0.01), titleMedium = style(16, 22, FontWeight.SemiBold), titleSmall = style(14, 20, FontWeight.SemiBold),
    bodyLarge = style(16, 24, FontWeight.Normal), bodyMedium = style(14, 20, FontWeight.Normal), bodySmall = style(13, 18, FontWeight.Normal),
    labelLarge = style(15, 20, FontWeight.SemiBold), labelMedium = style(13, 18, FontWeight.Medium), labelSmall = style(12, 16, FontWeight.Medium),
)

private val Shape = Shapes(
    extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun isDark(mode: ThemeMode) = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }

@Composable
fun ClyraTheme(mode: ThemeMode, dynamic: Boolean, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    val ctx = LocalContext.current
    val colors: ColorScheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colors, typography = Type, shapes = Shape, content = content)
}
