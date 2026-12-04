package com.anantgallery.anantgallery

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.annotation.DrawableRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import coil.load
import com.anantgallery.anantgallery.databinding.BannerSmartFloatingBinding
import com.anantgallery.anantgallery.databinding.DialogCardUiBinding
import com.anantgallery.anantgallery.databinding.DialogUserPreviewBinding
import com.anantgallery.anantgallery.databinding.ItemDialogOptionCardBinding
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.util.concurrent.ConcurrentHashMap

data class DialogOption(
    val id: String,
    val title: String,
    val subtitle: String,
    @DrawableRes val iconRes: Int = R.drawable.ic_trash,
    val isDanger: Boolean = false,
    val onClick: () -> Unit
)

/**
 * Principal CardBoard Material 3 Custom Dialog & Smart Floating Banner UI System.
 * Features 120Hz Hardware-Accelerated Overshoot Animations & Tactile Press Feedback.
 */
object AnantPopupUI {

    private val activeBanners = ConcurrentHashMap<String, View>()
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Shows a CardBoard Material 3 Custom Dialog with 120Hz Overshoot Animations & Tactile Feedback.
     */
    fun showCardDialog(
        activity: Activity?,
        title: String,
        message: String,
        @DrawableRes iconRes: Int = R.drawable.ic_shield_chat,
        subtitleBadge: String? = null,
        positiveButtonText: String = "Confirm",
        negativeButtonText: String? = "Cancel",
        accentColorHex: String = "#10B981",
        isChatTheme: Boolean = true,
        isDanger: Boolean = false,
        onPositive: (() -> Unit)? = null,
        onNegative: (() -> Unit)? = null
    ): Dialog? {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return null

        val binding = DialogCardUiBinding.inflate(LayoutInflater.from(activity))
        val dialog = Dialog(activity)

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        val window = dialog.window
        if (window != null) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(Gravity.CENTER)
        }

        val card = binding.cardDialogContainer
        val cardBadge = binding.cardIconBadge
        val ivIcon = binding.ivDialogIcon
        val tvTitle = binding.tvDialogTitle
        val tvSubBadge = binding.tvDialogSubtitleBadge
        val tvMessage = binding.tvDialogMessage
        val btnPositive = binding.btnPositive
        val btnNegative = binding.btnNegative
        val btnClose = binding.btnCloseDialog

        val accentColor = Color.parseColor(if (isDanger) "#EF4444" else accentColorHex)
        val cardBgColor = Color.parseColor(if (isChatTheme) "#111B27" else "#FFFFFF")
        val strokeColor = Color.parseColor(if (isDanger) "#7F1D1D" else if (isChatTheme) "#223244" else "#E2E8F0")
        val titleTextColor = Color.parseColor(if (isChatTheme) "#F8FAFC" else "#0F172A")
        val messageTextColor = Color.parseColor(if (isChatTheme) "#94A3B8" else "#64748B")

        card.setCardBackgroundColor(cardBgColor)
        card.strokeColor = strokeColor
        card.clipToOutline = true
        cardBadge.setCardBackgroundColor(adjustAlpha(accentColor, 0.15f))
        ivIcon.setImageResource(iconRes)
        ivIcon.setColorFilter(accentColor)

        tvTitle.text = title
        tvTitle.setTextColor(titleTextColor)
        tvMessage.text = message
        tvMessage.setTextColor(messageTextColor)

        if (!subtitleBadge.isNullOrBlank()) {
            tvSubBadge.visibility = View.VISIBLE
            tvSubBadge.text = subtitleBadge
            tvSubBadge.setTextColor(accentColor)
            tvSubBadge.backgroundTintList = ColorStateList.valueOf(adjustAlpha(accentColor, 0.15f))
        } else {
            tvSubBadge.visibility = View.GONE
        }

        var actionDispatched = false

        btnPositive.text = positiveButtonText
        btnPositive.backgroundTintList = ColorStateList.valueOf(accentColor)
        applyTactileScaleFeedback(btnPositive)

        btnPositive.setOnClickListener {
            if (actionDispatched) return@setOnClickListener
            actionDispatched = true
            animateExit(card) {
                safelyDismiss(dialog, activity)
                onPositive?.invoke()
            }
        }

