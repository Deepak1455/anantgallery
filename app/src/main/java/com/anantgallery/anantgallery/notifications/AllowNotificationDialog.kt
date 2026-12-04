package com.anantgallery.anantgallery.notifications

import android.Manifest
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.annotation.Keep
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.anantgallery.anantgallery.R
import com.google.android.material.button.MaterialButton
import java.util.concurrent.TimeUnit

/**
 * Single-Instance Material 3 Dark In-App Notification Permission Card Popup.
 * Features 1-Tap native system permission triggering with zero Android Settings redirects.
 */
@Keep
class AllowNotificationDialog(
    private val activity: ComponentActivity,
    private val onAllowClicked: () -> Unit
) : Dialog(activity) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)

        val view = LayoutInflater.from(context).inflate(R.layout.dialog_allow_notifications, null)
        setContentView(view)

        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        setCancelable(true)
        setCanceledOnTouchOutside(true)

        val btnClose = view.findViewById<ImageView>(R.id.btnCloseDialog)
        val btnNotNow = view.findViewById<MaterialButton>(R.id.btnNotNow)
        val btnAllow = view.findViewById<MaterialButton>(R.id.btnAllow)

        btnClose.setOnClickListener {
            saveCooldown(activity)
            dismiss()
        }

        btnNotNow.setOnClickListener {
            saveCooldown(activity)
            dismiss()
        }

        btnAllow.setOnClickListener {
            saveCooldown(activity)
            dismiss()
            onAllowClicked()
        }
    }

    companion object {
        private const val PREFS_NAME = "anant_notif_prefs"
        private const val KEY_LAST_NOTIF_PROMPT_TIME = "last_notif_prompt_time"
        private const val KEY_HAS_REQUESTED_POST_NOTIF = "has_requested_post_notif"

        fun saveCooldown(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putLong(KEY_LAST_NOTIF_PROMPT_TIME, System.currentTimeMillis()).apply()
        }

        fun shouldShowPopup(activity: ComponentActivity): Boolean {
            if (SmartNotificationManager.areNotificationsFullyEnabled(activity)) return false

            val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lastPrompt = prefs.getLong(KEY_LAST_NOTIF_PROMPT_TIME, 0L)
            val now = System.currentTimeMillis()
            val sevenDaysMs = TimeUnit.DAYS.toMillis(7)

            if (now - lastPrompt < sevenDaysMs) return false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val hasPostPermission = ContextCompat.checkSelfPermission(
                    activity,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED

                if (hasPostPermission) return false

                val hasRequestedBefore = prefs.getBoolean(KEY_HAS_REQUESTED_POST_NOTIF, false)
                val shouldShowRationale = ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    Manifest.permission.POST_NOTIFICATIONS
                )

                if (hasRequestedBefore && !shouldShowRationale) {
                    return false
                }
            }

            return true
        }
    }
}
