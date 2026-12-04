package com.anantgallery.anantgallery.notifications

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.Keep
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.anantgallery.anantgallery.AnantNotificationHelper
import com.anantgallery.anantgallery.NetworkClient
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

/**
 * Zero-Firestore Smart Notification Permission & Device Registration Engine for Anant Secure Chat.
 * Registers FCM tokens with Vercel Secret Topic system using HTTP POST without writing to Firestore.
 */
@Keep
class SmartNotificationManager(private val activity: ComponentActivity) {

    private val prefs: SharedPreferences =
        activity.getSharedPreferences("anant_notif_prefs", Context.MODE_PRIVATE)

    fun areNotificationsFullyEnabled(context: Context): Boolean {
        return Companion.areNotificationsFullyEnabled(context)
    }

    fun requestPostNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                prefs.edit().putBoolean(KEY_HAS_REQUESTED_POST_NOTIF, true).apply()
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                )
            } catch (e: Exception) {
                Log.e("SmartNotificationManager", "Failed to request notification permission: ${e.localizedMessage}")
            }
        }
    }

    fun maybeShowAllowDialogOnce(launcher: ActivityResultLauncher<String>? = null) {
        maybeShowAllowDialogOnce(activity, launcher)
    }

    fun checkAndSetupNotifications(
        isAfterStoragePermissions: Boolean = true,
        launcher: ActivityResultLauncher<String>? = null
    ) {
        AnantNotificationHelper.createChatNotificationChannel(activity)
        if (areNotificationsFullyEnabled(activity)) {
            registerDeviceOnVercelBackend(activity)
            return
        }
        if (!isAfterStoragePermissions) return
        maybeShowAllowDialogOnce(launcher)
    }

    fun handleUserSecureChatClick(onProceed: () -> Unit) {
        if (areNotificationsFullyEnabled(activity)) {
            onProceed()
            return
        }

        val isPermanentlyDenied = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasRequestedBefore = prefs.getBoolean(KEY_HAS_REQUESTED_POST_NOTIF, false)
            val shouldShowRationale = ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            hasRequestedBefore && !shouldShowRationale
        } else {
            !NotificationManagerCompat.from(activity).areNotificationsEnabled()
        }

        if (isPermanentlyDenied) {
            openAppSettings(activity)
        } else {
            requestPostNotificationPermission()
        }
        onProceed()
    }

    companion object {
        private const val KEY_LAST_NOTIF_PROMPT_TIME = "last_notif_prompt_time"
        private const val KEY_HAS_REQUESTED_POST_NOTIF = "has_requested_post_notif"
        private const val REG_PREFS_NAME = "anant_device_reg_prefs"
        private const val KEY_LAST_REG_STAMP = "v3_topic_reg_stamp"

        @Volatile
        private var isAllowDialogShowing = false

        @Volatile
        private var hasPromptedThisSession = false

        fun maybeShowAllowDialogOnce(
            activity: ComponentActivity,
            launcher: ActivityResultLauncher<String>? = null
        ) {
            if (isAllowDialogShowing || hasPromptedThisSession) {
                Log.d("SmartNotifManager", "Blocked: Allow dialog already showing or already prompted this session")
                return
            }

            if (areNotificationsFullyEnabled(activity)) {
                Log.d("SmartNotifManager", "Blocked: Notifications are already fully enabled")
                registerDeviceOnVercelBackend(activity)
                return
            }

            if (!AllowNotificationDialog.shouldShowPopup(activity)) {
                Log.d("SmartNotifManager", "Blocked: Cooldown or rationale condition met")
                return
            }

            try {
                hasPromptedThisSession = true
                isAllowDialogShowing = true

                val dialog = AllowNotificationDialog(activity) {
                    AllowNotificationDialog.saveCooldown(activity)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val prefs = activity.getSharedPreferences("anant_notif_prefs", Context.MODE_PRIVATE)
                        prefs.edit().putBoolean(KEY_HAS_REQUESTED_POST_NOTIF, true).apply()
                        if (launcher != null) {
                            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            ActivityCompat.requestPermissions(
                                activity,
                                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                                101
                            )
                        }
                    }
                }

                dialog.setOnDismissListener {
                    isAllowDialogShowing = false
                }

                dialog.show()
            } catch (e: Exception) {
                isAllowDialogShowing = false
                Log.e("SmartNotifManager", "Error displaying AllowNotificationDialog: ${e.localizedMessage}")
            }
        }

        fun areNotificationsFullyEnabled(context: Context): Boolean {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val hasPostPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasPostPermission) return false
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val systemNotificationManager =
                    context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                try {
                    systemNotificationManager?.deleteNotificationChannel("anant_secure_chat_v2")
                } catch (_: Exception) {}
                val channel = systemNotificationManager?.getNotificationChannel(AnantNotificationHelper.CHAT_CHANNEL_ID)
                if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                    return false
                }
            }

            return true
        }

        fun ensureNotificationChannels(context: Context) {
            try {
                AnantNotificationHelper.createChatNotificationChannel(context)
            } catch (_: Exception) {}
        }

        fun openAppSettings(context: Context) {
            try {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                try {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(intent)
                } catch (_: Exception) {}
            }
        }

        fun openBatteryOptimizationSettings(context: Context) {
            try {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(intent)
            } catch (_: Exception) {}
        }

        fun syncTokenAndCapabilities(context: Context? = null) {
            registerDeviceOnVercelBackend(context)
        }

        fun syncFcmTokenAndDeviceInfo(context: Context? = null) {
            registerDeviceOnVercelBackend(context)
        }

        fun registerDeviceOnVercelBackend(context: Context? = null, forceSync: Boolean = false) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val user = FirebaseAuth.getInstance().currentUser ?: return@launch
                    val uid = user.uid

                    val topicName = "uid_$uid"
                    try {
                        FirebaseMessaging.getInstance().subscribeToTopic(topicName).await()
                        Log.e("AnantPush", "SUBSCRIBED device to FCM topic: $topicName")
                    } catch (e: Exception) {
                        Log.e("AnantPush", "Failed to subscribe to topic $topicName: ${e.localizedMessage}")
                    }

                    val idToken = try {
                        user.getIdToken(false).await().token
                    } catch (_: Exception) { null }

                    if (idToken.isNullOrBlank()) return@launch

                    val fcmToken = try {
                        FirebaseMessaging.getInstance().token.await()
                    } catch (_: Exception) { "" }

                    if (fcmToken.isBlank()) return@launch

                    val regKey = "v3_topic_reg_${uid}_${fcmToken}"

                    if (context != null && !forceSync) {
                        val regPrefs = context.applicationContext.getSharedPreferences(REG_PREFS_NAME, Context.MODE_PRIVATE)
                        val lastStamp = regPrefs.getString(KEY_LAST_REG_STAMP, "")
                        if (lastStamp == regKey) {
                            Log.d("SmartNotifManager", "Zero-Firestore: FCM token already registered for topic $topicName")
                            return@launch
                        }
                    }

                    val isUnrestricted = if (context != null) {
                        try {
                            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                        } catch (_: Exception) { false }
                    } else false

                    val privacyMode = if (context != null) AnantNotificationHelper.isPrivacyModeEnabled(context) else false
                    val quietHoursEnabled = if (context != null) AnantNotificationHelper.isQuietHoursActive(context) else false
                    val timezoneOffsetMin = TimeZone.getDefault().rawOffset / 60000
                    val mutedSet = if (context != null) {
                        val p = context.getSharedPreferences(AnantNotificationHelper.PREFS_NAME, Context.MODE_PRIVATE)
                        p.getStringSet(AnantNotificationHelper.KEY_MUTED_CHAT_IDS, emptySet()) ?: emptySet()
                    } else emptySet()

                    val payload = JSONObject().apply {
                        put("type", "register_device")
                        put("fcmToken", fcmToken)
                        put("richMode", isUnrestricted)
                        put("privacyMode", privacyMode)
                        put("quietHoursEnabled", quietHoursEnabled)
                        put("timezoneOffsetMin", timezoneOffsetMin)
                        put("mutedChatIds", JSONArray(mutedSet.toList()))
                    }

                    val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                    val body = payload.toString().toRequestBody(mediaType)

                    val request = Request.Builder()
                        .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                        .addHeader("Authorization", "Bearer $idToken")
                        .post(body)
                        .build()

                    var respCode = -1
                    var respBody = ""
                    val isSuccess = NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                        respCode = response.code
                        respBody = response.body?.string().orEmpty()
                        response.isSuccessful
                    }

                    Log.e("AnantPush", "REGISTER_RES: code=$respCode body=$respBody for topic $topicName")

                    if (isSuccess && context != null) {
                        val regPrefs = context.applicationContext.getSharedPreferences(REG_PREFS_NAME, Context.MODE_PRIVATE)
                        regPrefs.edit().putString(KEY_LAST_REG_STAMP, regKey).apply()
                    }
                } catch (e: Exception) {
                    Log.e("AnantPush", "Error registering device on Vercel backend: ${e.localizedMessage}", e)
                }
            }
        }

        fun unregisterDeviceOnVercelBackend(context: Context? = null) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val user = FirebaseAuth.getInstance().currentUser ?: return@launch
                    val uid = user.uid

                    val topicName = "uid_$uid"
                    try {
                        FirebaseMessaging.getInstance().unsubscribeFromTopic(topicName).await()
                        Log.e("AnantPush", "UNSUBSCRIBED device from FCM topic: $topicName")
                    } catch (_: Exception) {}

                    val idToken = try {
                        user.getIdToken(false).await().token
                    } catch (_: Exception) { null }

                    if (idToken.isNullOrBlank()) return@launch

                    val fcmToken = try {
                        FirebaseMessaging.getInstance().token.await()
                    } catch (_: Exception) { "" }

                    if (fcmToken.isBlank()) return@launch

                    val payload = JSONObject().apply {
                        put("type", "unregister_device")
                        put("fcmToken", fcmToken)
                    }

                    val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                    val body = payload.toString().toRequestBody(mediaType)

                    val request = Request.Builder()
                        .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                        .addHeader("Authorization", "Bearer $idToken")
                        .post(body)
                        .build()

                    NetworkClient.okHttpClient.newCall(request).execute().close()

                    if (context != null) {
                        val regPrefs = context.applicationContext.getSharedPreferences(REG_PREFS_NAME, Context.MODE_PRIVATE)
                        regPrefs.edit().remove(KEY_LAST_REG_STAMP).apply()
                    }
                    Log.d("SmartNotifManager", "Zero-Firestore: Successfully unregistered fcmToken from topic $topicName")
                } catch (e: Exception) {
                    Log.e("SmartNotifManager", "Error unregistering device: ${e.localizedMessage}")
                }
            }
        }

        fun syncNotificationPreferencesToBackend(context: Context) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val user = FirebaseAuth.getInstance().currentUser ?: return@launch
                    val idToken = try { user.getIdToken(false).await().token } catch (_: Exception) { null }
                    if (idToken.isNullOrBlank()) return@launch

                    val fcmToken = try { FirebaseMessaging.getInstance().token.await() } catch (_: Exception) { "" }

                    val prefs = context.getSharedPreferences(AnantNotificationHelper.PREFS_NAME, Context.MODE_PRIVATE)
                    val privacyMode = prefs.getBoolean(AnantNotificationHelper.KEY_PRIVACY_MODE, false)
                    val quietHoursEnabled = prefs.getBoolean(AnantNotificationHelper.KEY_QUIET_HOURS_ENABLED, false)
                    val quietStartHour = prefs.getInt(AnantNotificationHelper.KEY_QUIET_START_HOUR, 23)
                    val quietEndHour = prefs.getInt(AnantNotificationHelper.KEY_QUIET_END_HOUR, 7)
                    val inAppBannerEnabled = prefs.getBoolean(AnantNotificationHelper.KEY_IN_APP_BANNER_ENABLED, true)
                    val mutedSet = prefs.getStringSet(AnantNotificationHelper.KEY_MUTED_CHAT_IDS, emptySet()) ?: emptySet()
                    val timezoneOffsetMin = TimeZone.getDefault().rawOffset / 60000

                    val payload = JSONObject().apply {
                        put("type", "update_prefs")
                        put("fcmToken", fcmToken)
                        put("privacyMode", privacyMode)
                        put("quietHoursEnabled", quietHoursEnabled)
                        put("quietStartHour", quietStartHour)
                        put("quietEndHour", quietEndHour)
                        put("timezoneOffsetMin", timezoneOffsetMin)
                        put("inAppBannerEnabled", inAppBannerEnabled)
                        put("mutedChatIds", JSONArray(mutedSet.toList()))
                    }

                    val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                    val body = payload.toString().toRequestBody(mediaType)

                    val request = Request.Builder()
                        .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                        .addHeader("Authorization", "Bearer $idToken")
                        .post(body)
                        .build()

                    NetworkClient.okHttpClient.newCall(request).execute().close()
                    Log.d("SmartNotifManager", "Successfully synced notification preferences to Vercel")
                } catch (e: Exception) {
                    Log.e("SmartNotifManager", "Failed to sync notification preferences: ${e.localizedMessage}")
                }
            }
        }

        fun clearThreadOnVercelBackend(context: Context?, chatId: String) {
            if (chatId.isBlank()) return
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val user = FirebaseAuth.getInstance().currentUser ?: return@launch
                    val idToken = try { user.getIdToken(false).await().token } catch (_: Exception) { null }
                    if (idToken.isNullOrBlank()) return@launch

                    val payload = JSONObject().apply {
                        put("type", "clear_thread")
                        put("chatId", chatId)
                    }

                    val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                    val body = payload.toString().toRequestBody(mediaType)

                    val request = Request.Builder()
                        .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                        .addHeader("Authorization", "Bearer $idToken")
                        .post(body)
                        .build()

                    NetworkClient.okHttpClient.newCall(request).execute().close()
                    Log.d("SmartNotifManager", "Successfully cleared thread on Vercel: $chatId")
                } catch (e: Exception) {
                    Log.e("SmartNotifManager", "Failed to clear thread on Vercel: ${e.localizedMessage}")
                }
            }
        }
    }
}
