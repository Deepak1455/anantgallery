package com.anantgallery.anantgallery

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import com.anantgallery.anantgallery.databinding.DialogAppUpdateBinding
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Real-Time Live Sync Remote Configuration & App Update Repository for Anant Gallery.
 *
 * Firestore Document Paths:
 * 1. "app_config/global" ->
 *    - announcement (Boolean)
 *    - announcement_text (String)
 *    - maintenance_mode (Boolean)
 * 2. "app_config/app_update" ->
 *    - force_update (Boolean)
 *    - latest_version_code (Integer)
 *    - min_supported_version (Integer)
 *    - title (String)
 *    - notes (String)
 *
 * Architecture & Quality:
 * - Real-time Snapshot Listeners (addSnapshotListener) with automatic lifecycle cleanup.
 * - Non-blocking asynchronous updates; UI renders immediately without lag or freezes.
 * - Thread-safety: All UI state changes execute strictly on Dispatchers.Main.
 * - ZERO Emojis in all dialogs, banners, buttons, and toasts.
 */
object RemoteConfigManager {

    private const val PREFS_NAME = "anant_remote_config_prefs"
    private const val KEY_DISMISSED_ANNOUNCEMENT_ID = "pref_dismissed_announcement_id"
    private const val PLAY_STORE_PACKAGE_ID = "app.vercel.anant_gallery.twa"
    private const val PLAY_STORE_APP_PACKAGE = "com.android.vending"

    private var globalListener: ListenerRegistration? = null
    private var updateListener: ListenerRegistration? = null
    private var activeUpdateDialog: Dialog? = null
    private var activeDialogIsForce: Boolean? = null

    data class GlobalConfig(
        val maintenanceMode: Boolean = false,
        val maintenanceMessage: String = "Anant Cloud is currently undergoing scheduled optimization. We will be back online shortly.",
        val isAnnouncementActive: Boolean = false,
        val announcementText: String = "",
        val announcementTitle: String = "Announcement",
        val announcementId: String = ""
    )

    data class AppUpdateConfig(
        val forceUpdate: Boolean = false,
        val latestVersionCode: Int = 0,
        val minSupportedVersion: Int = 0,
        val title: String = "New Version Available",
        val notes: String = "Bug fixes, performance improvements, and security enhancements.",
        val versionName: String = "",
        val updateUrl: String = "market://details?id=$PLAY_STORE_PACKAGE_ID"
    )

    /**
     * Attaches real-time Firestore snapshot listeners to both "app_config/global" and "app_config/app_update".
     */
    fun attachRealtimeListeners(
        activity: Activity,
        onGlobalConfigChanged: (GlobalConfig) -> Unit,
        onAppUpdateConfigChanged: (AppUpdateConfig) -> Unit = {}
    ) {
        detachRealtimeListeners()

        val firestore = FirebaseFirestore.getInstance()

        // 1. Real-time Snapshot Listener for "app_config/global"
        globalListener = firestore.collection("app_config")
            .document("global")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) {
                    return@addSnapshotListener
                }

                val data = snapshot.data ?: emptyMap()
                val isAnnouncementActive = (data["announcement"] as? Boolean)
                    ?: (data["is_active"] as? Boolean)
                    ?: (data["announcement_active"] as? Boolean)
                    ?: false

                val announcementText = (data["announcement_text"] as? String)
                    ?: (data["message"] as? String)
                    ?: ""

                val announcementTitle = (data["announcement_title"] as? String)
                    ?: (data["title"] as? String)
                    ?: "Announcement"

                val announcementId = (data["announcement_id"] as? String)
                    ?: (data["id"] as? String)
                    ?: "${announcementText.hashCode()}"

                val maintenanceMode = (data["maintenance_mode"] as? Boolean)
                    ?: (data["maintenanceMode"] as? Boolean)
                    ?: false

                val maintenanceMessage = (data["maintenance_message"] as? String)
                    ?: "Anant Cloud is currently undergoing scheduled optimization. We will be back online shortly."

                val config = GlobalConfig(
                    maintenanceMode = maintenanceMode,
                    maintenanceMessage = maintenanceMessage,
                    isAnnouncementActive = isAnnouncementActive,
                    announcementText = announcementText,
                    announcementTitle = announcementTitle,
                    announcementId = announcementId
                )

