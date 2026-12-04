package com.anantgallery.anantgallery.notifications

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.Keep
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.anantgallery.anantgallery.AnantNotificationHelper
import com.anantgallery.anantgallery.NetworkClient
import com.anantgallery.anantgallery.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Material 3 OLED Notification Preferences & Health Diagnostics Sheet.
 * Zero Emojis, Outfit typography, backed by SharedPreferences and synced to Vercel via POST.
 */
@Keep
class NotificationHealthBottomSheet : BottomSheetDialogFragment() {

    private val scope = CoroutineScope(Dispatchers.IO)
    private lateinit var responseTv: TextView
    private lateinit var statusPillTv: TextView

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = super.onCreateDialog(savedInstanceState) as BottomSheetDialog
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (bottomSheet != null) {
                bottomSheet.setBackgroundColor(Color.parseColor("#0D0F14"))
                val behavior = BottomSheetBehavior.from(bottomSheet)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
            }
        }
        return dialog
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val context = requireContext()
        val prefs = context.getSharedPreferences(AnantNotificationHelper.PREFS_NAME, Context.MODE_PRIVATE)

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            setBackgroundColor(Color.parseColor("#0D0F14"))
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(48, 48, 48, systemBars.bottom + 48)
            insets
        }

        // Header Title
        val titleTv = TextView(context).apply {
            text = "Notification Preferences"
            textSize = 20f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        }
        rootLayout.addView(titleTv)

        val subtitleTv = TextView(context).apply {
            text = "Manage Quiet Hours, Privacy Lock, Floating Banners & Live Push Diagnostics."
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 4, 0, 20)
        }
        rootLayout.addView(subtitleTv)

        // Status Banner Card
        val isEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val statusCard = MaterialCardView(context).apply {
            radius = 32f
            setCardBackgroundColor(Color.parseColor("#161B26"))
            strokeWidth = 2
            strokeColor = if (isEnabled) Color.parseColor("#10B981") else Color.parseColor("#EF4444")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 20) }

            val statusContent = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(32, 20, 32, 20)

                val icon = ImageView(context).apply {
                    setImageResource(R.drawable.ic_shield_chat)
                    setColorFilter(if (isEnabled) Color.parseColor("#10B981") else Color.parseColor("#EF4444"))
                    layoutParams = LinearLayout.LayoutParams(48, 48)
                }
                addView(icon)

                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(24, 0, 0, 0)

                    val title = TextView(context).apply {
                        text = if (isEnabled) "Notifications Enabled" else "Notifications Disabled in System"
                        textSize = 14f
                        setTextColor(Color.WHITE)
                        setTypeface(typeface, Typeface.BOLD)
                    }
                    val sub = TextView(context).apply {
                        text = if (isEnabled) "Zero-Firestore Secret Topic Active" else "Tap to open system settings"
                        textSize = 12f
                        setTextColor(Color.parseColor("#94A3B8"))
                    }
                    addView(title)
                    addView(sub)
                }
                addView(textCol)
            }
            addView(statusContent)

            setOnClickListener {
                if (!isEnabled) {
                    SmartNotificationManager.openAppSettings(context)
                }
            }
        }
        rootLayout.addView(statusCard)

        // 1. Privacy Lock Mode Switch
        val privacySwitch = createSwitchRow(
            context = context,
            titleText = "Privacy Lock Mode",
            descText = "Hides message text on lockscreen notifications",
            iconRes = R.drawable.ic_lock,
            iconTint = Color.parseColor("#10B981"),
            initialChecked = prefs.getBoolean(AnantNotificationHelper.KEY_PRIVACY_MODE, false)
        ) { isChecked ->
            prefs.edit().putBoolean(AnantNotificationHelper.KEY_PRIVACY_MODE, isChecked).apply()
            SmartNotificationManager.syncNotificationPreferencesToBackend(context)
        }
        rootLayout.addView(privacySwitch)

        // 2. Smart Quiet Hours (11:00 PM – 7:00 AM) Switch
        val quietSwitch = createSwitchRow(
            context = context,
            titleText = "Smart Quiet Hours (11:00 PM - 7:00 AM)",
            descText = "Delivers night alerts silently without sound or vibration",
            iconRes = R.drawable.ic_moon,
            iconTint = Color.parseColor("#3B82F6"),
            initialChecked = prefs.getBoolean(AnantNotificationHelper.KEY_QUIET_HOURS_ENABLED, false)
        ) { isChecked ->
            prefs.edit().putBoolean(AnantNotificationHelper.KEY_QUIET_HOURS_ENABLED, isChecked).apply()
            prefs.edit().putInt(AnantNotificationHelper.KEY_QUIET_START_HOUR, 23).apply()
            prefs.edit().putInt(AnantNotificationHelper.KEY_QUIET_END_HOUR, 7).apply()
            SmartNotificationManager.syncNotificationPreferencesToBackend(context)
        }
        rootLayout.addView(quietSwitch)

        // 3. In-App Floating Banner Switch
        val bannerSwitch = createSwitchRow(
            context = context,
            titleText = "In-App Floating Banner",
            descText = "Show 120Hz OLED toast banner while browsing photos",
            iconRes = R.drawable.ic_stat_anant,
            iconTint = Color.parseColor("#8B5CF6"),
            initialChecked = prefs.getBoolean(AnantNotificationHelper.KEY_IN_APP_BANNER_ENABLED, true)
        ) { isChecked ->
            prefs.edit().putBoolean(AnantNotificationHelper.KEY_IN_APP_BANNER_ENABLED, isChecked).apply()
            SmartNotificationManager.syncNotificationPreferencesToBackend(context)
        }
        rootLayout.addView(bannerSwitch)

        // Divider
        val divider = View(context).apply {
            setBackgroundColor(Color.parseColor("#1E293B"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                2
            ).apply { setMargins(0, 16, 0, 24) }
        }
        rootLayout.addView(divider)

        // 1-Tap Send Live Test Push Button
        val testPushButton = MaterialButton(context).apply {
            text = "Send Live Test Push"
            setBackgroundColor(Color.parseColor("#10B981"))
            setTextColor(Color.BLACK)
            cornerRadius = 24
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener {
                sendLiveTestPush(this)
            }
        }
        rootLayout.addView(testPushButton)

        // Inline Result Status Pill
        statusPillTv = TextView(context).apply {
            text = "Ready for push diagnostics"
            textSize = 12f
            setTextColor(Color.parseColor("#10B981"))
            setBackgroundResource(R.drawable.bg_pill_badge)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#16231F"))
            setPadding(32, 12, 32, 12)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, 16, 0, 0)
            }
        }
        rootLayout.addView(statusPillTv)

        responseTv = TextView(context).apply {
            text = ""
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 16, 0, 0)
        }
        rootLayout.addView(responseTv)

        return rootLayout
    }

    private fun createSwitchRow(
        context: Context,
        titleText: String,
        descText: String,
        iconRes: Int,
        iconTint: Int,
        initialChecked: Boolean,
        onCheckedChange: (Boolean) -> Unit
    ): View {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 16, 0, 16)
        }

        val icon = ImageView(context).apply {
            setImageResource(iconRes)
            setColorFilter(iconTint)
            layoutParams = LinearLayout.LayoutParams(40, 40)
        }
        container.addView(icon)

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 0, 16, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

            val title = TextView(context).apply {
                text = titleText
                textSize = 14f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
            }
            val desc = TextView(context).apply {
                text = descText
                textSize = 12f
                setTextColor(Color.parseColor("#94A3B8"))
            }
            addView(title)
            addView(desc)
        }
        container.addView(textCol)

        val m3Switch = MaterialSwitch(context).apply {
            isChecked = initialChecked
            setOnCheckedChangeListener { _, isChecked ->
                onCheckedChange(isChecked)
            }
        }
        container.addView(m3Switch)

        return container
    }

    private fun sendLiveTestPush(button: MaterialButton) {
        button.isEnabled = false
        button.text = "Sending..."
        statusPillTv.text = "Triggering Vercel serverless push..."
        statusPillTv.setTextColor(Color.parseColor("#3B82F6"))

        scope.launch {
            try {
                SmartNotificationManager.registerDeviceOnVercelBackend(context, forceSync = true)

                val localToken = try {
                    FirebaseMessaging.getInstance().token.await()
                } catch (_: Exception) { "" }

                val currentUser = FirebaseAuth.getInstance().currentUser
                if (currentUser == null) {
                    withContext(Dispatchers.Main) {
                        button.isEnabled = true
                        button.text = "Send Live Test Push"
                        statusPillTv.text = "Error: User not authenticated"
                        statusPillTv.setTextColor(Color.parseColor("#EF4444"))
                    }
                    return@launch
                }

                val idToken = try {
                    currentUser.getIdToken(false).await().token
                } catch (_: Exception) { null }

                if (idToken.isNullOrBlank()) {
                    withContext(Dispatchers.Main) {
                        button.isEnabled = true
                        button.text = "Send Live Test Push"
                        statusPillTv.text = "Error: Failed to fetch ID token"
                        statusPillTv.setTextColor(Color.parseColor("#EF4444"))
                    }
                    return@launch
                }

                val userPhoto = currentUser.photoUrl?.toString().orEmpty().ifBlank { AnantNotificationHelper.getCachedUserPhotoUrl(context) }
                val userName = currentUser.displayName.orEmpty().ifBlank { "Test User" }

                val payload = JSONObject().apply {
                    put("type", "test_push")
                    put("fcmToken", localToken)
                    put("recipientFcmToken", localToken)
                    put("targetChannelId", "anant_secure_chat_v3")
                    put("senderPhotoUrl", userPhoto)
                    put("senderName", userName)
                    put("senderEmail", currentUser.email.orEmpty())
                    put("deliveryMode", "data_only")
                    put("richMode", true)
                }

                val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                val body = payload.toString().toRequestBody(mediaType)

                val request = Request.Builder()
                    .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                    .addHeader("Authorization", "Bearer $idToken")
                    .post(body)
                    .build()

                var responseBodyText = ""
                val isSuccessful = NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                    responseBodyText = response.body?.string().orEmpty()
                    response.isSuccessful
                }

                withContext(Dispatchers.Main) {
                    button.isEnabled = true
                    button.text = "Send Live Test Push"
                    if (isSuccessful) {
                        statusPillTv.text = "Live test push delivered successfully!"
                        statusPillTv.setTextColor(Color.parseColor("#10B981"))
                        responseTv.text = "HTTP 200 OK\n$responseBodyText"
                        Toast.makeText(context, "Live test push delivered!", Toast.LENGTH_LONG).show()
                    } else {
                        statusPillTv.text = "Test push failed"
                        statusPillTv.setTextColor(Color.parseColor("#EF4444"))
                        responseTv.text = "Response: $responseBodyText"
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    button.isEnabled = true
                    button.text = "Send Live Test Push"
                    statusPillTv.text = "Error: ${e.localizedMessage}"
                    statusPillTv.setTextColor(Color.parseColor("#EF4444"))
                    responseTv.text = "Exception: ${e.localizedMessage}"
                }
            }
        }
    }

    companion object {
        const val TAG = "NotificationHealthBottomSheet"
        fun newInstance() = NotificationHealthBottomSheet()
    }
}
