package com.sza.knc.android.util

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal fun Activity.applySystemBarAndCutoutInsets(root: View) {
    val baseLeft = root.paddingLeft
    val baseTop = root.paddingTop
    val baseRight = root.paddingRight
    val baseBottom = root.paddingBottom

    fun apply(insets: WindowInsetsCompat) {
        val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
        val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
        root.setPadding(
            baseLeft + maxOf(systemBars.left, cutout.left),
            baseTop + maxOf(systemBars.top, cutout.top),
            baseRight + maxOf(systemBars.right, cutout.right),
            baseBottom + maxOf(systemBars.bottom, cutout.bottom),
        )
    }

    ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
        apply(insets)
        insets
    }
    ViewCompat.getRootWindowInsets(root)?.let(::apply) ?: ViewCompat.requestApplyInsets(root)
}

internal fun Activity.applySystemBarIconContrast() {
    val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    WindowInsetsControllerCompat(window, window.decorView).apply {
        isAppearanceLightStatusBars = !isNight
        isAppearanceLightNavigationBars = !isNight
    }
}