                CoroutineScope(Dispatchers.Main).launch {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        onGlobalConfigChanged(config)
                    }
                }
            }

        // 2. Real-time Snapshot Listener for "app_config/app_update"
        updateListener = firestore.collection("app_config")
            .document("app_update")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) {
                    return@addSnapshotListener
                }

                val data = snapshot.data ?: emptyMap()
                val forceUpdate = (data["force_update"] as? Boolean)
                    ?: (data["is_force_update"] as? Boolean)
                    ?: false

                val latestVersionCode = (data["latest_version_code"] as? Long)?.toInt()
                    ?: (data["latestVersionCode"] as? Long)?.toInt()
                    ?: 0

                val minSupportedVersion = (data["min_supported_version"] as? Long)?.toInt()
                    ?: (data["minSupportedVersion"] as? Long)?.toInt()
                    ?: 0

                val title = (data["update_title"] as? String)
                    ?: (data["title"] as? String)
                    ?: (data["updateTitle"] as? String)
                    ?: "New Version Available"

                val notes = (data["release_notes"] as? String)
                    ?: (data["notes"] as? String)
                    ?: (data["releaseNotes"] as? String)
                    ?: "Bug fixes, performance improvements, and security enhancements."

                val versionName = (data["version_name"] as? String)
                    ?: (data["latest_version_name"] as? String)
                    ?: (data["latestVersionName"] as? String)
                    ?: (data["versionName"] as? String)
                    ?: ""

                val updateUrl = (data["update_url"] as? String)
                    ?: "market://details?id=$PLAY_STORE_PACKAGE_ID"

                val updateConfig = AppUpdateConfig(
                    forceUpdate = forceUpdate,
                    latestVersionCode = latestVersionCode,
                    minSupportedVersion = minSupportedVersion,
                    title = title,
                    notes = notes,
                    versionName = versionName,
                    updateUrl = updateUrl
                )

                CoroutineScope(Dispatchers.Main).launch {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        onAppUpdateConfigChanged(updateConfig)
                        evaluateAppUpdate(activity, updateConfig)
                    }
                }
            }
    }

    /**
     * Evaluates version comparison logic and triggers Force Update or Optional Update dialog.
     */
    private fun evaluateAppUpdate(activity: Activity, updateConfig: AppUpdateConfig) {
        val currentVersionCode = BuildConfig.VERSION_CODE

        val isForceUpdateRequired = (currentVersionCode < updateConfig.minSupportedVersion) ||
                (currentVersionCode < updateConfig.latestVersionCode && updateConfig.forceUpdate)

        if (isForceUpdateRequired) {
            showUpdateDialog(activity, updateConfig, isForceUpdate = true)
            return
        }

        val isOptionalUpdateAvailable = currentVersionCode < updateConfig.latestVersionCode
        if (isOptionalUpdateAvailable) {
            showUpdateDialog(activity, updateConfig, isForceUpdate = false)
        } else {
            dismissActiveDialog()
        }
    }

    private const val KEY_DISMISSED_ANNOUNCEMENT_TIME = "pref_dismissed_announcement_time"
    private const val ANNOUNCEMENT_DISMISS_EXPIRATION_MS = 24 * 60 * 60 * 1000L // 24 hours

    /**
     * Saves announcement ID locally with a 24-hour expiration timestamp.
     */
    fun dismissAnnouncement(context: Context, announcementId: String) {
        if (announcementId.isNotBlank()) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_DISMISSED_ANNOUNCEMENT_ID, announcementId)
                .putLong(KEY_DISMISSED_ANNOUNCEMENT_TIME, System.currentTimeMillis())
                .apply()
        }
    }

    /**
     * Checks if announcement ID was previously dismissed within the last 24 hours.
     */
    fun isAnnouncementDismissed(context: Context, announcementId: String): Boolean {
        if (announcementId.isBlank()) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastDismissedId = prefs.getString(KEY_DISMISSED_ANNOUNCEMENT_ID, "") ?: ""
        val lastDismissedTime = prefs.getLong(KEY_DISMISSED_ANNOUNCEMENT_TIME, 0L)

        val isWithin24Hours = (System.currentTimeMillis() - lastDismissedTime) < ANNOUNCEMENT_DISMISS_EXPIRATION_MS
        return lastDismissedId == announcementId && isWithin24Hours
    }

    /**
     * Displays Material 3 OLED Dark Update Dialog (Non-dismissible for Force Update).
     */
    private fun showUpdateDialog(
        activity: Activity,
        updateConfig: AppUpdateConfig,
        isForceUpdate: Boolean
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        if (activeUpdateDialog?.isShowing == true && (activeUpdateDialog?.ownerActivity == activity)) {
            if (activeDialogIsForce == isForceUpdate) {
                return
            }
        }

        dismissActiveDialog()

        val binding = DialogAppUpdateBinding.inflate(LayoutInflater.from(activity))
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)
        dialog.setOwnerActivity(activity)

        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val metrics = activity.resources.displayMetrics
            val width = (metrics.widthPixels * 0.88).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        if (isForceUpdate) {
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)
            dialog.setOnKeyListener { _, keyCode, _ ->
                keyCode == KeyEvent.KEYCODE_BACK // Intercept system Back button permanently
            }
            binding.txtUpdateTypeBadge.text = "CRITICAL"
            binding.txtUpdateTypeBadge.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#7F1D1D"))
            binding.txtUpdateTypeBadge.setTextColor(Color.parseColor("#FCA5A5"))
            binding.btnUpdateNow.visibility = View.VISIBLE
            binding.btnUpdateLater.visibility = View.GONE
        } else {
            dialog.setCancelable(true)
            dialog.setCanceledOnTouchOutside(true)
            dialog.setOnKeyListener(null)
            binding.txtUpdateTypeBadge.text = "RECOMMENDED"
            binding.txtUpdateTypeBadge.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            binding.txtUpdateTypeBadge.setTextColor(Color.parseColor("#00E5FF"))
            binding.btnUpdateNow.visibility = View.VISIBLE
            binding.btnUpdateLater.visibility = View.VISIBLE
            binding.btnUpdateLater.setOnClickListener {
                dialog.dismiss()
            }
        }

        binding.txtDialogTitle.text = if (updateConfig.title.isNotBlank()) updateConfig.title else "New Version Available"

        val cleanVersionName = if (updateConfig.versionName.isBlank()) ""
            else if (updateConfig.versionName.startsWith("v", ignoreCase = true)) updateConfig.versionName
            else "v${updateConfig.versionName}"

        val versionText = when {
            updateConfig.latestVersionCode > 0 && cleanVersionName.isNotBlank() ->
                "Build ${updateConfig.latestVersionCode} ($cleanVersionName)"
            cleanVersionName.isNotBlank() ->
                "Version $cleanVersionName is now available"
            updateConfig.latestVersionCode > 0 ->
                "Build ${updateConfig.latestVersionCode} is now available"
            else ->
                "A new version is available"
        }
        binding.txtVersionInfo.text = versionText

        if (updateConfig.notes.isNotBlank()) {
            binding.txtReleaseNotes.text = updateConfig.notes
        }

        binding.btnUpdateNow.setOnClickListener {
            openPlayStore(activity, updateConfig.updateUrl)
            if (!isForceUpdate) {
                dialog.dismiss()
            }
        }

        animateEntrance(binding.cardDialogRoot)
        activeUpdateDialog = dialog
        activeDialogIsForce = isForceUpdate
        dialog.show()
    }

    fun openPlayStore(context: Context, customUrl: String = "") {
        val targetUrl = if (customUrl.isNotBlank()) customUrl else "market://details?id=$PLAY_STORE_PACKAGE_ID"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))

        if (targetUrl.startsWith("market://")) {
            intent.setPackage(PLAY_STORE_APP_PACKAGE)
            intent.addFlags(
                Intent.FLAG_ACTIVITY_NO_HISTORY or
                        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
        }

        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            val fallbackUri = Uri.parse("https://play.google.com/store/apps/details?id=$PLAY_STORE_PACKAGE_ID")
            val fallbackIntent = Intent(Intent.ACTION_VIEW, fallbackUri)
            try {
                context.startActivity(fallbackIntent)
            } catch (_: Exception) {
                Toast.makeText(context, "Redirecting to Play Store page", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun animateBannerIn(bannerView: View) {
        if (bannerView.visibility == View.VISIBLE && bannerView.alpha == 1f) return
        bannerView.visibility = View.VISIBLE
        bannerView.alpha = 0f
        bannerView.translationY = -40f
        bannerView.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(350)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun animateBannerOut(bannerView: View, onComplete: () -> Unit = {}) {
        bannerView.animate()
            .alpha(0f)
            .translationY(-40f)
            .setDuration(250)
            .withEndAction {
                bannerView.visibility = View.GONE
                onComplete()
            }
            .start()
    }

    /**
     * Detaches all real-time Firestore listeners to prevent memory leaks.
     */
    fun detachRealtimeListeners() {
        globalListener?.remove()
        globalListener = null
        updateListener?.remove()
        updateListener = null
        dismissActiveDialog()
    }

    private fun dismissActiveDialog() {
        try {
            if (activeUpdateDialog?.isShowing == true) {
                activeUpdateDialog?.dismiss()
            }
        } catch (_: Exception) {}
        activeUpdateDialog = null
        activeDialogIsForce = null
    }

    private fun animateEntrance(view: View) {
        view.alpha = 0f
        view.scaleX = 0.85f
        view.scaleY = 0.85f
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(280)
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()
    }
}
