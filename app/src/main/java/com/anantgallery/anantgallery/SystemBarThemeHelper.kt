package com.anantgallery.anantgallery

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.view.Window
import androidx.core.view.WindowCompat

object SystemBarThemeHelper {

    fun applySystemBarTheme(activity: Activity, forceDark: Boolean = false) {
        val window = activity.window ?: return
        applySystemBarThemeForWindow(window, activity, forceDark)
    }

    fun applySystemBarThemeForWindow(window: Window, context: Context, forceDark: Boolean = false) {
        val decorView = window.decorView
        val isNightMode = if (forceDark) {
            true
        } else {
            val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            uiMode == Configuration.UI_MODE_NIGHT_YES
        }

        val controller = WindowCompat.getInsetsController(window, decorView)
        controller.isAppearanceLightStatusBars = !isNightMode
        controller.isAppearanceLightNavigationBars = !isNightMode
    }
}
