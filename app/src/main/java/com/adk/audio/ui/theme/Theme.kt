package com.adk.audio.ui.theme

import android.os.Build
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

val LocalNight = staticCompositionLocalOf { false }
private val light = lightColorScheme(
    background = Snow, surface = Color(0xfff7f9fd), onBackground = Ink, onSurface = Ink,
    onSurfaceVariant = Color(0xff455269), surfaceVariant = Color(0xffdfe6ee),
    primary = Color(0xff047857), onPrimary = Color.White, secondary = Color(0xff1d4ed8),
    primaryContainer = Color(0xffccf1e3), onPrimaryContainer = Color(0xff075c47),
    tertiary = Color(0xff92400e), error = Color(0xffb42318),
    outline = Color(0xff8795a9), outlineVariant = Color(0x1f2d3c52)
)
private val dark = darkColorScheme(
    background = Color.Black, surface = Color(0xff1c232b), onBackground = Color.White, onSurface = Color.White,
    onSurfaceVariant = Color(0xffc2cbd4), surfaceVariant = Color(0xff3d444c),
    primary = light.primary, onPrimary = light.onPrimary, secondary = Blue,
    primaryContainer = Color(0xff174b3c), onPrimaryContainer = Mint,
    tertiary = Color(0xffffcc80), error = Color(0xffffa4a6),
    outline = Color(0xff8d99aa), outlineVariant = Color.White.copy(.14f)
)

internal val LocalDiagramColors = staticCompositionLocalOf { dark }

private fun appColors(darkTheme: Boolean, context: Context): ColorScheme {
    val base = if (darkTheme) dark else light
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val system = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        val accent = dynamicLightColorScheme(context)
        // Keep the glass surfaces and readable neutral text. Only the accent
        // roles follow the device palette, including their paired text colors.
        base.copy(primary = accent.primary, onPrimary = accent.onPrimary,
            primaryContainer = system.primaryContainer, onPrimaryContainer = system.onPrimaryContainer,
            inversePrimary = system.inversePrimary,
            secondary = system.secondary, onSecondary = system.onSecondary,
            secondaryContainer = system.secondaryContainer, onSecondaryContainer = system.onSecondaryContainer,
            tertiary = system.tertiary, onTertiary = system.onTertiary,
            tertiaryContainer = system.tertiaryContainer, onTertiaryContainer = system.onTertiaryContainer,
            surfaceTint = system.surfaceTint)
    } else base
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ADKAudioTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = appColors(darkTheme, context)
    val diagrams = if (darkTheme) colors else appColors(true, context)
    // Custom controls already animate position or scale. Prevent a second flash
    // on Material icons, dialogs, menu rows and text buttons in either theme.
    CompositionLocalProvider(LocalNight provides darkTheme, LocalDiagramColors provides diagrams,
        LocalRippleConfiguration provides null) {
        MaterialTheme(colorScheme = colors, typography = Typography,
            shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
                large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp)), content = content)
    }
}
