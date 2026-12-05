package com.sza.knc.desktop.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.Colors
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

private const val LIGHT_BACKGROUND_LUMINANCE = 0.5f

/** The chrome of every window of the client: colours, and the reading direction of the locale. */
@Composable
fun DesktopTheme(chrome: DesktopChromeColors, rightToLeft: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colors = chrome.toMaterialColors()) {
        CompositionLocalProvider(
            LocalLayoutDirection provides if (rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = chrome.background,
                contentColor = chrome.text,
                content = content,
            )
        }
    }
}

private fun DesktopChromeColors.toMaterialColors(): Colors =
    if (background.luminance() > LIGHT_BACKGROUND_LUMINANCE) {
        lightColors(
            primary = accent,
            primaryVariant = accent,
            secondary = accent,
            secondaryVariant = accent,
            background = background,
            surface = surface,
            error = danger,
            onPrimary = onAccent,
            onSecondary = onAccent,
            onBackground = text,
            onSurface = text,
            onError = onDanger,
        )
    } else {
        darkColors(
            primary = accent,
            primaryVariant = accent,
            secondary = accent,
            secondaryVariant = accent,
            background = background,
            surface = surface,
            error = danger,
            onPrimary = onAccent,
            onSecondary = onAccent,
            onBackground = text,
            onSurface = text,
            onError = onDanger,
        )
    }
