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
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import com.anantgallery.anantgallery.databinding.DialogAppUpdateBinding
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Real-time In-App Remote Update & Announcement Manager for Anant Gallery.
 *
 * Listens to Firestore document "app_config/app_update" and manages:
 * 1. Force Updates (Non-dismissible OLED Material 3 Dark Dialog).
 * 2. Optional Updates (Dismissible dialog with "Update Now" and "Later").
 * 3. In-App Announcement Banner updates.
 *
 * Target Play Store Package: app.vercel.anant_gallery.twa
 * Zero Emojis in all dialogs, buttons, and toasts.
 */
object AppUpdateManager {

    private const val PLAY_STORE_PACKAGE_ID = "app.vercel.anant_gallery.twa"
    private const val PLAY_STORE_APP_PACKAGE = "com.android.vending"

    private var listenerRegistration: ListenerRegistration? = null
    private var activeDialog: Dialog? = null
    private var activeDialogIsForce: Boolean? = null

    /**
     * Data class representing remote update configuration from Firestore document "app_config/app_update".
     */
    data class AppUpdateConfig(
        val latestVersionCode: Long = 0L,
        val latestVersionName: String = "",
        val minSupportedVersion: Long = 0L,
        val isForceUpdate: Boolean = false,
        val updateTitle: String = "New Update Available",
        val releaseNotes: String = "",
        val announcementBanner: String = ""
    )

    /**
     * Starts listening to Firestore document "app_config/app_update" in real-time on [activity] launch.
     */
    fun startRemoteUpdateListener(
        activity: Activity,
        onAnnouncementBanner: ((String) -> Unit)? = null
    ) {
        stopRemoteUpdateListener()

        val firestore = FirebaseFirestore.getInstance()
        listenerRegistration = firestore.collection("app_config")
            .document("app_update")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) {
                    return@addSnapshotListener
                }

                val config = AppUpdateConfig(
                    latestVersionCode = snapshot.getSafeLong("latest_version_code")
                        ?: snapshot.getSafeLong("latestVersionCode")
                        ?: 0L,
                    latestVersionName = snapshot.getString("version_name")
                        ?: snapshot.getString("latest_version_name")
                        ?: snapshot.getString("latestVersionName")
                        ?: snapshot.getString("versionName")
                        ?: "",
                    minSupportedVersion = snapshot.getSafeLong("min_supported_version")
                        ?: snapshot.getSafeLong("minSupportedVersion")
                        ?: 0L,
                    isForceUpdate = snapshot.getBoolean("is_force_update")
                        ?: snapshot.getBoolean("force_update")
                        ?: snapshot.getBoolean("isForceUpdate")
                        ?: false,
                    updateTitle = snapshot.getString("update_title")
                        ?: snapshot.getString("title")
                        ?: snapshot.getString("updateTitle")
                        ?: "New Version Available",
                    releaseNotes = snapshot.getString("release_notes")
                        ?: snapshot.getString("notes")
                        ?: snapshot.getString("releaseNotes")
                        ?: "Bug fixes, performance improvements, and security enhancements.",
                    announcementBanner = snapshot.getString("announcement_banner")
                        ?: snapshot.getString("announcementBanner")
                        ?: ""
                )

