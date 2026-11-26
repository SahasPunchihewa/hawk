package com.sahas.hawk.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sahas.hawk.data.ThemeMode

val Azure = Color(0xFF1F5FE0)
val AzureLight = Color(0xFF3FA0FF)
val AzureDeep = Color(0xFF1A3FC4)

/** The signature Hawk gradient, used for primary calls to action. */
val BrandBrush = Brush.linearGradient(listOf(AzureLight, AzureDeep))

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8BB8FF),
    onPrimary = Color(0xFF002A66),
    primaryContainer = Color(0xFF12336E),
    onPrimaryContainer = Color(0xFFD8E6FF),
    secondary = Color(0xFF7FD0FF),
    onSecondary = Color(0xFF00344D),
    secondaryContainer = Color(0xFF16304F),
    onSecondaryContainer = Color(0xFFCDE5FF),
    tertiary = Color(0xFFB7C4FF),
    background = Color(0xFF0A0F1C),
    onBackground = Color(0xFFE6EAF2),
    surface = Color(0xFF0A0F1C),
    onSurface = Color(0xFFE6EAF2),
    surfaceVariant = Color(0xFF1F2738),
    onSurfaceVariant = Color(0xFFA2ACC0),
    surfaceContainerLowest = Color(0xFF070B15),
    surfaceContainerLow = Color(0xFF101626),
    surfaceContainer = Color(0xFF141B2D),
    surfaceContainerHigh = Color(0xFF1B2337),
    surfaceContainerHighest = Color(0xFF242D44),
    outline = Color(0xFF465069),
    outlineVariant = Color(0xFF262F44),
    error = Color(0xFFFF8A80),
    errorContainer = Color(0xFF4A1512),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F5FE0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E5FF),
    onPrimaryContainer = Color(0xFF001A47),
    secondary = Color(0xFF0F6FA8),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEBFF),
    onSecondaryContainer = Color(0xFF0A2547),
    tertiary = Color(0xFF4B55C4),
    background = Color(0xFFF4F7FC),
    onBackground = Color(0xFF171B24),
    surface = Color(0xFFF4F7FC),
    onSurface = Color(0xFF171B24),
    surfaceVariant = Color(0xFFE1E7F2),
    onSurfaceVariant = Color(0xFF566074),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEAEFF7),
    surfaceContainerHighest = Color(0xFFE1E7F2),
    outline = Color(0xFF8590A6),
    outlineVariant = Color(0xFFD6DEEB),
    error = Color(0xFFBA1A1A),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val HawkShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun HawkTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = isDark(mode)
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors, typography = Typography, shapes = HawkShapes, content = content)
}
