package com.anantgallery.anantgallery

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import java.lang.ref.WeakReference

object AppLockManager : Application.ActivityLifecycleCallbacks, DefaultLifecycleObserver {

    var isAppLocked: Boolean = false
    @Volatile
    var isLockScreenShowing: Boolean = false

    private var currentActivityRef: WeakReference<Activity>? = null

    private val currentActivity: Activity?
        get() = currentActivityRef?.get()

    fun isAppLockEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences("anant_gallery_prefs", Context.MODE_PRIVATE)
        val enabledPref = prefs.getBoolean("pref_app_lock_enabled", true)
        val hasPin = !prefs.getString("pref_app_pin", "").isNullOrEmpty()
        val hasFingerprint = prefs.getBoolean("pref_fingerprint_lock", false)
        return enabledPref && (hasPin || hasFingerprint)
    }

    fun setAppLockEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences("anant_gallery_prefs", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("pref_app_lock_enabled", enabled).apply()
    }

    fun init(application: Application) {
        application.registerActivityLifecycleCallbacks(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)

        if (isAppLockEnabled(application)) {
            isAppLocked = true
            isLockScreenShowing = false
        } else {
            isAppLocked = false
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        val context = currentActivity ?: return
        if (isAppLockEnabled(context) && isAppLocked) {
            checkAndLaunchLockScreen()
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        val context = currentActivity ?: return
        if (isAppLockEnabled(context)) {
            isAppLocked = true
            isLockScreenShowing = false
        }
    }

    @Synchronized
    fun checkAndLaunchLockScreen() {
        if (isLockScreenShowing) return

        val activity = currentActivity ?: return
        if (activity is AppLockActivity || activity is AuthActivity) return

        if (isAppLockEnabled(activity) && isAppLocked) {
            isLockScreenShowing = true
            val intent = Intent(activity, AppLockActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            activity.startActivity(intent)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        currentActivityRef = WeakReference(activity)
        clearFlagSecure(activity)
    }

    override fun onActivityStarted(activity: Activity) {
        currentActivityRef = WeakReference(activity)
        clearFlagSecure(activity)
    }

    override fun onActivityResumed(activity: Activity) {
        currentActivityRef = WeakReference(activity)
        clearFlagSecure(activity)
        if (activity is AppLockActivity) {
            isLockScreenShowing = true
        } else if (isAppLockEnabled(activity) && isAppLocked && (activity !is AuthActivity)) {
            checkAndLaunchLockScreen()
        }
    }

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {
        if (currentActivity == activity) {
            currentActivityRef = null
        }
    }

    private fun clearFlagSecure(activity: Activity) {
        try {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } catch (_: Exception) {
            // Safe catch
        }
    }
}