        if (!negativeButtonText.isNullOrBlank()) {
            btnNegative.visibility = View.VISIBLE
            btnNegative.text = negativeButtonText
            btnNegative.strokeColor = ColorStateList.valueOf(Color.parseColor(if (isChatTheme) "#334155" else "#CBD5E1"))
            btnNegative.setTextColor(Color.parseColor(if (isChatTheme) "#94A3B8" else "#64748B"))
            applyTactileScaleFeedback(btnNegative)

            btnNegative.setOnClickListener {
                if (actionDispatched) return@setOnClickListener
                actionDispatched = true
                animateExit(card) {
                    safelyDismiss(dialog, activity)
                    onNegative?.invoke()
                }
            }
        } else {
            btnNegative.visibility = View.GONE
        }

        btnClose.setOnClickListener {
            if (actionDispatched) return@setOnClickListener
            actionDispatched = true
            animateExit(card) {
                safelyDismiss(dialog, activity)
            }
        }

        dialog.setOnCancelListener {
            // Dismissed via back button or touch outside - ZERO follow-up action
        }

        animateEntry(card)

        try {
            dialog.show()
        } catch (_: Exception) {}

        return dialog
    }

    /**
     * Shows a Tactile Multi-Option CardBoard Dialog ("Delete Chat Options").
     */
    fun showMultiOptionDialog(
        activity: Activity?,
        title: String,
        description: String,
        options: List<DialogOption>,
        @DrawableRes iconRes: Int = R.drawable.ic_trash,
        accentColorHex: String = "#EF4444",
        isChatTheme: Boolean = true
    ): Dialog? {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return null

        val binding = DialogCardUiBinding.inflate(LayoutInflater.from(activity))
        val dialog = Dialog(activity)

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        val window = dialog.window
        if (window != null) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(Gravity.CENTER)
        }

        val card = binding.cardDialogContainer
        val accentColor = Color.parseColor(accentColorHex)
        val cardBgColor = Color.parseColor(if (isChatTheme) "#111B27" else "#FFFFFF")

        card.setCardBackgroundColor(cardBgColor)
        card.strokeColor = Color.parseColor(if (isChatTheme) "#223244" else "#E2E8F0")
        binding.cardIconBadge.setCardBackgroundColor(adjustAlpha(accentColor, 0.15f))
        binding.ivDialogIcon.setImageResource(iconRes)
        binding.ivDialogIcon.setColorFilter(accentColor)

        binding.tvDialogTitle.text = title
        binding.tvDialogTitle.setTextColor(Color.parseColor(if (isChatTheme) "#F8FAFC" else "#0F172A"))
        binding.tvDialogMessage.text = description
        binding.tvDialogMessage.setTextColor(Color.parseColor(if (isChatTheme) "#94A3B8" else "#64748B"))

        binding.btnPositive.visibility = View.GONE
        binding.btnNegative.visibility = View.GONE
        binding.layoutButtonRow.visibility = View.GONE
        binding.layoutOptionsContainer.visibility = View.VISIBLE
        binding.layoutOptionsContainer.removeAllViews()

        var actionDispatched = false

        options.forEachIndexed { index, option ->
            val optionBinding = ItemDialogOptionCardBinding.inflate(LayoutInflater.from(activity))
            val optionCard = optionBinding.cardOptionItem
            val optionIcon = optionBinding.ivOptionIcon
            val optionBadge = optionBinding.cardOptionIconBadge
            val tvTitle = optionBinding.tvOptionTitle
            val tvSubtitle = optionBinding.tvOptionSubtitle

            val optColor = Color.parseColor(if (option.isDanger) "#EF4444" else "#10B981")
            optionCard.setCardBackgroundColor(Color.parseColor(if (isChatTheme) "#182534" else "#F8FAFC"))
            optionCard.strokeColor = Color.parseColor(if (option.isDanger) "#7F1D1D" else if (isChatTheme) "#27394D" else "#E2E8F0")

            optionBadge.setCardBackgroundColor(adjustAlpha(optColor, 0.15f))
            optionIcon.setImageResource(option.iconRes)
            optionIcon.setColorFilter(optColor)

            tvTitle.text = option.title
            tvTitle.setTextColor(Color.parseColor(if (isChatTheme) "#F8FAFC" else "#0F172A"))
            tvSubtitle.text = option.subtitle
            tvSubtitle.setTextColor(Color.parseColor(if (isChatTheme) "#94A3B8" else "#64748B"))

            applyTactileScaleFeedback(optionCard)
            optionCard.setOnClickListener {
                if (actionDispatched) return@setOnClickListener
                actionDispatched = true
                animateExit(card) {
                    safelyDismiss(dialog, activity)
                    option.onClick()
                }
            }
            val marginPx = (14 * activity.resources.displayMetrics.density).toInt()
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = if (index == options.size - 1) 0 else marginPx
            }
            binding.layoutOptionsContainer.addView(optionBinding.root, params)
        }

        binding.btnCloseDialog.setOnClickListener {
            if (actionDispatched) return@setOnClickListener
            actionDispatched = true
            animateExit(card) {
                safelyDismiss(dialog, activity)
            }
        }

        dialog.setOnCancelListener {
            // Dismissed via back button or touch outside - ZERO follow-up action
        }

        animateEntry(card)

        try {
            dialog.show()
        } catch (_: Exception) {}

        return dialog
    }

    /**
     * Shows a Dark CardBoard User Preview Dialog with 4-state Action Control & Profile Like toggle.
     */
    fun showUserPreviewDialog(
        activity: Activity?,
        user: UserProfile,
        currentUid: String,
        connectionStatus: String, // "none", "pending_outgoing", "pending_incoming", "accepted", "declined", "blocked"
        requestFromUid: String = "",
        onSendRequest: () -> Unit,
        onAcceptRequest: () -> Unit,
        onDeclineRequest: () -> Unit,
        onCancelRequest: () -> Unit,
        onOpenChat: () -> Unit
    ): Dialog? {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return null

        val binding = DialogUserPreviewBinding.inflate(LayoutInflater.from(activity))
        val dialog = Dialog(activity)

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        val window = dialog.window
        if (window != null) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            window.setGravity(Gravity.CENTER)
        }

        val card = binding.cardPreviewRoot
        binding.tvPreviewName.text = user.name.ifBlank { SecureChatActivity.formatCleanName(user.email) }
        binding.tvPreviewEmail.text = user.email

        // Avatar
        val cleanPhoto = SecureChatActivity.sanitizeUrl(user.photoUrl)
        if (cleanPhoto.isNotBlank()) {
            binding.ivPreviewAvatarImage.visibility = View.VISIBLE
            binding.tvPreviewAvatarInitial.visibility = View.GONE
            binding.ivPreviewAvatarImage.load(cleanPhoto) {
                crossfade(true)
            }
        } else {
            binding.ivPreviewAvatarImage.visibility = View.GONE
            binding.tvPreviewAvatarInitial.visibility = View.VISIBLE
            val initial = user.name.trim().firstOrNull()?.uppercaseChar()
                ?: user.email.trim().firstOrNull()?.uppercaseChar()
                ?: 'U'
            binding.tvPreviewAvatarInitial.text = initial.toString()
        }

        // Live Presence Status
        val presenceListener = FirebaseFirestore.getInstance()
            .collection("users")
            .document(user.uid)
            .addSnapshotListener { snap, _ ->
                if (snap != null && snap.exists()) {
                    val isOnline = parseToBoolean(snap.get("isOnline"))
                    val lastSeen = snap.getSafeLong("lastSeenMillis") ?: 0L
                    val isActiveNow = SecurePresenceManager.isUserActiveNow(isOnline, lastSeen)

                    if (isActiveNow) {
                        binding.cardPreviewPresenceDot.setCardBackgroundColor(Color.parseColor("#10B981"))
                        binding.tvPreviewPresenceStatus.text = "Active now"
                        binding.tvPreviewPresenceStatus.setTextColor(Color.parseColor("#10B981"))
                    } else {
                        binding.cardPreviewPresenceDot.setCardBackgroundColor(Color.parseColor("#64748B"))
                        binding.tvPreviewPresenceStatus.text = if (lastSeen > 0L) SecurePresenceManager.formatLastActive(lastSeen) else "Offline"
                        binding.tvPreviewPresenceStatus.setTextColor(Color.parseColor("#94A3B8"))
                    }
                }
            }

        // Live Likes Counter & Observer
        var currentUserInfo: UserProfile? = null
        try {
            val myUser = FirebaseAuth.getInstance().currentUser
            if (myUser != null) {
                currentUserInfo = UserProfile(
                    uid = myUser.uid,
                    name = myUser.displayName ?: "",
                    email = myUser.email ?: "",
                    photoUrl = myUser.photoUrl?.toString() ?: ""
                )
            }
        } catch (_: Exception) {}

        val likesListener = ChatLikesAndRoomSync.observeUserLikes(user.uid, currentUid) { count, isLikedByMe, _ ->
            binding.tvPreviewLikesCount.text = "$count Like${if (count != 1) "s" else ""} • View List"
            binding.tvToggleLikeText.text = if (isLikedByMe) "Liked" else "Like"
            binding.ivPreviewHeartIcon.setColorFilter(Color.parseColor(if (isLikedByMe) "#F43F5E" else "#64748B"))
            binding.btnToggleLike.backgroundTintList = ColorStateList.valueOf(Color.parseColor(if (isLikedByMe) "#311B22" else "#1E293B"))
        }

        applyTactileScaleFeedback(binding.btnToggleLike)
        binding.btnToggleLike.setOnClickListener {
            binding.ivPreviewHeartIcon.animate().scaleX(1.35f).scaleY(1.35f).setDuration(120)
                .setInterpolator(OvershootInterpolator(1.3f))
                .withEndAction {
                    binding.ivPreviewHeartIcon.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                }.start()

            ChatLikesAndRoomSync.toggleLikeForUser(
                targetUid = user.uid,
                currentUid = currentUid,
                currentName = currentUserInfo?.name ?: "",
                currentEmail = currentUserInfo?.email ?: "",
                currentPhotoUrl = currentUserInfo?.photoUrl ?: ""
            ) { _, _ -> }
        }

        applyTactileScaleFeedback(binding.btnViewLikers)
        binding.btnViewLikers.setOnClickListener {
            ChatLikesAndRoomSync.showLikedByDialog(activity, user.uid, user.name)
        }

        // Contextual Connection Status Info Box Setup
        val displayName = user.name.ifBlank { SecureChatActivity.formatCleanName(user.email) }
        when {
            connectionStatus == "accepted" -> {
                binding.ivConnectionInfoIcon.setColorFilter(Color.parseColor("#10B981"))
                binding.tvConnectionInfoNote.text = "Connected • Screenshot-Blocked & View-Limit Protection Active"
            }
            connectionStatus == "pending_outgoing" || (connectionStatus == "pending" && requestFromUid == currentUid) -> {
                binding.ivConnectionInfoIcon.setColorFilter(Color.parseColor("#38BDF8"))
                binding.tvConnectionInfoNote.text = "Request sent. Waiting for $displayName to accept your invitation."
            }
            connectionStatus == "pending_incoming" || (connectionStatus == "pending" && requestFromUid != currentUid) -> {
                binding.ivConnectionInfoIcon.setColorFilter(Color.parseColor("#F59E0B"))
                binding.tvConnectionInfoNote.text = "$displayName wants to connect with you on Anant Secure Chat."
            }
            else -> {
                binding.ivConnectionInfoIcon.setColorFilter(Color.parseColor("#64748B"))
                binding.tvConnectionInfoNote.text = "Send a chat request to unlock screenshot-blocked messaging and view-limit photos."
            }
        }

        // 4-State Action Control Setup
        var actionDispatched = false
        val btnPrimary = binding.btnPreviewPrimaryAction
        val btnSecondary = binding.btnPreviewSecondaryAction

        when {
            connectionStatus == "accepted" -> {
                btnPrimary.visibility = View.VISIBLE
                btnPrimary.text = "Message"
                btnPrimary.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                btnSecondary.visibility = View.GONE

                applyTactileScaleFeedback(btnPrimary)
                btnPrimary.setOnClickListener {
                    if (actionDispatched) return@setOnClickListener
                    actionDispatched = true
                    animateExit(card) {
                        safelyDismiss(dialog, activity)
                        onOpenChat()
                    }
                }
            }
            connectionStatus == "pending_outgoing" || (connectionStatus == "pending" && requestFromUid == currentUid) -> {
                btnPrimary.visibility = View.VISIBLE
                btnPrimary.text = "Requested"
                btnPrimary.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
                btnPrimary.setTextColor(Color.parseColor("#94A3B8"))
                btnSecondary.visibility = View.GONE

                applyTactileScaleFeedback(btnPrimary)
                btnPrimary.setOnClickListener {
                    if (actionDispatched) return@setOnClickListener
                    actionDispatched = true
                    animateExit(card) {
                        safelyDismiss(dialog, activity)
                        onCancelRequest()
                    }
                }
            }
            connectionStatus == "pending_incoming" || (connectionStatus == "pending" && requestFromUid != currentUid) -> {
                btnPrimary.visibility = View.VISIBLE
                btnPrimary.text = "Accept"
                btnPrimary.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                btnSecondary.visibility = View.VISIBLE
                btnSecondary.text = "Decline"

                applyTactileScaleFeedback(btnPrimary)
                btnPrimary.setOnClickListener {
                    if (actionDispatched) return@setOnClickListener
                    actionDispatched = true
                    animateExit(card) {
                        safelyDismiss(dialog, activity)
                        onAcceptRequest()
                    }
                }

                applyTactileScaleFeedback(btnSecondary)
                btnSecondary.setOnClickListener {
                    if (actionDispatched) return@setOnClickListener
                    actionDispatched = true
                    animateExit(card) {
                        safelyDismiss(dialog, activity)
                        onDeclineRequest()
                    }
                }
            }
            else -> {
                // "none", "declined", "blocked" -> Option to Send Request
                btnPrimary.visibility = View.VISIBLE
                btnPrimary.text = "Send Request"
                btnPrimary.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                btnSecondary.visibility = View.GONE

                applyTactileScaleFeedback(btnPrimary)
                btnPrimary.setOnClickListener {
                    if (actionDispatched) return@setOnClickListener
                    actionDispatched = true
                    animateExit(card) {
                        safelyDismiss(dialog, activity)
                        onSendRequest()
                    }
                }
            }
        }

        binding.btnClosePreviewDialog.setOnClickListener {
            if (actionDispatched) return@setOnClickListener
            actionDispatched = true
            animateExit(card) {
                safelyDismiss(dialog, activity)
            }
        }

        dialog.setOnDismissListener {
            presenceListener?.remove()
            likesListener?.remove()
        }

        animateEntry(card)

        try {
            dialog.show()
        } catch (_: Exception) {}

        return dialog
    }

    /**
     * Shows a CardBoard Smart Floating Banner replacing plain system Toasts.
     */
    fun showBanner(
        activity: Activity?,
        message: String,
        @DrawableRes iconRes: Int = R.drawable.ic_shield_chat,
        actionText: String? = null,
        accentColorHex: String = "#10B981",
        isChatTheme: Boolean = true,
        durationMs: Long = 3500L,
        onActionClick: (() -> Unit)? = null
    ) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return

        mainHandler.post {
            try {
                val decorView = activity.window?.decorView as? ViewGroup ?: return@post

                val bannerKey = "banner_${activity.hashCode()}"
                activeBanners[bannerKey]?.let { oldView ->
                    try {
                        decorView.removeView(oldView)
                    } catch (_: Exception) {}
                    activeBanners.remove(bannerKey)
                }

                val binding = BannerSmartFloatingBinding.inflate(
                    LayoutInflater.from(activity),
                    null,
                    false
                )

                val accentColor = Color.parseColor(accentColorHex)
                val card = binding.cardFloatingBanner

                card.setCardBackgroundColor(Color.parseColor(if (isChatTheme) "#0F172A" else "#1E293B"))
                card.strokeColor = accentColor
                binding.cardBannerIconBadge.setCardBackgroundColor(adjustAlpha(accentColor, 0.15f))
                binding.ivBannerIcon.setImageResource(iconRes)
                binding.ivBannerIcon.setColorFilter(accentColor)

                binding.tvBannerText.text = message

                if (!actionText.isNullOrBlank() && onActionClick != null) {
                    binding.btnBannerAction.visibility = View.VISIBLE
                    binding.btnBannerAction.text = actionText
                    binding.btnBannerAction.backgroundTintList = ColorStateList.valueOf(accentColor)
                    applyTactileScaleFeedback(binding.btnBannerAction)
                    binding.btnBannerAction.setOnClickListener {
                        activeBanners.remove(bannerKey)
                        dismissBannerView(decorView, binding.rootBannerFrame)
                        onActionClick.invoke()
                    }
                } else {
                    binding.btnBannerAction.visibility = View.GONE
                }
                val frame = binding.rootBannerFrame
                val density = activity.resources.displayMetrics.density

                // Safe WindowInsets handling to clear bottom nav & gesture bar
                ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
                    val navInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
                    val bottomMargin = maxOf(navInsets.bottom, (16 * density).toInt())
                    val lp = card.layoutParams as? FrameLayout.LayoutParams
                    lp?.bottomMargin = bottomMargin
                    card.layoutParams = lp
                    insets
                }

                frame.translationY = 200f
                frame.alpha = 0f

                decorView.addView(frame)
                activeBanners[bannerKey] = frame

                frame.animate()
                    .translationY(0f)
                    .alpha(1.0f)
                    .setDuration(280)
                    .setInterpolator(OvershootInterpolator(1.05f))
                    .start()

                val dismissRunnable = Runnable {
                    activeBanners.remove(bannerKey)
                    dismissBannerView(decorView, frame)
                }

                frame.setOnClickListener {
                    mainHandler.removeCallbacks(dismissRunnable)
                    activeBanners.remove(bannerKey)
                    dismissBannerView(decorView, frame)
                }

                binding.btnCloseBanner.setOnClickListener {
                    mainHandler.removeCallbacks(dismissRunnable)
                    activeBanners.remove(bannerKey)
                    dismissBannerView(decorView, frame)
                }

                mainHandler.postDelayed(dismissRunnable, durationMs)

            } catch (_: Exception) {}
        }
    }

    /**
     * Toast replacement shorthand helper.
     */
    fun showToast(
        activity: Activity?,
        message: String,
        @DrawableRes iconRes: Int = R.drawable.ic_shield_chat
    ) {
        showBanner(activity = activity, message = message, iconRes = iconRes)
    }

    private fun dismissBannerView(parent: ViewGroup, bannerView: View) {
        bannerView.animate()
            .translationY(150f)
            .alpha(0f)
            .setDuration(180)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    try {
                        parent.removeView(bannerView)
                    } catch (_: Exception) {}
                }
            })
            .start()
    }

    // 120Hz Hardware-Accelerated Entry Animation
    private fun animateEntry(view: View) {
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.scaleX = 0.88f
        view.scaleY = 0.88f
        view.alpha = 0f
        view.translationY = 28f

        view.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .alpha(1.0f)
            .translationY(0f)
            .setDuration(230)
            .setInterpolator(OvershootInterpolator(1.08f))
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            })
            .start()
    }

    // Snappy 140ms Exit Animation
    private fun animateExit(view: View, onEnd: () -> Unit) {
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.animate()
            .scaleX(0.92f)
            .scaleY(0.92f)
            .alpha(0f)
            .setDuration(140)
            .setInterpolator(AccelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.setLayerType(View.LAYER_TYPE_NONE, null)
                    onEnd()
                }
            })
            .start()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun applyTactileScaleFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                }
            }
            false
        }
    }

    private fun safelyDismiss(dialog: Dialog, activity: Activity) {
        if (!activity.isFinishing && !activity.isDestroyed) {
            try {
                dialog.dismiss()
            } catch (_: Exception) {}
        }
    }

    private fun adjustAlpha(color: Int, factor: Float): Int {
        val alpha = Math.round(Color.alpha(color) * factor)
        val red = Color.red(color)
        val green = Color.green(color)
        val blue = Color.blue(color)
        return Color.argb(alpha, red, green, blue)
    }
}