                // Ensure UI updates run safely on Dispatchers.Main
                CoroutineScope(Dispatchers.Main).launch {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        evaluateAndShowUpdate(activity, config, onAnnouncementBanner)
                    }
                }
            }
    }

    /**
     * Evaluates version comparison logic and triggers the corresponding update scenario or announcement.
     */
    private suspend fun evaluateAndShowUpdate(
        activity: Activity,
        config: AppUpdateConfig,
        onAnnouncementBanner: ((String) -> Unit)?
    ) = withContext(Dispatchers.Main) {
        val currentVersionCode = BuildConfig.VERSION_CODE.toLong()

        // 1. Check Announcement Banner
        if (config.announcementBanner.isNotBlank()) {
            onAnnouncementBanner?.invoke(config.announcementBanner)
        } else {
            onAnnouncementBanner?.invoke("")
        }

        // Scenario A: Force Update required
        val isForceUpdateRequired = (currentVersionCode < config.minSupportedVersion) ||
                (currentVersionCode < config.latestVersionCode && config.isForceUpdate)

        if (isForceUpdateRequired) {
            showUpdateDialog(
                activity = activity,
                config = config,
                isForceUpdate = true
            )
            return@withContext
        }

        // Scenario B: Optional Update available
        val isOptionalUpdateAvailable = currentVersionCode < config.latestVersionCode && !config.isForceUpdate
        if (isOptionalUpdateAvailable) {
            showUpdateDialog(
                activity = activity,
                config = config,
                isForceUpdate = false
            )
        } else {
            // Dismiss active update dialog if app is up to date
            dismissActiveDialog()
        }
    }

    /**
     * Displays an OLED Pure Black Material 3 Update Dialog for Force or Optional updates.
     */
    private fun showUpdateDialog(
        activity: Activity,
        config: AppUpdateConfig,
        isForceUpdate: Boolean
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        if (activeDialog?.isShowing == true && (activeDialog?.ownerActivity == activity)) {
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

        // Set fixed 88% screen width for OLED Card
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

        binding.txtDialogTitle.text = if (config.updateTitle.isNotBlank()) config.updateTitle else "New Version Available"

        val cleanVersionName = if (config.latestVersionName.isBlank()) ""
            else if (config.latestVersionName.startsWith("v", ignoreCase = true)) config.latestVersionName
            else "v${config.latestVersionName}"

        val versionText = when {
            config.latestVersionCode > 0 && cleanVersionName.isNotBlank() ->
                "Build ${config.latestVersionCode} ($cleanVersionName)"
            cleanVersionName.isNotBlank() ->
                "Version $cleanVersionName is now available"
            config.latestVersionCode > 0 ->
                "Build ${config.latestVersionCode} is now available"
            else ->
                "A new version is available"
        }
        binding.txtVersionInfo.text = versionText

        if (config.releaseNotes.isNotBlank()) {
            binding.txtReleaseNotes.text = config.releaseNotes
        }

        binding.btnUpdateNow.setOnClickListener {
            openPlayStoreForUpdate(activity)
            if (!isForceUpdate) {
                dialog.dismiss()
            }
        }

        animateEntrance(binding.cardDialogRoot)
        activeDialog = dialog
        activeDialogIsForce = isForceUpdate
        dialog.show()
    }

    /**
     * Directs user to Google Play Store page for app.vercel.anant_gallery.twa with web fallback.
     */
    fun openPlayStoreForUpdate(context: Context) {
        val marketUri = Uri.parse("market://details?id=$PLAY_STORE_PACKAGE_ID")
        val marketIntent = Intent(Intent.ACTION_VIEW, marketUri).apply {
            setPackage(PLAY_STORE_APP_PACKAGE)
            addFlags(
                Intent.FLAG_ACTIVITY_NO_HISTORY or
                        Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK
            )
        }

        try {
            context.startActivity(marketIntent)
        } catch (_: Exception) {
            val webUri = Uri.parse("https://play.google.com/store/apps/details?id=$PLAY_STORE_PACKAGE_ID")
            val webIntent = Intent(Intent.ACTION_VIEW, webUri)
            try {
                context.startActivity(webIntent)
            } catch (_: Exception) {
                Toast.makeText(
                    context,
                    "Redirecting to Play Store page",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    /**
     * Stops the real-time Firestore listener and dismisses dialogs.
     */
    fun stopRemoteUpdateListener() {
        listenerRegistration?.remove()
        listenerRegistration = null
        dismissActiveDialog()
    }

    private fun dismissActiveDialog() {
        try {
            if (activeDialog?.isShowing == true) {
                activeDialog?.dismiss()
            }
        } catch (_: Exception) {}
        activeDialog = null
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
