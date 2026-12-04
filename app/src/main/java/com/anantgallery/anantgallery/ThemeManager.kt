package com.anantgallery.anantgallery

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class ThemeMode(val value: String, val nightMode: Int) {
    SYSTEM("SYSTEM", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT("LIGHT", AppCompatDelegate.MODE_NIGHT_NO),
    DARK("DARK", AppCompatDelegate.MODE_NIGHT_YES);

    companion object {
        fun fromValue(value: String?): ThemeMode {
            return when (value?.uppercase()?.trim()) {
                "LIGHT" -> LIGHT
                "DARK" -> DARK
                else -> SYSTEM
            }
        }
    }
}

object ThemeManager {

    private const val TAG = "ThemeManager"
    private const val PREF_NAME = "anant_theme_prefs"
    private const val KEY_THEME_MODE = "pref_theme_mode_v2"
    private const val KEY_LEGACY_DARK_MODE = "pref_dark_mode"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _currentMode = MutableStateFlow(ThemeMode.SYSTEM)
    val currentMode: StateFlow<ThemeMode> = _currentMode.asStateFlow()

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    /**
     * Called strictly inside Application.onCreate() BEFORE any Activity inflates
     * for instant zero-flicker theme application.
     */
    fun init(context: Context) {
        val prefs = getPrefs(context)

        val storedVal = prefs.getString(KEY_THEME_MODE, null)
        val mode = if (storedVal != null) {
            ThemeMode.fromValue(storedVal)
        } else if (prefs.contains(KEY_LEGACY_DARK_MODE)) {
            val isDark = prefs.getBoolean(KEY_LEGACY_DARK_MODE, true)
            if (isDark) ThemeMode.DARK else ThemeMode.LIGHT
        } else {
            ThemeMode.SYSTEM
        }

        _currentMode.value = mode
        AppCompatDelegate.setDefaultNightMode(mode.nightMode)

        syncWithFirestoreAsync(mode)
    }

    /**
     * Applies new theme mode, saves to SharedPreferences, and syncs with Firestore asynchronously.
     */
    fun applyTheme(context: Context, mode: ThemeMode) {
        if (_currentMode.value == mode) return

        _currentMode.value = mode

        getPrefs(context).edit()
            .putString(KEY_THEME_MODE, mode.value)
            .putBoolean(KEY_LEGACY_DARK_MODE, mode == ThemeMode.DARK)
            .apply()

        AppCompatDelegate.setDefaultNightMode(mode.nightMode)

        syncWithFirestoreAsync(mode)
    }

    private fun syncWithFirestoreAsync(mode: ThemeMode) {
        scope.launch {
            try {
                val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@launch
                val db = FirebaseFirestore.getInstance()
                val data = mapOf(
                    "theme_mode" to mode.value,
                    "updatedAt" to System.currentTimeMillis()
                )
                db.collection("user_settings")
                    .document(uid)
                    .set(data, SetOptions.merge())
                    .addOnSuccessListener {
                        Log.d(TAG, "Theme settings synced with Firestore: ${mode.value}")
                    }
            } catch (e: Exception) {
                Log.e(TAG, "Firestore theme sync error: ${e.localizedMessage}")
            }
        }
    }

    fun fetchAndApplyRemotePreference(context: Context) {
        scope.launch {
            try {
                val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@launch
                val db = FirebaseFirestore.getInstance()
                db.collection("user_settings")
                    .document(uid)
                    .get()
                    .addOnSuccessListener { doc ->
                        if (doc != null && doc.exists()) {
                            val remoteModeStr = doc.getString("theme_mode")
                            if (!remoteModeStr.isNullOrBlank()) {
                                val remoteMode = ThemeMode.fromValue(remoteModeStr)
                                if (_currentMode.value != remoteMode) {
                                    applyTheme(context, remoteMode)
                                }
                            }
                        }
                    }
            } catch (e: Exception) {
                Log.e(TAG, "Fetch remote theme error: ${e.localizedMessage}")
            }
        }
    }
}
