package com.example.ui.common

import android.content.res.Configuration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable

enum class AppWindowWidthSizeClass {
    Compact, Medium, Expanded
}

@Composable
fun rememberAppWindowSizeClass(): AppWindowWidthSizeClass {
    val context = LocalContext.current
    val widthDp = context.resources.displayMetrics.widthPixels.toFloat() / context.resources.displayMetrics.density
    return when {
        widthDp < 600f -> AppWindowWidthSizeClass.Compact
        widthDp < 840f -> AppWindowWidthSizeClass.Medium
        else -> AppWindowWidthSizeClass.Expanded
    }
}

fun AppWindowWidthSizeClass.isCompact(): Boolean = this == AppWindowWidthSizeClass.Compact
fun AppWindowWidthSizeClass.isMedium(): Boolean = this == AppWindowWidthSizeClass.Medium
fun AppWindowWidthSizeClass.isExpanded(): Boolean = this == AppWindowWidthSizeClass.Expanded

fun AppWindowWidthSizeClass.isTablet(): Boolean = this == AppWindowWidthSizeClass.Expanded
