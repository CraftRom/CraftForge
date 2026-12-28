package com.craftforge.app.ui.theme

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext

private val DarkScheme = darkColorScheme(

    primary = AppColors.BluePrimaryDark,
    onPrimary = AppColors.BackgroundDark,

    secondary = AppColors.IndigoSecondaryDark,
    onSecondary = AppColors.BackgroundDark,

    tertiary = AppColors.EmeraldAccentDark,

    background = AppColors.BackgroundDark,
    onBackground = AppColors.TextPrimaryDark,

    surface = AppColors.SurfaceDark,
    onSurface = AppColors.TextPrimaryDark,

    surfaceVariant = AppColors.SurfaceVariantDark,
    onSurfaceVariant = AppColors.TextSecondaryDark,

    primaryContainer = AppColors.PrimaryContainerDark,
    onPrimaryContainer = AppColors.OnPrimaryContainerDark,
    secondaryContainer = AppColors.SecondaryContainerDark,
    onSecondaryContainer = AppColors.OnSecondaryContainerDark,

    surfaceContainerLow = AppColors.SurfaceDark,
    surfaceContainer = AppColors.SurfaceDark,
    surfaceContainerHigh = AppColors.SurfaceHighDark,
    surfaceContainerHighest = AppColors.SurfaceVariantDark,

    outline = AppColors.OutlineLight,

    outlineVariant = AppColors.OutlineDark
)

private val LightScheme = lightColorScheme(

    primary = AppColors.BluePrimary,
    onPrimary = AppColors.White,

    secondary = AppColors.IndigoSecondary,
    onSecondary = AppColors.White,

    tertiary = AppColors.EmeraldAccent,

    background = AppColors.BackgroundLight,
    onBackground = AppColors.TextPrimaryLight,

    surface = AppColors.SurfaceLight,
    onSurface = AppColors.TextPrimaryLight,

    surfaceVariant = AppColors.SurfaceVariantLight,
    onSurfaceVariant = AppColors.TextSecondaryLight,

    primaryContainer = AppColors.PrimaryContainerLight,
    onPrimaryContainer = AppColors.OnPrimaryContainerLight,
    secondaryContainer = AppColors.SecondaryContainerLight,
    onSecondaryContainer = AppColors.OnSecondaryContainerLight,

    surfaceContainerLow = AppColors.SurfaceLight,
    surfaceContainer = AppColors.SurfaceLight,
    surfaceContainerHigh = AppColors.SurfaceHighLight,
    surfaceContainerHighest = AppColors.SurfaceVariantLight,

    outline = AppColors.OutlineLight,

    outlineVariant = AppColors.OutlineLight
)

@Composable
fun DeviceTheme(
    appearance: Appearance = Appearance(),
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val scheme = colorsFor(appearance.wallpaperColors, darkTheme)
    MaterialTheme(
        colorScheme = if (darkTheme && appearance.blackBackground) scheme.onBlack() else scheme,
        typography = AppTypography
    ) {
        val press = remember { PressIndication(ripple()) }
        CompositionLocalProvider(LocalIndication provides press, content = content)
    }
}

@Composable
fun colorsFor(wallpaper: Boolean, dark: Boolean): ColorScheme = when {
    wallpaper -> LocalContext.current.let { if (dark) dynamicDarkColorScheme(it) else dynamicLightColorScheme(it) }
    dark -> DarkScheme
    else -> LightScheme
}

/** Картки лишаються трохи світлішими за фон, інакше їх не було б видно. */
internal fun ColorScheme.onBlack(): ColorScheme {
    fun Color.darker() = lerp(this, Color.Black, 0.3f)
    return copy(
        background = Color.Black,
        surface = Color.Black,
        surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = surfaceContainerLow.darker(),
        surfaceContainer = surfaceContainer.darker(),
        surfaceContainerHigh = surfaceContainerHigh.darker()
    )
}
