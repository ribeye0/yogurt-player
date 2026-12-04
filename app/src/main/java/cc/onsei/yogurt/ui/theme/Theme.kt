package cc.onsei.yogurt.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// Yogurt brand colors
val YogurtPrimary = Color(0xFF4D529C)
val YogurtPrimaryDark = Color(0xFFCBC7FF)

private val LightColorScheme = lightColorScheme(
    primary = YogurtPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E1FF),
    onPrimaryContainer = Color(0xFF232556),
    secondary = Color(0xFF575E71),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBE2F9),
    onSecondaryContainer = Color(0xFF141B2C),
    tertiary = Color(0xFF725572),
    onTertiary = Color.White,
    background = Color(0xFFF5F5F9),
    onBackground = Color(0xFF20212B),
    surface = Color(0xFFF5F5F9),
    onSurface = Color(0xFF20212B),
    surfaceDim = Color(0xFFDDDDE8),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFECECF3),
    surfaceContainerHigh = Color(0xFFE5E5EE),
    surfaceContainerHighest = Color(0xFFDDDDE8),
    surfaceVariant = Color(0xFFE5E5EE),
    onSurfaceVariant = Color(0xFF52545F),
    outline = Color(0xFF777985),
    outlineVariant = Color(0xFFCFD0DC),
)

private val DarkColorScheme = darkColorScheme(
    primary = YogurtPrimaryDark,
    onPrimary = Color(0xFF292B60),
    primaryContainer = Color(0xFF393C73),
    onPrimaryContainer = Color(0xFFE4E1FF),
    secondary = Color(0xFFBFC6DC),
    onSecondary = Color(0xFF293041),
    secondaryContainer = Color(0xFF3F4759),
    onSecondaryContainer = Color(0xFFDBE2F9),
    tertiary = Color(0xFFE0BBDE),
    onTertiary = Color(0xFF412742),
    background = Color(0xFF121317),
    onBackground = Color(0xFFF1F0F6),
    surface = Color(0xFF121317),
    onSurface = Color(0xFFF1F0F6),
    surfaceDim = Color(0xFF0D0E12),
    surfaceBright = Color(0xFF363945),
    surfaceContainerLowest = Color(0xFF0D0E12),
    surfaceContainerLow = Color(0xFF1E2027),
    surfaceContainer = Color(0xFF252730),
    surfaceContainerHigh = Color(0xFF2D303A),
    surfaceContainerHighest = Color(0xFF363945),
    surfaceVariant = Color(0xFF2D303A),
    onSurfaceVariant = Color(0xFFC1C2CF),
    outline = Color(0xFF8F929F),
    outlineVariant = Color(0xFF444752),
)

@Composable
fun YogurtTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val surfaces = if (darkTheme) DarkColorScheme else LightColorScheme
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            val dynamic = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            // Use wallpaper accents with the same reading surfaces as the standard theme.
            dynamic.copy(
                surface = surfaces.surface, onSurface = surfaces.onSurface,
                background = surfaces.background, onBackground = surfaces.onBackground,
                surfaceDim = surfaces.surfaceDim, surfaceBright = surfaces.surfaceBright,
                surfaceContainerLowest = surfaces.surfaceContainerLowest, surfaceContainerLow = surfaces.surfaceContainerLow,
                surfaceContainer = surfaces.surfaceContainer, surfaceContainerHigh = surfaces.surfaceContainerHigh,
                surfaceContainerHighest = surfaces.surfaceContainerHighest, surfaceVariant = surfaces.surfaceVariant,
                onSurfaceVariant = surfaces.onSurfaceVariant, outline = surfaces.outline, outlineVariant = surfaces.outlineVariant,
            )
        }
        else -> surfaces
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
