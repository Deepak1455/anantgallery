package com.anantgallery.anantgallery

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Dialog
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.anantgallery.anantgallery.databinding.ActivitySecureChatBinding
import com.anantgallery.anantgallery.databinding.ItemChatMessageBinding
import com.anantgallery.anantgallery.notifications.ActiveChatState
import com.anantgallery.anantgallery.notifications.ChatMediaPickerBottomSheet
import com.anantgallery.anantgallery.notifications.MediaPickerItem
import com.anantgallery.anantgallery.notifications.SmartNotificationManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class SecureChatRoomActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySecureChatBinding
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val firestore by lazy { FirebaseFirestore.getInstance() }

    private var roomId: String = ""
    private var otherUserUid: String = ""
    private var otherUserEmail: String = ""
    private var otherUserName: String = ""
    private var otherUserPhotoUrl: String = ""

    private var attachedPhotoUrl: String = ""
    private var chosenMaxViews: Int = 2

    private var messagesListener: ListenerRegistration? = null
    private var roomDocListener: ListenerRegistration? = null

    private lateinit var messageAdapter: RoomChatMessageAdapter

    // Typing & Heartbeat
    private var lastTypingUpdateTime: Long = 0L
    private val stopTypingHandler = Handler(Looper.getMainLooper())
    private val heartbeatHandler = Handler(Looper.getMainLooper())
    private var heartbeatRunnable: Runnable? = null

    // Photo Capture
    private var currentCameraUri: Uri? = null
    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) {
            currentCameraUri?.let { uploadAndSendGalleryPhoto(it) }
        } else {
            AnantPopupUI.showBanner(this, "Camera capture cancelled", R.drawable.ic_camera, accentColorHex = "#94A3B8")
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            launchCameraCapture()
        } else {
            AnantPopupUI.showBanner(
                activity = this,
                message = "Camera permission required to take secure photos",
                iconRes = R.drawable.ic_camera,
                actionText = "Settings",
                accentColorHex = "#EF4444",
                isChatTheme = true,
                onActionClick = {
                    try {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", packageName, null)
                        }
                        startActivity(intent)
                    } catch (_: Exception) {}
                }
            )
        }
    }

    private fun checkAndLaunchCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { uploadAndSendGalleryPhoto(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        super.onCreate(savedInstanceState)
        binding = ActivitySecureChatBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Show room screen, hide list screen
        binding.layoutChatScreen.visibility = View.VISIBLE
        binding.layoutRoomsScreen.visibility = View.GONE

        extractIntentData(intent)
        setupInsets()
        setupMessageRecyclerView()
        setupListeners()
        updateChipStyles()

        if (roomId.isNotBlank()) {
            observeRoomDoc()
            listenToMessages()
            startOnlineHeartbeat()
        } else {
            Toast.makeText(this, "Error: Invalid Chat Room", Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleChatRoomSwitchIntent(intent)
    }

    private fun handleChatRoomSwitchIntent(newIntent: Intent) {
        val newRoomId = newIntent.getStringExtra(EXTRA_CHAT_ID)
            ?: newIntent.getStringExtra("OPEN_ROOM_ID")
            ?: newIntent.getStringExtra("chatId")
            ?: ""

        val newOtherUid = newIntent.getStringExtra(EXTRA_OTHER_USER_UID)
            ?: newIntent.getStringExtra("EXTRA_OTHER_USER_UID")
            ?: newIntent.getStringExtra("senderUid")
            ?: ""

        val newOtherEmail = (newIntent.getStringExtra(EXTRA_OTHER_USER_EMAIL)
            ?: newIntent.getStringExtra("senderEmail")
            ?: "").lowercase(Locale.ROOT)

        val newOtherName = newIntent.getStringExtra(EXTRA_OTHER_USER_NAME)
            ?: newIntent.getStringExtra("senderName")
            ?: ""

        val newOtherPhoto = newIntent.getStringExtra(EXTRA_OTHER_USER_PHOTO)
            ?: newIntent.getStringExtra("senderPhotoUrl")
            ?: ""

        val myUid = currentUserUid()

        var resolvedOtherUid = newOtherUid
        if (resolvedOtherUid.isBlank() && newRoomId.isNotBlank()) {
            val parts = newRoomId.split("_")
            if (parts.size == 2) {
                resolvedOtherUid = parts.firstOrNull { it != myUid }.orEmpty()
            }
        }

        val resolvedRoomId = if (newRoomId.isNotBlank()) {
            newRoomId
        } else if (myUid.isNotBlank() && resolvedOtherUid.isNotBlank()) {
            ChatConnectionManager.getRoomId(myUid, resolvedOtherUid)
        } else {
            ""
        }

        if (resolvedRoomId.isNotBlank() && (resolvedRoomId != roomId || (resolvedOtherUid.isNotBlank() && resolvedOtherUid != otherUserUid))) {
            messagesListener?.remove()
            messagesListener = null
            roomDocListener?.remove()
            roomDocListener = null
            presenceDocListener?.remove()
            presenceDocListener = null
            requestDocListener?.remove()
            requestDocListener = null
            likesListener?.remove()
            likesListener = null
            stopPresenceTicker()

            clearReplyState()
            attachedPhotoUrl = ""
            updateAttachmentPreview()
            messageAdapter.submitList(emptyList())

            roomId = resolvedRoomId
            otherUserUid = resolvedOtherUid
            otherUserEmail = newOtherEmail
            otherUserName = newOtherName
            otherUserPhotoUrl = newOtherPhoto

            if (roomId.isNotBlank()) {
                ActiveChatState.onChatOpened(this, roomId)
            }
            if (otherUserUid.isNotBlank()) {
                SecureChatStateManager.activeOtherUid = otherUserUid
            }

            val cleanName = otherUserName.ifBlank { SecureChatActivity.formatCleanName(otherUserEmail) }
            binding.tvActiveParticipantName.text = cleanName
            binding.tvActiveParticipantEmail.text = otherUserEmail
            renderUserAvatar(otherUserPhotoUrl, cleanName)

            if (otherUserUid.isNotBlank() && (otherUserEmail.isBlank() || otherUserName.isBlank())) {
                resolveOtherUserInfoByUid(otherUserUid)
            } else if (otherUserUid.isBlank() && otherUserEmail.isNotBlank()) {
                resolveOtherUserInfoByEmail(otherUserEmail)
            }

            resetRoomUnreadState()
            markUnseenMessagesAsSeen()
            observeRoomDoc()
            listenToMessages()
            startOnlineHeartbeat()
            observeOtherUserPresence()
            observeOtherUserLikes()
            startPresenceTicker()
        }
    }

    private fun extractIntentData(intent: Intent?) {
        if (intent == null) return
        roomId = intent.getStringExtra(EXTRA_CHAT_ID)
            ?: intent.getStringExtra("OPEN_ROOM_ID")
            ?: intent.getStringExtra("chatId")
            ?: ""
        otherUserUid = intent.getStringExtra(EXTRA_OTHER_USER_UID)
            ?: intent.getStringExtra("EXTRA_OTHER_USER_UID")
            ?: intent.getStringExtra("senderUid")
            ?: ""
        otherUserEmail = (intent.getStringExtra(EXTRA_OTHER_USER_EMAIL)
            ?: intent.getStringExtra("senderEmail")
            ?: "").lowercase(Locale.ROOT)
        otherUserName = intent.getStringExtra(EXTRA_OTHER_USER_NAME)
            ?: intent.getStringExtra("senderName")
            ?: ""
        otherUserPhotoUrl = intent.getStringExtra(EXTRA_OTHER_USER_PHOTO)
            ?: intent.getStringExtra("senderPhotoUrl")
            ?: ""

        val myUid = currentUserUid()

        if (otherUserUid.isBlank() && roomId.isNotBlank()) {
            val parts = roomId.split("_")
            if (parts.size == 2) {
                otherUserUid = parts.firstOrNull { it != myUid }.orEmpty()
            }
        }

        if (roomId.isBlank() && myUid.isNotBlank() && otherUserUid.isNotBlank()) {
            roomId = ChatConnectionManager.getRoomId(myUid, otherUserUid)
        }

        if (otherUserUid.isNotBlank() && (otherUserEmail.isBlank() || otherUserName.isBlank())) {
            resolveOtherUserInfoByUid(otherUserUid)
        } else if (otherUserUid.isBlank() && otherUserEmail.isNotBlank()) {
            resolveOtherUserInfoByEmail(otherUserEmail)
        }

        val preselected = intent.getStringExtra(SecureChatActivity.EXTRA_PRESELECTED_PHOTO)
            ?: intent.getStringExtra(SecureChatActivity.EXTRA_PHOTO_URL)
        if (!preselected.isNullOrBlank()) {
            attachedPhotoUrl = SecureChatActivity.sanitizeUrl(preselected)
            updateAttachmentPreview()
        }
    }

    private fun resolveOtherUserInfoByUid(uid: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val doc = firestore.collection("users").document(uid).get().await()
                if (doc.exists()) {
                    if (otherUserEmail.isBlank()) otherUserEmail = doc.getString("email").orEmpty().lowercase(Locale.ROOT)
                    if (otherUserName.isBlank()) otherUserName = doc.getString("displayName") ?: doc.getString("name") ?: SecureChatActivity.formatCleanName(otherUserEmail)
                    if (otherUserPhotoUrl.isBlank()) otherUserPhotoUrl = doc.getString("photoUrl").orEmpty()
                    withContext(Dispatchers.Main) {
                        binding.tvActiveParticipantName.text = otherUserName
                        binding.tvActiveParticipantEmail.text = otherUserEmail
                        renderUserAvatar(otherUserPhotoUrl, otherUserName)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun resolveOtherUserInfoByEmail(email: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val snap = firestore.collection("users").whereEqualTo("email", email).limit(1).get().await()
                snap.documents.firstOrNull()?.let { doc ->
                    otherUserUid = doc.getString("uid") ?: doc.id
                    if (otherUserName.isBlank()) otherUserName = doc.getString("displayName") ?: doc.getString("name") ?: SecureChatActivity.formatCleanName(email)
                    if (otherUserPhotoUrl.isBlank()) otherUserPhotoUrl = doc.getString("photoUrl").orEmpty()
                    val myUid = currentUserUid()
                    if (roomId.isBlank() && myUid.isNotBlank() && otherUserUid.isNotBlank()) {
                        roomId = ChatConnectionManager.getRoomId(myUid, otherUserUid)
                    }
                    withContext(Dispatchers.Main) {
                        binding.tvActiveParticipantName.text = otherUserName
                        binding.tvActiveParticipantEmail.text = otherUserEmail
                        renderUserAvatar(otherUserPhotoUrl, otherUserName)
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private val userProfileCache = ConcurrentHashMap<String, UserProfile>()

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootSecureChat) { _, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            val imeInsets = insets.getInsets(WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.navigationBars())
            val density = resources.displayMetrics.density

            val safeTopMargin = statusBarInsets.top + (8 * density).toInt()
            (binding.cardActiveChatBar.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                lp.topMargin = safeTopMargin
                binding.cardActiveChatBar.layoutParams = lp
            }

            val bottomInset = maxOf(imeInsets.bottom, 0)
            binding.layoutComposerContainer.setPadding(0, 0, 0, bottomInset)

            if (imeInsets.bottom > 0 && messageAdapter.itemCount > 0) {
                binding.rvMessages.post {
                    binding.rvMessages.scrollToPosition(messageAdapter.itemCount - 1)
                }
            }
            insets
        }
    }

    private var activeReplyToMsg: SecureChatMessage? = null
    private var disappearAfterHours = 0

    private fun setReplyMessage(msg: SecureChatMessage) {
        activeReplyToMsg = msg
        val myUid = currentUserUid()
        val myEmail = currentUserEmail()

        val senderName = if ((msg.senderUid == myUid) || (msg.senderEmail.isNotBlank() && msg.senderEmail.equals(myEmail, ignoreCase = true))) {
            "Yourself"
        } else {
            msg.senderName.ifBlank { SecureChatActivity.formatCleanName(msg.senderEmail) }
        }

        val snippet = if (msg.photoUrl.isNotBlank()) {
            "View-Limit Protected Photo"
        } else {
            msg.text
        }

        binding.tvReplyPreviewHeader.text = "Replying to $senderName"
        binding.tvReplyPreviewSnippet.text = snippet

        binding.cardReplyPreviewBar.visibility = View.VISIBLE
        binding.cardReplyPreviewBar.alpha = 0f
        binding.cardReplyPreviewBar.translationY = 20f
        binding.cardReplyPreviewBar.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220)
            .setInterpolator(OvershootInterpolator(1.4f))
            .start()

        binding.etMessageInput.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(binding.etMessageInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun clearReplyState() {
        activeReplyToMsg = null
        binding.cardReplyPreviewBar.animate()
            .alpha(0f)
            .translationY(20f)
            .setDuration(160)
            .withEndAction {
                binding.cardReplyPreviewBar.visibility = View.GONE
            }
            .start()
    }

    private fun setupMessageRecyclerView() {
        val myUid = currentUserUid()
        messageAdapter = RoomChatMessageAdapter(
            currentUid = myUid,
            onViewPhotoClick = { msg -> handleViewPhoto(msg) },
            onSenderPreviewClick = { msg ->
                showProtectedPhotoModal(
                    photoUrl = msg.photoUrl,
                    newCount = msg.currentViews,
                    maxViews = msg.maxViews,
                    senderEmail = msg.senderEmail,
                    isSenderPreview = true
                )
            },
            onRevokeClick = { msg -> handleRevokeAccess(msg) },
            onMessageLongClick = { msg -> showMessageActionsBottomSheet(msg) },
            onToggleReaction = { msg, key -> toggleMessageReaction(msg, key) }
        )

        binding.rvMessages.apply {
            layoutManager = LinearLayoutManager(this@SecureChatRoomActivity).apply {
                stackFromEnd = true
            }
            adapter = messageAdapter
            setItemViewCacheSize(30)
            setHasFixedSize(true)
        }

        val swipeToReplyController = MessageSwipeController(this) { position ->
            if (position in 0 until messageAdapter.itemCount) {
                val msg = messageAdapter.getMessageAt(position)
                setReplyMessage(msg)
            }
        }
        val itemTouchHelper = ItemTouchHelper(swipeToReplyController)
        itemTouchHelper.attachToRecyclerView(binding.rvMessages)
    }

    private fun setupListeners() {
        binding.btnMuteChat.setOnClickListener {
            if (roomId.isBlank()) return@setOnClickListener
            val currentMuted = AnantNotificationHelper.isChatMuted(this, roomId)
            val newMuted = !currentMuted
            AnantNotificationHelper.setChatMuted(this, roomId, newMuted)
            updateMuteButtonUI()
            val text = if (newMuted) "Chat muted" else "Chat unmuted"
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        }

        binding.btnCancelReply.setOnClickListener {
            clearReplyState()
        }

        binding.btnBackToRooms.setOnClickListener {
            triggerHapticFeedback()
            finish()
        }

        binding.btnDeleteChat.setOnClickListener {
            triggerHapticFeedback()
            showDeleteChatOptionsDialog()
        }

        binding.btnSendMessage.setOnClickListener {
            triggerHapticFeedback()
            sendMessage()
        }

        binding.btnAttachPhoto.setOnClickListener {
            triggerHapticFeedback()
            showPhotoPickerDialog()
        }

        binding.btnCameraPhoto.setOnClickListener {
            triggerHapticFeedback()
            checkAndLaunchCamera()
        }

        binding.btnClearAttachment.setOnClickListener {
            attachedPhotoUrl = ""
            updateAttachmentPreview()
        }

        binding.chip1View.setOnClickListener {
            chosenMaxViews = 1
            updateChipStyles()
        }
        binding.chip2Views.setOnClickListener {
            chosenMaxViews = 2
            updateChipStyles()
        }
        binding.chip5Views.setOnClickListener {
            chosenMaxViews = 5
            updateChipStyles()
        }

        binding.etMessageInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val text = s?.toString().orEmpty()
                if (text.isNotBlank()) {
                    sendTypingState(true)
                } else {
                    sendTypingState(false)
                }
            }
        })
    }

    private fun updateChipStyles() {
        val selectedBg = "#10B981".toColorInt()
        val defaultBg = "#1E2433".toColorInt()
        val defaultStroke = "#3D465E".toColorInt()

        val chips = listOf(
            Triple(binding.chip1View, 1, "1 View"),
            Triple(binding.chip2Views, 2, "2 Views"),
            Triple(binding.chip5Views, 5, "5 Views")
        )

        chips.forEach { (chip, count, label) ->
            if (chosenMaxViews == count) {
                chip.chipBackgroundColor = ColorStateList.valueOf(selectedBg)
                chip.chipStrokeColor = ColorStateList.valueOf(selectedBg)
                chip.chipStrokeWidth = dpToPx(2).toFloat()
            } else {
                chip.chipBackgroundColor = ColorStateList.valueOf(defaultBg)
                chip.chipStrokeColor = ColorStateList.valueOf(defaultStroke)
                chip.chipStrokeWidth = dpToPx(1).toFloat()
            }
            chip.text = label
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private var dotAnimators: List<ValueAnimator>? = null

    private val stopTypingRunnable = Runnable {
        val myUid = currentUserUid()
        if (roomId.isNotBlank() && myUid.isNotBlank()) {
            firestore.collection("secure_chats").document(roomId)
                .update(
                    mapOf(
                        "typingStatus.$myUid" to false,
                        "typingTimestamps.$myUid" to System.currentTimeMillis()
                    )
                )
        }
    }

    private fun sendTypingState(isTyping: Boolean) {
        val myUid = currentUserUid()
        if (roomId.isBlank() || myUid.isBlank()) return
        stopTypingHandler.removeCallbacks(stopTypingRunnable)
        if (!isTyping) {
            stopTypingRunnable.run()
        } else {
            val now = System.currentTimeMillis()
            if (now - lastTypingUpdateTime > 2000L) {
                lastTypingUpdateTime = now
                firestore.collection("secure_chats").document(roomId)
                    .update(
                        mapOf(
                            "typingStatus.$myUid" to true,
                            "typingTimestamps.$myUid" to now
                        )
                    )
            }
            stopTypingHandler.postDelayed(stopTypingRunnable, 3000L)
        }
    }

    private fun startTypingDotAnimations() {
        stopTypingDotAnimations()
        val dots = listOf(binding.dotTyping1, binding.dotTyping2, binding.dotTyping3)
        val animators = mutableListOf<ValueAnimator>()

        dots.forEachIndexed { index, dotView ->
            val animator = ValueAnimator.ofFloat(0f, -7f, 0f).apply {
                duration = 550
                startDelay = index * 140L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.RESTART
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { anim ->
                    val translationY = anim.animatedValue as Float
                    dotView.translationY = translationY
                    val progress = Math.abs(translationY) / 7f
                    dotView.alpha = 0.35f + progress * 0.65f
                }
            }
            animator.start()
            animators.add(animator)
        }
        dotAnimators = animators
    }

    private fun stopTypingDotAnimations() {
        dotAnimators?.forEach { it.cancel() }
        dotAnimators = null
        binding.dotTyping1.translationY = 0f
        binding.dotTyping2.translationY = 0f
        binding.dotTyping3.translationY = 0f
        binding.dotTyping1.alpha = 0.5f
        binding.dotTyping2.alpha = 0.5f
        binding.dotTyping3.alpha = 0.5f
    }

    private fun updateTypingIndicatorUi(isTyping: Boolean) {
        if (isTyping) {
            binding.tvActiveParticipantEmail.text = "Typing..."
            binding.tvActiveParticipantEmail.setTextColor(Color.parseColor("#10B981"))

            if (binding.cardTypingIndicator.visibility != View.VISIBLE) {
                binding.cardTypingIndicator.visibility = View.VISIBLE
                binding.cardTypingIndicator.alpha = 0f
                binding.cardTypingIndicator.animate().alpha(1f).setDuration(200).start()
            }
            startTypingDotAnimations()

            val lm = binding.rvMessages.layoutManager as? LinearLayoutManager
            if (lm != null) {
                val lastVisible = lm.findLastCompletelyVisibleItemPosition()
                val totalItems = messageAdapter.itemCount
                if (totalItems > 0 && (lastVisible >= totalItems - 3 || !binding.rvMessages.canScrollVertically(1))) {
                    binding.rvMessages.smoothScrollToPosition(totalItems - 1)
                }
            }
        } else {
            binding.tvActiveParticipantEmail.text = otherUserEmail
            binding.tvActiveParticipantEmail.setTextColor(Color.parseColor("#94A3B8"))

            if (binding.cardTypingIndicator.visibility == View.VISIBLE) {
                binding.cardTypingIndicator.animate()
                    .alpha(0f)
                    .setDuration(180)
                    .withEndAction { binding.cardTypingIndicator.visibility = View.GONE }
                    .start()
            }
            stopTypingDotAnimations()
        }
    }

    private var presenceDocListener: ListenerRegistration? = null
    private var otherLastSeenMillis: Long = 0L
    private var otherIsOnline: Boolean = false
    private var isOtherUserTyping: Boolean = false

    private val presenceTickerHandler = Handler(Looper.getMainLooper())
    private var presenceTickerRunnable: Runnable? = null

    private fun observeOtherUserPresence() {
        if (otherUserUid.isBlank()) return
        presenceDocListener?.remove()

        presenceDocListener = firestore.collection("users")
            .document(otherUserUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener

                otherIsOnline = parseToBoolean(snapshot.get("isOnline"))
                otherLastSeenMillis = snapshot.getSafeLong("lastSeenMillis") ?: 0L

                updateHeaderPresenceUi()
            }
        observeOtherUserLikes()
    }

    private var likesListener: ListenerRegistration? = null

    private fun observeOtherUserLikes() {
        if (otherUserUid.isBlank()) return
        val myUid = currentUserUid()

        likesListener?.remove()
        likesListener = ChatLikesAndRoomSync.observeUserLikes(otherUserUid, myUid) { likesCount, isLikedByMe, _ ->
            binding.tvHeaderLikesCount.text = likesCount.toString()
            binding.ivHeaderHeartIcon.setColorFilter(Color.parseColor(if (isLikedByMe) "#F43F5E" else "#64748B"))
        }

        binding.btnHeaderLikeToggle.setOnClickListener {
            binding.ivHeaderHeartIcon.animate().scaleX(1.35f).scaleY(1.35f).setDuration(120)
                .setInterpolator(OvershootInterpolator(1.3f))
                .withEndAction {
                    binding.ivHeaderHeartIcon.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                }.start()

            ChatLikesAndRoomSync.toggleLikeForUser(
                targetUid = otherUserUid,
                currentUid = myUid,
                currentName = currentUserName(),
                currentEmail = currentUserEmail(),
                currentPhotoUrl = currentUserPhotoUrl()
            ) { _, _ -> }
        }

        binding.btnHeaderLikeToggle.setOnLongClickListener {
            ChatLikesAndRoomSync.showLikedByDialog(this, otherUserUid, otherUserName)
            true
        }
    }

    private fun updateHeaderPresenceUi() {
        if (isOtherUserTyping) {
            binding.cardPresenceDot.setCardBackgroundColor(Color.parseColor("#10B981"))
            binding.cardActiveAvatar.strokeColor = Color.parseColor("#10B981")
            binding.tvActiveParticipantEmail.text = "typing..."
            binding.tvActiveParticipantEmail.setTextColor(Color.parseColor("#10B981"))
            binding.tvActiveParticipantEmail.setTypeface(null, Typeface.BOLD)
            return
        }

        val isActiveNow = SecurePresenceManager.isUserActiveNow(otherIsOnline, otherLastSeenMillis)

        if (isActiveNow) {
            binding.cardPresenceDot.setCardBackgroundColor(Color.parseColor("#10B981"))
            binding.cardActiveAvatar.strokeColor = Color.parseColor("#10B981")
            binding.tvActiveParticipantEmail.text = "Active now"
            binding.tvActiveParticipantEmail.setTextColor(Color.parseColor("#10B981"))
            binding.tvActiveParticipantEmail.setTypeface(null, Typeface.BOLD)
        } else {
            binding.cardPresenceDot.setCardBackgroundColor(Color.parseColor("#64748B"))
            binding.cardActiveAvatar.strokeColor = Color.parseColor("#475569")
            val lastSeenStr = SecurePresenceManager.formatLastActive(otherLastSeenMillis)
            binding.tvActiveParticipantEmail.text = lastSeenStr
            binding.tvActiveParticipantEmail.setTextColor(Color.parseColor("#94A3B8"))
            binding.tvActiveParticipantEmail.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun startPresenceTicker() {
        stopPresenceTicker()
        presenceTickerRunnable = object : Runnable {
            override fun run() {
                updateHeaderPresenceUi()
                presenceTickerHandler.postDelayed(this, 30_000L)
            }
        }
        presenceTickerHandler.post(presenceTickerRunnable!!)
    }

    private fun stopPresenceTicker() {
        presenceTickerRunnable?.let { presenceTickerHandler.removeCallbacks(it) }
        presenceTickerRunnable = null
    }

    override fun onResume() {
        super.onResume()
        if (roomId.isNotBlank()) {
            ActiveChatState.onChatOpened(this, roomId)
        }
        if (otherUserUid.isNotBlank()) {
            SecureChatStateManager.activeOtherUid = otherUserUid
        }

        if (roomId.isNotBlank()) {
            try {
                val notificationManager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && notificationManager != null) {
                    val activeNotifs = notificationManager.activeNotifications
                    if (activeNotifs != null) {
                        for (notif in activeNotifs) {
                            if (notif.id == roomId.hashCode() || (notif.tag != null && notif.tag.startsWith(roomId))) {
                                notificationManager.cancel(notif.tag, notif.id)
                            }
                        }
                    }
                }
                NotificationManagerCompat.from(this).cancel(roomId.hashCode())
                NotificationManagerCompat.from(this).cancel(roomId, 0)
            } catch (_: Exception) {}
            SecureChatStateManager.clearUnreadStack(this, roomId)
            AnantNotificationHelper.clearNotificationBuffer(roomId, this)
            SmartNotificationManager.clearThreadOnVercelBackend(this, roomId)
            updateMuteButtonUI()
            resetRoomUnreadState()
            markUnseenMessagesAsSeen()
            observeOtherUserPresence()
            startPresenceTicker()
        }
    }

    private fun updateMuteButtonUI() {
        if (roomId.isBlank()) return
        val isMuted = AnantNotificationHelper.isChatMuted(this, roomId)
        if (isMuted) {
            binding.btnMuteChat.setImageResource(R.drawable.ic_bell_off)
            binding.btnMuteChat.imageTintList = ColorStateList.valueOf(Color.parseColor("#64748B"))
        } else {
            binding.btnMuteChat.setImageResource(R.drawable.ic_bell)
            binding.btnMuteChat.imageTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
        }
    }

    private fun removeSnapshotListeners() {
        messagesListener?.remove()
        messagesListener = null
        roomDocListener?.remove()
        roomDocListener = null
        presenceDocListener?.remove()
        presenceDocListener = null
        requestDocListener?.remove()
        requestDocListener = null
        likesListener?.remove()
        likesListener = null
    }

    override fun onPause() {
        super.onPause()
        sendTypingState(false)
        stopTypingDotAnimations()
        ActiveChatState.onChatClosed(this, roomId)
        stopOnlineHeartbeat()
        stopPresenceTicker()
        removeSnapshotListeners()
    }

    override fun onDestroy() {
        super.onDestroy()
        sendTypingState(false)
        stopTypingDotAnimations()
        removeSnapshotListeners()
        stopPresenceTicker()
    }

    private fun resetRoomUnreadState() {
        val currentUid = currentUserUid()
        val myEmail = currentUserEmail()
        if (roomId.isBlank() || currentUid.isBlank()) return

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val updates = hashMapOf<String, Any>(
                    "unreadCount_$currentUid" to 0L,
                    "unreadCounts" to mapOf(currentUid to 0L)
                )
                if (myEmail.isNotBlank()) {
                    updates["unreadCount_$myEmail"] = 0L
                }
                firestore.collection("secure_chats").document(roomId)
                    .set(updates, SetOptions.merge())
            } catch (e: Exception) {
                Log.e("SecureChatRoom", "Failed to reset unread state: ${e.localizedMessage}")
            }
        }
    }

    private fun markUnseenMessagesAsSeen() {
        val myUid = currentUserUid()
        val myEmail = currentUserEmail()
        if (roomId.isBlank()) return

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val snapshot = firestore.collection("secure_chats")
                    .document(roomId)
                    .collection("messages")
                    .get()
                    .await()

                if (!snapshot.isEmpty) {
                    val unseenDocs = snapshot.documents.filter { doc ->
                        val senderUid = doc.getString("senderUid") ?: doc.getString("senderId") ?: ""
                        val senderEmail = (doc.getString("senderEmail") ?: "").lowercase(Locale.ROOT)
                        val isFromMe = (senderUid == myUid) ||
                                (senderEmail.isNotBlank() && senderEmail.equals(myEmail, ignoreCase = true))

                        val isAlreadySeen = (doc.getBoolean("isSeen") == true) || (doc.getBoolean("seen") == true)

                        !isFromMe && !isAlreadySeen
                    }

                    if (unseenDocs.isNotEmpty()) {
                        val chunks = unseenDocs.chunked(450)
                        for (chunk in chunks) {
                            val batch = firestore.batch()
                            for (doc in chunk) {
                                batch.update(
                                    doc.reference,
                                    mapOf(
                                        "seen" to true,
                                        "isSeen" to true,
                                        "seenAt" to FieldValue.serverTimestamp()
                                    )
                                )
                            }
                            batch.commit().await()
                        }
                    }
                }

                resetRoomUnreadState()

            } catch (e: Exception) {
                Log.e("SecureChatRoom", "Failed to mark unseen messages: ${e.localizedMessage}")
            }
        }
    }

    private fun observeRoomDoc() {
        val myUid = currentUserUid()
        val myEmail = currentUserEmail()

        roomDocListener?.remove()
        roomDocListener = firestore.collection("secure_chats")
            .document(roomId)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener

                val room = snapshot.safeToObject(SecureChatRoom::class.java)?.copy(roomId = snapshot.id)
                    ?: return@addSnapshotListener

                // Determine other user's info
                val participantList = room.participants
                otherUserUid = participantList.firstOrNull { it != myUid }.orEmpty()

                val emailList = room.participantEmails
                if (otherUserEmail.isBlank()) {
                    otherUserEmail = emailList.firstOrNull { !it.equals(myEmail, ignoreCase = true) }.orEmpty()
                }

                if (otherUserName.isBlank()) {
                    otherUserName = room.participantNames[otherUserUid]
                        ?: SecureChatActivity.formatCleanName(otherUserEmail)
                }
                otherUserPhotoUrl = room.participantPhotos[otherUserUid] ?: ""

                binding.tvActiveParticipantName.text = otherUserName

                val typingStatusMap = snapshot.get("typingStatus") as? Map<String, Any> ?: emptyMap()
                val typingTimestampsMap = snapshot.get("typingTimestamps") as? Map<String, Any> ?: emptyMap()

                val isTypingVal = parseToBoolean(typingStatusMap[otherUserUid])
                val tsVal = parseToLong(typingTimestampsMap[otherUserUid]) ?: 0L
                val isOtherTypingActive = isTypingVal && (System.currentTimeMillis() - tsVal <= 5000L)

                isOtherUserTyping = isOtherTypingActive
                updateTypingIndicatorUi(isOtherTypingActive)

                renderUserAvatar(otherUserPhotoUrl, otherUserName)
                cacheParticipantProfiles(myUid, otherUserUid)
                observeOtherUserPresence()
                observeChatRequestDoc()
                updateHeaderPresenceUi()
            }
    }

    private var requestDocListener: ListenerRegistration? = null

    private fun observeChatRequestDoc() {
        if (roomId.isBlank()) return
        val myUid = currentUserUid()

        requestDocListener?.remove()
        requestDocListener = firestore.collection("chat_requests")
            .document(roomId)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) {
                    updateRequestLockState("accepted", "", myUid)
                    return@addSnapshotListener
                }

                val req = snapshot.safeToObject(ChatRequest::class.java)
                val status = req?.status ?: "accepted"
                val fromUid = req?.fromUid.orEmpty()

                updateRequestLockState(status, fromUid, myUid)
            }
    }

    private fun updateRequestLockState(status: String, fromUid: String, myUid: String) {
        if (status == "accepted") {
            binding.cardRequestLockBanner.visibility = View.GONE
            binding.cardComposer.visibility = View.VISIBLE
            binding.etMessageInput.isEnabled = true
            binding.btnCameraPhoto.isEnabled = true
            binding.btnAttachPhoto.isEnabled = true
            binding.btnSendMessage.isEnabled = true
        } else {
            binding.cardRequestLockBanner.visibility = View.VISIBLE
            binding.cardComposer.visibility = View.GONE
            binding.etMessageInput.isEnabled = false
            binding.btnCameraPhoto.isEnabled = false
            binding.btnAttachPhoto.isEnabled = false
            binding.btnSendMessage.isEnabled = false

            when {
                status == "pending" && fromUid == myUid -> {
                    binding.tvLockBannerMessage.text = "Waiting for $otherUserName to accept your chat request"
                    binding.btnLockCancel.visibility = View.VISIBLE
                    binding.btnLockAccept.visibility = View.GONE
                    binding.btnLockDecline.visibility = View.GONE

                    binding.btnLockCancel.setOnClickListener {
                        ModernDialogHelper.showConfirmDialog(
                            context = this,
                            title = "Cancel Request",
                            message = "Are you sure you want to cancel your chat request to '$otherUserName'?",
                            iconRes = R.drawable.ic_close,
                            isDangerous = true,
                            confirmButtonText = "Cancel Request",
                            cancelButtonText = "Keep Waiting"
                        ) {
                            ChatConnectionManager.cancelChatRequest(roomId) { success, _ ->
                                if (success) {
                                    finish()
                                }
                            }
                        }
                    }
                }
                status == "pending" && fromUid != myUid -> {
                    binding.tvLockBannerMessage.text = "$otherUserName wants to chat with you"
                    binding.btnLockAccept.visibility = View.VISIBLE
                    binding.btnLockDecline.visibility = View.VISIBLE
                    binding.btnLockCancel.visibility = View.GONE

                    binding.btnLockAccept.setOnClickListener {
                        ChatConnectionManager.acceptChatRequest(roomId) { success, error ->
                            if (success) {
                                AnantPopupUI.showBanner(this, "Chat Request Accepted", R.drawable.ic_check)
                            } else {
                                Toast.makeText(this, error ?: "Failed to accept request", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    binding.btnLockDecline.setOnClickListener {
                        ChatConnectionManager.declineChatRequest(roomId) { success, _ ->
                            if (success) {
                                finish()
                            }
                        }
                    }
                }
                else -> {
                    binding.tvLockBannerMessage.text = "Messaging is disabled for this conversation"
                    binding.btnLockAccept.visibility = View.GONE
                    binding.btnLockDecline.visibility = View.GONE
                    binding.btnLockCancel.visibility = View.GONE
                }
            }
        }
    }

    private fun listenToMessages() {
        val myUid = currentUserUid()
        val myEmail = currentUserEmail()

        messagesListener?.remove()
        messagesListener = firestore.collection("secure_chats")
            .document(roomId)
            .collection("messages")
            .orderBy("createdAt")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener

                val list = ArrayList<SecureChatMessage>()
                var hasUnseenIncoming = false

                for (doc in snapshot.documents) {
                    val msg = doc.safeToObject(SecureChatMessage::class.java)?.copy(messageId = doc.id)
                    if (msg != null) {
                        if (msg.deletedFor.contains(myUid)) {
                            continue
                        }
                        list.add(msg)
                        val isFromMe = (msg.senderUid == myUid) ||
                                (msg.senderEmail.isNotBlank() && msg.senderEmail.equals(myEmail, ignoreCase = true))
                        if (!isFromMe && !msg.isSeen) {
                            hasUnseenIncoming = true
                        }
                    }
                }

                messageAdapter.submitList(list) {
                    if (list.isNotEmpty()) {
                        binding.rvMessages.scrollToPosition(list.size - 1)
                    }
                }

                // REQUIREMENT 1: While actively resumed inside room, mark incoming messages seen immediately
                if (hasUnseenIncoming && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    markUnseenMessagesAsSeen()
                    resetRoomUnreadState()
                }
            }
    }

    private fun sendMessage() {
        sendTypingState(false)
        val text = binding.etMessageInput.text.toString().trim()
        val photoUrl = attachedPhotoUrl.trim()

        if (text.isBlank() && photoUrl.isBlank()) {
            return
        }

        binding.etMessageInput.text?.clear()
        attachedPhotoUrl = ""
        updateAttachmentPreview()

        if (photoUrl.isNotBlank()) {
            sendPhotoMessageDirect(photoUrl, text)
        } else {
            sendTextMessageDirect(text)
        }
    }

    private fun sendTextMessageDirect(text: String) {
        val senderUid = currentUserUid()
        val senderEmail = currentUserEmail()
        val senderName = currentUserName()
        val senderPhotoUrl = currentUserPhotoUrl()

        val replyMsg = activeReplyToMsg
        val replyToId = replyMsg?.messageId.orEmpty()
        val replyToUid = replyMsg?.senderUid.orEmpty()
        val replyToName = if (replyMsg != null) {
            val myUid = currentUserUid()
            val myEmail = currentUserEmail()
            if ((replyMsg.senderUid == myUid) || (replyMsg.senderEmail.isNotBlank() && replyMsg.senderEmail.equals(myEmail, ignoreCase = true))) {
                "Yourself"
            } else {
                replyMsg.senderName.ifBlank { SecureChatActivity.formatCleanName(replyMsg.senderEmail) }
            }
        } else ""
        val replyToSnippet = if (replyMsg != null) {
            if (replyMsg.photoUrl.isNotBlank()) "View-Limit Protected Photo" else replyMsg.text
        } else ""
        val replyType = if (replyMsg != null) {
            if (replyMsg.photoUrl.isNotBlank()) "photo" else "text"
        } else ""

        clearReplyState()

        val msgRef = firestore.collection("secure_chats")
            .document(roomId)
            .collection("messages")
            .document()

        val msgData = hashMapOf<String, Any?>(
            "messageId" to msgRef.id,
            "roomId" to roomId,
            "senderUid" to senderUid,
            "senderEmail" to senderEmail,
            "senderName" to senderName,
            "senderPhotoUrl" to senderPhotoUrl,
            "text" to text,
            "photoUrl" to "",
            "maxViews" to 1,
            "currentViews" to 0,
            "isRevoked" to false,
            "reactions" to emptyMap<String, String>(),
            "expiresAt" to (if (disappearAfterHours > 0) System.currentTimeMillis() + (disappearAfterHours * 3600_000L) else 0L),
            "seen" to false,
            "isSeen" to false,
            "deletedFor" to emptyList<String>(),
            "replyToMessageId" to replyToId,
            "replyToSenderUid" to replyToUid,
            "replyToSenderId" to replyToUid,
            "replyToSenderName" to replyToName,
            "replyToText" to replyToSnippet,
            "replyToPreview" to replyToSnippet,
            "replyToType" to replyType,
            "seenAt" to null,
            "createdAt" to FieldValue.serverTimestamp()
        )

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (otherUserUid.isBlank() && otherUserEmail.isNotBlank()) {
                    val snap = firestore.collection("users").whereEqualTo("email", otherUserEmail).limit(1).get().await()
                    snap.documents.firstOrNull()?.let { doc ->
                        otherUserUid = doc.getString("uid") ?: doc.id
                        if (otherUserName.isBlank()) otherUserName = doc.getString("displayName") ?: doc.getString("name") ?: SecureChatActivity.formatCleanName(otherUserEmail)
                        if (otherUserPhotoUrl.isBlank()) otherUserPhotoUrl = doc.getString("photoUrl").orEmpty()
                    }
                }

                msgRef.set(msgData).await()
                ChatLikesAndRoomSync.syncRoomOnMessageSent(
                    roomId = roomId,
                    currentUid = senderUid,
                    otherUid = otherUserUid,
                    currentName = senderName,
                    otherName = otherUserName,
                    currentEmail = senderEmail,
                    otherEmail = otherUserEmail,
                    currentPhoto = senderPhotoUrl,
                    otherPhoto = otherUserPhotoUrl,
                    lastMessage = text
                )

                sendPushNotificationViaVercelApi(
                    recipientUid = otherUserUid,
                    messageType = "text",
                    messagePreview = text,
                    messageId = msgRef.id
                )
            } catch (e: Exception) {
                Log.e("SecureChatRoom", "Failed to send text message: ${e.localizedMessage}")
            }
        }
    }

    private fun sendPhotoMessageDirect(photoUrl: String, optionalCaption: String) {
        val senderUid = currentUserUid()
        val senderEmail = currentUserEmail()
        val senderName = currentUserName()
        val senderPhotoUrl = currentUserPhotoUrl()

        val replyMsg = activeReplyToMsg
        val replyToId = replyMsg?.messageId.orEmpty()
        val replyToUid = replyMsg?.senderUid.orEmpty()
        val replyToName = if (replyMsg != null) {
            val myUid = currentUserUid()
            val myEmail = currentUserEmail()
            if ((replyMsg.senderUid == myUid) || (replyMsg.senderEmail.isNotBlank() && replyMsg.senderEmail.equals(myEmail, ignoreCase = true))) {
                "Yourself"
            } else {
                replyMsg.senderName.ifBlank { SecureChatActivity.formatCleanName(replyMsg.senderEmail) }
            }
        } else ""
        val replyToSnippet = if (replyMsg != null) {
            if (replyMsg.photoUrl.isNotBlank()) "View-Limit Protected Photo" else replyMsg.text
        } else ""
        val replyType = if (replyMsg != null) {
            if (replyMsg.photoUrl.isNotBlank()) "photo" else "text"
        } else ""

        clearReplyState()

        val msgRef = firestore.collection("secure_chats")
            .document(roomId)
            .collection("messages")
            .document()

        val msgData = hashMapOf<String, Any?>(
            "messageId" to msgRef.id,
            "roomId" to roomId,
            "senderUid" to senderUid,
            "senderEmail" to senderEmail,
            "senderName" to senderName,
            "senderPhotoUrl" to senderPhotoUrl,
            "text" to optionalCaption,
            "photoUrl" to photoUrl,
            "maxViews" to chosenMaxViews,
            "currentViews" to 0,
            "isRevoked" to false,
            "reactions" to emptyMap<String, String>(),
            "seen" to false,
            "isSeen" to false,
            "deletedFor" to emptyList<String>(),
            "replyToMessageId" to replyToId,
            "replyToSenderUid" to replyToUid,
            "replyToSenderId" to replyToUid,
            "replyToSenderName" to replyToName,
            "replyToText" to replyToSnippet,
            "replyToPreview" to replyToSnippet,
            "replyToType" to replyType,
            "seenAt" to null,
            "createdAt" to FieldValue.serverTimestamp()
        )

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (otherUserUid.isBlank() && otherUserEmail.isNotBlank()) {
                    val snap = firestore.collection("users").whereEqualTo("email", otherUserEmail).limit(1).get().await()
                    snap.documents.firstOrNull()?.let { doc ->
                        otherUserUid = doc.getString("uid") ?: doc.id
                        if (otherUserName.isBlank()) otherUserName = doc.getString("displayName") ?: doc.getString("name") ?: SecureChatActivity.formatCleanName(otherUserEmail)
                        if (otherUserPhotoUrl.isBlank()) otherUserPhotoUrl = doc.getString("photoUrl").orEmpty()
                    }
                }

                msgRef.set(msgData).await()
                ChatLikesAndRoomSync.syncRoomOnMessageSent(
                    roomId = roomId,
                    currentUid = senderUid,
                    otherUid = otherUserUid,
                    currentName = senderName,
                    otherName = otherUserName,
                    currentEmail = senderEmail,
                    otherEmail = otherUserEmail,
                    currentPhoto = senderPhotoUrl,
                    otherPhoto = otherUserPhotoUrl,
                    lastMessage = if (optionalCaption.isNotBlank()) optionalCaption else "Protected Photo"
                )

                sendPushNotificationViaVercelApi(
                    recipientUid = otherUserUid,
                    messageType = "photo",
                    messagePreview = if (optionalCaption.isNotBlank()) optionalCaption else "Sent a view-limit protected photo",
                    messageId = msgRef.id
                )
            } catch (e: Exception) {
                Log.e("SecureChatRoom", "Failed to send photo message: ${e.localizedMessage}")
            }
        }
    }

    private fun sendPushNotificationViaVercelApi(
        recipientUid: String,
        messageType: String,
        messagePreview: String,
        messageId: String = ""
    ) {
        val currentUser = auth.currentUser ?: run {
            Log.e("PushTrigger", "Aborted push: currentUser is null")
            return
        }

        Log.d("PushTrigger", "Attempting push to recipientUid=$recipientUid chatId=$roomId")

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                var targetUid = recipientUid.trim()

                if (targetUid.isBlank() && roomId.isNotBlank()) {
                    val myUid = currentUser.uid
                    val parts = roomId.split("_")
                    if (parts.size == 2) {
                        targetUid = parts.firstOrNull { it != myUid }.orEmpty()
                    }
                }

                if (targetUid.isBlank() && otherUserEmail.isNotBlank()) {
                    try {
                        val snap = firestore.collection("users")
                            .whereEqualTo("email", otherUserEmail.lowercase(Locale.ROOT))
                            .limit(1)
                            .get()
                            .await()
                        snap.documents.firstOrNull()?.let { doc ->
                            targetUid = doc.getString("uid") ?: doc.id
                        }
                    } catch (e: Exception) {
                        Log.e("PushTrigger", "Failed email resolution for recipientUid: ${e.localizedMessage}")
                    }
                }

                if (targetUid.isBlank()) {
                    Log.e("PushTrigger", "Aborted push: recipientUid is blank and could not be resolved for roomId=$roomId, otherEmail=$otherUserEmail")
                    return@launch
                }

                val tokenResult = try {
                    currentUser.getIdToken(false).await()
                } catch (e: Exception) {
                    Log.e("PushTrigger", "Failed to fetch Firebase ID token: ${e.localizedMessage}", e)
                    null
                }

                val idToken = tokenResult?.token
                if (idToken.isNullOrBlank()) {
                    Log.e("PushTrigger", "Aborted push: Firebase ID token is null or blank!")
                    return@launch
                }

                val senderName = currentUserName().ifBlank { SecureChatActivity.formatCleanName(currentUserEmail()) }
                val previewText = if (messageType == "photo" || messagePreview.contains("Photo", ignoreCase = true)) {
                    "Sent a view-limit protected photo"
                } else {
                    messagePreview.ifBlank { "New secure message" }
                }

                if (targetUid == currentUser.uid) {
                    Log.e("AnantPush", "ABORTED push: targetUid matches currentUser.uid ($targetUid)")
                    return@launch
                }

                var cachedFcmToken = ""
                if (targetUid.isNotBlank()) {
                    try {
                        val partnerDoc = firestore.collection("users").document(targetUid).get().await()
                        cachedFcmToken = partnerDoc.getString("fcmToken") ?: partnerDoc.getString("pushToken") ?: ""
                    } catch (_: Exception) {}
                }

                val jsonPayload = JSONObject().apply {
                    put("recipientUid", targetUid)
                    if (cachedFcmToken.isNotBlank()) put("recipientFcmToken", cachedFcmToken)
                    put("targetChannelId", "anant_secure_chat_v3")
                    put("chatId", roomId)
                    put("senderUid", currentUser.uid)
                    put("senderName", senderName)
                    put("senderEmail", currentUserEmail())
                    put("senderPhotoUrl", currentUserPhotoUrl())
                    put("messageType", messageType)
                    put("messagePreview", previewText)
                    put("messageId", messageId)
                }

                val mediaType = "application/json; charset=utf-8".toMediaTypeOrNull()
                val body = jsonPayload.toString().toRequestBody(mediaType)

                val request = Request.Builder()
                    .url("https://anant-gallery.vercel.app/api/send-chat-notification")
                    .addHeader("Authorization", "Bearer $idToken")
                    .post(body)
                    .build()

                Log.d("PushTrigger", "Firing HTTP POST to https://anant-gallery.vercel.app/api/send-chat-notification for targetUid=$targetUid, messageId=$messageId")

                NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                    val respBody = response.body?.string().orEmpty()
                    Log.e("AnantPush", "SEND_RES: code=${response.code} body=$respBody recipientUid=$targetUid messageId=$messageId")
                }
            } catch (e: Exception) {
                Log.e("PushTrigger", "Exception firing push notification: ${e.localizedMessage}", e)
            }
        }
    }

    private fun toggleMessageReaction(msg: SecureChatMessage, reactionKey: String) {
        val myUid = currentUserUid()
        if (myUid.isBlank() || msg.messageId.isBlank()) return

        val currentMap = msg.reactions.toMutableMap()
        val existingUserReaction = currentMap[myUid]

        val newKey: String? = if (existingUserReaction == reactionKey) {
            currentMap.remove(myUid)
            null
        } else {
            currentMap[myUid] = reactionKey
            reactionKey
        }

        // REQUIREMENT 3: Optimistic UI (0ms lag)
        val updatedMsg = msg.copy(reactions = currentMap)
        val currentList = messageAdapter.currentList.toMutableList()
        val index = currentList.indexOfFirst { it.messageId == msg.messageId }
        if (index != -1) {
            currentList[index] = updatedMsg
            messageAdapter.submitList(currentList)
        }

        // REQUIREMENT 3: Atomic Sync on Dispatchers.IO (Does NOT update room unread/lastMessageId)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val fieldPath = "reactions.$myUid"
                val valueUpdate = if (newKey == null) FieldValue.delete() else newKey

                firestore.collection("secure_chats")
                    .document(roomId)
                    .collection("messages")
                    .document(msg.messageId)
                    .update(fieldPath, valueUpdate)
                    .await()
            } catch (e: Exception) {
                Log.e("SecureChatRoom", "Failed to sync reaction: ${e.localizedMessage}")
            }
        }
    }

    private fun handleViewPhoto(msg: SecureChatMessage) {
        if (msg.photoUrl.isBlank()) return

        if (msg.isRevoked) {
            Toast.makeText(this, "Sender has revoked access to this photo", Toast.LENGTH_SHORT).show()
            return
        }

        val newViews = msg.currentViews + 1
        val maxViews = msg.maxViews

        if (newViews > maxViews) {
            Toast.makeText(this, "View limit reached ($maxViews/$maxViews views used)", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                firestore.collection("secure_chats")
                    .document(roomId)
                    .collection("messages")
                    .document(msg.messageId)
                    .update("currentViews", FieldValue.increment(1L))
                    .await()
            } catch (e: Exception) {
                Log.e("SecureChatRoom", "Failed to update view count: ${e.localizedMessage}")
            }
        }

        showProtectedPhotoModal(
            photoUrl = msg.photoUrl,
            newCount = newViews,
            maxViews = maxViews,
            senderEmail = msg.senderEmail,
            isSenderPreview = false
        )
    }

    private fun handleRevokeAccess(msg: SecureChatMessage) {
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Revoke Photo Access",
            message = "Are you sure you want to revoke access to this photo? Receiver will no longer be able to view it.",
            iconRes = R.drawable.ic_revoke,
            isDangerous = true,
            confirmButtonText = "Revoke Access",
            cancelButtonText = "Cancel"
        ) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    firestore.collection("secure_chats")
                        .document(roomId)
                        .collection("messages")
                        .document(msg.messageId)
                        .update("isRevoked", true)
                        .await()

                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SecureChatRoomActivity, "Photo access revoked", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Log.e("SecureChatRoom", "Failed to revoke photo: ${e.localizedMessage}")
                }
            }
        }
    }

    private fun showProtectedPhotoModal(
        photoUrl: String,
        newCount: Int,
        maxViews: Int,
        senderEmail: String,
        isSenderPreview: Boolean
    ) {
        val sanitizedUrl = SecureChatActivity.sanitizeUrl(photoUrl)
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)

        dialog.window?.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#090D16"))
            gravity = Gravity.CENTER
        }

        val headerCard = MaterialCardView(this).apply {
            setCardBackgroundColor(Color.parseColor("#1E293B"))
            radius = dpToPx(16).toFloat()
            strokeColor = Color.parseColor("#334155")
            strokeWidth = dpToPx(1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dpToPx(16), dpToPx(16), dpToPx(16), dpToPx(16))
            }
        }

        val headerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12))
        }

        val tvTitle = TextView(this).apply {
            text = if (isSenderPreview) "Sender Preview Mode" else "Protected View • View $newCount of $maxViews"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        }

        val tvSub = TextView(this).apply {
            text = "Screenshot & Recording Blocked • Auto-destructs in 10s"
            setTextColor(Color.parseColor("#00E676"))
            textSize = 12f
        }

        headerLayout.addView(tvTitle)
        headerLayout.addView(tvSub)
        headerCard.addView(headerLayout)
        layout.addView(headerCard)

        val imageView = ZoomableImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        imageView.load(sanitizedUrl) {
            crossfade(true)
            placeholder(R.drawable.ic_shield_chat)
            error(R.drawable.ic_shield_chat)
        }
        layout.addView(imageView)

        val btnClose = MaterialButton(this).apply {
            text = "Close Protected Photo"
            setBackgroundColor(Color.parseColor("#DC2626"))
            cornerRadius = dpToPx(12)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpToPx(48)
            ).apply {
                setMargins(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(24))
            }
            setOnClickListener { dialog.dismiss() }
        }
        layout.addView(btnClose)

        dialog.setContentView(layout)

        val timer = object : CountDownTimer(10000, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                val sec = millisUntilFinished / 1000
                tvSub.text = "Screenshot Blocked • Auto-destructs in ${sec}s"
            }
            override fun onFinish() {
                if (dialog.isShowing) dialog.dismiss()
            }
        }

        dialog.setOnShowListener { timer.start() }
        dialog.setOnDismissListener { timer.cancel() }
        dialog.show()
    }

    private fun confirmDeleteSingleMessage(msg: SecureChatMessage) {
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Delete Message",
            message = "Are you sure you want to delete this message permanently?",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Delete Message",
            cancelButtonText = "Cancel"
        ) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    firestore.collection("secure_chats")
                        .document(roomId)
                        .collection("messages")
                        .document(msg.messageId)
                        .delete()
                        .await()

                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SecureChatRoomActivity, "Message deleted", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Log.e("SecureChatRoom", "Failed to delete message: ${e.localizedMessage}")
                }
            }
        }
    }

    private fun showDeleteChatOptionsDialog() {
        AnantPopupUI.showMultiOptionDialog(
            activity = this,
            title = "Chat Room Options",
            description = "Choose an action for this secure conversation:",
            iconRes = R.drawable.ic_shield_chat,
            accentColorHex = "#EF4444",
            isChatTheme = true,
            options = listOf(
                DialogOption(
                    id = "clear_messages",
                    title = "Clear All Messages",
                    subtitle = "Delete all message history in this chat room",
                    iconRes = R.drawable.ic_trash,
                    isDanger = true,
                    onClick = { confirmClearAllMessages() }
                ),
                DialogOption(
                    id = "delete_room",
                    title = "Delete Conversation",
                    subtitle = "Permanently remove this chat and all message history",
                    iconRes = R.drawable.ic_trash,
                    isDanger = true,
                    onClick = { confirmDeleteRoom() }
                ),
                DialogOption(
                    id = "remove_connection",
                    title = "Remove Connection & Block",
                    subtitle = "Disconnect and block future messages until a new request is accepted",
                    iconRes = R.drawable.ic_close,
                    isDanger = true,
                    onClick = { confirmRemoveConnection() }
                )
            )
        )
    }

    private fun confirmRemoveConnection() {
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Remove Connection",
            message = "Disconnect and remove conversation with '$otherUserName'? Future messages will require a new request approval.",
            iconRes = R.drawable.ic_close,
            isDangerous = true,
            confirmButtonText = "Disconnect",
            cancelButtonText = "Cancel"
        ) {
            ChatConnectionManager.removeConnection(roomId) { success, error ->
                if (success) {
                    AnantPopupUI.showBanner(
                        activity = this@SecureChatRoomActivity,
                        message = "Connection removed",
                        iconRes = R.drawable.ic_check
                    )
                    finish()
                } else {
                    Toast.makeText(this@SecureChatRoomActivity, error ?: "Failed to remove connection", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun confirmClearAllMessages() {
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Clear All Messages",
            message = "Are you sure you want to delete all messages in this room? This action cannot be undone.",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Clear All Messages",
            cancelButtonText = "Cancel"
        ) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val snapshot = firestore.collection("secure_chats")
                        .document(roomId)
                        .collection("messages")
                        .get()
                        .await()

                    val batch = firestore.batch()
                    snapshot.documents.forEach { batch.delete(it.reference) }
                    batch.commit().await()

                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SecureChatRoomActivity, "All messages cleared", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Log.e("SecureChatRoom", "Failed to clear chat: ${e.localizedMessage}")
                }
            }
        }
    }

    private fun confirmDeleteRoom() {
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Delete Conversation",
            message = "Are you sure you want to delete this conversation permanently?",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Delete Conversation",
            cancelButtonText = "Cancel"
        ) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    firestore.collection("secure_chats")
                        .document(roomId)
                        .delete()
                        .await()

                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SecureChatRoomActivity, "Conversation deleted", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                } catch (e: Exception) {
                    Log.e("SecureChatRoom", "Failed to delete room: ${e.localizedMessage}")
                }
            }
        }
    }



    private fun startOnlineHeartbeat() {
        val myUid = currentUserUid()
        val myEmail = currentUserEmail()
        if (roomId.isBlank()) return

        stopOnlineHeartbeat()

        heartbeatRunnable = object : Runnable {
            override fun run() {
                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val map = hashMapOf<String, Any>(
                            "onlineUsers.$myUid" to System.currentTimeMillis(),
                            "onlineUsers.$myEmail" to System.currentTimeMillis()
                        )
                        firestore.collection("secure_chats").document(roomId)
                            .set(map, SetOptions.merge())
                    } catch (_: Exception) {}
                }
                heartbeatHandler.postDelayed(this, 15000)
            }
        }
        heartbeatHandler.post(heartbeatRunnable!!)
    }

    private fun stopOnlineHeartbeat() {
        heartbeatRunnable?.let { heartbeatHandler.removeCallbacks(it) }
        heartbeatRunnable = null
    }

    private fun updateAttachmentPreview() {
        if (attachedPhotoUrl.isNotBlank()) {
            binding.layoutAttachmentPreview.visibility = View.VISIBLE
            binding.ivAttachedPhotoThumbnail.load(attachedPhotoUrl) {
                crossfade(true)
                placeholder(R.drawable.ic_shield_chat)
            }
            binding.tvAttachedViewLimit.text = "View Limit: $chosenMaxViews View${if (chosenMaxViews > 1) "s" else ""}"
        } else {
            binding.layoutAttachmentPreview.visibility = View.GONE
        }
    }

    private fun launchCameraCapture() {
        try {
            val cameraDir = File(cacheDir, "camera_photos")
            if (!cameraDir.exists()) cameraDir.mkdirs()
            val file = File(cameraDir, "secure_snap_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                file
            )
            currentCameraUri = uri
            takePictureLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, "Failed to launch camera: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun uploadAndSendGalleryPhoto(uri: Uri) {
        Toast.makeText(this, "Compressing & Uploading Photo...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bytes = ImageUtils.compressBitmap(this@SecureChatRoomActivity, uri, isPro = true)
                if (bytes == null || bytes.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SecureChatRoomActivity, "Failed to compress image", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                val requestBody = bytes.toRequestBody("image/jpeg".toMediaTypeOrNull())
                val part = MultipartBody.Part.createFormData("file", "chat_${System.currentTimeMillis()}.jpg", requestBody)

                val response = NetworkClient.telegramUploadService.uploadPhoto(part)
                if (response.isSuccessful && response.body()?.ok == true) {
                    val rawUrl = response.body()?.fileUrl.orEmpty()
                    val sanitized = SecureChatActivity.sanitizeUrl(rawUrl)

                    withContext(Dispatchers.Main) {
                        if (sanitized.isNotBlank()) {
                            attachedPhotoUrl = sanitized
                            updateAttachmentPreview()
                            Toast.makeText(this@SecureChatRoomActivity, "Photo attached!", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this@SecureChatRoomActivity, "Failed to resolve upload URL", Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@SecureChatRoomActivity, "Upload failed: ${response.message()}", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SecureChatRoomActivity, "Upload error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showPhotoPickerDialog() {
        val picker = ChatMediaPickerBottomSheet.newInstance()
        picker.onSendMediaCallback = { selectedItems, viewLimit, isHd ->
            processAndSendMediaBatch(selectedItems, viewLimit, isHd)
        }
        picker.onBrowseSystemPickerCallback = {
            pickImageLauncher.launch("image/*")
        }
        picker.show(supportFragmentManager, ChatMediaPickerBottomSheet.TAG)
    }

    private fun processAndSendMediaBatch(selectedItems: List<MediaPickerItem>, viewLimit: Int, isHd: Boolean = true) {
        if (selectedItems.isEmpty() || roomId.isBlank()) return

        Toast.makeText(this, "Processing ${selectedItems.size} photo(s)...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch(Dispatchers.IO) {
            val senderUid = currentUserUid()
            val senderEmail = currentUserEmail()
            val senderName = currentUserName()
            val senderPhotoUrl = currentUserPhotoUrl()

            val replyMsg = activeReplyToMsg
            val replyToId = replyMsg?.messageId.orEmpty()
            val replyToUid = replyMsg?.senderUid.orEmpty()
            val replyToName = if (replyMsg != null) {
                val myUid = currentUserUid()
                val myEmail = currentUserEmail()
                if ((replyMsg.senderUid == myUid) || (replyMsg.senderEmail.isNotBlank() && replyMsg.senderEmail.equals(myEmail, ignoreCase = true))) {
                    "Yourself"
                } else {
                    replyMsg.senderName.ifBlank { SecureChatActivity.formatCleanName(replyMsg.senderEmail) }
                }
            } else ""
            val replyToSnippet = if (replyMsg != null) {
                if (replyMsg.photoUrl.isNotBlank()) "Protected Photo" else replyMsg.text
            } else ""
            val replyType = if (replyMsg != null) {
                if (replyMsg.photoUrl.isNotBlank()) "photo" else "text"
            } else ""

            withContext(Dispatchers.Main) {
                clearReplyState()
            }

            val sentPhotoUrls = mutableListOf<String>()
            var firstMessageId = ""

            val maxDimension = if (isHd) 2560 else 1600
            val jpegQuality = if (isHd) 92 else 85

            for (item in selectedItems) {
                val photoUrlToSend = when (item) {
                    is MediaPickerItem.Cloud -> {
                        item.displayUrl
                    }
                    is MediaPickerItem.Phone -> {
                        try {
                            val bytes = ImageUtils.compressBitmapWithCustomQuality(
                                context = this@SecureChatRoomActivity,
                                uri = item.uri,
                                maxDimension = maxDimension,
                                quality = jpegQuality
                            )
                            if (bytes.isNotEmpty()) {
                                val requestBody = bytes.toRequestBody("image/jpeg".toMediaTypeOrNull())
                                val part = MultipartBody.Part.createFormData("file", "chat_${System.currentTimeMillis()}.jpg", requestBody)
                                val response = NetworkClient.telegramUploadService.uploadPhoto(part)
                                if (response.isSuccessful && response.body()?.ok == true) {
                                    SecureChatActivity.sanitizeUrl(response.body()?.fileUrl.orEmpty())
                                } else ""
                            } else ""
                        } catch (e: Exception) {
                            Log.e("SecureChatRoom", "Failed to compress/upload phone photo: ${e.localizedMessage}")
                            ""
                        }
                    }
                }

                if (photoUrlToSend.isNotBlank()) {
                    val msgRef = firestore.collection("secure_chats")
                        .document(roomId)
                        .collection("messages")
                        .document()

                    if (firstMessageId.isBlank()) {
                        firstMessageId = msgRef.id
                    }

                    val msgData = hashMapOf<String, Any?>(
                        "messageId" to msgRef.id,
                        "roomId" to roomId,
                        "senderUid" to senderUid,
                        "senderEmail" to senderEmail,
                        "senderName" to senderName,
                        "senderPhotoUrl" to senderPhotoUrl,
                        "text" to "",
                        "photoUrl" to photoUrlToSend,
                        "maxViews" to viewLimit,
                        "currentViews" to 0,
                        "isRevoked" to false,
                        "reactions" to emptyMap<String, String>(),
                        "seen" to false,
                        "isSeen" to false,
                        "deletedFor" to emptyList<String>(),
                        "replyToMessageId" to replyToId,
                        "replyToSenderUid" to replyToUid,
                        "replyToSenderId" to replyToUid,
                        "replyToSenderName" to replyToName,
                        "replyToText" to replyToSnippet,
                        "replyToPreview" to replyToSnippet,
                        "replyToType" to replyType,
                        "seenAt" to null,
                        "createdAt" to FieldValue.serverTimestamp()
                    )

                    try {
                        msgRef.set(msgData).await()
                        sentPhotoUrls.add(photoUrlToSend)
                    } catch (e: Exception) {
                        Log.e("SecureChatRoom", "Failed to save photo message to Firestore: ${e.localizedMessage}")
                    }
                }
            }

            if (sentPhotoUrls.isNotEmpty()) {
                val totalSent = sentPhotoUrls.size
                val lastPreview = if (totalSent == 1) "Protected Photo" else "$totalSent Protected Photos"

                ChatLikesAndRoomSync.syncRoomOnMessageSent(
                    roomId = roomId,
                    currentUid = senderUid,
                    otherUid = otherUserUid,
                    currentName = senderName,
                    otherName = otherUserName,
                    currentEmail = senderEmail,
                    otherEmail = otherUserEmail,
                    currentPhoto = senderPhotoUrl,
                    otherPhoto = otherUserPhotoUrl,
                    lastMessage = lastPreview
                )

                val previewText = if (totalSent > 1) {
                    "Sent $totalSent protected photos ($viewLimit view limit)"
                } else {
                    "Sent a protected photo ($viewLimit view limit)"
                }

                sendPushNotificationViaVercelApi(
                    recipientUid = otherUserUid,
                    messageType = "photo",
                    messagePreview = previewText,
                    messageId = firstMessageId
                )

                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SecureChatRoomActivity, "Sent $totalSent photo(s)!", Toast.LENGTH_SHORT).show()
                }
            } else {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SecureChatRoomActivity, "Failed to send photo(s)", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun renderUserAvatar(photoUrl: String, name: String) {
        val sanitized = SecureChatActivity.sanitizeUrl(photoUrl)
        if (sanitized.isNotBlank()) {
            binding.ivActiveAvatarImage.visibility = View.VISIBLE
            binding.tvActiveAvatarInitial.visibility = View.GONE
            binding.ivActiveAvatarImage.load(sanitized) {
                crossfade(true)
                placeholder(R.drawable.ic_account)
                error(R.drawable.ic_account)
            }
        } else {
            binding.ivActiveAvatarImage.visibility = View.GONE
            binding.tvActiveAvatarInitial.visibility = View.VISIBLE
            binding.tvActiveAvatarInitial.text = name.take(1).uppercase(Locale.ROOT)
        }
    }

    private fun fetchAndCacheUserProfile(uid: String, onLoaded: (UserProfile) -> Unit) {
        if (uid.isBlank()) return
        val cached = userProfileCache[uid]
        if (cached != null) {
            onLoaded(cached)
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val doc = firestore.collection("users").document(uid).get().await()
                val profile = UserProfile(
                    uid = uid,
                    name = doc.getString("name") ?: doc.getString("displayName") ?: "",
                    email = doc.getString("email") ?: "",
                    photoUrl = SecureChatActivity.sanitizeUrl(
                        doc.getString("photoUrl") ?: doc.getString("profilePhoto") ?: ""
                    )
                )
                userProfileCache[uid] = profile
                withContext(Dispatchers.Main) {
                    onLoaded(profile)
                }
            } catch (e: Exception) {
                Log.e("SecureChatRoom", "Failed to fetch user profile: ${e.localizedMessage}")
            }
        }
    }

    private fun cacheParticipantProfiles(myUid: String, otherUid: String) {
        val myProfile = UserProfile(
            uid = myUid,
            name = currentUserName(),
            email = currentUserEmail(),
            photoUrl = SecureChatActivity.sanitizeUrl(currentUserPhotoUrl())
        )
        userProfileCache[myUid] = myProfile

        if (otherUid.isNotBlank()) {
            val otherProfile = UserProfile(
                uid = otherUid,
                name = otherUserName,
                email = otherUserEmail,
                photoUrl = SecureChatActivity.sanitizeUrl(otherUserPhotoUrl)
            )
            userProfileCache[otherUid] = otherProfile
            fetchAndCacheUserProfile(otherUid) { updated ->
                userProfileCache[otherUid] = updated
            }
        }
    }

    private fun unsendMessage(msg: SecureChatMessage) {
        if (roomId.isBlank() || msg.messageId.isBlank()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                firestore.collection("secure_chats")
                    .document(roomId)
                    .collection("messages")
                    .document(msg.messageId)
                    .update(
                        mapOf(
                            "isDeleted" to true,
                            "text" to "",
                            "photoUrl" to ""
                        )
                    ).await()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SecureChatRoomActivity, "Message unsent", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SecureChatRoomActivity, "Failed to unsend: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }



    private fun showMessageActionsBottomSheet(msg: SecureChatMessage) {
        val dialog = BottomSheetDialog(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#10131A"))
            setPadding(48, 36, 48, 48)
        }

        val isText = msg.text.isNotBlank() && msg.photoUrl.isBlank()

        val tvTitle = TextView(this).apply {
            text = "Message Options"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, 24)
        }
        container.addView(tvTitle)

        fun addOption(label: String, iconRes: Int, colorHex: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(24, 28, 24, 28)
                val bg = TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, bg, true)
                setBackgroundResource(bg.resourceId)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }

            val icon = ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(Color.parseColor(colorHex))
                layoutParams = LinearLayout.LayoutParams(48, 48).apply {
                    marginEnd = 32
                }
            }
            row.addView(icon)

            val text = TextView(this).apply {
                this.text = label
                setTextColor(Color.parseColor(colorHex))
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
            }
            row.addView(text)

            container.addView(row)
        }

        addOption("Reply", R.drawable.ic_reply_arrow, "#10B981") {
            setReplyMessage(msg)
        }

        if (isText) {
            addOption("Copy Text", R.drawable.ic_attach_photo, "#F0F6FC") {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = ClipData.newPlainText("Message Text", msg.text)
                clipboard?.setPrimaryClip(clip)
                Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            }
        }

        addOption("Delete for Me", R.drawable.ic_trash, "#EF4444") {
            deleteMessageForMe(msg)
        }

        dialog.setContentView(container)
        dialog.show()
    }

    private fun deleteMessageForMe(msg: SecureChatMessage) {
        val myUid = currentUserUid()
        if (roomId.isBlank() || msg.messageId.isBlank() || myUid.isBlank()) return

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                firestore.collection("secure_chats")
                    .document(roomId)
                    .collection("messages")
                    .document(msg.messageId)
                    .update("deletedFor", FieldValue.arrayUnion(myUid))
                    .await()

                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SecureChatRoomActivity, "Message deleted for you", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Log.e("SecureChatRoom", "Failed to delete message for me: ${e.localizedMessage}")
            }
        }
    }

    private fun triggerHapticFeedback() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as? Vibrator
            }

            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(35L, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(35L)
                }
            }
        } catch (_: Exception) {}
    }

    private fun currentUserUid(): String = auth.currentUser?.uid.orEmpty()
    private fun currentUserEmail(): String = auth.currentUser?.email?.lowercase(Locale.ROOT).orEmpty()
    private fun currentUserName(): String = auth.currentUser?.displayName.takeIf { !it.isNullOrBlank() } ?: SecureChatActivity.formatCleanName(currentUserEmail())
    private fun currentUserPhotoUrl(): String = auth.currentUser?.photoUrl?.toString().orEmpty()

    companion object {
        const val EXTRA_CHAT_ID = "EXTRA_CHAT_ID"
        const val EXTRA_OTHER_USER_UID = "EXTRA_OTHER_USER_UID"
        const val EXTRA_OTHER_USER_EMAIL = "EXTRA_OTHER_USER_EMAIL"
        const val EXTRA_OTHER_USER_NAME = "EXTRA_OTHER_USER_NAME"
        const val EXTRA_OTHER_USER_PHOTO = "EXTRA_OTHER_USER_PHOTO"
    }

    // REQUIREMENT 4: 120Hz ListAdapter with DiffUtil and Stable IDs
    inner class RoomChatMessageAdapter(
    private val currentUid: String,
    private val onViewPhotoClick: (SecureChatMessage) -> Unit,
    private val onSenderPreviewClick: (SecureChatMessage) -> Unit,
    private val onRevokeClick: (SecureChatMessage) -> Unit,
    private val onMessageLongClick: (SecureChatMessage) -> Unit,
    private val onToggleReaction: (SecureChatMessage, String) -> Unit
) : ListAdapter<SecureChatMessage, RoomChatMessageAdapter.MessageViewHolder>(MessageDiffCallback()) {

    fun getMessageAt(position: Int): SecureChatMessage = getItem(position)

    var highlightedMessageId: String? = null

    fun highlightItem(messageId: String) {
        highlightedMessageId = messageId
        notifyDataSetChanged()
    }

    override fun onViewRecycled(holder: MessageViewHolder) {
        super.onViewRecycled(holder)
        holder.clearHighlightAnimation()
    }

    init {
        setHasStableIds(true)
    }

    private fun getCalendarDayString(timestamp: Long): String {
        if (timestamp <= 0) return ""
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(timestamp))
    }

    private fun formatDateSeparator(timestamp: Long): String {
        if (timestamp <= 0) return "Today"
        val msgCal = Calendar.getInstance().apply { timeInMillis = timestamp }
        val nowCal = Calendar.getInstance()

        val isSameYear = msgCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR)
        val isSameDay = isSameYear && msgCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR)

        val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val isYesterday = msgCal.get(Calendar.YEAR) == yesterdayCal.get(Calendar.YEAR) &&
                msgCal.get(Calendar.DAY_OF_YEAR) == yesterdayCal.get(Calendar.DAY_OF_YEAR)

        return when {
            isSameDay -> "Today"
            isYesterday -> "Yesterday"
            isSameYear -> SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(timestamp))
            else -> SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(timestamp))
        }
    }

    override fun getItemId(position: Int): Long {
        return getItem(position).messageId.hashCode().toLong()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemChatMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MessageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class MessageViewHolder(private val binding: ItemChatMessageBinding) :
        RecyclerView.ViewHolder(binding.root) {

        var currentHighlightAnimator: ValueAnimator? = null

        fun clearHighlightAnimation() {
            currentHighlightAnimator?.cancel()
            currentHighlightAnimator = null
            binding.cardMessageBubble.strokeWidth = 0
            binding.cardMessageBubble.scaleX = 1.0f
            binding.cardMessageBubble.scaleY = 1.0f
        }

        private fun jumpToQuotedMessage(targetMessageId: String) {
            val targetIndex = currentList.indexOfFirst { it.messageId == targetMessageId }
            if (targetIndex != -1) {
                val lm = this@SecureChatRoomActivity.binding.rvMessages.layoutManager as? LinearLayoutManager
                val offset = (this@SecureChatRoomActivity.binding.rvMessages.height * 0.35f).toInt()
                lm?.scrollToPositionWithOffset(targetIndex, offset)
                highlightItem(targetMessageId)
            } else {
                AnantPopupUI.showBanner(
                    this@SecureChatRoomActivity,
                    "Original message not found or deleted",
                    R.drawable.ic_close,
                    accentColorHex = "#EF4444"
                )
            }
        }

        @SuppressLint("SetTextI18n", "ClickableViewAccessibility")
        fun bind(msg: SecureChatMessage) {
            clearHighlightAnimation()
            val context = binding.root.context
            val isFromMe = (msg.senderUid == currentUid) ||
                    (msg.senderEmail.isNotBlank() && msg.senderEmail.equals(FirebaseAuth.getInstance().currentUser?.email, ignoreCase = true))

            // Date Separator Pill & Message Grouping Spacing
            val pos = bindingAdapterPosition
            val prevMsg = if (pos > 0 && pos in 0 until itemCount) getItem(pos - 1) else null
            val currentDay = getCalendarDayString(msg.createdAt)
            val prevDay = prevMsg?.let { getCalendarDayString(it.createdAt) }

            if (pos == 0 || currentDay != prevDay) {
                binding.cardDateSeparator.visibility = View.VISIBLE
                binding.tvDateSeparatorText.text = formatDateSeparator(msg.createdAt)
            } else {
                binding.cardDateSeparator.visibility = View.GONE
            }

            val isSameSenderAsPrev = (prevMsg != null && prevMsg.senderUid == msg.senderUid && (currentDay == prevDay))
            val topPaddingPx = if (isSameSenderAsPrev) (2 * context.resources.displayMetrics.density).toInt() else (8 * context.resources.displayMetrics.density).toInt()
            binding.layoutMessageContainer.setPadding(
                binding.layoutMessageContainer.paddingLeft,
                topPaddingPx,
                binding.layoutMessageContainer.paddingRight,
                binding.layoutMessageContainer.paddingBottom
            )

            // Container Alignment & Color
            val frameParams = binding.layoutMessageBubbleFrame.layoutParams as? LinearLayout.LayoutParams
            val metaParams = binding.layoutMetaRow.layoutParams as? LinearLayout.LayoutParams
            val reactionParams = binding.cardReactionPill.layoutParams as? LinearLayout.LayoutParams

            if (isFromMe) {
                frameParams?.gravity = Gravity.END
                metaParams?.gravity = Gravity.END
                reactionParams?.gravity = Gravity.END
                binding.cardMessageBubble.setCardBackgroundColor(Color.parseColor("#4F46E5"))
                binding.tvMessageText.setTextColor(Color.WHITE)
            } else {
                frameParams?.gravity = Gravity.START
                metaParams?.gravity = Gravity.START
                reactionParams?.gravity = Gravity.START
                binding.cardMessageBubble.setCardBackgroundColor(Color.parseColor("#1E293B"))
                binding.tvMessageText.setTextColor(Color.parseColor("#F8FAFC"))
            }
            frameParams?.let { binding.layoutMessageBubbleFrame.layoutParams = it }
            metaParams?.let { binding.layoutMetaRow.layoutParams = it }
            reactionParams?.let { binding.cardReactionPill.layoutParams = it }

            // Quoted Reply Render & Tap-to-Jump
            if (msg.replyToMessageId.isNotBlank()) {
                binding.cardQuotedReply.visibility = View.VISIBLE

                val replySender = msg.replyToSenderName.ifBlank { "Quoted Message" }
                val replySnippet = if (msg.replyToType == "photo" || msg.resolvedReplyText == "Protected Photo" || msg.resolvedReplyText == "View-Limit Protected Photo") {
                    "Protected Photo"
                } else {
                    msg.resolvedReplyText.ifBlank { "Quoted Message" }
                }

                if (isFromMe) {
                    // Outgoing purple bubble style
                    binding.cardQuotedReply.setCardBackgroundColor(Color.parseColor("#33000000"))
                    binding.cardQuotedReply.strokeColor = Color.TRANSPARENT
                    binding.cardQuotedReply.strokeWidth = 0
                    binding.vQuotedAccentBar.setBackgroundColor(Color.parseColor("#00F0A0"))
                    binding.tvQuotedSenderName.setTextColor(Color.parseColor("#00F0A0"))
                    binding.tvQuotedSenderName.text = replySender
                    binding.tvQuotedSnippet.setTextColor(Color.parseColor("#F0FFFFFF"))
                    binding.tvQuotedSnippet.text = replySnippet
                } else {
                    // Incoming dark bubble style
                    binding.cardQuotedReply.setCardBackgroundColor(Color.parseColor("#1B2230"))
                    binding.cardQuotedReply.strokeColor = Color.parseColor("#27394D")
                    binding.cardQuotedReply.strokeWidth = (1 * context.resources.displayMetrics.density).toInt()
                    binding.vQuotedAccentBar.setBackgroundColor(Color.parseColor("#00D084"))
                    binding.tvQuotedSenderName.setTextColor(Color.parseColor("#00E59B"))
                    binding.tvQuotedSenderName.text = replySender
                    binding.tvQuotedSnippet.setTextColor(Color.parseColor("#C2CCD9"))
                    binding.tvQuotedSnippet.text = replySnippet
                }

                if (msg.replyToType == "photo" || replySnippet == "Protected Photo") {
                    binding.tvQuotedSnippet.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_camera, 0, 0, 0)
                    binding.tvQuotedSnippet.compoundDrawablePadding = (4 * context.resources.displayMetrics.density).toInt()
                } else {
                    binding.tvQuotedSnippet.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0)
                }

                binding.cardQuotedReply.setOnClickListener {
                    jumpToQuotedMessage(msg.replyToMessageId)
                }
            } else {
                binding.cardQuotedReply.visibility = View.GONE
            }

            // Highlight pulse if jumping to original message
            if (msg.messageId == highlightedMessageId) {
                val strokeColor = Color.parseColor("#10B981")
                binding.cardMessageBubble.strokeColor = strokeColor
                val density = context.resources.displayMetrics.density

                val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 3000L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        val fraction = anim.animatedFraction
                        when {
                            fraction < 0.15f -> {
                                val subFrac = fraction / 0.15f
                                binding.cardMessageBubble.strokeWidth = (subFrac * 3.5f * density).toInt()
                                val scale = 1.0f + (subFrac * 0.03f)
                                binding.cardMessageBubble.scaleX = scale
                                binding.cardMessageBubble.scaleY = scale
                            }
                            fraction < 0.80f -> {
                                val pulseFrac = (fraction - 0.15f) / 0.65f
                                val pulseWidth = (2.5f + Math.sin(pulseFrac * Math.PI * 4).toFloat() * 1.0f) * density
                                binding.cardMessageBubble.strokeWidth = pulseWidth.toInt()
                                binding.cardMessageBubble.scaleX = 1.02f
                                binding.cardMessageBubble.scaleY = 1.02f
                            }
                            else -> {
                                val fadeFrac = 1.0f - ((fraction - 0.80f) / 0.20f)
                                binding.cardMessageBubble.strokeWidth = (fadeFrac * 3.5f * density).toInt()
                                val scale = 1.0f + (fadeFrac * 0.02f)
                                binding.cardMessageBubble.scaleX = scale
                                binding.cardMessageBubble.scaleY = scale
                            }
                        }
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            clearHighlightAnimation()
                            if (highlightedMessageId == msg.messageId) {
                                highlightedMessageId = null
                            }
                        }
                    })
                }
                currentHighlightAnimator = animator
                animator.start()
            } else {
                binding.cardMessageBubble.strokeWidth = 0
                binding.cardMessageBubble.scaleX = 1.0f
                binding.cardMessageBubble.scaleY = 1.0f
            }

            // Text Content
            if (msg.text.isNotBlank()) {
                binding.tvMessageText.visibility = View.VISIBLE
                binding.tvMessageText.text = msg.text
            } else {
                binding.tvMessageText.visibility = View.GONE
            }

            // Photo Vault Card
            if (msg.photoUrl.isNotBlank()) {
                binding.cardVaultPhoto.visibility = View.VISIBLE
                val isRevoked = msg.isRevoked
                val maxViews = msg.maxViews
                val currentViews = msg.currentViews
                val viewsLeft = (maxViews - currentViews).coerceAtLeast(0)

                if (isRevoked) {
                    binding.tvVaultTitle.text = "Photo Access Revoked"
                    binding.tvVaultSubtitle.text = "Sender revoked viewing access"
                    binding.ivVaultStatusIcon.setImageResource(R.drawable.ic_revoke)
                    binding.btnViewPhoto.visibility = View.GONE
                    binding.btnPreviewPhoto.visibility = View.GONE
                    binding.btnRevokeAccess.visibility = View.GONE
                } else if (isFromMe) {
                    binding.tvVaultTitle.text = "View-Limit Protected Photo"
                    binding.tvVaultSubtitle.text = "Limit: $maxViews Views ($viewsLeft Left)"
                    binding.ivVaultStatusIcon.setImageResource(R.drawable.ic_vault_lock)
                    binding.btnViewPhoto.visibility = View.GONE
                    binding.btnPreviewPhoto.visibility = View.VISIBLE
                    binding.btnRevokeAccess.visibility = View.VISIBLE

                    binding.btnPreviewPhoto.setOnClickListener { onSenderPreviewClick(msg) }
                    binding.btnRevokeAccess.setOnClickListener { onRevokeClick(msg) }
                } else {
                    if (viewsLeft <= 0) {
                        binding.tvVaultTitle.text = "View Limit Reached"
                        binding.tvVaultSubtitle.text = "All $maxViews view limit used"
                        binding.ivVaultStatusIcon.setImageResource(R.drawable.ic_vault_lock)
                        binding.btnViewPhoto.visibility = View.GONE
                    } else {
                        binding.tvVaultTitle.text = "Tap to View Photo"
                        binding.tvVaultSubtitle.text = "$viewsLeft of $maxViews Views Remaining"
                        binding.ivVaultStatusIcon.setImageResource(R.drawable.ic_vault_lock)
                        binding.btnViewPhoto.visibility = View.VISIBLE
                        binding.btnViewPhoto.text = "Tap to View Photo ($viewsLeft Left)"
                        binding.btnViewPhoto.setOnClickListener { onViewPhotoClick(msg) }
                    }
                    binding.btnPreviewPhoto.visibility = View.GONE
                    binding.btnRevokeAccess.visibility = View.GONE
                }
            } else {
                binding.cardVaultPhoto.visibility = View.GONE
            }

            // Timestamp & Seen Receipt
            val timeStr = if (msg.createdAt > 0) {
                SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(msg.createdAt))
            } else {
                "Just now"
            }
            binding.tvMessageMeta.text = timeStr

            if (isFromMe) {
                binding.tvSeenReceipt.visibility = View.VISIBLE
                if (msg.isSeen) {
                    binding.tvSeenReceipt.text = "✓✓ Seen"
                    binding.tvSeenReceipt.setTextColor(Color.parseColor("#10B981"))
                } else {
                    binding.tvSeenReceipt.text = "✓ Sent"
                    binding.tvSeenReceipt.setTextColor(Color.parseColor("#94A3B8"))
                }
            } else {
                binding.tvSeenReceipt.visibility = View.GONE
            }

            // Reactions Pill Rendering
            renderReactionsPill(msg)

            // REQUIREMENT 3: GestureDetector for Single Tap, Double Tap, Long Press
            val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (msg.replyToMessageId.isNotBlank() && binding.cardQuotedReply.visibility == View.VISIBLE) {
                        val rect = Rect()
                        binding.cardQuotedReply.getGlobalVisibleRect(rect)
                        if (rect.contains(e.rawX.toInt(), e.rawY.toInt())) {
                            jumpToQuotedMessage(msg.replyToMessageId)
                            return true
                        }
                    }
                    if (msg.photoUrl.isNotBlank() && !isFromMe && !msg.isRevoked && (msg.maxViews - msg.currentViews) > 0) {
                        onViewPhotoClick(msg)
                    }
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    triggerHeartBurstAnimation()
                    triggerHapticFeedback(context)
                    onToggleReaction(msg, "heart")
                    return true
                }

                override fun onLongPress(e: MotionEvent) {
                    triggerHapticFeedback(context)
                    showReactionTrayPopup(context, binding.cardMessageBubble, msg)
                }
            })

            binding.cardMessageBubble.setOnTouchListener { _, event ->
                gestureDetector.onTouchEvent(event)
                true
            }
        }

        private fun renderReactionsPill(msg: SecureChatMessage) {
            val reactionsMap = msg.reactions
            if (reactionsMap.isEmpty()) {
                binding.cardReactionPill.visibility = View.GONE
                return
            }

            binding.cardReactionPill.visibility = View.VISIBLE

            binding.cardReactionPill.scaleX = 0.5f
            binding.cardReactionPill.scaleY = 0.5f
            binding.cardReactionPill.animate()
                .scaleX(1.0f)
                .scaleY(1.0f)
                .setDuration(220)
                .setInterpolator(OvershootInterpolator(1.6f))
                .start()

            val reactorUids = reactionsMap.keys.toList()
            val topUids = reactorUids.take(3)

            val avatarCards = listOf(binding.cardReactAvatar1, binding.cardReactAvatar2, binding.cardReactAvatar3)
            val avatarImages = listOf(binding.ivReactAvatar1, binding.ivReactAvatar2, binding.ivReactAvatar3)
            val avatarInitials = listOf(binding.tvReactInitial1, binding.tvReactInitial2, binding.tvReactInitial3)

            avatarCards.forEach { it.visibility = View.GONE }

            if (topUids.isNotEmpty()) {
                binding.layoutReactionAvatars.visibility = View.VISIBLE
                topUids.forEachIndexed { idx, uid ->
                    if (idx < avatarCards.size) {
                        val card = avatarCards[idx]
                        val img = avatarImages[idx]
                        val tv = avatarInitials[idx]
                        card.visibility = View.VISIBLE

                        val cachedProfile = userProfileCache[uid]
                        if (cachedProfile != null) {
                            val photo = cachedProfile.photoUrl
                            if (photo.isNotBlank()) {
                                img.visibility = View.VISIBLE
                                tv.visibility = View.GONE
                                img.load(SecureChatActivity.sanitizeUrl(photo)) {
                                    crossfade(true)
                                    placeholder(R.drawable.ic_account)
                                    error(R.drawable.ic_account)
                                }
                            } else {
                                img.visibility = View.GONE
                                tv.visibility = View.VISIBLE
                                tv.text = cachedProfile.name.ifBlank { cachedProfile.email }.take(1).uppercase(Locale.ROOT)
                            }
                        } else {
                            fetchAndCacheUserProfile(uid) { profile ->
                                val photo = profile.photoUrl
                                if (photo.isNotBlank()) {
                                    img.visibility = View.VISIBLE
                                    tv.visibility = View.GONE
                                    img.load(SecureChatActivity.sanitizeUrl(photo)) {
                                        crossfade(true)
                                        placeholder(R.drawable.ic_account)
                                        error(R.drawable.ic_account)
                                    }
                                } else {
                                    img.visibility = View.GONE
                                    tv.visibility = View.VISIBLE
                                    tv.text = profile.name.ifBlank { profile.email }.take(1).uppercase(Locale.ROOT)
                                }
                            }
                        }
                    }
                }
            } else {
                binding.layoutReactionAvatars.visibility = View.GONE
            }

            val icons = listOf(binding.ivReactionIcon1, binding.ivReactionIcon2, binding.ivReactionIcon3)
            icons.forEach { it.visibility = View.GONE }

            val topKeys = reactionsMap.values.distinct().take(3)
            topKeys.forEachIndexed { idx, key ->
                val resId = getReactionIconRes(key)
                if (resId != 0 && idx < icons.size) {
                    icons[idx].visibility = View.VISIBLE
                    icons[idx].setImageResource(resId)
                }
            }

            val totalCount = reactionsMap.size
            if (totalCount > 1) {
                binding.tvReactionCount.visibility = View.VISIBLE
                binding.tvReactionCount.text = totalCount.toString()
            } else {
                binding.tvReactionCount.visibility = View.GONE
            }

            if (reactionsMap.containsKey(currentUid)) {
                binding.cardReactionPill.strokeColor = Color.parseColor("#6366F1")
            } else {
                binding.cardReactionPill.strokeColor = Color.parseColor("#223244")
            }
        }

        // REQUIREMENT 3: Hardware-accelerated 120Hz Heart Burst animation
        private fun triggerHeartBurstAnimation() {
            val heartView = binding.ivDoubleTapHeartBurst
            heartView.visibility = View.VISIBLE
            heartView.alpha = 1.0f
            heartView.scaleX = 0.25f
            heartView.scaleY = 0.25f

            heartView.animate()
                .scaleX(1.25f)
                .scaleY(1.25f)
                .setDuration(280)
                .setInterpolator(OvershootInterpolator(1.8f))
                .withEndAction {
                    heartView.animate()
                        .alpha(0f)
                        .setDuration(160)
                        .withEndAction {
                            heartView.visibility = View.GONE
                        }
                        .start()
                }
                .start()

            // Subtle bubble micro-bounce
            binding.cardMessageBubble.scaleX = 0.95f
            binding.cardMessageBubble.scaleY = 0.95f
            binding.cardMessageBubble.animate()
                .scaleX(1.0f)
                .scaleY(1.0f)
                .setDuration(150)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        // REQUIREMENT 3: Programmatic Dark CardBoard Floating Reaction Tray Popup
        private fun showReactionTrayPopup(context: Context, anchorView: View, msg: SecureChatMessage) {
            val myUid = currentUserUid()
            val myEmail = currentUserEmail()
            val isFromMe = (msg.senderUid == myUid) ||
                    (msg.senderEmail.isNotBlank() && msg.senderEmail.equals(myEmail, ignoreCase = true))

            val density = context.resources.displayMetrics.density

            val outerCard = MaterialCardView(context).apply {
                setCardBackgroundColor(Color.parseColor("#111B27"))
                strokeColor = Color.parseColor("#223244")
                strokeWidth = (density * 1).toInt()
                radius = (density * 20).toInt().toFloat()
                cardElevation = (density * 10).toInt().toFloat()
            }

            val mainVertical = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val padH = (density * 12).toInt()
                val padV = (density * 10).toInt()
                setPadding(padH, padV, padH, padV)
                gravity = Gravity.CENTER_HORIZONTAL
            }

            // 1. HorizontalScrollView containing 8 vector reaction buttons
            val scrollView = HorizontalScrollView(context).apply {
                overScrollMode = View.OVER_SCROLL_NEVER
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            val reactionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val keys = listOf("heart", "like", "laugh", "fire", "star", "wow", "sad", "crown")
            val drawables = listOf(
                R.drawable.ic_react_heart,
                R.drawable.ic_react_like,
                R.drawable.ic_react_laugh,
                R.drawable.ic_react_fire,
                R.drawable.ic_react_star,
                R.drawable.ic_react_wow,
                R.drawable.ic_react_sad,
                R.drawable.ic_react_crown
            )

            val popupWindow = PopupWindow(
                outerCard,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                true
            ).apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                isOutsideTouchable = true
            }

            val margin = (density * 5).toInt()
            val iconSize = (density * 26).toInt()

            keys.forEachIndexed { index, key ->
                val iconView = ImageView(context).apply {
                    setImageResource(drawables[index])
                    layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                        setMargins(margin, 0, margin, 0)
                    }
                    isClickable = true
                    isFocusable = true

                    scaleX = 0.2f
                    scaleY = 0.2f
                    translationY = 20f
                    animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .translationY(0f)
                        .setStartDelay((index * 20).toLong())
                        .setDuration(200)
                        .setInterpolator(OvershootInterpolator(1.5f))
                        .start()

                    setOnClickListener {
                        triggerHapticFeedback(context)
                        popupWindow.dismiss()
                        onToggleReaction(msg, key)
                    }
                }
                reactionRow.addView(iconView)
            }

            scrollView.addView(reactionRow)
            mainVertical.addView(scrollView)

            // Divider Line
            val divider = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (density * 1).toInt()
                ).apply {
                    setMargins(0, (density * 8).toInt(), 0, (density * 8).toInt())
                }
                setBackgroundColor(Color.parseColor("#223244"))
            }
            mainVertical.addView(divider)

            // 2. Balanced 2-Pill Action Row: Reply + Unsend/Delete
            val actionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }

            // Left Pill: Reply
            val replyPill = MaterialCardView(context).apply {
                setCardBackgroundColor(Color.parseColor("#122822"))
                strokeColor = Color.parseColor("#10B981")
                strokeWidth = (density * 1).toInt()
                radius = (density * 12).toInt().toFloat()
                cardElevation = 0f
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1.0f
                ).apply {
                    marginEnd = (density * 4).toInt()
                }
            }

            val replyContent = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                val padH = (density * 10).toInt()
                val padV = (density * 6).toInt()
                setPadding(padH, padV, padH, padV)
                gravity = Gravity.CENTER
            }

            val replyIcon = ImageView(context).apply {
                setImageResource(R.drawable.ic_reply_arrow)
                val size = (density * 15).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginEnd = (density * 4).toInt()
                }
                setColorFilter(Color.parseColor("#10B981"))
            }

            val replyText = TextView(context).apply {
                text = "Reply"
                setTextColor(Color.parseColor("#10B981"))
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
            }

            replyContent.addView(replyIcon)
            replyContent.addView(replyText)
            replyPill.addView(replyContent)

            replyPill.setOnClickListener {
                triggerHapticFeedback(context)
                popupWindow.dismiss()
                setReplyMessage(msg)
            }

            // Right Pill: Unsend or Delete
            val deletePill = MaterialCardView(context).apply {
                setCardBackgroundColor(Color.parseColor("#2B161C"))
                strokeColor = Color.parseColor("#EF4444")
                strokeWidth = (density * 1).toInt()
                radius = (density * 12).toInt().toFloat()
                cardElevation = 0f
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1.0f
                ).apply {
                    marginStart = (density * 4).toInt()
                }
            }

            val deleteContent = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                val padH = (density * 10).toInt()
                val padV = (density * 6).toInt()
                setPadding(padH, padV, padH, padV)
                gravity = Gravity.CENTER
            }

            val deleteIcon = ImageView(context).apply {
                setImageResource(R.drawable.ic_delete_card)
                val size = (density * 15).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginEnd = (density * 4).toInt()
                }
                setColorFilter(Color.parseColor("#EF4444"))
            }

            val deleteText = TextView(context).apply {
                text = if (isFromMe) "Unsend" else "Delete"
                setTextColor(Color.parseColor("#EF4444"))
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
            }

            deleteContent.addView(deleteIcon)
            deleteContent.addView(deleteText)
            deletePill.addView(deleteContent)

            deletePill.setOnClickListener {
                triggerHapticFeedback(context)
                popupWindow.dismiss()
                if (isFromMe) {
                    unsendMessage(msg)
                } else {
                    deleteMessageForMe(msg)
                }
            }

            actionRow.addView(replyPill)
            actionRow.addView(deletePill)
            mainVertical.addView(actionRow)

            outerCard.addView(mainVertical)

            val location = IntArray(2)
            anchorView.getLocationOnScreen(location)
            val offsetX = (density * 110).toInt()
            val offsetY = (density * 100).toInt()

            val x = location[0] + (anchorView.width / 2) - offsetX
            val y = location[1] - offsetY

            popupWindow.showAtLocation(anchorView, Gravity.NO_GRAVITY, x.coerceAtLeast(16), y.coerceAtLeast(60))
        }

        private fun getReactionIconRes(key: String): Int {
            return when (key) {
                "heart" -> R.drawable.ic_react_heart
                "like" -> R.drawable.ic_react_like
                "laugh" -> R.drawable.ic_react_laugh
                "fire" -> R.drawable.ic_react_fire
                "star" -> R.drawable.ic_react_star
                "wow" -> R.drawable.ic_react_wow
                "sad" -> R.drawable.ic_react_sad
                "crown" -> R.drawable.ic_react_crown
                else -> R.drawable.ic_react_heart
            }
        }

        private fun triggerHapticFeedback(context: Context) {
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }

                if (vibrator != null && vibrator.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(40L)
                    }
                }
            } catch (_: Exception) {}
        }
    }
}
}
