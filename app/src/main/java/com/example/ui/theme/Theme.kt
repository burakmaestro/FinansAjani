package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme =
    darkColorScheme(
        primary = EmeraldPrimaryDark,
        onPrimary = EmeraldOnPrimaryDark,
        primaryContainer = EmeraldContainerDark,
        onPrimaryContainer = EmeraldOnContainerDark,
        secondary = SlateSecondaryDark,
        onSecondary = SlateOnSecondaryDark,
        secondaryContainer = SlateContainerDark,
        onSecondaryContainer = SlateOnContainerDark,
        tertiary = AmberTertiaryDark,
        onTertiary = AmberOnTertiaryDark,
        tertiaryContainer = AmberContainerDark,
        onTertiaryContainer = AmberOnContainerDark,
        background = SurfaceDark,
        onBackground = OnSurfaceDark,
        surface = SurfaceDark,
        onSurface = OnSurfaceDark,
        surfaceVariant = SurfaceContainerDark,
        onSurfaceVariant = OnSurfaceVariantDark,
        surfaceContainer = SurfaceContainerDark,
    )

private val LightColorScheme =
    lightColorScheme(
        primary = EmeraldPrimaryLight,
        onPrimary = EmeraldOnPrimaryLight,
        primaryContainer = EmeraldContainerLight,
        onPrimaryContainer = EmeraldOnContainerLight,
        secondary = SlateSecondaryLight,
        onSecondary = SlateOnSecondaryLight,
        secondaryContainer = SlateContainerLight,
        onSecondaryContainer = SlateOnContainerLight,
        tertiary = AmberTertiaryLight,
        onTertiary = AmberOnTertiaryLight,
        tertiaryContainer = AmberContainerLight,
        onTertiaryContainer = AmberOnContainerLight,
        background = SurfaceLight,
        onBackground = OnSurfaceLight,
        surface = SurfaceLight,
        onSurface = OnSurfaceLight,
        surfaceVariant = SurfaceContainerLight,
        onSurfaceVariant = OnSurfaceVariantLight,
        surfaceContainer = SurfaceContainerLight,
    )

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            darkTheme -> DarkColorScheme
            else -> LightColorScheme
        }

    MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
