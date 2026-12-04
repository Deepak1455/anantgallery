package com.anantgallery.anantgallery

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.annotation.Keep
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import coil.load
import coil.transform.CircleCropTransformation
import com.anantgallery.anantgallery.databinding.ToastCardboardTopBinding
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Real-Time App-Wide In-App CardBoard Toast Notification Manager for Anant Secure Chat.
 * Features 120Hz Hardware-Accelerated Overshoot Entry Animations, Swipe-to-Dismiss Gestures,
 * Status Bar & Cutout Inset Safety, Inline Quick Reply, and Zero-Emoji Clean Typography.
 */
@Keep
object AnantCardBoardToast {

    private val activeToasts = ConcurrentHashMap<String, View>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(Dispatchers.IO)

    fun show(
        roomId: String,
        senderName: String,
        senderEmail: String,
        senderPhotoUrl: String,
        messageText: String,
        isPhotoMessage: Boolean = false,
        senderUid: String = ""
    ) {
        val activity = AnantActivityTracker.currentActivity ?: return
        if (activity.isFinishing || activity.isDestroyed) return

        // Suppress if in-app banners are disabled in preferences
        if (!AnantNotificationHelper.isInAppBannerEnabled(activity)) return

        // Suppress in App Lock or Auth screens
        if (AppLockManager.isAppLocked || activity is AppLockActivity || activity is AuthActivity) return

        // STRICT SUPPRESSION: Completely silent & no toast if user is actively viewing this chat room
        val currentUser = FirebaseAuth.getInstance().currentUser
        val canonicalId = if (senderUid.isNotBlank() && currentUser != null) {
            listOf(currentUser.uid, senderUid).sorted().joinToString("_")
        } else ""

        if (SecureChatStateManager.isViewingRoom(roomId, senderUid, canonicalId)) {
            return
        }

        mainHandler.post {
            try {
                val decorView = activity.window?.decorView as? ViewGroup ?: return@post

                // Dismiss any existing toast
                activeToasts.values.forEach { oldView ->
                    try {
                        decorView.removeView(oldView)
                    } catch (_: Exception) {}
                }
                activeToasts.clear()

                val binding = ToastCardboardTopBinding.inflate(
                    LayoutInflater.from(activity),
                    null,
                    false
                )

                val cleanSenderName = sanitizeCleanText(senderName.ifBlank { SecureChatActivity.formatCleanName(senderEmail) })
                val cleanEmail = senderEmail.lowercase(Locale.ROOT)

                val isPrivacy = AnantNotificationHelper.isPrivacyModeEnabled(activity)
                val previewText = when {
                    isPrivacy -> "New encrypted message"
                    isPhotoMessage || messageText.contains("Photo", ignoreCase = true) -> "Sent a view-limit protected photo"
                    else -> sanitizeCleanText(messageText.ifBlank { "New secure message" })
                }

                binding.tvToastSenderName.text = cleanSenderName
                binding.tvToastMessagePreview.text = previewText

                if (isPhotoMessage || messageText.contains("Photo", ignoreCase = true)) {
                    binding.ivToastTypeIcon.visibility = View.VISIBLE
                } else {
                    binding.ivToastTypeIcon.visibility = View.GONE
                }

                // Render Avatar or Initial (sanitize Vercel API path)
                var rawPhoto = senderPhotoUrl.trim()
                if (rawPhoto.startsWith("/api/")) {
                    rawPhoto = "https://anant-gallery.vercel.app$rawPhoto"
                } else if (rawPhoto.startsWith("api/")) {
                    rawPhoto = "https://anant-gallery.vercel.app/$rawPhoto"
                }

                val sanitizedPhotoUrl = SecureChatActivity.sanitizeUrl(rawPhoto)
                if (sanitizedPhotoUrl.isNotBlank()) {
                    binding.ivToastAvatarImage.visibility = View.VISIBLE
                    binding.tvToastAvatarInitial.visibility = View.GONE
                    binding.ivToastAvatarImage.load(sanitizedPhotoUrl) {
                        crossfade(true)
                        transformations(CircleCropTransformation())
                    }
                } else {
                    binding.ivToastAvatarImage.visibility = View.GONE
                    binding.tvToastAvatarInitial.visibility = View.VISIBLE
                    binding.tvToastAvatarInitial.text = cleanSenderName.firstOrNull()?.uppercaseChar()?.toString() ?: "A"
                }

                val frame = binding.rootToastFrame
                val card = binding.cardToastContainer
                val density = activity.resources.displayMetrics.density

                // Status Bar & Display Cutout WindowInsets Safety (Never collides with camera punch-hole)
                val rootInsets = ViewCompat.getRootWindowInsets(decorView)
                val statusBarInset = rootInsets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: (24 * density).toInt()
                val cutoutInset = rootInsets?.displayCutout?.safeInsetTop ?: 0
                val safeTopInset = maxOf(statusBarInset, cutoutInset) + (8 * density).toInt()

                val cardLp = card.layoutParams as? FrameLayout.LayoutParams
                cardLp?.topMargin = safeTopInset
                card.layoutParams = cardLp

                ViewCompat.setOnApplyWindowInsetsListener(frame) { _, insets ->
                    val sb = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top
                    val topMargin = maxOf(sb, cutoutInset) + (8 * density).toInt()
                    val lp = card.layoutParams as? FrameLayout.LayoutParams
                    lp?.topMargin = topMargin
                    card.layoutParams = lp
                    insets
                }

                frame.translationY = -120f * density
                frame.scaleX = 0.94f
                frame.scaleY = 0.94f
                frame.alpha = 0f

                decorView.addView(frame)
                activeToasts[roomId] = frame

                // Play 1 clean notification chime & vibration if quiet hours is not active
                if (!AnantNotificationHelper.isQuietHoursActive(activity) && !AnantNotificationHelper.isChatMuted(activity, roomId)) {
                    playRingtoneAndVibration(activity)
                }

                // 120Hz Hardware-Accelerated Overshoot Entry Animation
                frame.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                frame.animate()
                    .translationY(0f)
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .alpha(1.0f)
                    .setDuration(230)
                    .setInterpolator(OvershootInterpolator(1.06f))
                    .setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            try {
                                frame.setLayerType(View.LAYER_TYPE_NONE, null)
                            } catch (_: Exception) {}
                        }
                    })
                    .start()

