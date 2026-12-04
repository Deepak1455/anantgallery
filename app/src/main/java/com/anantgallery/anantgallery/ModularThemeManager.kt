package com.anantgallery.anantgallery

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Modular Component-Level Theme State.
 */
data class ModularThemeState(
    val isActive: Boolean = false,
    val rootBg: String = "",
    val headerBg: String = "",
    val bottomNavBg: String = "",
    val albumCardBg: String = "",
    val textCardBg: String = "",
    val metricPillBg: String = "",
    val accentColor: String = "#FFD700",
    val titleColor: String = "#FFFFFF"
)

/**
 * Singleton Real-Time Modular Component Theme Engine for Anant Gallery.
 * Listens to Firestore document "app_config/theme_engine" in real-time
 * and manages component-level background images, accent tints, and card skins.
 */
object ModularThemeManager {

    private const val TAG = "ModularThemeManager"
    private const val VERCEL_BASE_URL = "https://anant-gallery.vercel.app"

    private val _themeState = MutableStateFlow(ModularThemeState())
    val themeState: StateFlow<ModularThemeState> = _themeState.asStateFlow()

    private var listenerRegistration: ListenerRegistration? = null

    fun startListening() {
        if (listenerRegistration != null) return

        try {
            val firestore = FirebaseFirestore.getInstance()
            listenerRegistration = firestore.collection("app_config")
                .document("theme_engine")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.e(TAG, "Error reading theme_engine config: ${error.localizedMessage}")
                        return@addSnapshotListener
                    }

                    if (snapshot != null && snapshot.exists()) {
                        val isActive = snapshot.getBoolean("is_modular_theme_active")
                            ?: snapshot.getBoolean("isActive")
                            ?: false

                        val rootBg = sanitizeUrl(snapshot.getString("root_bg_url") ?: snapshot.getString("rootBg"))
                        val headerBg = sanitizeUrl(snapshot.getString("header_bg_url") ?: snapshot.getString("headerBg"))
                        val bottomNavBg = sanitizeUrl(snapshot.getString("bottom_nav_bg_url") ?: snapshot.getString("bottomNavBg"))
                        val albumCardBg = sanitizeUrl(snapshot.getString("album_card_bg_url") ?: snapshot.getString("albumCardBg"))
                        val textCardBg = sanitizeUrl(snapshot.getString("text_card_bg_url") ?: snapshot.getString("textCardBg"))
                        val metricPillBg = sanitizeUrl(snapshot.getString("metric_pill_bg_url") ?: snapshot.getString("metricPillBg"))

                        val accentColor = snapshot.getString("accent_color")
                            ?: snapshot.getString("accentColor")
                            ?: "#FFD700"

                        val titleColor = snapshot.getString("title_color")
                            ?: snapshot.getString("titleColor")
                            ?: "#FFFFFF"

                        _themeState.value = ModularThemeState(
                            isActive = isActive,
                            rootBg = rootBg,
                            headerBg = headerBg,
                            bottomNavBg = bottomNavBg,
                            albumCardBg = albumCardBg,
                            textCardBg = textCardBg,
                            metricPillBg = metricPillBg,
                            accentColor = accentColor,
                            titleColor = titleColor
                        )
                        Log.d(TAG, "Modular theme updated: isActive=$isActive, accent=$accentColor")
                    } else {
                        _themeState.value = ModularThemeState()
                    }
                }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach theme_engine listener: ${e.localizedMessage}")
        }
    }

    fun stopListening() {
        listenerRegistration?.remove()
        listenerRegistration = null
    }

    private fun sanitizeUrl(url: String?): String {
        val trimmed = url?.trim() ?: ""
        return if (trimmed.startsWith("/api/")) {
            "$VERCEL_BASE_URL$trimmed"
        } else {
            trimmed
        }
    }
}
