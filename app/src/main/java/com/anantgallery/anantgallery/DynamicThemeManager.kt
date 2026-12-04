package com.anantgallery.anantgallery

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * App Theme Modes for Anant Gallery.
 */
enum class AppTheme {
    DIWALI_FESTIVE,
    OLED_DARK,
    CYBER_VIOLET
}

/**
 * Data class representing full theme configuration from Firestore document "app_config/theme".
 */
data class CustomThemeData(
    val activeTheme: AppTheme = AppTheme.OLED_DARK,
    val bgUrl: String = "",
    val accentHex: String = "#FFD700",
    val textHex: String = "#FFF3C4",
    val isCustomActive: Boolean = false
)

/**
 * Singleton Real-Time Dynamic Theme Engine for Anant Gallery.
 * Listens to Firestore document "app_config/theme" in real-time
 * and broadcasts theme changes across all activities.
 */
object DynamicThemeManager {

    private const val TAG = "DynamicThemeManager"

    private val _themeData = MutableStateFlow(CustomThemeData())
    val themeData: StateFlow<CustomThemeData> = _themeData.asStateFlow()

    private val _activeTheme = MutableStateFlow(AppTheme.OLED_DARK)
    val activeTheme: StateFlow<AppTheme> = _activeTheme.asStateFlow()

    private var themeListener: ListenerRegistration? = null

    fun startListening() {
        if (themeListener != null) return

        try {
            val firestore = FirebaseFirestore.getInstance()
            themeListener = firestore.collection("app_config")
                .document("theme")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.e(TAG, "Error reading theme config: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }

                    if (snapshot != null && snapshot.exists()) {
                        val themeStr = snapshot.getString("active_theme")
                            ?: snapshot.getString("activeTheme")
                            ?: snapshot.getString("theme_id")
                            ?: "OLED_DARK"

                        val parsedTheme = parseTheme(themeStr)
                        _activeTheme.value = parsedTheme

                        val bgUrl = snapshot.getString("theme_bg_url")
                            ?: snapshot.getString("bg_url")
                            ?: snapshot.getString("wallpaper_url")
                            ?: ""

                        val accentHex = snapshot.getString("accent_color")
                            ?: snapshot.getString("accentColor")
                            ?: if (parsedTheme == AppTheme.CYBER_VIOLET) "#7C3AED" else "#FFD700"

                        val textHex = snapshot.getString("text_color")
                            ?: snapshot.getString("textColor")
                            ?: if (parsedTheme == AppTheme.CYBER_VIOLET) "#A78BFA" else "#FFF3C4"

                        val isCustomActive = snapshot.getBoolean("is_custom_theme_active")
                            ?: snapshot.getBoolean("isCustomActive")
                            ?: (parsedTheme != AppTheme.OLED_DARK)

                        _themeData.value = CustomThemeData(
                            activeTheme = parsedTheme,
                            bgUrl = bgUrl,
                            accentHex = accentHex,
                            textHex = textHex,
                            isCustomActive = isCustomActive
                        )

                        Log.d(TAG, "Dynamic theme updated: $parsedTheme, bgUrl: $bgUrl, customActive: $isCustomActive")
                    } else {
                        _activeTheme.value = AppTheme.OLED_DARK
                        _themeData.value = CustomThemeData()
                    }
                }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach theme listener: ${e.localizedMessage}")
        }
    }

    fun stopListening() {
        themeListener?.remove()
        themeListener = null
    }

    private fun parseTheme(themeStr: String): AppTheme {
        return when (themeStr.uppercase().trim()) {
            "DIWALI_FESTIVE", "DIWALI", "FESTIVE", "GOLD" -> AppTheme.DIWALI_FESTIVE
            "CYBER_VIOLET", "VIOLET", "CYBER", "NEON" -> AppTheme.CYBER_VIOLET
            else -> AppTheme.OLED_DARK
        }
    }
}
