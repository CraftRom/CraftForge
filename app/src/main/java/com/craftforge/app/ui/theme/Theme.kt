package com.craftforge.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*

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
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {

    val scheme = if (darkTheme) DarkScheme else LightScheme

    MaterialTheme(
        colorScheme = scheme,
        typography = AppTypography,
        content = content
    )
}
