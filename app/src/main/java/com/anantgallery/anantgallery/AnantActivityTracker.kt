package com.anantgallery.anantgallery

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.lang.ref.WeakReference

/**
 * Global Current-Activity Tracker & Active Secure Chat Room Monitor.
 * Registered in Application class to track the currently resumed Activity without boilerplate.
 */
object AnantActivityTracker : Application.ActivityLifecycleCallbacks {

    @Volatile
    private var currentActivityRef: WeakReference<Activity>? = null

    @Volatile
    var activeSecureChatId: String? = null

    val currentActivity: Activity?
        get() = currentActivityRef?.get()

    val isAppLocked: Boolean
        get() = AppLockManager.isAppLocked

    override fun onActivityResumed(activity: Activity) {
        currentActivityRef = WeakReference(activity)
        val isForceDark = activity is ImageViewerActivity || activity is AppLockActivity
        SystemBarThemeHelper.applySystemBarTheme(activity, forceDark = isForceDark)

        if (activity is SecureChatActivity) {
            val roomId = SecureChatActivity.activeRoomId
            if (!roomId.isNullOrBlank()) {
                activeSecureChatId = roomId
            }
        }
    }

    override fun onActivityPaused(activity: Activity) {
        if (activity is SecureChatActivity && activeSecureChatId == SecureChatActivity.activeRoomId) {
            activeSecureChatId = null
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {
        if (currentActivityRef?.get() == activity) {
            currentActivityRef = null
        }
    }
}
