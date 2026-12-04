package com.anantgallery.anantgallery

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.Keep
import com.anantgallery.anantgallery.notifications.SmartNotificationManager

/**
 * Compatibility wrapper for SmartNotificationManager.
 * Ensures zero intrusive blocking dialogs interrupt users on app launch.
 */
@Keep
class SmartNotificationHelper(
    private val activity: ComponentActivity,
    private val onAllowPermission: (() -> Unit)? = null
) {

    private val manager by lazy { SmartNotificationManager(activity) }

    fun checkAndSetupNotifications(
        isAfterStoragePermissions: Boolean = true,
        launcher: ActivityResultLauncher<String>? = null
    ) {
        AnantNotificationHelper.createChatNotificationChannel(activity)

        if (SmartNotificationManager.areNotificationsFullyEnabled(activity)) {
            SmartNotificationManager.registerDeviceOnVercelBackend(activity)
            return
        }

        if (!isAfterStoragePermissions) return

        SmartNotificationManager.maybeShowAllowDialogOnce(activity, launcher)
    }

    fun handleUserSecureChatClick(onProceedToChat: () -> Unit) {
        manager.handleUserSecureChatClick(onProceedToChat)
    }

    companion object {
        fun areNotificationsFullyEnabled(context: Context): Boolean {
            return SmartNotificationManager.areNotificationsFullyEnabled(context)
        }
    }
}