                val dismissRunnable = Runnable {
                    dismissToast(decorView, frame, roomId)
                }

                // Setup Inline Quick Reply & Touch Gestures
                setupInteractiveGestures(
                    binding = binding,
                    activity = activity,
                    roomId = roomId,
                    senderUid = senderUid,
                    cleanEmail = cleanEmail,
                    cleanSenderName = cleanSenderName,
                    dismissRunnable = dismissRunnable,
                    parentView = decorView
                )

                mainHandler.postDelayed(dismissRunnable, 4500L)

            } catch (_: Exception) {}
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupInteractiveGestures(
        binding: ToastCardboardTopBinding,
        activity: Activity,
        roomId: String,
        senderUid: String,
        cleanEmail: String,
        cleanSenderName: String,
        dismissRunnable: Runnable,
        parentView: ViewGroup
    ) {
        val cardView = binding.cardToastContainer
        val frameView = binding.rootToastFrame

        var startY = 0f
        var isSwipingUp = false

        // Tap "Reply" Pill -> Expands Inline Reply Layout
        binding.tvToastOpenBadge.setOnClickListener {
            mainHandler.removeCallbacks(dismissRunnable)
            binding.layoutInlineReply.visibility = View.VISIBLE
            binding.etInlineReplyText.requestFocus()

            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(binding.etInlineReplyText, InputMethodManager.SHOW_IMPLICIT)

            // Extend auto-dismiss to 10s while user is typing
            mainHandler.postDelayed(dismissRunnable, 10000L)
        }

        // Send Inline Quick Reply
        binding.btnSendInlineReply.setOnClickListener {
            val replyText = binding.etInlineReplyText.text.toString().trim()
            if (replyText.isNotBlank()) {
                mainHandler.removeCallbacks(dismissRunnable)
                binding.etInlineReplyText.isEnabled = false
                binding.btnSendInlineReply.isEnabled = false

                ioScope.launch {
                    sendInlineQuickReply(
                        context = activity.applicationContext,
                        roomId = roomId,
                        senderUid = senderUid,
                        senderName = cleanSenderName,
                        senderEmail = cleanEmail,
                        replyText = replyText
                    )
                }

                Toast.makeText(activity, "Reply sent", Toast.LENGTH_SHORT).show()
                mainHandler.postDelayed({
                    dismissToast(parentView, frameView, roomId)
                }, 400L)
            }
        }

        // Tap Card Background -> Open Chat Room
        cardView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    isSwipingUp = false
                    cardView.animate().scaleX(0.97f).scaleY(0.97f).setDuration(60).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaY = event.rawY - startY
                    if (deltaY < -20f) {
                        isSwipingUp = true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    cardView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(80).start()
                    if (isSwipingUp) {
                        mainHandler.removeCallbacks(dismissRunnable)
                        dismissToast(parentView, frameView, roomId)
                        return@setOnTouchListener true
                    } else if (binding.layoutInlineReply.visibility != View.VISIBLE) {
                        // Tap to Deep-Link to Chat Room
                        mainHandler.removeCallbacks(dismissRunnable)
                        dismissToast(parentView, frameView, roomId)
                        val targetClass = if (AppLockManager.isAppLocked) AppLockActivity::class.java else SecureChatRoomActivity::class.java
                        val intent = Intent(activity, targetClass).apply {
                            putExtra("OPEN_ROOM_ID", roomId)
                            putExtra(AnantNotificationHelper.EXTRA_CHAT_ID, roomId)
                            putExtra(AnantNotificationHelper.EXTRA_OTHER_USER_EMAIL, cleanEmail)
                            putExtra(AnantNotificationHelper.EXTRA_OTHER_USER_NAME, cleanSenderName)
                            putExtra(AnantNotificationHelper.EXTRA_OTHER_USER_UID, senderUid)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        activity.startActivity(intent)
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    cardView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(80).start()
                }
            }
            false
        }
    }

    private suspend fun sendInlineQuickReply(
        context: Context,
        roomId: String,
        senderUid: String,
        senderName: String,
        senderEmail: String,
        replyText: String
    ) {
        try {
            val user = FirebaseAuth.getInstance().currentUser ?: return
            val myUid = user.uid
            val myEmail = (user.email ?: "").lowercase(Locale.ROOT)
            val myName = user.displayName.orEmpty().ifBlank { SecureChatActivity.formatCleanName(myEmail) }
            val myPhoto = user.photoUrl?.toString().orEmpty()

            val firestore = FirebaseFirestore.getInstance()

            var targetUid = senderUid
            if (targetUid.isBlank() && senderEmail.isNotBlank()) {
                try {
                    val snap = firestore.collection("users")
                        .whereEqualTo("email", senderEmail.lowercase(Locale.ROOT))
                        .limit(1)
                        .get()
                        .await()
                    targetUid = snap.documents.firstOrNull()?.let { it.getString("uid") ?: it.id }.orEmpty()
                } catch (_: Exception) {}
            }

            val msgRef = firestore.collection("secure_chats")
                .document(roomId)
                .collection("messages")
                .document()

            val msgData = hashMapOf<String, Any?>(
                "messageId" to msgRef.id,
                "roomId" to roomId,
                "senderUid" to myUid,
                "senderEmail" to myEmail,
                "senderName" to myName,
                "senderPhotoUrl" to myPhoto,
                "text" to replyText,
                "photoUrl" to "",
                "maxViews" to 1,
                "currentViews" to 0,
                "isRevoked" to false,
                "reactions" to emptyMap<String, String>(),
                "seen" to false,
                "isSeen" to false,
                "deletedFor" to emptyList<String>(),
                "createdAt" to FieldValue.serverTimestamp()
            )

            msgRef.set(msgData).await()

            ChatLikesAndRoomSync.syncRoomOnMessageSent(
                roomId = roomId,
                currentUid = myUid,
                otherUid = targetUid,
                currentName = myName,
                otherName = senderName,
                currentEmail = myEmail,
                otherEmail = senderEmail,
                currentPhoto = myPhoto,
                otherPhoto = "",
                lastMessage = replyText
            )

            AnantNotificationHelper.sendPushNotificationViaVercelApi(
                context = context,
                recipientUid = targetUid,
                roomId = roomId,
                senderName = myName,
                senderEmail = myEmail,
                senderPhotoUrl = myPhoto,
                messageType = "text",
                messagePreview = replyText,
                messageId = msgRef.id,
                partnerEmail = senderEmail,
                type = "chat_message"
            )

            AnantNotificationHelper.clearNotificationBuffer(roomId, context)
        } catch (_: Exception) {}
    }

    private fun dismissToast(parent: ViewGroup, toastView: View, roomId: String) {
        try {
            toastView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            toastView.animate()
                .translationY(-140f)
                .alpha(0f)
                .scaleX(0.92f)
                .scaleY(0.92f)
                .setDuration(160)
                .setInterpolator(AccelerateInterpolator())
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        try {
                            parent.removeView(toastView)
                            activeToasts.remove(roomId)
                        } catch (_: Exception) {}
                    }
                })
                .start()
        } catch (_: Exception) {}
    }

    private fun playRingtoneAndVibration(context: Context) {
        try {
            val notificationUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val ringtone = RingtoneManager.getRingtone(context, notificationUri)
            ringtone?.play()
        } catch (_: Exception) {}

        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vibratorManager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }

            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(180L, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(180L)
                }
            }
        } catch (_: Exception) {}
    }

    private fun sanitizeCleanText(text: String): String {
        return text.replace(Regex("[\\p{So}\\p{Cn}\\uD83C-\\uDBFF\\uDC00-\\uDFFF]"), "").trim()
    }
}
