package com.anantgallery.anantgallery

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.widget.ImageView
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.text.util.Linkify
import android.util.TypedValue
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.TooltipCompat
import androidx.core.app.ActivityOptionsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.anantgallery.anantgallery.databinding.ActivityMainBinding
import com.anantgallery.anantgallery.databinding.DialogBottomSheetAlbumsBinding
import com.anantgallery.anantgallery.databinding.DialogExitOrLogoutBinding
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.util.Log
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import kotlin.time.Duration.Companion.milliseconds
import androidx.core.net.toUri
import androidx.core.view.isGone
import androidx.core.view.isVisible
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import coil.load
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.anantgallery.anantgallery.databinding.DialogAnnouncementDetailBinding
import com.anantgallery.anantgallery.notifications.SmartNotificationManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

enum class NavigationTab {
    PHOTOS,
    ALBUMS,
    FAVORITES,
    PROFILE
}

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()

    private lateinit var photoAdapter: PhotoAdapter
    private lateinit var albumMiniAdapter: AlbumMiniAdapter
    private lateinit var albumAdapter: AlbumAdapter

    private lateinit var dragSelectTouchListener: DragSelectTouchListener
    private var initialDragSelectedIds: Set<String> = emptySet()

    private var isHeaderEntranceAnimated = false
    private var backPressedTime: Long = 0

    private var systemAppStatusListener: ListenerRegistration? = null
    private var systemAnnouncementListener: ListenerRegistration? = null
    private var systemUserDocListener: ListenerRegistration? = null
    private var globalConfigListener: ListenerRegistration? = null
    private var maintenanceDialog: AlertDialog? = null
    private var forceUpdateDialog: AlertDialog? = null

    private lateinit var smartNotificationHelper: SmartNotificationHelper
    private lateinit var smartNotificationManager: SmartNotificationManager

    private val postNotificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                SmartNotificationManager.registerDeviceOnVercelBackend(this, forceSync = true)
            }
        }

    private val storagePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            val isAnyGranted = permissions.values.any { it }
            if (isAnyGranted) {
                try {
                    viewModel.loadPhotosForCurrentUser(forceRefresh = true)
                } catch (_: Exception) {}
            }
        }

    private fun checkAndRequestStoragePermissions() {
        try {
            val permissionsToRequest = mutableListOf<String>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { // API 34+
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                    permissionsToRequest.add(Manifest.permission.READ_MEDIA_IMAGES)
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) {
                    permissionsToRequest.add(Manifest.permission.READ_MEDIA_VIDEO)
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) != PackageManager.PERMISSION_GRANTED) {
                    permissionsToRequest.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { // API 33
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                    permissionsToRequest.add(Manifest.permission.READ_MEDIA_IMAGES)
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) {
                    permissionsToRequest.add(Manifest.permission.READ_MEDIA_VIDEO)
                }
            } else {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                    permissionsToRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE)
                }
            }

            if (permissionsToRequest.isNotEmpty()) {
                storagePermissionLauncher.launch(permissionsToRequest.toTypedArray())
            }
        } catch (_: Exception) {}
    }

    private val pickMultipleMedia =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                val currentAlbum = viewModel.selectedAlbum.value
                val currentView = if (currentAlbum != null) "ALBUM" else viewModel.currentTab.value.name
                FastUploadCoordinator.processUploads(this@MainActivity, uris, viewContext = currentView)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            Coil.setImageLoader((applicationContext as AnantGalleryApp).newImageLoader())
        } catch (_: Exception) {}

        recordTesterPresence()

        val currentUser = try {
            FirebaseAuth.getInstance().currentUser
        } catch (_: Exception) {
            null
        }

        if (currentUser == null) {
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(Intent(this, AuthActivity::class.java))
            finish()
            return
        }

        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        SmartNotificationManager.ensureNotificationChannels(this)
        smartNotificationHelper = SmartNotificationHelper(this) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                postNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        smartNotificationManager = SmartNotificationManager(this)

        PrivacyShieldHelper.attachPrivacyShield(this)

        setupWindowInsets()
        setupHeaderButtons()
        setupRecyclerViews()
        setupListeners()
        setupSystemRemoteControlListeners()
        setupBackNavigation()
        observeViewModel()
        observeUploadProgress()
        animateHeaderEntrance()
        startUploadButtonPulseAnimation()
        handleIncomingSharedIntents(intent)
        handleTargetTab(intent)
        handleDeepLinkIntent(intent)
        handleSecureChatLaunch(intent)

        checkAndRequestStoragePermissions()

        SmartNotificationManager.maybeShowAllowDialogOnce(this, postNotificationPermissionLauncher)



        if (AppLockManager.isAppLocked) {
            AppLockManager.checkAndLaunchLockScreen()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PrivacyShieldHelper.onUserLeaveHint(this)
    }

    override fun onResume() {
        super.onResume()
        PrivacyShieldHelper.onResume(this)
        recordTesterPresence()
        val currentUser = try {
            FirebaseAuth.getInstance().currentUser
        } catch (_: Exception) {
            null
        }

        if (currentUser == null) {
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(Intent(this, AuthActivity::class.java))
            finish()
        } else {
            AnantFirebaseMessagingService.syncTokenToFirestore()
            loadHeaderProfileAvatar()
            startUploadButtonPulseAnimation()
            try {
                viewModel.loadPhotosForCurrentUser()
                lifecycleScope.launch(Dispatchers.IO) {
                    val autoCleanedCount = viewModel.autoDeleteExpiredTrashPhotos()
                    if (autoCleanedCount > 0) {
                        withContext(Dispatchers.Main) {
                            updateHeaderAndEmptyState()
                            Toast.makeText(this@MainActivity, "Auto-cleaned $autoCleanedCount expired photo(s) from Trash", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } catch (_: Exception) {
                // Safe catch
            }
            if (AppLockManager.isAppLocked) {
                AppLockManager.checkAndLaunchLockScreen()
            }
            val activeNavTab = when (viewModel.currentTab.value) {
                GalleryTab.PHOTOS -> NavigationTab.PHOTOS
                GalleryTab.ALBUMS -> NavigationTab.ALBUMS
                GalleryTab.FAVORITES -> NavigationTab.FAVORITES
                else -> NavigationTab.PHOTOS
            }
            syncBottomNavHighlights(activeNavTab)
            startSecureChatBadgeListener()
            SecureChatNotificationManager.startListening(this)
        }
    }

    override fun onStart() {
        super.onStart()
        AnantFirebaseMessagingService.syncFcmTokenNow(this)
        startSecureChatBadgeListener()
    }

    override fun onStop() {
        super.onStop()
        secureChatNotifListener?.remove()
        secureChatNotifListener = null
    }

    private var secureChatNotifListener: ListenerRegistration? = null
    private var previousUnreadCount: Int = -1

    private fun startSecureChatBadgeListener() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val currentUid = user.uid
        val currentEmail = (user.email ?: "").lowercase(Locale.ROOT)

        if (currentUid.isBlank() && currentEmail.isBlank()) return

        secureChatNotifListener?.remove()
        secureChatNotifListener = FirebaseFirestore.getInstance()
            .collection("secure_chats")
            .whereArrayContains("participants", currentUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) {
                    startSecureChatBadgeListenerByEmailFallback(currentEmail, currentUid)
                    return@addSnapshotListener
                }

                updateShieldUnreadBadgeFromDocs(snapshot.documents, currentUid, currentEmail)
            }
    }

    private fun startSecureChatBadgeListenerByEmailFallback(currentEmail: String, currentUid: String) {
        if (currentEmail.isBlank()) return
        secureChatNotifListener?.remove()
        secureChatNotifListener = FirebaseFirestore.getInstance()
            .collection("secure_chats")
            .whereArrayContains("participantEmails", currentEmail)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                updateShieldUnreadBadgeFromDocs(snapshot.documents, currentUid, currentEmail)
            }
    }

    private fun updateShieldUnreadBadgeFromDocs(
        documents: List<DocumentSnapshot>,
        currentUid: String,
        currentEmail: String
    ) {
        var totalUnread = 0

        for (doc in documents) {
            val lastSenderUid = doc.getString("lastSenderUid") ?: ""
            val lastSenderEmail = doc.getString("lastSenderEmail") ?: ""
            val lastMessageSeen = doc.getBoolean("lastMessageSeen") ?: false

            val isFromMe = (lastSenderUid == currentUid) ||
                    (lastSenderEmail.isNotBlank() && lastSenderEmail.equals(currentEmail, ignoreCase = true))

            if (!isFromMe && !lastMessageSeen) {
                val fieldCount = doc.get("unreadCount_$currentUid") ?: doc.get("unreadCount_$currentEmail")
                val unreadMap = doc.get("unreadCounts") as? Map<*, *>
                val mapCount = unreadMap?.get(currentUid) ?: unreadMap?.get(currentEmail)

                val docUnread = when {
                    fieldCount != null -> parseToInt(fieldCount)
                    mapCount != null -> parseToInt(mapCount)
                    else -> 0
                }

                if (docUnread > 0) {
                    totalUnread += docUnread
                }
            }
        }

        SecureChatStateManager.totalUnreadCount = totalUnread
        updateShieldBadgeUi(totalUnread)
    }

    private fun updateShieldBadgeUi(totalUnread: Int) {
        val badgeCard = binding.cardShieldUnreadBadge
        val badgeText = binding.txtUnreadChatBadge

        if (totalUnread > 0) {
            val displayStr = if (totalUnread > 99) "99+" else totalUnread.toString()
            badgeText.text = displayStr

            val shouldAnimate = (badgeCard.visibility != View.VISIBLE) || (totalUnread != previousUnreadCount)
            badgeCard.visibility = View.VISIBLE

            if (shouldAnimate) {
                badgeCard.scaleX = 0.4f
                badgeCard.scaleY = 0.4f
                badgeCard.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(300)
                    .setInterpolator(OvershootInterpolator(2.0f))
                    .start()
            }
        } else {
            badgeCard.visibility = View.GONE
        }
        previousUnreadCount = totalUnread
    }

    override fun onPause() {
        super.onPause()
        PrivacyShieldHelper.onPause(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        secureChatNotifListener?.remove()
        systemAppStatusListener?.remove()
        systemAnnouncementListener?.remove()
        systemUserDocListener?.remove()
        globalConfigListener?.remove()
        maintenanceDialog?.dismiss()
        forceUpdateDialog?.dismiss()
        AppUpdateManager.stopRemoteUpdateListener()
        RemoteConfigManager.detachRealtimeListeners()
    }

    private fun recordTesterPresence() {
        val auth = FirebaseAuth.getInstance()
        val currentUser = auth.currentUser

        if (currentUser != null) {
            syncPresenceForUser(currentUser)
        } else {
            var listener: FirebaseAuth.AuthStateListener? = null
            listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                val user = firebaseAuth.currentUser
                if (user != null) {
                    listener?.let { firebaseAuth.removeAuthStateListener(it) }
                    syncPresenceForUser(user)
                }
            }
            auth.addAuthStateListener(listener)
        }
    }

    private fun syncPresenceForUser(currentUser: FirebaseUser) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val uid = currentUser.uid
                val email = currentUser.email ?: "No Email"
                val displayName = currentUser.displayName ?: "Tester"
                val authProvider = if (currentUser.providerData.any { it.providerId == "google.com" }) {
                    "google.com"
                } else {
                    "password"
                }
                val appVersion = BuildConfig.VERSION_NAME

                val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH)
                sdf.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
                val lastActiveDate = sdf.format(Date())

                val presenceData = hashMapOf<String, Any>(
                    "uid" to uid,
                    "email" to email,
                    "displayName" to displayName,
                    "authProvider" to authProvider,
                    "appVersion" to appVersion,
                    "lastActiveDate" to lastActiveDate,
                    "lastActiveTimestamp" to FieldValue.serverTimestamp(),
                    "isTester" to true
                )

                FirebaseFirestore.getInstance()
                    .collection("users")
                    .document(uid)
                    .set(presenceData, SetOptions.merge())
                    .addOnSuccessListener {
                        Log.d("AnantPresence", "Presence Synced Successfully for: " + currentUser.email)
                    }
                    .addOnFailureListener { e ->
                        Log.e("AnantPresence", "Error syncing presence for: " + currentUser.email, e)
                    }
            } catch (e: Exception) {
                Log.e("AnantPresence", "Failed to prepare presence sync", e)
            }
        }
    }

    private fun setupSystemRemoteControlListeners() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val firestore = FirebaseFirestore.getInstance()
        val userEmail = user.email?.lowercase(Locale.getDefault()) ?: ""
        val isOwner = (userEmail == "anantgalleryogr@gmail.com")

        // 1. User Blocked Check
        systemUserDocListener?.remove()
        systemUserDocListener = firestore.collection("users").document(user.uid)
            .addSnapshotListener { doc, error ->
                if (error != null || doc == null || !doc.exists()) return@addSnapshotListener
                val isBlocked = doc.getBoolean("isBlocked") ?: false
                if (isBlocked) {
                    try {
                        FirebaseAuth.getInstance().signOut()
                    } catch (_: Exception) {}
                    Toast.makeText(this, "Your account has been suspended by system administrator.", Toast.LENGTH_LONG).show()
                    val intent = Intent(this, AuthActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    }
                    PrivacyShieldHelper.markInAppNavigation()
                    startActivity(intent)
                    finish()
                }
            }

        // 2. Real-Time RemoteConfigManager ("app_config/global")
        RemoteConfigManager.attachRealtimeListeners(
            activity = this,
            onGlobalConfigChanged = { globalConfig ->
                // A. Maintenance Mode Check
                val isMaintenanceActive = globalConfig.maintenanceMode && !isOwner
                if (isMaintenanceActive) {
                    binding.overlayMaintenanceMode.visibility = View.VISIBLE
                    binding.cardFloatingBottomDock.isEnabled = false
                } else {
                    binding.overlayMaintenanceMode.visibility = View.GONE
                    binding.cardFloatingBottomDock.isEnabled = true
                }
            }
        )

        // 3. Real-Time Announcement Banner Listener ("app_config/app_update")
        systemAnnouncementListener?.remove()
        systemAnnouncementListener = firestore.collection("app_config")
            .document("app_update")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) {
                    stopAnnouncementBorderPulse()
                    binding.cardAnnouncement.visibility = View.GONE
                    return@addSnapshotListener
                }

                val isEnabled = snapshot.getBoolean("announcement_enabled")
                    ?: snapshot.getBoolean("is_announcement_enabled")
                    ?: false
                val bannerText = snapshot.getString("announcement_banner")
                    ?: snapshot.getString("announcement_text")
                    ?: ""

                if (isEnabled && bannerText.isNotBlank()) {
                    val trimmedText = bannerText.trim()
                    binding.tvAnnouncementText.text = trimmedText
                    binding.tvAnnouncementText.tag = trimmedText
                    if (binding.cardAnnouncement.visibility != View.VISIBLE) {
                        animateAnnouncementSpringSlideDown(binding.cardAnnouncement)
                    }
                    startAnnouncementBorderPulse(binding.cardAnnouncement)
                } else {
                    stopAnnouncementBorderPulse()
                    binding.cardAnnouncement.visibility = View.GONE
                }
            }
    }

    private var announcementPulseAnimator: ValueAnimator? = null

    private fun startAnnouncementBorderPulse(card: MaterialCardView) {
        if (announcementPulseAnimator != null) return
        val startColor = "#30363d".toColorInt()
        val pulseColor = "#388bfd".toColorInt()

        announcementPulseAnimator = ValueAnimator.ofObject(
            ArgbEvaluator(),
            startColor,
            pulseColor,
            startColor
        ).apply {
            duration = 2000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            addUpdateListener { animator ->
                val color = animator.animatedValue as Int
                card.strokeColor = color
            }
            start()
        }
    }

    private fun stopAnnouncementBorderPulse() {
        announcementPulseAnimator?.cancel()
        announcementPulseAnimator = null
    }

    private fun animateAnnouncementSpringSlideDown(view: View) {
        view.visibility = View.VISIBLE
        view.alpha = 0f
        view.translationY = -60f

        view.animate()
            .alpha(1.0f)
            .setDuration(250)
            .start()

        SpringAnimation(
            view,
            DynamicAnimation.TRANSLATION_Y,
            0f
        ).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_LOW
            start()
        }
    }

    private fun showAnnouncementDetailDialog(announcementText: String) {
        val dialogBinding = DialogAnnouncementDetailBinding.inflate(layoutInflater)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(dialogBinding.root)

        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        dialogBinding.tvDialogAnnouncementBody.text = announcementText
        Linkify.addLinks(dialogBinding.tvDialogAnnouncementBody, Linkify.WEB_URLS)

        dialogBinding.btnDialogCloseAnnouncement.setOnClickListener {
            triggerHapticFeedback()
            dialog.dismiss()
        }

        dialogBinding.btnDialogGotIt.setOnClickListener {
            triggerHapticFeedback()
            dialog.dismiss()
        }

        dialogBinding.root.scaleX = 0.85f
        dialogBinding.root.scaleY = 0.85f
        dialogBinding.root.alpha = 0f

        dialogBinding.root.animate()
            .alpha(1.0f)
            .setDuration(220)
            .start()

        SpringAnimation(dialogBinding.root, DynamicAnimation.SCALE_X, 1.0f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_LOW
            start()
        }
        SpringAnimation(dialogBinding.root, DynamicAnimation.SCALE_Y, 1.0f).apply {
            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
            spring.stiffness = SpringForce.STIFFNESS_LOW
            start()
        }

        dialog.show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingSharedIntents(intent)
        handleTargetTab(intent)
        handleDeepLinkIntent(intent)
        handleSecureChatLaunch(intent)
    }

    private fun handleSecureChatLaunch(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val isExplicitOpen = intent.getBooleanExtra("open_secure_chat", false)
        val roomId = intent.getStringExtra("OPEN_ROOM_ID")
            ?: intent.getStringExtra(AnantNotificationHelper.EXTRA_CHAT_ID)
            ?: intent.getStringExtra("chatId")
        val senderUid = intent.getStringExtra("senderUid") ?: intent.getStringExtra(AnantNotificationHelper.EXTRA_OTHER_USER_UID)
        val senderName = intent.getStringExtra("senderName") ?: intent.getStringExtra(AnantNotificationHelper.EXTRA_OTHER_USER_NAME)
        val openTab = intent.getStringExtra("OPEN_TAB")

        if (action == "OPEN_SECURE_CHAT" || isExplicitOpen || !roomId.isNullOrBlank() || openTab == "REQUESTS") {
            val targetIntent = if (!roomId.isNullOrBlank()) {
                Intent(this, SecureChatRoomActivity::class.java).apply {
                    putExtra("OPEN_ROOM_ID", roomId)
                    putExtra(AnantNotificationHelper.EXTRA_CHAT_ID, roomId)
                    if (!senderUid.isNullOrBlank()) putExtra(AnantNotificationHelper.EXTRA_OTHER_USER_UID, senderUid)
                    if (!senderName.isNullOrBlank()) putExtra(AnantNotificationHelper.EXTRA_OTHER_USER_NAME, senderName)
                }
            } else {
                Intent(this, SecureChatActivity::class.java).apply {
                    if (!openTab.isNullOrBlank()) putExtra("OPEN_TAB", openTab)
                }
            }
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(targetIntent)
        }
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        val data: Uri? = intent.data
        if (Intent.ACTION_VIEW == action && data != null) {
            val host = data.host
            if (host.equals("anant-gallery.vercel.app", ignoreCase = true)) {
                val currentUser = try {
                    FirebaseAuth.getInstance().currentUser
                } catch (_: Exception) { null }

                if (currentUser != null) {
                    viewModel.loadPhotosForCurrentUser()
                }
            }
        }
    }

    private fun handleTargetTab(intent: Intent?) {
        val targetTab = intent?.getStringExtra("TARGET_TAB") ?: return
        when (targetTab) {
            "PHOTOS" -> {
                selectTab(NavigationTab.PHOTOS)
            }
            "FAVORITES" -> {
                selectTab(NavigationTab.FAVORITES)
            }
            "TRASH" -> {
                viewModel.setTab(GalleryTab.TRASH)
                updateHeaderAndEmptyState()
            }
            "VAULT" -> {
                authenticateForVault {
                    viewModel.setTab(GalleryTab.VAULT)
                    updateHeaderAndEmptyState()
                }
            }
        }
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { _, insets ->
            try {
                val statusBarHeight = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                val navBarHeight = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom

                val headerParams = binding.headerCard.layoutParams as ViewGroup.MarginLayoutParams
                headerParams.topMargin = statusBarHeight + dpToPx(8)
                binding.headerCard.layoutParams = headerParams

                val selectionParams = binding.selectionCard.layoutParams as ViewGroup.MarginLayoutParams
                selectionParams.topMargin = statusBarHeight + dpToPx(8)
                binding.selectionCard.layoutParams = selectionParams

                val dockParams = binding.cardFloatingBottomDock.layoutParams as ViewGroup.MarginLayoutParams
                dockParams.bottomMargin = navBarHeight + dpToPx(16)
                binding.cardFloatingBottomDock.layoutParams = dockParams
            } catch (_: Exception) {
                // Safe handling
            }
            insets
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    viewModel.isSelectionMode.value -> {
                        viewModel.clearSelection()
                    }
                    viewModel.selectedAlbum.value != null -> {
                        photoAdapter.submitList(emptyList())
                        viewModel.selectAlbum(null)
                        updateHeaderAndEmptyState()
                    }
                    viewModel.currentTab.value != GalleryTab.PHOTOS -> {
                        selectTab(NavigationTab.PHOTOS)
                    }
                    else -> {
                        val currentTime = System.currentTimeMillis()
                        if (currentTime - backPressedTime < 2000) {
                            finishAffinity()
                        } else {
                            backPressedTime = currentTime
                            Toast.makeText(this@MainActivity, "Press back again to exit", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        })
    }

    private fun animateHeaderEntrance() {
        if (!isHeaderEntranceAnimated) {
            isHeaderEntranceAnimated = true
            binding.headerCard.alpha = 0f
            binding.headerCard.translationY = -40f
            binding.headerCard.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(450)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    binding.cardBrandLogo.animate()
                        .scaleX(1.15f)
                        .scaleY(1.15f)
                        .setDuration(300)
                        .withEndAction {
                            binding.cardBrandLogo.animate()
                                .scaleX(1.0f)
                                .scaleY(1.0f)
                                .setDuration(250)
                                .start()
                        }
                        .start()
                }
                .start()
        }
    }

    private var userDocListener: ListenerRegistration? = null

    private fun loadHeaderProfileAvatar() {
        val currentUser = FirebaseAuth.getInstance().currentUser ?: return
        val uid = currentUser.uid

        val authPhotoUrl = currentUser.photoUrl?.toString()
        if (!authPhotoUrl.isNullOrEmpty()) {
            val fullUrl = if (authPhotoUrl.startsWith("/api/")) "https://anant-gallery.vercel.app$authPhotoUrl" else authPhotoUrl
            binding.btnProfile.clearColorFilter()
            binding.btnProfile.load(fullUrl) {
                crossfade(true)
                placeholder(R.drawable.ic_account)
                error(R.drawable.ic_account)
            }
        } else {
            binding.btnProfile.setImageResource(R.drawable.ic_account)
            binding.btnProfile.setColorFilter("#94A3B8".toColorInt())
        }

        userDocListener?.remove()
        userDocListener = FirebaseFirestore.getInstance().collection("users").document(uid)
            .addSnapshotListener { doc, error ->
                if (error != null || doc == null || !doc.exists()) return@addSnapshotListener
                val photoUrl = doc.getString("photoUrl")
                if (!photoUrl.isNullOrEmpty()) {
                    val fullUrl = if (photoUrl.startsWith("/api/")) "https://anant-gallery.vercel.app$photoUrl" else photoUrl
                    binding.btnProfile.clearColorFilter()
                    binding.btnProfile.load(fullUrl) {
                        crossfade(true)
                        placeholder(R.drawable.ic_account)
                        error(R.drawable.ic_account)
                    }
                }
            }
    }

    @SuppressLint("SetTextI18n")
    private fun setupHeaderButtons() {
        binding.tvTitle.text = "Anant Gallery"
        binding.tvPhotoCount.text = "Infinite Cloud"

        binding.cardBrandLogo.setOnClickListener {
            if (viewModel.selectedAlbum.value != null || viewModel.currentTab.value == GalleryTab.TRASH || viewModel.currentTab.value == GalleryTab.VAULT) {
                triggerHapticFeedback()
                photoAdapter.submitList(emptyList())
                viewModel.selectAlbum(null)
                selectTab(NavigationTab.PHOTOS)
            }
        }

        binding.btnFreeUpSpace.setOnClickListener {
            showFreeUpSpaceDialog()
        }

        binding.btnSecureChat.setOnClickListener {
            binding.cardShieldUnreadBadge.visibility = View.GONE
            PrivacyShieldHelper.markInAppNavigation()
            smartNotificationManager.handleUserSecureChatClick {
                startActivity(Intent(this, SecureChatActivity::class.java))
            }
        }

        binding.containerSecureChat.setOnClickListener {
            binding.cardShieldUnreadBadge.visibility = View.GONE
            PrivacyShieldHelper.markInAppNavigation()
            smartNotificationManager.handleUserSecureChatClick {
                startActivity(Intent(this, SecureChatActivity::class.java))
            }
        }

        binding.btnCreateAlbum.setOnClickListener {
            showCreateAlbumDialog()
        }

        binding.btnProfile.setOnClickListener {
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(Intent(this, ProfileActivity::class.java))
        }

        binding.cardProfileAvatar.setOnClickListener {
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(Intent(this, ProfileActivity::class.java))
        }

        binding.btnLogout.setOnClickListener {
            showLogoutConfirmationDialog()
        }
    }

    private fun setupRecyclerViews() {
        photoAdapter = PhotoAdapter(
            onPhotoClick = { photo ->
                val fullPhotos = viewModel.photosList.value.ifEmpty {
                    viewModel.rawPhotosList.value
                }
                val clickedIndex = fullPhotos.indexOfFirst { it.id == photo.id }.let { if (it != -1) it else 0 }

                // Pass the COMPLETE active photo list (all 437+ photos) via thread-safe PhotoViewerBridge
                PhotoViewerBridge.setPhotos(fullPhotos, clickedIndex)

                val intent = Intent(this, ImageViewerActivity::class.java).apply {
                    putExtra("photoId", photo.id)
                    putExtra("imageUrl", photo.imageUrl)
                    putExtra("isFavorite", photo.isFavorite)
                    putExtra("initialPosition", clickedIndex)
                    val currentTab = viewModel.currentTab.value
                    val selAlbum = viewModel.selectedAlbum.value
                    if (selAlbum != null) {
                        putExtra("viewContext", "ALBUM")
                        putExtra("albumId", selAlbum.id)
                        putExtra("albumName", selAlbum.name)
                    } else {
                        putExtra("viewContext", currentTab.name)
                    }
                }
                PrivacyShieldHelper.markInAppNavigation()
                val options = ActivityOptionsCompat.makeCustomAnimation(
                    this,
                    android.R.anim.fade_in,
                    android.R.anim.fade_out
                )
                startActivity(intent, options.toBundle())
            },
            onPhotoLongClick = { photo ->
                initialDragSelectedIds = viewModel.selectedPhotoIds.value
                viewModel.enterSelectionMode(photo.id)
                val adapterPos = photoAdapter.currentList.indexOfFirst { it is GalleryItem.PhotoItem && it.photo.id == photo.id }
                if (adapterPos != RecyclerView.NO_POSITION) {
                    dragSelectTouchListener.startDragSelection(adapterPos)
                }
            },
            onSelectToggle = { photo ->
                viewModel.toggleSelect(photo.id)
            },
            onFavoriteToggle = { photo ->
                triggerHapticFeedback()
                viewModel.toggleFavorite(photo)
            }
        )

        dragSelectTouchListener = DragSelectTouchListener(binding.rvPhotos) { startPos, currentPos ->
            val list = photoAdapter.currentList
            if (list.isNotEmpty() && startPos in list.indices && currentPos in list.indices) {
                val minPos = minOf(startPos, currentPos)
                val maxPos = maxOf(startPos, currentPos)
                val rangeIds = list.subList(minPos, maxPos + 1)
                    .mapNotNull { (it as? GalleryItem.PhotoItem)?.photo?.id }
                    .toSet()
                viewModel.setSelectedPhotoIds(initialDragSelectedIds + rangeIds)
            }
        }

        val gridLayoutManager = GridLayoutManager(this@MainActivity, 4)
        gridLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                return if (photoAdapter.getItemViewType(position) == PhotoAdapter.TYPE_HEADER) gridLayoutManager.spanCount else 1
            }
        }

        val scaleGestureDetector = ScaleGestureDetector(this@MainActivity, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private var lastSpanChangeTime = 0L

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val currentTime = System.currentTimeMillis()
                if (currentTime - lastSpanChangeTime < 250) return false

                val scaleFactor = detector.scaleFactor
                val currentSpan = gridLayoutManager.spanCount

                if (scaleFactor > 1.10f && currentSpan > 2) {
                    val newSpan = currentSpan - 1
                    gridLayoutManager.spanCount = newSpan
                    photoAdapter.notifyItemRangeChanged(0, photoAdapter.itemCount)
                    triggerHapticFeedback()
                    lastSpanChangeTime = currentTime
                    return true
                } else if (scaleFactor < 0.90f && currentSpan < 5) {
                    val newSpan = currentSpan + 1
                    gridLayoutManager.spanCount = newSpan
                    photoAdapter.notifyItemRangeChanged(0, photoAdapter.itemCount)
                    triggerHapticFeedback()
                    lastSpanChangeTime = currentTime
                    return true
                }
                return false
            }
        })

        binding.rvPhotos.apply {
            layoutManager = gridLayoutManager
            adapter = photoAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(24)
            recycledViewPool.setMaxRecycledViews(PhotoAdapter.TYPE_PHOTO, 30)
            addOnItemTouchListener(dragSelectTouchListener)
            addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    scaleGestureDetector.onTouchEvent(e)
                    return scaleGestureDetector.isInProgress
                }

                override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
                    scaleGestureDetector.onTouchEvent(e)
                }

                override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}
            })
            itemAnimator = DefaultItemAnimator().apply {
                removeDuration = 220
                addDuration = 220
                moveDuration = 220
            }
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    super.onScrollStateChanged(recyclerView, newState)
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING || newState == RecyclerView.SCROLL_STATE_SETTLING) {
                        // Pause pre-fetching during active scroll for 120Hz smooth scrolling
                        preFetchJob?.cancel()
                    } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        val lastVisible = gridLayoutManager.findLastVisibleItemPosition()
                        if (lastVisible >= 0) {
                            startScrollAwarePreFetch(lastVisible + 1)
                        }
                    }
                }

                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    if (dy > 0) {
                        val visibleItemCount = gridLayoutManager.childCount
                        val totalItemCount = gridLayoutManager.itemCount
                        val firstVisiblePosition = gridLayoutManager.findFirstVisibleItemPosition()

                        if ((visibleItemCount + firstVisiblePosition) >= totalItemCount - 10 && firstVisiblePosition >= 0) {
                            viewModel.loadNextPage()
                        }
                    }
                }
            })
        }

        albumAdapter = AlbumAdapter(
            onCreateNewAlbumClick = {
                showCreateAlbumDialog()
            },
            onAlbumClick = { album ->
                val isSelection = viewModel.isSelectionMode.value
                if (isSelection) {
                    triggerHapticFeedback()
                    val selectedIds = viewModel.selectedPhotoIds.value
                    val count = selectedIds.size
                    val albumName = album.name
                    viewModel.addSelectedPhotosToAlbum(album.id) {
                        updateHeaderAndEmptyState()
                    }
                    Toast.makeText(this, "Moved $count photo(s) to \"$albumName\"", Toast.LENGTH_SHORT).show()
                } else {
                    photoAdapter.submitList(emptyList())
                    viewModel.selectAlbum(album)
                    updateHeaderAndEmptyState()
                }
            },
            onAlbumLongClick = { album ->
                triggerHapticFeedback()
                showAlbumOptionsDialog(album)
            }
        )

        binding.rvAlbumsGrid.apply {
            layoutManager = GridLayoutManager(this@MainActivity, 2)
            adapter = albumAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(24)
            itemAnimator = null
        }

        albumMiniAdapter = AlbumMiniAdapter(
            onCreateNewAlbumClick = {
                showCreateAlbumDialog()
            },
            onAlbumClick = { album ->
                val isSelection = viewModel.isSelectionMode.value
                if (isSelection) {
                    triggerHapticFeedback()
                    val selectedIds = viewModel.selectedPhotoIds.value
                    val count = selectedIds.size
                    val albumName = album.name
                    viewModel.addSelectedPhotosToAlbum(album.id) {
                        updateHeaderAndEmptyState()
                    }
                    Toast.makeText(this, "Moved $count photo(s) to \"$albumName\"", Toast.LENGTH_SHORT).show()
                } else {
                    photoAdapter.submitList(emptyList())
                    viewModel.selectAlbum(album)
                    updateHeaderAndEmptyState()
                }
            }
        )

        binding.rvAlbumsMini.apply {
            layoutManager =
                LinearLayoutManager(this@MainActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = albumMiniAdapter
            setHasFixedSize(true)
            setItemViewCacheSize(24)
            itemAnimator = null
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupListeners() {
        binding.cardAnnouncement.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    SpringAnimation(view, DynamicAnimation.SCALE_X, 1.0f).apply {
                        spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                        spring.stiffness = SpringForce.STIFFNESS_LOW
                        start()
                    }
                    SpringAnimation(view, DynamicAnimation.SCALE_Y, 1.0f).apply {
                        spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                        spring.stiffness = SpringForce.STIFFNESS_LOW
                        start()
                    }
                    if (event.action == MotionEvent.ACTION_UP) {
                        view.performClick()
                        triggerHapticFeedback()
                        val fullText = (binding.tvAnnouncementText.tag as? String)
                            ?: binding.tvAnnouncementText.text.toString()
                        if (fullText.isNotBlank()) {
                            showAnnouncementDetailDialog(fullText)
                        }
                    }
                }
            }
            true
        }

        binding.btnDismissAnnouncement.setOnClickListener {
            triggerHapticFeedback()
            stopAnnouncementBorderPulse()
            binding.cardAnnouncement.visibility = View.GONE
        }

        binding.btnCenterUpload.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    uploadButtonPulseAnimator?.pause()
                    view.animate()
                        .scaleX(0.90f)
                        .scaleY(0.90f)
                        .setDuration(80)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate()
                        .scaleX(1.15f)
                        .scaleY(1.15f)
                        .setDuration(120)
                        .setInterpolator(OvershootInterpolator(3.0f))
                        .withEndAction {
                            view.animate()
                                .scaleX(1.0f)
                                .scaleY(1.0f)
                                .setDuration(100)
                                .setInterpolator(DecelerateInterpolator())
                                .withEndAction {
                                    uploadButtonPulseAnimator?.resume()
                                }
                                .start()
                        }
                        .start()

                    if (event.action == MotionEvent.ACTION_UP) {
                        view.performClick()
                        triggerHapticFeedback()
                        pickMultipleMedia.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                    true
                }
                else -> false
            }
        }

        binding.btnCancelBatchUpload.setOnClickListener {
            triggerHapticFeedback()
            val state = UploadProgressTracker.uiState.value
            when {
                state.isFailed -> {
                    FastBatchUploadWorker.enqueueWork(this)
                }
                else -> {
                    FastUploadCoordinator.cancelUpload(this)
                    viewModel.dismissUploadProgress()
                    animateUploadCardExit(binding.cardUploadProgress)
                }
            }
        }

        binding.btnRestoreAllHeader.setOnClickListener {
            triggerHapticFeedback()
            val trashPhotoIds = photoAdapter.currentList
                .filterIsInstance<GalleryItem.PhotoItem>()
                .map { it.photo.id }
                .toSet()

            if (trashPhotoIds.isEmpty()) {
                Toast.makeText(this, "Trash is empty", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val count = trashPhotoIds.size
            ModernDialogHelper.showConfirmDialog(
                context = this,
                title = "Restore All Photos?",
                message = "All $count photo${if (count > 1) "s" else ""} in Trash will be restored back to your Main Gallery.",
                iconRes = R.drawable.ic_restore,
                confirmButtonText = "Restore All",
                cancelButtonText = "Cancel"
            ) {
                AnimationUtils.triggerHapticVibration(this)
                animateRestoreFromTrash {
                    viewModel.batchRestoreFromTrash(trashPhotoIds)
                    updateHeaderAndEmptyState()
                    Toast.makeText(this@MainActivity, "✅ Restored $count photo${if (count > 1) "s" else ""} to Main Gallery", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnEmptyTrashHeader.setOnClickListener {
            triggerHapticFeedback()
            val trashPhotoIds = photoAdapter.currentList
                .filterIsInstance<GalleryItem.PhotoItem>()
                .map { it.photo.id }
                .toSet()

            if (trashPhotoIds.isEmpty()) {
                Toast.makeText(this, "Trash is already empty", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            ModernDialogHelper.showConfirmDialog(
                context = this,
                title = "Empty Trash Permanently?",
                message = "All ${trashPhotoIds.size} item(s) in Trash will be permanently deleted from database and storage. This action CANNOT be undone!",
                iconRes = R.drawable.ic_trash,
                isDangerous = true,
                confirmButtonText = "Empty Trash Now",
                cancelButtonText = "Cancel"
            ) {
                AnimationUtils.triggerHapticVibration(this)
                viewModel.batchDeleteForever(trashPhotoIds)
                updateHeaderAndEmptyState()
                Toast.makeText(this@MainActivity, "Permanently deleted ${trashPhotoIds.size} item(s) from Trash", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnCancelSelection.setOnClickListener {
            viewModel.clearSelection()
        }

        binding.btnSelectAll.setOnClickListener {
            triggerHapticFeedback()
            viewModel.toggleSelectAll()
        }

        binding.btnUnlockVaultSelected.setOnClickListener {
            val selectedIds = viewModel.selectedPhotoIds.value
            if (selectedIds.isEmpty()) return@setOnClickListener

            val count = selectedIds.size
            ModernDialogHelper.showConfirmDialog(
                context = this,
                title = "Move out of Private Vault?",
                message = "Selected $count photo${if (count > 1) "s" else ""} will be unlocked and moved back to your main Gallery.",
                iconRes = R.drawable.ic_lock_open_vault,
                confirmButtonText = "Unlock",
                cancelButtonText = "Cancel"
            ) {
                AnimationUtils.triggerHapticVibration(this)
                animateFlyFromVaultToGallery {
                    viewModel.batchRestoreFromVault(selectedIds)
                    updateHeaderAndEmptyState()
                    Toast.makeText(this, "Moved $count photo${if (count > 1) "s" else ""} to Gallery", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnAddToAlbumSelected.setOnClickListener {
            triggerHapticFeedback()
            showAlbumPickerDialogForSelectedPhotos()
        }

        binding.btnHeaderBack.setOnClickListener {
            AnimationUtils.triggerHapticVibration(this)
            selectTab(NavigationTab.PHOTOS)
        }

        binding.btnRemoveFromAlbumSelected.setOnClickListener {
            triggerHapticFeedback()
            val albumName = viewModel.selectedAlbum.value?.name ?: "Album"
            val count = viewModel.selectedPhotoIds.value.size
            viewModel.removeSelectedPhotosFromAlbum {
                Toast.makeText(this, "Removed $count photo(s) from '$albumName'", Toast.LENGTH_SHORT).show()
                updateHeaderAndEmptyState()
            }
        }

        binding.btnDownloadSelected.setOnClickListener {
            downloadSelectedPhotos()
        }

        binding.btnShareSelected.setOnClickListener {
            shareSelectedPhotos()
        }

        binding.btnTrashSelected.setOnClickListener {
            val selectedIds = viewModel.selectedPhotoIds.value
            if (selectedIds.isEmpty()) return@setOnClickListener

            val count = selectedIds.size
            ModernDialogHelper.showConfirmDialog(
                context = this,
                title = "Move to Trash?",
                message = "Selected $count photo${if (count > 1) "s" else ""} will be moved to Trash and permanently deleted after 30 days.",
                iconRes = R.drawable.ic_trash,
                confirmButtonText = "Move to Trash",
                cancelButtonText = "Cancel"
            ) {
                AnimationUtils.triggerHapticVibration(this)
                animateFlyToTrash {
                    viewModel.batchMoveToTrash(selectedIds)
                    updateHeaderAndEmptyState()
                    Toast.makeText(this, "Moved $count photo(s) to Trash", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnFavSelected.setOnClickListener {
            viewModel.batchToggleFavorite(viewModel.selectedPhotoIds.value)
        }

        binding.btnRestoreSelected.setOnClickListener {
            val selectedIds = viewModel.selectedPhotoIds.value
            if (selectedIds.isEmpty()) return@setOnClickListener

            val count = selectedIds.size
            val isVaultTab = viewModel.currentTab.value == GalleryTab.VAULT
            val isTrashTab = viewModel.currentTab.value == GalleryTab.TRASH

            if (isVaultTab) {
                AnimationUtils.triggerHapticVibration(this)
                animateFlyFromVaultToGallery {
                    viewModel.batchRestoreFromVault(selectedIds)
                    updateHeaderAndEmptyState()
                    Toast.makeText(this, "🔓 $count photo${if (count > 1) "s" else ""} restored to Main Gallery", Toast.LENGTH_SHORT).show()
                }
            } else if (isTrashTab) {
                AnimationUtils.triggerHapticVibration(this)
                animateRestoreFromTrash {
                    viewModel.batchRestoreFromTrash(selectedIds)
                    updateHeaderAndEmptyState()
                    Toast.makeText(this, "Restored $count photo(s) to Gallery", Toast.LENGTH_SHORT).show()
                }
            } else {
                AnimationUtils.triggerHapticVibration(this)
                viewModel.batchRestoreFromVault(selectedIds)
                updateHeaderAndEmptyState()
                Toast.makeText(this, "Restored $count photo(s) to Gallery", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnDeleteForeverSelected.setOnClickListener {
            val selectedIds = viewModel.selectedPhotoIds.value
            if (selectedIds.isEmpty()) return@setOnClickListener

            val count = selectedIds.size
            val isVaultTab = viewModel.currentTab.value == GalleryTab.VAULT
            val isTrashTab = viewModel.currentTab.value == GalleryTab.TRASH

            if (isTrashTab) {
                ModernDialogHelper.showConfirmDialog(
                    context = this,
                    title = "Permanently Delete $count Photo${if (count > 1) "s" else ""}?",
                    message = "Selected $count photo${if (count > 1) "s" else ""} will be permanently deleted from Trash. This action CANNOT be undone!",
                    iconRes = R.drawable.ic_trash,
                    isDangerous = true,
                    confirmButtonText = "Delete Permanently",
                    cancelButtonText = "Cancel"
                ) {
                    AnimationUtils.triggerHapticVibration(this)
                    viewModel.batchDeleteForever(selectedIds)
                    updateHeaderAndEmptyState()
                    Toast.makeText(this, "Permanently deleted $count photo(s) from Trash", Toast.LENGTH_SHORT).show()
                }
            } else if (isVaultTab) {
                ModernDialogHelper.showConfirmDialog(
                    context = this,
                    title = "Move to Trash?",
                    message = "Selected $count photo${if (count > 1) "s" else ""} will be moved to Trash and permanently deleted after 30 days.",
                    iconRes = R.drawable.ic_trash,
                    confirmButtonText = "Move to Trash",
                    cancelButtonText = "Cancel"
                ) {
                    AnimationUtils.triggerHapticVibration(this)
                    animateShrinkAndFadeOutVaultDelete {
                        viewModel.batchMoveToTrash(selectedIds)
                        updateHeaderAndEmptyState()
                        Toast.makeText(this, "Moved $count photo(s) to Trash", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                ModernDialogHelper.showConfirmDialog(
                    context = this,
                    title = "Move to Trash?",
                    message = "Selected $count photo${if (count > 1) "s" else ""} will be moved to Trash and permanently deleted after 30 days.",
                    iconRes = R.drawable.ic_trash,
                    confirmButtonText = "Move to Trash",
                    cancelButtonText = "Cancel"
                ) {
                    AnimationUtils.triggerHapticVibration(this)
                    animateFlyToTrash {
                        viewModel.batchMoveToTrash(selectedIds)
                        updateHeaderAndEmptyState()
                        Toast.makeText(this, "Moved $count photo(s) to Trash", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        binding.btnViewAllAlbums.setOnClickListener {
            triggerHapticFeedback()
            selectTab(NavigationTab.ALBUMS)
        }

        fun bindTabTouchListener(layout: View, onClick: () -> Unit) {
            layout.setOnTouchListener { view, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).start()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        SpringAnimation(view, DynamicAnimation.SCALE_X, 1.0f).apply {
                            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                            spring.stiffness = SpringForce.STIFFNESS_LOW
                            start()
                        }
                        SpringAnimation(view, DynamicAnimation.SCALE_Y, 1.0f).apply {
                            spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                            spring.stiffness = SpringForce.STIFFNESS_LOW
                            start()
                        }
                        if (event.action == MotionEvent.ACTION_UP) {
                            view.performClick()
                            triggerHapticFeedback()
                            onClick()
                        }
                    }
                }
                true
            }
        }

        bindTabTouchListener(binding.navPhotosLayout) { selectTab(NavigationTab.PHOTOS) }
        bindTabTouchListener(binding.navAlbumsLayout) { selectTab(NavigationTab.ALBUMS) }
        bindTabTouchListener(binding.navFavoritesLayout) { selectTab(NavigationTab.FAVORITES) }
        bindTabTouchListener(binding.navProfileLayout) { selectTab(NavigationTab.PROFILE) }
    }



    private var currentNavTab: NavigationTab = NavigationTab.PHOTOS

    private fun syncBottomNavHighlights(tab: NavigationTab) {
        val isTabChanged = currentNavTab != tab
        currentNavTab = tab
        val activeColor = ContextCompat.getColor(this, R.color.nav_icon_active)
        val inactiveColor = ContextCompat.getColor(this, R.color.nav_icon_inactive)

        binding.ivNavPhotos.setColorFilter(inactiveColor)
        binding.tvNavPhotos.setTextColor(inactiveColor)
        binding.navPhotosLayout.setBackgroundResource(0)

        binding.ivNavAlbums.setColorFilter(inactiveColor)
        binding.tvNavAlbums.setTextColor(inactiveColor)
        binding.navAlbumsLayout.setBackgroundResource(0)

        binding.ivNavFavorites.setColorFilter(inactiveColor)
        binding.tvNavFavorites.setTextColor(inactiveColor)
        binding.navFavoritesLayout.setBackgroundResource(0)

        binding.ivNavProfile.setColorFilter(inactiveColor)
        binding.tvNavProfile.setTextColor(inactiveColor)
        binding.navProfileLayout.setBackgroundResource(0)

        val activeIconView: View = when (tab) {
            NavigationTab.PHOTOS -> {
                binding.ivNavPhotos.setColorFilter(activeColor)
                binding.tvNavPhotos.setTextColor(activeColor)
                binding.navPhotosLayout.setBackgroundResource(R.drawable.bg_bottom_nav_active_indicator)
                binding.ivNavPhotos
            }
            NavigationTab.ALBUMS -> {
                binding.ivNavAlbums.setColorFilter(activeColor)
                binding.tvNavAlbums.setTextColor(activeColor)
                binding.navAlbumsLayout.setBackgroundResource(R.drawable.bg_bottom_nav_active_indicator)
                binding.ivNavAlbums
            }
            NavigationTab.FAVORITES -> {
                binding.ivNavFavorites.setColorFilter(activeColor)
                binding.tvNavFavorites.setTextColor(activeColor)
                binding.navFavoritesLayout.setBackgroundResource(R.drawable.bg_bottom_nav_active_indicator)
                binding.ivNavFavorites
            }
            NavigationTab.PROFILE -> {
                binding.ivNavProfile.setColorFilter(activeColor)
                binding.tvNavProfile.setTextColor(activeColor)
                binding.navProfileLayout.setBackgroundResource(R.drawable.bg_bottom_nav_active_indicator)
                binding.ivNavProfile
            }
        }

        if (isTabChanged) {
            activeIconView.translationY = -10f
            SpringAnimation(activeIconView, DynamicAnimation.TRANSLATION_Y, 0f).apply {
                spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                spring.stiffness = SpringForce.STIFFNESS_LOW
                start()
            }

            binding.contentFrame.animate().cancel()
            binding.contentFrame.alpha = 0.5f
            binding.contentFrame.animate()
                .alpha(1.0f)
                .setDuration(180)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    private var uploadButtonPulseAnimator: ObjectAnimator? = null

    private fun startUploadButtonPulseAnimation() {
        if (uploadButtonPulseAnimator != null && uploadButtonPulseAnimator!!.isRunning) return
        val scaleXHolder = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.06f)
        val scaleYHolder = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.06f)
        uploadButtonPulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            binding.btnCenterUpload,
            scaleXHolder,
            scaleYHolder
        ).apply {
            duration = 1800
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private var preFetchJob: Job? = null
    private val preFetchSemaphore = Semaphore(3)

    private fun startScrollAwarePreFetch(startPos: Int) {
        preFetchJob?.cancel()
        preFetchJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val list = photoAdapter.currentList
                if (list.isEmpty() || startPos !in list.indices) return@launch

                val endPos = (startPos + 16).coerceAtMost(list.size - 1)
                val itemsToPreFetch = list.subList(startPos, endPos + 1)
                    .mapNotNull { (it as? GalleryItem.PhotoItem)?.photo }

                val imageLoader = Coil.imageLoader(this@MainActivity)

                for (photo in itemsToPreFetch) {
                    if (!isActive) break
                    preFetchSemaphore.withPermit {
                        if (!isActive) return@withPermit
                        val sanitizedUrl = FullscreenPhotoAdapter.getSanitizedUrl(photo, this@MainActivity)

                        if (sanitizedUrl.isNotEmpty()) {
                            val request = ImageRequest.Builder(this@MainActivity)
                                .data(sanitizedUrl)
                                .size(400, 400)
                                .precision(Precision.INEXACT)
                                .memoryCachePolicy(CachePolicy.DISABLED) // DISK-ONLY: 0 bytes RAM used!
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .diskCacheKey(sanitizedUrl)
                                .build()
                            imageLoader.enqueue(request)
                        }
                    }
                }
            } catch (_: Exception) {
                // Safe catch
            }
        }
    }

    private fun preWarmTopPhotos(items: List<GalleryItem>) {
        if (items.isEmpty()) return
        preFetchJob?.cancel()
        preFetchJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val photoItems = items.asSequence()
                    .filterIsInstance<GalleryItem.PhotoItem>()
                    .take(30)
                    .map { it.photo }
                    .toList()

                val imageLoader = Coil.imageLoader(this@MainActivity)

                for (photo in photoItems) {
                    if (!isActive) break
                    preFetchSemaphore.withPermit {
                        if (!isActive) return@withPermit
                        val sanitizedUrl = FullscreenPhotoAdapter.getSanitizedUrl(photo, this@MainActivity)

                        if (sanitizedUrl.isNotEmpty()) {
                            val request = ImageRequest.Builder(this@MainActivity)
                                .data(sanitizedUrl)
                                .size(400, 400)
                                .precision(Precision.INEXACT)
                                .memoryCachePolicy(CachePolicy.DISABLED) // DISK-ONLY: 0 bytes RAM overhead!
                                .diskCachePolicy(CachePolicy.ENABLED)
                                .diskCacheKey(sanitizedUrl)
                                .build()

                            imageLoader.enqueue(request)
                        }
                    }
                }
            } catch (_: Exception) {
                // Safe catch
            }
        }
    }

    private var batchPreLoadJob: Job? = null
    private val batchPreLoadSemaphore = Semaphore(4)

    @OptIn(ExperimentalCoilApi::class)
    private fun startBackgroundBatchPreLoad(photos: List<LocalPhotoEntity>) {
        if (photos.isEmpty()) return
        batchPreLoadJob?.cancel()
        batchPreLoadJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val imageLoader = Coil.imageLoader(this@MainActivity)
                val diskCache = imageLoader.diskCache ?: return@launch

                for (photo in photos) {
                    if (!isActive) break
                    batchPreLoadSemaphore.withPermit {
                        if (!isActive) return@withPermit
                        val sanitizedUrl = FullscreenPhotoAdapter.getSanitizedUrl(photo, this@MainActivity)
                        if (sanitizedUrl.isBlank()) return@withPermit

                        val snapshot = diskCache.openSnapshot(sanitizedUrl)
                        if (snapshot != null) {
                            snapshot.close()
                            return@withPermit
                        }

                        // Photo not in DiskCache yet: enqueue background Disk pre-fetch (0 RAM usage!)
                        val request = ImageRequest.Builder(this@MainActivity)
                            .data(sanitizedUrl)
                            .size(2560, 2560)
                            .precision(Precision.EXACT)
                            .bitmapConfig(Bitmap.Config.ARGB_8888)
                            .allowRgb565(false)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .memoryCachePolicy(CachePolicy.DISABLED) // 0 RAM usage!
                            .diskCacheKey(sanitizedUrl)
                            .memoryCacheKey("full_hd_$sanitizedUrl")
                            .build()

                        imageLoader.enqueue(request)
                    }
                }
            } catch (_: Exception) {
                // Safe catch
            }
        }
    }

    private fun selectTab(tab: NavigationTab) {
        val currentGalleryTab = viewModel.currentTab.value
        val isInsideTrashOrVaultOrAlbum = currentGalleryTab == GalleryTab.TRASH || 
                                          currentGalleryTab == GalleryTab.VAULT || 
                                          viewModel.selectedAlbum.value != null

        if (tab == NavigationTab.PHOTOS && !isInsideTrashOrVaultOrAlbum && currentNavTab == NavigationTab.PHOTOS) {
            if (binding.rvPhotos.isVisible) {
                val layoutManager = binding.rvPhotos.layoutManager as? GridLayoutManager
                val firstVisible = layoutManager?.findFirstVisibleItemPosition() ?: 0
                if (firstVisible > 12) {
                    binding.rvPhotos.scrollToPosition(12)
                }
                binding.rvPhotos.smoothScrollToPosition(0)
            }
            viewModel.loadPhotosForCurrentUser()
            Toast.makeText(this, "Refreshed", Toast.LENGTH_SHORT).show()
            return
        }

        if (viewModel.selectedAlbum.value != null) {
            viewModel.selectAlbum(null)
        }

        if (isInsideTrashOrVaultOrAlbum && tab == NavigationTab.PHOTOS) {
            AnimationUtils.triggerHapticVibration(this)
            binding.rvPhotos.alpha = 0f
            binding.rvPhotos.scaleX = 0.96f
            binding.rvPhotos.scaleY = 0.96f

            syncBottomNavHighlights(NavigationTab.PHOTOS)
            viewModel.setTab(GalleryTab.PHOTOS)
            updateHeaderAndEmptyState()

            binding.rvPhotos.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(220)
                .setInterpolator(DecelerateInterpolator())
                .start()
            return
        }

        syncBottomNavHighlights(tab)

        when (tab) {
            NavigationTab.PHOTOS -> {
                viewModel.setTab(GalleryTab.PHOTOS)
                updateHeaderAndEmptyState()
            }
            NavigationTab.ALBUMS -> {
                viewModel.setTab(GalleryTab.ALBUMS)
                updateHeaderAndEmptyState()
            }
            NavigationTab.FAVORITES -> {
                viewModel.setTab(GalleryTab.FAVORITES)
                updateHeaderAndEmptyState()
            }
            NavigationTab.PROFILE -> {
                PrivacyShieldHelper.markInAppNavigation()
                startActivity(Intent(this, ProfileActivity::class.java))
            }
        }
    }



    @SuppressLint("SetTextI18n")
    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.totalFilteredCount.collect { totalCount ->
                        binding.txtTotalPhotosCount.text = "$totalCount Photos"
                        updateHeaderAndEmptyState()
                    }
                }

                launch {
                    viewModel.galleryItemsList.collect { galleryItems ->
                        photoAdapter.submitList(galleryItems)
                        val totalPhotos = viewModel.totalFilteredCount.value
                        binding.txtTotalPhotosCount.text = "$totalPhotos Photos"

                        val counts = viewModel.getAlbumPhotoCounts()
                        val covers = viewModel.getAlbumCoverUrls()
                        albumAdapter.updateMetadata(counts, covers)
                        albumMiniAdapter.updateMetadata(counts, covers)
                        updateHeaderAndEmptyState()
                        preWarmTopPhotos(galleryItems)
                        val fullPhotos = viewModel.photosList.value.ifEmpty { viewModel.rawPhotosList.value }
                        if (fullPhotos.isNotEmpty()) {
                            PhotoViewerBridge.allPhotos = ArrayList(fullPhotos)
                        }
                        startBackgroundBatchPreLoad(fullPhotos)
                    }
                }

                launch {
                    viewModel.photosList.collect { photos ->
                        if (photos.isNotEmpty()) {
                            PhotoViewerBridge.allPhotos = ArrayList(photos)
                        }
                    }
                }

                launch {
                    viewModel.albumsList.collect { albums ->
                        val counts = viewModel.getAlbumPhotoCounts()
                        val covers = viewModel.getAlbumCoverUrls()
                        albumAdapter.submitList(albums) {
                            albumAdapter.updateMetadata(counts, covers)
                        }
                        albumMiniAdapter.submitList(albums) {
                            albumMiniAdapter.updateMetadata(counts, covers)
                        }
                        updateHeaderAndEmptyState()
                    }
                }

                launch {
                    viewModel.isSelectionMode.collect { isSelection ->
                        photoAdapter.updateSelectionState(
                            isSelection = isSelection,
                            selectedSet = viewModel.selectedPhotoIds.value
                        )
                        albumMiniAdapter.updateSelectionMode(isSelection)
                        albumAdapter.updateSelectionMode(isSelection)
                        updateSelectionCardVisibility(isSelection)
                        updateHeaderAndEmptyState()
                    }
                }

                launch {
                    viewModel.selectedPhotoIds.collect { selectedSet ->
                        photoAdapter.updateSelectionState(
                            isSelection = viewModel.isSelectionMode.value,
                            selectedSet = selectedSet
                        )
                        binding.txtSelectedCount.text = "${selectedSet.size} Selected"
                    }
                }
            }
        }
    }

    private var cloudPulseAnimator: ObjectAnimator? = null
    private var lastProgressPercent = -1
    private var dismissJob: Job? = null
    private var isSuccessDismissing = false

    private fun startCloudPulseAnimation(view: View) {
        if (cloudPulseAnimator != null && cloudPulseAnimator!!.isRunning) return
        cloudPulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.14f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.14f)
        ).apply {
            duration = 700
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopCloudPulseAnimation(view: View) {
        cloudPulseAnimator?.cancel()
        cloudPulseAnimator = null
        view.scaleX = 1.0f
        view.scaleY = 1.0f
    }

    private fun animateUploadCardEntrance(card: View) {
        if (card.isVisible && card.alpha == 1f && card.translationY == 0f) return
        card.visibility = View.VISIBLE
        card.translationY = -180f
        card.alpha = 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f

        card.animate()
            .translationY(0f)
            .alpha(1f)
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setDuration(420)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()
    }

    private fun animateUploadCardExit(card: View) {
        if (card.isGone) return
        dismissJob?.cancel()

        card.animate()
            .translationY(-180f)
            .alpha(0f)
            .scaleX(0.9f)
            .scaleY(0.9f)
            .setDuration(350)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                card.visibility = View.GONE
                card.translationY = 0f
                card.alpha = 1.0f
                card.scaleX = 1.0f
                card.scaleY = 1.0f
                isSuccessDismissing = false
                stopCloudPulseAnimation(binding.containerUploadIcon)
                binding.imgUploadCloudIcon.setImageResource(R.drawable.ic_cloud_upload)
                binding.imgUploadCloudIcon.setColorFilter("#A855F7".toColorInt())
            }
            .start()
    }

    private fun updateUploadProgressSmoothly(newPercent: Int) {
        val targetProgress = newPercent.coerceIn(0, 100)
        if (targetProgress == lastProgressPercent) return
        lastProgressPercent = targetProgress

        ObjectAnimator.ofInt(binding.progressBarUpload, "progress", targetProgress).apply {
            duration = 200
            interpolator = DecelerateInterpolator()
            start()
        }
    }

    @SuppressLint("SetTextI18n")
    private fun handleUploadSuccess(card: View) {
        if (isSuccessDismissing) return
        isSuccessDismissing = true
        stopCloudPulseAnimation(binding.containerUploadIcon)

        // Switch icon to success check vector drawable
        binding.imgUploadCloudIcon.setImageResource(R.drawable.ic_check)
        binding.imgUploadCloudIcon.setColorFilter("#4ADE80".toColorInt())

        // Bouncy pop animation (scale 0.5f -> 1.3f -> 1.0f)
        binding.containerUploadIcon.scaleX = 0.5f
        binding.containerUploadIcon.scaleY = 0.5f
        binding.containerUploadIcon.animate()
            .scaleX(1.3f)
            .scaleY(1.3f)
            .setDuration(200)
            .setInterpolator(OvershootInterpolator(2.0f))
            .withEndAction {
                binding.containerUploadIcon.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(150)
                    .start()
            }
            .start()

        binding.tvUploadTitle.setText(R.string.upload_complete)
        binding.tvUploadSubtitle.setText(R.string.all_photos_backed_up)
        binding.tvUploadPercent.text = "100%"
        updateUploadProgressSmoothly(100)

        dismissJob?.cancel()
        dismissJob = lifecycleScope.launch {
            delay(1800.milliseconds)
            animateUploadCardExit(card)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun observeUploadProgress() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                UploadProgressTracker.uiState.collect { state ->
                    if (state.isActive) {
                        binding.cardUploadProgress.visibility = View.VISIBLE

                        val titleText = when {
                            state.isPreparing -> "Staging Photos..."
                            state.isCompleted -> "Backup Complete"
                            state.isFailed -> "Upload Issue"
                            else -> "Uploading to Anant Cloud..."
                        }

                        val subtitleText = when {
                            state.isPreparing -> state.statusText
                            state.isCompleted -> state.statusText.ifEmpty { "All photos backed up to Anant Cloud" }
                            state.isFailed -> state.statusText
                            else -> if (state.speedText.isNotEmpty()) "${state.statusText} • ${state.speedText}" else state.statusText
                        }

                        binding.tvUploadTitle.text = titleText
                        binding.tvUploadSubtitle.text = subtitleText
                        binding.tvUploadPercent.text = "${state.progressPercent}%"

                        binding.progressBarUpload.setProgressCompat(state.progressPercent, true)

                        when {
                            state.isCompleted -> {
                                binding.imgUploadCloudIcon.setImageResource(R.drawable.ic_cloud_done)
                                binding.containerUploadIcon.setCardBackgroundColor(Color.parseColor("#2010B981"))
                                binding.imgUploadCloudIcon.setColorFilter(Color.parseColor("#10B981"))

                                binding.btnCancelBatchUpload.text = "Dismiss"
                                binding.btnCancelBatchUpload.setIconResource(R.drawable.ic_close)
                                binding.btnCancelBatchUpload.setTextColor(Color.parseColor("#10B981"))
                                binding.btnCancelBatchUpload.iconTint = ColorStateList.valueOf(Color.parseColor("#10B981"))
                                binding.btnCancelBatchUpload.strokeColor = ColorStateList.valueOf(Color.parseColor("#059669"))
                            }
                            state.isFailed -> {
                                binding.imgUploadCloudIcon.setImageResource(R.drawable.ic_warning)
                                binding.containerUploadIcon.setCardBackgroundColor(Color.parseColor("#20EF4444"))
                                binding.imgUploadCloudIcon.setColorFilter(Color.parseColor("#EF4444"))

                                binding.btnCancelBatchUpload.text = "Retry"
                                binding.btnCancelBatchUpload.setIconResource(R.drawable.ic_refresh)
                                binding.btnCancelBatchUpload.setTextColor(Color.parseColor("#F59E0B"))
                                binding.btnCancelBatchUpload.iconTint = ColorStateList.valueOf(Color.parseColor("#F59E0B"))
                                binding.btnCancelBatchUpload.strokeColor = ColorStateList.valueOf(Color.parseColor("#D97706"))
                            }
                            else -> {
                                binding.imgUploadCloudIcon.setImageResource(R.drawable.ic_cloud_upload)
                                binding.containerUploadIcon.setCardBackgroundColor(Color.parseColor("#20A855F7"))
                                binding.imgUploadCloudIcon.setColorFilter(Color.parseColor("#A855F7"))

                                binding.btnCancelBatchUpload.text = "Cancel"
                                binding.btnCancelBatchUpload.setIconResource(R.drawable.ic_close)
                                binding.btnCancelBatchUpload.setTextColor(Color.parseColor("#EF4444"))
                                binding.btnCancelBatchUpload.iconTint = ColorStateList.valueOf(Color.parseColor("#EF4444"))
                                binding.btnCancelBatchUpload.strokeColor = ColorStateList.valueOf(Color.parseColor("#7F1D1D"))
                            }
                        }
                    } else {
                        binding.cardUploadProgress.visibility = View.GONE
                    }
                }
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateHeaderAndEmptyState() {
        val currentTab = viewModel.currentTab.value
        val photos = viewModel.photosList.value
        val albums = viewModel.albumsList.value
        val selectedAlbum = viewModel.selectedAlbum.value

        if (selectedAlbum != null || currentTab == GalleryTab.TRASH || currentTab == GalleryTab.VAULT) {
            binding.imgBrandLogo.visibility = View.GONE
            binding.btnHeaderBack.visibility = View.VISIBLE
        } else {
            binding.imgBrandLogo.visibility = View.VISIBLE
            binding.btnHeaderBack.visibility = View.GONE
        }

        binding.emptyPhotosView.visibility = View.GONE
        binding.emptyFavoritesView.visibility = View.GONE
        binding.emptyAlbumsView.visibility = View.GONE
        binding.emptyVaultView.visibility = View.GONE
        binding.emptyTrashView.visibility = View.GONE

        if (viewModel.isSelectionMode.value) {
            binding.txtAllPhotosTitle.text = "Tap Album to Move Photos"
            binding.txtAllPhotosTitle.setTextColor("#2196F3".toColorInt())
        } else {
            binding.txtAllPhotosTitle.text = "All Photos"
            val typedValue = TypedValue()
            theme.resolveAttribute(com.google.android.material.R.attr.colorOnSurface, typedValue, true)
            binding.txtAllPhotosTitle.setTextColor(typedValue.data)
        }

        val totalCount = viewModel.totalFilteredCount.value
        if (currentTab != GalleryTab.TRASH) {
            binding.cardTrashHeaderBanner.visibility = View.GONE
        }

        when (currentTab) {
            GalleryTab.PHOTOS -> {
                binding.tvTitle.text = selectedAlbum?.name ?: "Anant Gallery"
                binding.tvPhotoCount.text = if (selectedAlbum != null) "$totalCount Photos" else "Infinite Cloud"
                val showAlbumsBoard = selectedAlbum == null
                binding.cardAlbumsFolderBoard.visibility = View.GONE
                binding.layoutAllPhotosHeader.visibility = if (showAlbumsBoard) View.VISIBLE else View.GONE
                binding.rvAlbumsMini.visibility = if (showAlbumsBoard) View.VISIBLE else View.GONE
                binding.btnCreateAlbum.visibility = View.GONE

                if (photos.isEmpty()) {
                    showView(binding.emptyPhotosView)
                } else {
                    showView(binding.rvPhotos)
                }
            }
            GalleryTab.FAVORITES -> {
                binding.tvTitle.text = "Favorites"
                binding.tvPhotoCount.text = "$totalCount Photos"
                binding.cardAlbumsFolderBoard.visibility = View.GONE
                binding.layoutAllPhotosHeader.visibility = View.GONE
                binding.rvAlbumsMini.visibility = View.GONE
                binding.btnCreateAlbum.visibility = View.GONE

                if (photos.isEmpty()) {
                    showView(binding.emptyFavoritesView)
                } else {
                    showView(binding.rvPhotos)
                }
            }
            GalleryTab.ALBUMS -> {
                binding.cardAlbumsFolderBoard.visibility = View.GONE
                binding.layoutAllPhotosHeader.visibility = View.GONE
                binding.rvAlbumsMini.visibility = View.GONE

                if (selectedAlbum != null) {
                    binding.tvTitle.text = selectedAlbum.name
                    binding.tvPhotoCount.text = "$totalCount Photos"
                    binding.btnCreateAlbum.visibility = View.GONE

                    if (photos.isEmpty()) {
                        showView(binding.emptyPhotosView)
                    } else {
                        showView(binding.rvPhotos)
                    }
                } else {
                    val counts = viewModel.getAlbumPhotoCounts()
                    val totalPhotosInAlbums = counts.values.sum()
                    binding.tvTitle.text = "Albums"
                    binding.tvPhotoCount.text = "${albums.size} Albums • $totalPhotosInAlbums Photos"
                    binding.btnCreateAlbum.visibility = View.GONE
                    showView(binding.rvAlbumsGrid)
                }
            }
            GalleryTab.VAULT -> {
                binding.tvTitle.text = "Private Vault"
                binding.tvPhotoCount.text = "$totalCount Locked"
                binding.cardAlbumsFolderBoard.visibility = View.GONE
                binding.layoutAllPhotosHeader.visibility = View.GONE
                binding.rvAlbumsMini.visibility = View.GONE
                binding.btnCreateAlbum.visibility = View.GONE

                if (photos.isEmpty()) {
                    showView(binding.emptyVaultView)
                } else {
                    showView(binding.rvPhotos)
                }
            }
            GalleryTab.TRASH -> {
                binding.tvTitle.text = "Trash"
                binding.tvPhotoCount.text = "$totalCount Photos"
                binding.cardAlbumsFolderBoard.visibility = View.GONE
                binding.layoutAllPhotosHeader.visibility = View.GONE
                binding.rvAlbumsMini.visibility = View.GONE
                binding.btnCreateAlbum.visibility = View.GONE

                if (photos.isEmpty()) {
                    binding.cardTrashHeaderBanner.visibility = View.GONE
                    showView(binding.emptyTrashView)
                } else {
                    binding.cardTrashHeaderBanner.visibility = View.VISIBLE
                    showView(binding.rvPhotos)
                }
            }
        }
    }

    private fun showView(targetView: View) {
        val views = listOf(
            binding.rvPhotos,
            binding.rvAlbumsGrid,
            binding.emptyPhotosView,
            binding.emptyFavoritesView,
            binding.emptyAlbumsView,
            binding.emptyVaultView,
            binding.emptyTrashView
        )
        for (v in views) {
            if (v == targetView) {
                v.visibility = View.VISIBLE
                v.alpha = 1.0f
            } else {
                v.visibility = View.GONE
                v.alpha = 1.0f
            }
        }
    }

    private fun updateSelectionCardVisibility(isSelection: Boolean) {
        if (isSelection) {
            val isTrashTab = viewModel.currentTab.value == GalleryTab.TRASH
            val isVaultTab = viewModel.currentTab.value == GalleryTab.VAULT
            val isInsideAlbum = viewModel.selectedAlbum.value != null

            if (isVaultTab) {
                // --- 1️⃣ PRIVATE VAULT DEDICATED TOOLBAR ---
                binding.btnSelectAll.visibility = View.GONE
                binding.btnAddToAlbumSelected.visibility = View.GONE
                binding.btnRemoveFromAlbumSelected.visibility = View.GONE
                binding.btnShareSelected.visibility = View.GONE
                binding.btnFavSelected.visibility = View.GONE
                binding.btnTrashSelected.visibility = View.VISIBLE
                binding.btnUnlockVaultSelected.visibility = View.GONE

                binding.btnDownloadSelected.visibility = View.VISIBLE
                binding.btnRestoreSelected.visibility = View.VISIBLE
                binding.btnDeleteForeverSelected.visibility = View.GONE

                // Styling & Tooltips for Vault Action Bar
                binding.btnDownloadSelected.clearColorFilter()
                binding.btnRestoreSelected.setImageResource(R.drawable.ic_lock_open_vault)
                binding.btnRestoreSelected.setColorFilter(Color.parseColor("#10B981")) // Green tint
                binding.btnTrashSelected.setImageResource(R.drawable.ic_trash)
                binding.btnTrashSelected.setColorFilter(Color.parseColor("#FF3B30")) // Red tint

                TooltipCompat.setTooltipText(binding.btnDownloadSelected, "Download to Gallery")
                TooltipCompat.setTooltipText(binding.btnRestoreSelected, "Restore to Main Gallery")
                TooltipCompat.setTooltipText(binding.btnTrashSelected, "Move to Trash")
                TooltipCompat.setTooltipText(binding.btnCancelSelection, "Cancel Selection")
            } else if (isTrashTab) {
                // --- 2️⃣ TRASH TAB TOOLBAR ---
                binding.btnSelectAll.visibility = View.VISIBLE
                binding.btnAddToAlbumSelected.visibility = View.GONE
                binding.btnRemoveFromAlbumSelected.visibility = View.GONE
                binding.btnShareSelected.visibility = View.GONE
                binding.btnFavSelected.visibility = View.GONE
                binding.btnTrashSelected.visibility = View.GONE
                binding.btnUnlockVaultSelected.visibility = View.GONE
                binding.btnDownloadSelected.visibility = View.GONE

                binding.btnRestoreSelected.visibility = View.VISIBLE
                binding.btnRestoreSelected.setImageResource(R.drawable.ic_back)
                binding.btnRestoreSelected.clearColorFilter()

                binding.btnDeleteForeverSelected.visibility = View.VISIBLE
                binding.btnDeleteForeverSelected.setImageResource(R.drawable.ic_close)
                binding.btnDeleteForeverSelected.setColorFilter(Color.parseColor("#FF3B30"))

                TooltipCompat.setTooltipText(binding.btnRestoreSelected, "Restore to Gallery")
                TooltipCompat.setTooltipText(binding.btnDeleteForeverSelected, "Delete Forever")
            } else {
                // --- 3️⃣ MAIN GALLERY & ALBUM TOOLBAR ---
                binding.btnSelectAll.visibility = View.VISIBLE
                binding.btnShareSelected.visibility = View.VISIBLE
                binding.btnDownloadSelected.visibility = View.VISIBLE
                binding.btnFavSelected.visibility = View.VISIBLE
                binding.btnTrashSelected.visibility = View.VISIBLE

                binding.btnRestoreSelected.visibility = View.GONE
                binding.btnDeleteForeverSelected.visibility = View.GONE
                binding.btnUnlockVaultSelected.visibility = View.GONE

                if (isInsideAlbum) {
                    binding.btnAddToAlbumSelected.visibility = View.GONE
                    binding.btnRemoveFromAlbumSelected.visibility = View.VISIBLE
                } else {
                    binding.btnAddToAlbumSelected.visibility = View.VISIBLE
                    binding.btnRemoveFromAlbumSelected.visibility = View.GONE
                }

                TooltipCompat.setTooltipText(binding.btnDownloadSelected, "Download")
                TooltipCompat.setTooltipText(binding.btnShareSelected, "Share")
                TooltipCompat.setTooltipText(binding.btnFavSelected, "Favorite")
                TooltipCompat.setTooltipText(binding.btnTrashSelected, "Move to Trash")
                TooltipCompat.setTooltipText(binding.btnAddToAlbumSelected, "Add to Album")
            }

            if (binding.headerCard.isVisible) {
                binding.headerCard.animate()
                    .alpha(0f)
                    .translationY(-40f)
                    .setDuration(250)
                    .withEndAction { binding.headerCard.visibility = View.GONE }
                    .start()
            }

            binding.selectionCard.visibility = View.VISIBLE
            binding.selectionCard.alpha = 0f
            binding.selectionCard.translationY = -40f
            binding.selectionCard.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(250)
                .start()
        } else {
            if (binding.selectionCard.isVisible) {
                binding.selectionCard.animate()
                    .alpha(0f)
                    .translationY(-40f)
                    .setDuration(250)
                    .withEndAction { binding.selectionCard.visibility = View.GONE }
                    .start()
            }

            binding.headerCard.visibility = View.VISIBLE
            binding.headerCard.alpha = 0f
            binding.headerCard.translationY = -40f
            binding.headerCard.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(250)
                .start()
        }
    }



    private fun showCreateAlbumDialog() {
        ModernDialogHelper.showInputDialog(
            context = this,
            title = "Create New Album",
            message = "Group and organize your cloud photos into a dedicated album.",
            hint = "Album Name (e.g. Trip, Family, 2026)",
            iconRes = R.drawable.ic_add,
            confirmButtonText = "Create Album"
        ) { name ->
            if (name.isNotEmpty()) {
                viewModel.createAlbum(name)
                Toast.makeText(this, "Album '$name' created!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Album name cannot be empty", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun showAlbumPickerDialogForSelectedPhotos() {
        val selectedIds = viewModel.selectedPhotoIds.value
        if (selectedIds.isEmpty()) {
            Toast.makeText(this, "Select photo(s) first", Toast.LENGTH_SHORT).show()
            return
        }

        val count = selectedIds.size
        val albums = viewModel.albumsList.value
        val counts = viewModel.getAlbumPhotoCounts()
        val covers = viewModel.getAlbumCoverUrls()

        val selectedPhotos = viewModel.photosList.value.filter { selectedIds.contains(it.id) }
        val currentAlbumId = selectedPhotos.firstOrNull { !it.albumId.isNullOrEmpty() }?.albumId
        val currentAlbum = albums.firstOrNull { it.id == currentAlbumId }

        val bottomSheetDialog = BottomSheetDialog(this)
        val bsBinding = DialogBottomSheetAlbumsBinding.inflate(layoutInflater)
        bottomSheetDialog.setContentView(bsBinding.root)

        bottomSheetDialog.window?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
            sheet.background = null
            val behavior = BottomSheetBehavior.from(sheet)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
        }

        bsBinding.txtBottomSheetTitle.text = "Tap Album to Move Photos"

        // --- 1️⃣ HIGHLIGHT THE PRIVATE VAULT CARD (UI UPDATE) ---
        val vaultCount = viewModel.rawPhotosList.value.count { it.isHidden && !it.isDeleted }
        if (count > 0) {
            bsBinding.cardPrivateVaultBS.strokeColor = Color.parseColor("#8B5CF6")
            bsBinding.cardPrivateVaultBS.strokeWidth = (2.5f * resources.displayMetrics.density).toInt()
            bsBinding.txtBSVaultSub.text = "Move $count photo(s) securely to Private Vault"
            bsBinding.badgeTapToMove.visibility = View.VISIBLE

            // Subtle pulsing animation on Vault card
            val pulseAnim = ObjectAnimator.ofPropertyValuesHolder(
                bsBinding.cardPrivateVaultBS,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.02f, 1.0f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.02f, 1.0f)
            ).apply {
                duration = 1200
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
            }
            pulseAnim.start()
        } else {
            bsBinding.cardPrivateVaultBS.strokeColor = Color.parseColor("#3B2D6B")
            bsBinding.cardPrivateVaultBS.strokeWidth = (1 * resources.displayMetrics.density).toInt()
            bsBinding.txtBSVaultSub.text = if (vaultCount == 0) "Vault is Empty" else "$vaultCount Locked"
            bsBinding.badgeTapToMove.visibility = View.GONE
        }

        // --- 2️⃣ ONE-TAP MOVE TO VAULT & 3️⃣ ANIMATION & 4️⃣ PERFORMANCE ---
        bsBinding.cardPrivateVaultBS.setOnClickListener {
            // Haptic Feedback
            AnimationUtils.triggerHapticVibration(this)

            bsBinding.cardPrivateVaultBS.isClickable = false
            bsBinding.pbVaultMoveLoading.visibility = View.VISIBLE
            bsBinding.badgeTapToMove.visibility = View.GONE

            // Lock Animation: flip & scale punch on lock icon
            val lockIcon = bsBinding.imgBSVaultIcon
            lockIcon.animate()
                .scaleX(1.4f)
                .scaleY(1.4f)
                .rotation(360f)
                .setDuration(300)
                .setInterpolator(OvershootInterpolator(2.5f))
                .withEndAction {
                    lockIcon.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(120)
                        .start()
                }
                .start()

            // Fly-to-Vault Animation
            animateFlyToVault(bsBinding.cardPrivateVaultBS) {
                // Background Isolate / Coroutine Thread execution
                lifecycleScope.launch(Dispatchers.IO) {
                    viewModel.batchMoveToVault(selectedIds)
                    withContext(Dispatchers.Main) {
                        bottomSheetDialog.dismiss()
                        updateHeaderAndEmptyState()
                        showVaultSuccessToast(count)
                    }
                }
            }
        }

        if (!currentAlbumId.isNullOrEmpty()) {
            bsBinding.cardRemoveFromAlbumBS.visibility = View.VISIBLE
            bsBinding.txtRemoveFromAlbumTitle.text = "Remove from Album"
            bsBinding.txtRemoveFromAlbumSub.text = if (currentAlbum != null) "Remove from '${currentAlbum.name}'" else "Detach photo(s) from current album"
            bsBinding.cardRemoveFromAlbumBS.setOnClickListener {
                bottomSheetDialog.dismiss()
                viewModel.removeSelectedPhotosFromAlbum {
                    Toast.makeText(this, "Removed ${selectedIds.size} photo(s) from album", Toast.LENGTH_SHORT).show()
                    updateHeaderAndEmptyState()
                }
            }
        } else {
            bsBinding.cardRemoveFromAlbumBS.visibility = View.GONE
        }

        bsBinding.cardCreateNewAlbumBS.setOnClickListener {
            bottomSheetDialog.dismiss()
            ModernDialogHelper.showInputDialog(
                context = this,
                title = "Create & Add to Album",
                message = "Group and organize your cloud photos into a dedicated album.",
                hint = "Album Name (e.g. Trip, Family, 2026)",
                iconRes = R.drawable.ic_add,
                confirmButtonText = "Create Album"
            ) { name ->
                if (name.isNotEmpty()) {
                    val db = FirebaseFirestore.getInstance()
                    val newAlbumId = db.collection("user_albums").document().id
                    viewModel.createAlbum(name)
                    viewModel.addSelectedPhotosToAlbum(newAlbumId) {
                        Toast.makeText(this, "Moved ${selectedIds.size} photo(s) to '$name'", Toast.LENGTH_SHORT).show()
                        updateHeaderAndEmptyState()
                    }
                }
            }
        }

        bsBinding.btnCloseBottomSheet.setOnClickListener {
            bottomSheetDialog.dismiss()
        }

        val bsAdapter = BottomSheetAlbumAdapter { selectedAlbum ->
            bottomSheetDialog.dismiss()
            viewModel.addSelectedPhotosToAlbum(selectedAlbum.id) {
                Toast.makeText(this, "Moved ${selectedIds.size} photo(s) to '${selectedAlbum.name}'", Toast.LENGTH_SHORT).show()
                updateHeaderAndEmptyState()
            }
        }

        bsBinding.rvBottomSheetAlbums.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = bsAdapter
            setHasFixedSize(true)
        }

        bsAdapter.submitData(albums, counts, covers, currentAlbumId)
        bottomSheetDialog.show()
    }

    private fun animateFlyToVault(targetView: View, onComplete: () -> Unit) {
        val rootLayout = window.decorView as? ViewGroup ?: run {
            onComplete()
            return
        }

        val startSize = (64 * resources.displayMetrics.density).toInt()
        val flyCard = MaterialCardView(this).apply {
            radius = (16 * resources.displayMetrics.density)
            cardElevation = (12 * resources.displayMetrics.density)
            setCardBackgroundColor(Color.parseColor("#8B5CF6"))
            strokeColor = Color.WHITE
            strokeWidth = (2 * resources.displayMetrics.density).toInt()
        }

        val lockIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_vault_lock)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.WHITE)
        }
        flyCard.addView(lockIcon, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val lp = ViewGroup.LayoutParams(startSize, startSize)
        rootLayout.addView(flyCard, lp)

        val targetLoc = IntArray(2)
        targetView.getLocationOnScreen(targetLoc)
        val targetX = targetLoc[0] + (targetView.width / 2) - (startSize / 2)
        val targetY = targetLoc[1] + (targetView.height / 2) - (startSize / 2)

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val startX = (screenWidth / 2) - (startSize / 2)
        val startY = (screenHeight / 2) - (startSize / 2)

        flyCard.x = startX.toFloat()
        flyCard.y = startY.toFloat()
        flyCard.scaleX = 1.0f
        flyCard.scaleY = 1.0f
        flyCard.alpha = 1.0f

        val animX = PropertyValuesHolder.ofFloat(View.X, startX.toFloat(), targetX.toFloat())
        val animY = PropertyValuesHolder.ofFloat(View.Y, startY.toFloat(), targetY.toFloat())
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 0.2f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 0.2f)
        val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 1.0f, 0.2f)

        val animator = ObjectAnimator.ofPropertyValuesHolder(flyCard, animX, animY, scaleX, scaleY, alpha).apply {
            duration = 350
            interpolator = AccelerateDecelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    try {
                        rootLayout.removeView(flyCard)
                    } catch (_: Exception) {}
                    onComplete()
                }
            })
        }
        animator.start()
    }

    private fun showVaultSuccessToast(count: Int) {
        Toast.makeText(this, "Moved $count photo(s) securely to Private Vault", Toast.LENGTH_SHORT).show()
    }

    private fun animateFlyFromVaultToGallery(onComplete: () -> Unit) {
        val rootLayout = window.decorView as? ViewGroup ?: run {
            onComplete()
            return
        }

        val startSize = (64 * resources.displayMetrics.density).toInt()
        val flyCard = MaterialCardView(this).apply {
            radius = (16 * resources.displayMetrics.density)
            cardElevation = (12 * resources.displayMetrics.density)
            setCardBackgroundColor(Color.parseColor("#10B981"))
            strokeColor = Color.WHITE
            strokeWidth = (2 * resources.displayMetrics.density).toInt()
        }

        val unlockIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_vault_lock)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.WHITE)
        }
        flyCard.addView(unlockIcon, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val lp = ViewGroup.LayoutParams(startSize, startSize)
        rootLayout.addView(flyCard, lp)

        val targetView = binding.ivNavPhotos
        val targetLoc = IntArray(2)
        targetView.getLocationOnScreen(targetLoc)
        val targetX = targetLoc[0] + (targetView.width / 2) - (startSize / 2)
        val targetY = targetLoc[1] + (targetView.height / 2) - (startSize / 2)

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val startX = (screenWidth / 2) - (startSize / 2)
        val startY = (screenHeight / 2) - (startSize / 2)

        flyCard.x = startX.toFloat()
        flyCard.y = startY.toFloat()

        val animX = PropertyValuesHolder.ofFloat(View.X, startX.toFloat(), targetX.toFloat())
        val animY = PropertyValuesHolder.ofFloat(View.Y, startY.toFloat(), targetY.toFloat())
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 0.2f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 0.2f)
        val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 1.0f, 0.2f)

        ObjectAnimator.ofPropertyValuesHolder(flyCard, animX, animY, scaleX, scaleY, alpha).apply {
            duration = 380
            interpolator = AccelerateDecelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    try { rootLayout.removeView(flyCard) } catch (_: Exception) {}
                    onComplete()
                }
            })
        }.start()
    }

    private fun animateFlyToTrash(onComplete: () -> Unit) {
        val rootLayout = window.decorView as? ViewGroup ?: run {
            onComplete()
            return
        }

        val startSize = (64 * resources.displayMetrics.density).toInt()
        val flyCard = MaterialCardView(this).apply {
            radius = (16 * resources.displayMetrics.density)
            cardElevation = (12 * resources.displayMetrics.density)
            setCardBackgroundColor(Color.parseColor("#EF4444"))
            strokeColor = Color.WHITE
            strokeWidth = (2 * resources.displayMetrics.density).toInt()
        }

        val trashIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_trash)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.WHITE)
        }
        flyCard.addView(trashIcon, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val lp = ViewGroup.LayoutParams(startSize, startSize)
        rootLayout.addView(flyCard, lp)

        val targetView = if (binding.cardTrashHeaderBanner.isVisible) binding.cardTrashHeaderBanner else binding.cardFloatingBottomDock
        val targetLoc = IntArray(2)
        targetView.getLocationOnScreen(targetLoc)
        val targetX = targetLoc[0] + (targetView.width / 2) - (startSize / 2)
        val targetY = targetLoc[1] + (targetView.height / 2) - (startSize / 2)

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val startX = (screenWidth / 2) - (startSize / 2)
        val startY = (screenHeight / 2) - (startSize / 2)

        flyCard.x = startX.toFloat()
        flyCard.y = startY.toFloat()

        val animX = PropertyValuesHolder.ofFloat(View.X, startX.toFloat(), targetX.toFloat())
        val animY = PropertyValuesHolder.ofFloat(View.Y, startY.toFloat(), targetY.toFloat())
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 0.2f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 0.2f)
        val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 1.0f, 0.2f)

        ObjectAnimator.ofPropertyValuesHolder(flyCard, animX, animY, scaleX, scaleY, alpha).apply {
            duration = 350
            interpolator = AccelerateDecelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    try { rootLayout.removeView(flyCard) } catch (_: Exception) {}
                    onComplete()
                }
            })
        }.start()
    }

    private fun animateRestoreFromTrash(onComplete: () -> Unit) {
        val rootLayout = window.decorView as? ViewGroup ?: run {
            onComplete()
            return
        }

        val startSize = (64 * resources.displayMetrics.density).toInt()
        val flyCard = MaterialCardView(this).apply {
            radius = (16 * resources.displayMetrics.density)
            cardElevation = (12 * resources.displayMetrics.density)
            setCardBackgroundColor(Color.parseColor("#10B981"))
            strokeColor = Color.WHITE
            strokeWidth = (2 * resources.displayMetrics.density).toInt()
        }

        val restoreIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_restore)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.WHITE)
        }
        flyCard.addView(restoreIcon, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val lp = ViewGroup.LayoutParams(startSize, startSize)
        rootLayout.addView(flyCard, lp)

        val targetView = binding.ivNavPhotos
        val targetLoc = IntArray(2)
        targetView.getLocationOnScreen(targetLoc)
        val targetX = targetLoc[0] + (targetView.width / 2) - (startSize / 2)
        val targetY = targetLoc[1] + (targetView.height / 2) - (startSize / 2)

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val startX = (screenWidth / 2) - (startSize / 2)
        val startY = (screenHeight / 2) - (startSize / 2)

        flyCard.x = targetX.toFloat()
        flyCard.y = targetY.toFloat()
        flyCard.scaleX = 0.2f
        flyCard.scaleY = 0.2f
        flyCard.alpha = 0.2f

        val animX = PropertyValuesHolder.ofFloat(View.X, targetX.toFloat(), startX.toFloat())
        val animY = PropertyValuesHolder.ofFloat(View.Y, targetY.toFloat(), startY.toFloat())
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 0.2f, 1.0f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.2f, 1.0f)
        val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 0.2f, 1.0f)

        ObjectAnimator.ofPropertyValuesHolder(flyCard, animX, animY, scaleX, scaleY, alpha).apply {
            duration = 350
            interpolator = AccelerateDecelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    try { rootLayout.removeView(flyCard) } catch (_: Exception) {}
                    onComplete()
                }
            })
        }.start()
    }

    private fun animateShrinkAndFadeOutVaultDelete(onComplete: () -> Unit) {
        val rootLayout = window.decorView as? ViewGroup ?: run {
            onComplete()
            return
        }

        val startSize = (64 * resources.displayMetrics.density).toInt()
        val flyCard = MaterialCardView(this).apply {
            radius = (16 * resources.displayMetrics.density)
            cardElevation = (14 * resources.displayMetrics.density)
            setCardBackgroundColor(Color.parseColor("#FF3B30"))
            strokeColor = Color.WHITE
            strokeWidth = (2 * resources.displayMetrics.density).toInt()
        }

        val trashIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_trash)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(Color.WHITE)
        }
        flyCard.addView(trashIcon, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val lp = ViewGroup.LayoutParams(startSize, startSize)
        rootLayout.addView(flyCard, lp)

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val startX = (screenWidth / 2) - (startSize / 2)
        val startY = (screenHeight / 2) - (startSize / 2)

        flyCard.x = startX.toFloat()
        flyCard.y = startY.toFloat()

        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 0.0f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 0.0f)
        val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 1.0f, 0.0f)

        ObjectAnimator.ofPropertyValuesHolder(flyCard, scaleX, scaleY, alpha).apply {
            duration = 320
            interpolator = AccelerateInterpolator()
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    try { rootLayout.removeView(flyCard) } catch (_: Exception) {}
                    onComplete()
                }
            })
        }.start()
    }

    private fun showAlbumOptionsDialog(album: UserAlbum) {
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Delete '${album.name}'?",
            message = "Are you sure you want to delete this album? Photos will NOT be deleted and will safely return to your main Photos screen.",
            iconRes = R.drawable.ic_trash,
            isDangerous = true,
            confirmButtonText = "Delete Album",
            cancelButtonText = "Cancel"
        ) {
            viewModel.deleteAlbum(album.id)
            Toast.makeText(this, "Album '${album.name}' deleted. Photos returned to main Photos screen.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun downloadSelectedPhotos() {
        val selectedIds = viewModel.selectedPhotoIds.value
        if (selectedIds.isEmpty()) return

        val selectedPhotos = viewModel.photosList.value.filter { selectedIds.contains(it.id) }
        if (selectedPhotos.isEmpty()) return

        val urls = selectedPhotos.map { it.imageUrl }
        AnimationUtils.triggerHapticVibration(this)

        val isVaultTab = viewModel.currentTab.value == GalleryTab.VAULT
        val count = urls.size

        binding.pbSelectionLoading.visibility = View.VISIBLE
        binding.btnDownloadSelected.isEnabled = false
        binding.btnRestoreSelected.isEnabled = false
        binding.btnDeleteForeverSelected.isEnabled = false

        if (isVaultTab) {
            Toast.makeText(this, "📥 Downloading $count vault photo(s)...", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Starting Turbo Download ($count photos)...", Toast.LENGTH_SHORT).show()
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val downloadedCount = DirectDownloader.downloadBatchPhotos(this@MainActivity, urls)
            withContext(Dispatchers.Main) {
                binding.pbSelectionLoading.visibility = View.GONE
                binding.btnDownloadSelected.isEnabled = true
                binding.btnRestoreSelected.isEnabled = true
                binding.btnDeleteForeverSelected.isEnabled = true

                if (isVaultTab) {
                    Toast.makeText(this@MainActivity, "📥 $downloadedCount photo(s) downloaded to Gallery", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Downloaded $downloadedCount photo(s) to Pictures/AnantGallery", Toast.LENGTH_SHORT).show()
                }
                viewModel.clearSelection()
            }
        }
    }

    private fun shareSelectedPhotos() {
        val selectedIds = viewModel.selectedPhotoIds.value
        if (selectedIds.isEmpty()) {
            Toast.makeText(this, "Select photo(s) first", Toast.LENGTH_SHORT).show()
            return
        }

        val selectedPhotos = viewModel.photosList.value.filter { selectedIds.contains(it.id) }
        if (selectedPhotos.isEmpty()) return

        triggerHapticFeedback()
        Toast.makeText(this, "Preparing ${selectedPhotos.size} photo(s)...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val uriList = coroutineScope {
                selectedPhotos.map { photo ->
                    async(Dispatchers.IO) {
                        getShareableUriFast(this@MainActivity, photo)
                    }
                }.awaitAll().filterNotNull()
            }

            if (isFinishing || isDestroyed) return@launch

            if (uriList.isNotEmpty()) {
                val shareIntent = if (uriList.size == 1) {
                    Intent(Intent.ACTION_SEND).apply {
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, uriList[0])
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } else {
                    Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "image/jpeg"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uriList))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                startActivity(Intent.createChooser(shareIntent, "Share ${uriList.size} Photo(s)"))
            } else {
                Toast.makeText(this@MainActivity, "Unable to prepare selected photos", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    private suspend fun getShareableUriFast(context: Context, photo: LocalPhotoEntity): Uri? = withContext(Dispatchers.IO) {
        try {
            val shareDir = File(context.cacheDir, "shared_images")
            if (!shareDir.exists()) shareDir.mkdirs()

            val targetShareFile = File(shareDir, "anant_share_${photo.id}_${System.currentTimeMillis()}.jpg")
            val imageLoader = Coil.imageLoader(context)

            // Step 1: Instant local thumbnail / local photo check
            val thumbFile = ThumbnailCacheManager.getThumbnailFile(photo.id)
            if (thumbFile != null && thumbFile.exists() && thumbFile.length() > 80000) {
                val rawBytes = thumbFile.readBytes()
                val cleanBytes = CryptoSecurityManager.decryptIfEncrypted(rawBytes)
                targetShareFile.writeBytes(cleanBytes)
                return@withContext FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetShareFile)
            }

            // Step 2: Zero-Copy from Coil Disk Cache (< 5ms)
            val fullUrl = PhotoUrlResolver.getCloudUrl(photo)
            val primaryUrl = PhotoUrlResolver.resolveUrl(context, photo)
            val rawUrl = primaryUrl.ifEmpty { fullUrl }
            val sanitizedUrl = if (rawUrl.startsWith("/api/")) "https://anant-gallery.vercel.app$rawUrl" else rawUrl
            val possibleKeys = listOf(sanitizedUrl, photo.id, fullUrl, photo.imageUrl)

            val diskCache = imageLoader.diskCache
            if (diskCache != null) {
                for (key in possibleKeys) {
                    if (key.isBlank()) continue
                    diskCache.openSnapshot(key)?.use { snap ->
                        val cachedFile = snap.data.toFile()
                        if (cachedFile.exists() && cachedFile.length() > 0) {
                            val rawBytes = cachedFile.readBytes()
                            val cleanBytes = CryptoSecurityManager.decryptIfEncrypted(rawBytes)
                            targetShareFile.writeBytes(cleanBytes)
                            return@withContext FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetShareFile)
                        }
                    }
                }
            }

            // Step 3: Fast export from Coil Memory Cache
            val memoryCache = imageLoader.memoryCache
            if (memoryCache != null) {
                for (key in possibleKeys) {
                    if (key.isBlank()) continue
                    val memoryValue = memoryCache[MemoryCache.Key(key)]
                    val bitmap = memoryValue?.bitmap
                    if (bitmap != null) {
                        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE
                        val safeBitmap = if (isHardware) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
                        FileOutputStream(targetShareFile).use { out ->
                            safeBitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
                        }
                        return@withContext FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetShareFile)
                    }
                }
            }

            // Step 4: Fallback fetch via Coil ImageRequest
            if (fullUrl.isNotEmpty()) {
                val request = ImageRequest.Builder(context)
                    .data(fullUrl)
                    .size(Size.ORIGINAL)
                    .allowHardware(false)
                    .build()
                val result = imageLoader.execute(request)
                val drawable = result.drawable
                val bitmap = (drawable as? BitmapDrawable)?.bitmap ?: drawable?.toBitmap()
                if (bitmap != null) {
                    val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE
                    val safeBitmap = if (isHardware) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
                    FileOutputStream(targetShareFile).use { out ->
                        safeBitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
                    }
                    return@withContext FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetShareFile)
                }
            }

            null
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun handleIncomingSharedIntents(intent: Intent?) {
        if (intent == null) return
        val uris = FastUploadCoordinator.extractUrisFromIntent(intent)
        if (uris.isNotEmpty()) {
            FastUploadCoordinator.processUploads(this, uris, viewContext = "GRID")
        }
    }

    private fun showFreeUpSpaceDialog() {
        triggerHapticFeedback()
        lifecycleScope.launch {
            val (reclaimableBytes, cloudPhotosCount) = calculateReclaimableSpace(this@MainActivity)
            if (reclaimableBytes <= 0L) {
                AnantPopupUI.showBanner(
                    activity = this@MainActivity,
                    message = "Your phone storage is already optimal! All $cloudPhotosCount cloud photos are safely backed up.",
                    iconRes = R.drawable.ic_folder,
                    accentColorHex = "#10B981",
                    isChatTheme = false
                )
                return@launch
            }

            val reclaimableMb = (reclaimableBytes.toFloat() / (1024f * 1024f)).coerceAtLeast(0.1f)
            val formattedMb = String.format(Locale.US, "%.1f", reclaimableMb)

            AnantPopupUI.showCardDialog(
                activity = this@MainActivity,
                title = "Free Up Phone Space",
                message = "Cloud Backup Verified: $cloudPhotosCount Photos safely stored in Infinite Cloud\n\nReclaimable Local Space: $formattedMb MB",
                iconRes = R.drawable.ic_folder,
                subtitleBadge = "Cloud Verified",
                positiveButtonText = "Free Up Space Now",
                negativeButtonText = "Cancel",
                accentColorHex = "#6D28D9",
                isChatTheme = false,
                onPositive = {
                    lifecycleScope.launch {
                        val freed = cleanReclaimableSpace(this@MainActivity)
                        val freedMb = String.format(Locale.US, "%.1f", (freed.toFloat() / (1024f * 1024f)).coerceAtLeast(0.1f))
                        AnantPopupUI.showBanner(
                            this@MainActivity,
                            "Freed $freedMb MB of phone storage! All cloud photos are safe.",
                            iconRes = R.drawable.ic_folder,
                            accentColorHex = "#10B981",
                            isChatTheme = false
                        )
                    }
                }
            )
        }
    }

    private suspend fun calculateReclaimableSpace(context: Context): Pair<Long, Int> = withContext(Dispatchers.IO) {
        var totalBytes = 0L

        val dirsToCheck = listOf(
            File(context.cacheDir, "shared_images"),
            File(context.cacheDir, "compressed_uploads"),
            File(context.cacheDir, "temp")
        )

        for (dir in dirsToCheck) {
            if (dir.exists()) {
                dir.listFiles()?.forEach { totalBytes += it.length() }
            }
        }

        context.cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.startsWith("temp_") || file.name.startsWith("compressed_") || file.name.endsWith(".tmp"))) {
                totalBytes += file.length()
            }
        }

        val totalPhotosCount = viewModel.photosList.value.size
        Pair(totalBytes, totalPhotosCount)
    }

    private suspend fun cleanReclaimableSpace(context: Context): Long = withContext(Dispatchers.IO) {
        var freedBytes = 0L

        val dirsToClean = listOf(
            File(context.cacheDir, "shared_images"),
            File(context.cacheDir, "compressed_uploads"),
            File(context.cacheDir, "temp")
        )

        for (dir in dirsToClean) {
            if (dir.exists()) {
                dir.listFiles()?.forEach { file ->
                    val len = file.length()
                    if (file.delete()) {
                        freedBytes += len
                    }
                }
            }
        }

        context.cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.startsWith("temp_") || file.name.startsWith("compressed_") || file.name.endsWith(".tmp"))) {
                val len = file.length()
                if (file.delete()) {
                    freedBytes += len
                }
            }
        }

        SmartImageCompressor.clearCompressedCache(context)
        ImageCompressionEngine.clearCompressedCache(context)

        freedBytes
    }

    private fun showLogoutConfirmationDialog() {
        val dialogBinding = DialogExitOrLogoutBinding.inflate(layoutInflater)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(dialogBinding.root)

        dialog.window?.let { window ->
            window.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            val metrics = resources.displayMetrics
            val width = (metrics.widthPixels * 0.88).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        dialogBinding.btnModalLogout.setOnClickListener {
            dialog.dismiss()
            try {
                SecureChatNotificationManager.stopListening()
                AnantNotificationHelper.clearAllBuffers()
                FirebaseAuth.getInstance().signOut()
            } catch (_: Exception) {
                // Safe catch
            }
            val intent = Intent(this, AuthActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(intent)
            finish()
        }

        dialogBinding.btnModalExitApp.setOnClickListener {
            dialog.dismiss()
            finishAffinity()
        }

        dialogBinding.btnModalCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialogBinding.cardDialogRoot.alpha = 0f
        dialogBinding.cardDialogRoot.scaleX = 0.82f
        dialogBinding.cardDialogRoot.scaleY = 0.82f
        dialogBinding.cardDialogRoot.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(300)
            .setInterpolator(OvershootInterpolator(1.25f))
            .start()

        dialog.show()
    }

    private fun authenticateForVault(onSuccess: () -> Unit) {
        if (!VaultSecurityManager.isVaultLockEnabled(this)) {
            onSuccess()
            return
        }

        VaultLockDialogHelper.showUnlockVaultDialog(
            activity = this,
            onUnlocked = onSuccess,
            onCancelled = {
                Toast.makeText(this, "Vault Locked", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun triggerHapticFeedback() {
        try {
            val vibrator = getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(50)
            }
        } catch (_: Exception) {
            // Safe catch
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        try {
            if (level >= TRIM_MEMORY_RUNNING_MODERATE) {
                Coil.imageLoader(this).memoryCache?.clear()
            }
        } catch (_: Exception) {
            // Safe catch
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        try {
            Coil.imageLoader(this).memoryCache?.clear()
        } catch (_: Exception) {
            // Safe catch
        }
    }

    companion object {
        @Suppress("unused")
        @JvmStatic
        var isAdsEnabled: Boolean = true
            private set

        const val PLAY_STORE_APP_ID = "app.vercel.anant_gallery.twa"
        @Suppress("unused")
        const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=app.vercel.anant_gallery.twa"

        fun generateAppPromoPoster(context: Context): Uri? {
            return try {
                val width = 1080
                val height = 1080
                val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)

                // a) Background: Gradient #2E1065 -> #0F172A -> #090D16 with accent circles
                val bgGradient = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    intArrayOf(
                        "#2E1065".toColorInt(),
                        "#0F172A".toColorInt(),
                        "#090D16".toColorInt()
                    ),
                    null, Shader.TileMode.CLAMP
                )
                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = bgGradient }
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

                // Accent circles
                val accentPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#4D7C4DFF".toColorInt()
                }
                canvas.drawCircle(950f, 150f, 280f, accentPaint1)

                val accentPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#3300E5FF".toColorInt()
                }
                canvas.drawCircle(120f, 960f, 320f, accentPaint2)

                // b) Top Brand Row: App Icon + "Anant Gallery" + "DK Indus Studio"
                val appIconDrawable = try {
                    AppCompatResources.getDrawable(context, R.mipmap.ic_launcher)
                        ?: context.packageManager.getApplicationIcon(context.packageName)
                } catch (_: Exception) {
                    AppCompatResources.getDrawable(context, R.mipmap.ic_launcher)
                }

                if (appIconDrawable != null) {
                    val iconBox = RectF(60f, 60f, 160f, 160f)
                    val iconBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = "#33FFFFFF".toColorInt()
                    }
                    canvas.drawRoundRect(iconBox, 28f, 28f, iconBgPaint)

                    appIconDrawable.setBounds(70, 70, 150, 150)
                    appIconDrawable.draw(canvas)
                }

                val brandTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 38f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                canvas.drawText("Anant Gallery", 180f, 122f, brandTitlePaint)

                val studioBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#34D399".toColorInt()
                    textSize = 28f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.RIGHT
                }
                canvas.drawText("DK Indus Studio", 1020f, 122f, studioBadgePaint)

                // Divider Line
                val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#33384252".toColorInt()
                    strokeWidth = 2f
                }
                canvas.drawLine(60f, 180f, 1020f, 180f, dividerPaint)

                // c) Big Hero Headline
                val line1Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 68f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("Zero storage full.", 540f, 275f, line1Paint)

                val line2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#00E5FF".toColorInt()
                    textSize = 68f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("Zero photo worries.", 540f, 355f, line2Paint)

                val sub1Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#E2E8F0".toColorInt()
                    textSize = 36f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("Get Unlimited Cloud Photo Backup", 540f, 425f, sub1Paint)

                val sub2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#00E676".toColorInt()
                    textSize = 34f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("& 100% Screenshot-Blocked Secure Chat", 540f, 480f, sub2Paint)

                // d) Center Hero Visual Glass Card
                val centerCardBox = RectF(220f, 525f, 860f, 925f)
                val glassCardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#261E293B".toColorInt()
                }
                val glassStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#4D7C4DFF".toColorInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                }
                canvas.drawRoundRect(centerCardBox, 36f, 36f, glassCardPaint)
                canvas.drawRoundRect(centerCardBox, 36f, 36f, glassStrokePaint)

                // Large Hero App Logo in Center
                val heroLogoDrawable = try {
                    AppCompatResources.getDrawable(context, R.drawable.app_logo)
                        ?: appIconDrawable
                } catch (_: Exception) {
                    appIconDrawable
                }

                if (heroLogoDrawable != null) {
                    heroLogoDrawable.setBounds(430, 560, 650, 780)
                    heroLogoDrawable.draw(canvas)
                }

                // Pill Badge 1: "FREE FOREVER • 4K HD"
                val pill1Box = RectF(260f, 810f, 530f, 870f)
                val pill1Bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#2E1B54".toColorInt()
                }
                val pill1Stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#A855F7".toColorInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                }
                canvas.drawRoundRect(pill1Box, 30f, 30f, pill1Bg)
                canvas.drawRoundRect(pill1Box, 30f, 30f, pill1Stroke)

                val pill1TextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#D8B4FE".toColorInt()
                    textSize = 24f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("FREE FOREVER • 4K HD", 395f, 848f, pill1TextPaint)

                // Pill Badge 2: "AES-256 ENCRYPTED"
                val pill2Box = RectF(550f, 810f, 820f, 870f)
                val pill2Bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#064E3B".toColorInt()
                }
                val pill2Stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#10B981".toColorInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                }
                canvas.drawRoundRect(pill2Box, 30f, 30f, pill2Bg)
                canvas.drawRoundRect(pill2Box, 30f, 30f, pill2Stroke)

                val pill2TextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#34D399".toColorInt()
                    textSize = 24f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("AES-256 ENCRYPTED", 685f, 848f, pill2TextPaint)

                // Bottom Footer Row
                val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = "#94A3B8".toColorInt()
                    textSize = 28f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("DOWNLOAD NOW ON GOOGLE PLAY", 540f, 1000f, footerPaint)

                // e) Save bitmap to File(cacheDir, "shared_images/Anant_Gallery_Invite.jpg")
                val shareDir = File(context.cacheDir, "shared_images")
                if (!shareDir.exists()) shareDir.mkdirs()

                val posterFile = File(shareDir, "Anant_Gallery_Invite.jpg")
                FileOutputStream(posterFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }

                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", posterFile)
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

        fun shareAnantGalleryApp(context: Context) {
            val viralCaption = """
            🌟 *Never run out of phone storage again!*
            Upgrade to *Anant Gallery* — India's smartest Unlimited Encrypted Cloud Photo Gallery & Secure Chat app.

            • ☁️ *Unlimited Free Cloud Storage* — Backup all your photos & documents forever
            • 🔒 *Screenshot-Blocked Secure Chat* — Send photos with *1x, 2x, or 5x View Limits*
            • ⚡ *120Hz 4K Viewer & 500MB Offline Cache* — View photos anytime, even without internet
            • 🧹 *1-Tap Free Up Phone Space* — Clean phone memory in seconds

            Download in 10 seconds on Google Play 👇
            https://play.google.com/store/apps/details?id=app.vercel.anant_gallery.twa

            100% Safe • End-to-End Encrypted 🛡️
            """.trimIndent()

            CoroutineScope(Dispatchers.IO).launch {
                val posterUri = generateAppPromoPoster(context)
                withContext(Dispatchers.Main) {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        if (posterUri != null) {
                            type = "image/jpeg"
                            putExtra(Intent.EXTRA_STREAM, posterUri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        } else {
                            type = "text/plain"
                        }
                        putExtra(Intent.EXTRA_SUBJECT, "Anant Gallery - Cloud Photos")
                        putExtra(Intent.EXTRA_TEXT, viralCaption)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share Anant Gallery via"))
                }
            }
        }

        @Suppress("unused")
        fun rateAnantGalleryApp(context: Context) {
            PlayStoreUtils.openPlayStore(context, PLAY_STORE_APP_ID)
        }
    }
}
