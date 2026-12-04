package com.anantgallery.anantgallery

import android.animation.AnimatorSet
import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.biometric.BiometricManager
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.lifecycle.lifecycleScope
import coil.load
import com.anantgallery.anantgallery.databinding.ActivityProfileBinding
import com.google.android.material.color.MaterialColors
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.razorpay.Checkout
import com.razorpay.PaymentResultListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class ProfileActivity : AppCompatActivity(), PaymentResultListener {

    private lateinit var binding: ActivityProfileBinding
    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val firestore: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }
    private lateinit var repository: PhotoRepository

    private val pickAvatarMedia =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { uploadAndSetAvatar(it) }
        }

    private val deleteMediaLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                Toast.makeText(this@ProfileActivity, "Local copies freed up successfully!", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val currentUser = auth.currentUser
        if (currentUser == null) {
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(Intent(this, AuthActivity::class.java))
            finish()
            return
        }

        enableEdgeToEdge()
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        PrivacyShieldHelper.attachPrivacyShield(this)

        repository = PhotoRepository(this)

        setupWindowInsets()
        loadUserProfile()
        setupSecurityAndPrefs()
        setupListeners()
        setupBentoTactileFeedback()
        observeStatsAndStorage()
        setupRemoteProCardListener()

        binding.rootProfileLayout.post {
            animateStaggeredCardEntry()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        PrivacyShieldHelper.onUserLeaveHint(this)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        PrivacyShieldHelper.onResume(this)
        if (isUserProMember) {
            applyVipLuxuryTheme(true)
        }
    }

    override fun onPause() {
        super.onPause()
        PrivacyShieldHelper.onPause(this)
    }

    override fun onStop() {
        super.onStop()
        stopVipAnimations()
    }

    private fun setupWindowInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootProfileLayout) { _, insets ->
            try {
                val statusBarHeight = insets.getInsets(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
                ).top
                val topParams = binding.topBarProfile.layoutParams as ViewGroup.MarginLayoutParams
                topParams.topMargin = statusBarHeight
                binding.topBarProfile.layoutParams = topParams
            } catch (_: Exception) {
                // Safe catch
            }
            insets
        }
    }

    private var userDocListener: ListenerRegistration? = null
    private var likesDocListener: ListenerRegistration? = null

    private fun loadUserProfile() {
        val user = auth.currentUser ?: return

        binding.txtDisplayNameProfile.text = user.displayName ?: "Anant User"
        binding.txtEmailBadgeProfile.text = user.email ?: "No email"

        val authPhotoUrl = user.photoUrl?.toString()
        if (!authPhotoUrl.isNullOrEmpty()) {
            val fullUrl = SecureChatActivity.sanitizeUrl(authPhotoUrl)
            binding.imgAvatarProfile.clearColorFilter()
            binding.imgAvatarProfile.load(fullUrl) {
                crossfade(true)
                placeholder(R.drawable.ic_account)
                error(R.drawable.ic_account)
            }
        } else {
            binding.imgAvatarProfile.setImageResource(R.drawable.ic_account)
            binding.imgAvatarProfile.setColorFilter(Color.parseColor("#94A3B8"))
        }

        userDocListener?.remove()
        userDocListener = firestore.collection("users").document(user.uid)
            .addSnapshotListener { doc, error ->
                if (error != null || doc == null || !doc.exists()) return@addSnapshotListener
                val firestorePhotoUrl = doc.getString("photoUrl")
                val firestoreName = doc.getString("name") ?: doc.getString("displayName")

                if (!firestoreName.isNullOrEmpty()) {
                    binding.txtDisplayNameProfile.text = firestoreName
                }

                if (!firestorePhotoUrl.isNullOrEmpty()) {
                    val fullUrl = SecureChatActivity.sanitizeUrl(firestorePhotoUrl)
                    AnantNotificationHelper.cacheUserPhotoUrl(this@ProfileActivity, fullUrl)
                    binding.imgAvatarProfile.clearColorFilter()
                    binding.imgAvatarProfile.load(fullUrl) {
                        crossfade(true)
                        placeholder(R.drawable.ic_account)
                        error(R.drawable.ic_account)
                    }
                }
            }

        // Member Since Date
        val creationTime = user.metadata?.creationTimestamp
        if (creationTime != null && creationTime > 0) {
            val dateFormat = SimpleDateFormat("MMM yyyy", Locale.getDefault())
            val dateStr = dateFormat.format(Date(creationTime))
            binding.txtMemberSince.text = "Member Since: Joined $dateStr"
        } else {
            binding.txtMemberSince.text = "Member Since: Active VIP Member"
        }

        // Real-time Profile Likes Pill Observer & Interactive Sheet Launcher
        likesDocListener?.remove()
        likesDocListener = ChatLikesAndRoomSync.observeUserLikes(user.uid, user.uid) { count, _, _ ->
            binding.txtStatLikesCount.text = "$count Like${if (count != 1) "s" else ""} ›"
        }

        binding.cardProfileLikesPill.setOnClickListener {
            triggerSwitchHaptic(it)
            binding.ivHeroHeartIcon.animate().scaleX(1.35f).scaleY(1.35f).setDuration(120)
                .setInterpolator(OvershootInterpolator(1.3f))
                .withEndAction {
                    binding.ivHeroHeartIcon.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start()
                }.start()

            val name = binding.txtDisplayNameProfile.text.toString()
            ChatLikesAndRoomSync.showLikedByDialog(this, user.uid, name)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopVipAnimations()
        userDocListener?.remove()
        likesDocListener?.remove()
        globalConfigListener?.remove()
    }

    private var globalConfigListener: ListenerRegistration? = null
    private var isUserProMember = false
    private var showProCardRemoteConfig = true

    private var avatarRingAnimator: ObjectAnimator? = null
    private var crownBadgeAnimatorSet: AnimatorSet? = null
    private var cardHeroStrokeAnimator: ValueAnimator? = null
    private var vipCardAlphaAnimator: ObjectAnimator? = null
    private var vipDaysLeftPulseAnimator: AnimatorSet? = null

    private fun setupRemoteProCardListener() {
        val user = auth.currentUser
        val uid = user?.uid

        lifecycleScope.launch {
            BillingManager.getInstance(this@ProfileActivity).isProUser.collect { isPro ->
                if (isPro) {
                    isUserProMember = true
                    updateProCardVisibility(showProCardRemoteConfig, true)
                    applyVipLuxuryTheme(true)
                }
            }
        }

        if (uid != null) {
            firestore.collection("users").document(uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener
                    val firestorePro = snapshot.getBoolean("isPro")
                        ?: snapshot.getBoolean("isProUser")
                        ?: false

                    val proPlanName = snapshot.getString("proPlanName")
                        ?: snapshot.getString("planName")
                        ?: "Anant PRO Plan"

                    val expiryMillis = snapshot.getSafeLong("proExpiresAt") ?: 0L

                    val currentMillis = System.currentTimeMillis()
                    val diffMillis = expiryMillis - currentMillis
                    val daysLeft = if (expiryMillis > 0 && diffMillis > 0) {
                        TimeUnit.MILLISECONDS.toDays(diffMillis).toInt()
                    } else 0

                    if (firestorePro && expiryMillis > 0 && diffMillis <= 0) {
                        firestore.collection("users").document(uid).update("isPro", false)
                        isUserProMember = false
                        hideVipActiveCard()
                        updateProCardVisibility(showProCardRemoteConfig, false)
                        applyVipLuxuryTheme(false)
                        Toast.makeText(this@ProfileActivity, "VIP Plan Expired - Renew Now to restore 4K Turbo Cloud", Toast.LENGTH_LONG).show()
                    } else if (firestorePro && (expiryMillis == 0L || daysLeft > 0)) {
                        isUserProMember = true
                        showVipActiveCard(
                            planName = proPlanName,
                            daysLeft = daysLeft,
                            expiryMillis = expiryMillis
                        )
                        updateProCardVisibility(showProCardRemoteConfig, true)
                        applyVipLuxuryTheme(true)
                    } else {
                        isUserProMember = false
                        hideVipActiveCard()
                        updateProCardVisibility(showProCardRemoteConfig, false)
                        applyVipLuxuryTheme(false)
                    }
                }
        }

        globalConfigListener?.remove()
        globalConfigListener = firestore.collection("app_config")
            .document("global")
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) {
                    showProCardRemoteConfig = true
                    updateProCardVisibility(showProCardRemoteConfig, isUserProMember)
                    applyVipLuxuryTheme(isUserProMember)
                    return@addSnapshotListener
                }

                showProCardRemoteConfig = snapshot.getBoolean("show_pro_card")
                    ?: snapshot.getBoolean("showProCard")
                    ?: snapshot.getBoolean("is_pro_card_visible")
                    ?: true

                updateProCardVisibility(showProCardRemoteConfig, isUserProMember)
                applyVipLuxuryTheme(isUserProMember)
            }
    }

    private fun showVipActiveCard(planName: String, daysLeft: Int, expiryMillis: Long) {
        val card = binding.cardVipActiveInfo

        binding.txtVipPlanName.text = planName.ifBlank { "Anant PRO VIP" }
        binding.txtVipDaysLeft.text = if (daysLeft > 0) "$daysLeft Days Left" else "VIP Lifetime"

        val formattedExpiryDate = if (expiryMillis > 0) {
            SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(expiryMillis))
        } else ""

        binding.txtVipValidTill.text = if (formattedExpiryDate.isNotBlank()) {
            "Valid till $formattedExpiryDate"
        } else {
            "Active VIP Subscription"
        }

        if (card.visibility != View.VISIBLE) {
            card.visibility = View.VISIBLE
            card.scaleX = 0.90f
            card.scaleY = 0.90f
            card.alpha = 0f

            card.animate()
                .alpha(1.0f)
                .setDuration(280)
                .withEndAction {
                    startVipCardShimmerGlow()
                }
                .start()

            SpringAnimation(card, DynamicAnimation.SCALE_X, 1.0f).apply {
                spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                spring.stiffness = SpringForce.STIFFNESS_LOW
                start()
            }
            SpringAnimation(card, DynamicAnimation.SCALE_Y, 1.0f).apply {
                spring.dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
                spring.stiffness = SpringForce.STIFFNESS_LOW
                start()
            }
        } else {
            startVipCardShimmerGlow()
        }
    }

    private fun hideVipActiveCard() {
        vipCardAlphaAnimator?.cancel()
        vipDaysLeftPulseAnimator?.cancel()
        binding.cardVipActiveInfo.visibility = View.GONE
    }

    private fun applyVipLuxuryTheme(isPro: Boolean) {
        if (isPro) {
            binding.vAvatarGlowingRing.visibility = View.VISIBLE
            binding.layoutVipCrownBadge.visibility = View.VISIBLE

            binding.txtCloudSecurityHealthBadge.text = "PRO VIP Cloud"
            binding.txtCloudSecurityHealthBadge.setTextColor(Color.parseColor("#FFD700"))
            binding.txtCloudSecurityHealthBadge.setBackgroundResource(R.drawable.bg_pro_golden_pill)

            startAvatarRingRotation()
            startCrownBadgePulse()
            startCardHeroStrokeAnimation()
            startVipCardShimmerGlow()
        } else {
            stopVipAnimations()
            binding.vAvatarGlowingRing.visibility = View.GONE
            binding.layoutVipCrownBadge.visibility = View.GONE

            binding.cardHeroProfile.strokeColor = MaterialColors.getColor(
                binding.cardHeroProfile,
                com.google.android.material.R.attr.colorOutlineVariant,
                Color.parseColor("#E6E0F4")
            )
            binding.cardHeroProfile.strokeWidth = dpToPx(1)

            binding.txtCloudSecurityHealthBadge.text = "Encrypted Live"
            binding.txtCloudSecurityHealthBadge.setTextColor(Color.parseColor("#10B981"))
            binding.txtCloudSecurityHealthBadge.setBackgroundResource(R.drawable.bg_pill_green)
        }
    }

    private fun startAvatarRingRotation() {
        avatarRingAnimator?.cancel()
        window.decorView.post {
            if (!isDestroyed && !isFinishing && isUserProMember) {
                avatarRingAnimator = ObjectAnimator.ofFloat(binding.vAvatarGlowingRing, "rotation", 0f, 360f).apply {
                    duration = 4000L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    start()
                }
            }
        }
    }

    private fun startCrownBadgePulse() {
        crownBadgeAnimatorSet?.cancel()
        window.decorView.post {
            if (!isDestroyed && !isFinishing && isUserProMember) {
                val badgeView = binding.layoutVipCrownBadge
                val scaleX = ObjectAnimator.ofFloat(badgeView, "scaleX", 1.0f, 1.06f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                }
                val scaleY = ObjectAnimator.ofFloat(badgeView, "scaleY", 1.0f, 1.06f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                }
                crownBadgeAnimatorSet = AnimatorSet().apply {
                    playTogether(scaleX, scaleY)
                    duration = 1800L
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
            }
        }
    }

    private fun startCardHeroStrokeAnimation() {
        cardHeroStrokeAnimator?.cancel()
        window.decorView.post {
            if (!isDestroyed && !isFinishing && isUserProMember) {
                val goldColor = Color.parseColor("#FFD700")
                val violetColor = Color.parseColor("#7C3AED")

                binding.cardHeroProfile.strokeWidth = dpToPx(2)

                cardHeroStrokeAnimator = ValueAnimator.ofObject(
                    ArgbEvaluator(),
                    goldColor,
                    violetColor,
                    goldColor
                ).apply {
                    duration = 2800L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { anim ->
                        val color = anim.animatedValue as Int
                        binding.cardHeroProfile.strokeColor = color
                    }
                    start()
                }
            }
        }
    }

    private fun startVipCardShimmerGlow() {
        vipCardAlphaAnimator?.cancel()
        vipDaysLeftPulseAnimator?.cancel()

        window.decorView.post {
            if (!isDestroyed && !isFinishing && isUserProMember && binding.cardVipActiveInfo.visibility == View.VISIBLE) {
                vipCardAlphaAnimator = ObjectAnimator.ofFloat(binding.cardVipActiveInfo, "alpha", 0.85f, 1.0f).apply {
                    duration = 2000L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }

                val tagView = binding.txtVipDaysLeft
                val scaleX = ObjectAnimator.ofFloat(tagView, "scaleX", 1.0f, 1.05f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                }
                val scaleY = ObjectAnimator.ofFloat(tagView, "scaleY", 1.0f, 1.05f).apply {
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                }
                vipDaysLeftPulseAnimator = AnimatorSet().apply {
                    playTogether(scaleX, scaleY)
                    duration = 1600L
                    interpolator = AccelerateDecelerateInterpolator()
                    start()
                }
            }
        }
    }

    private fun stopVipAnimations() {
        avatarRingAnimator?.cancel()
        avatarRingAnimator = null

        crownBadgeAnimatorSet?.cancel()
        crownBadgeAnimatorSet = null

        cardHeroStrokeAnimator?.cancel()
        cardHeroStrokeAnimator = null

        vipCardAlphaAnimator?.cancel()
        vipCardAlphaAnimator = null

        vipDaysLeftPulseAnimator?.cancel()
        vipDaysLeftPulseAnimator = null
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun updateProCardVisibility(showProCardConfig: Boolean, isUserPro: Boolean) {
        val shouldShow = showProCardConfig && !isUserPro
        val card = binding.cardAnantGalleryPro

        if (shouldShow) {
            if (card.visibility != View.VISIBLE) {
                card.visibility = View.VISIBLE
                card.alpha = 0f
                card.translationY = -20f
                card.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(300)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        } else {
            if (card.visibility == View.VISIBLE) {
                card.animate()
                    .alpha(0f)
                    .translationY(-20f)
                    .setDuration(250)
                    .setInterpolator(AccelerateInterpolator())
                    .withEndAction {
                        card.visibility = View.GONE
                        card.translationY = 0f
                        card.alpha = 1f
                    }
                    .start()
            } else {
                card.visibility = View.GONE
            }
        }
    }

    private fun setupSecurityAndPrefs() {
        val prefs = getSharedPreferences("anant_gallery_prefs", MODE_PRIVATE)

        // 0. App Lock & Private Vault Lock Switch States
        binding.switchAppLock.isChecked = AppLockManager.isAppLockEnabled(this)
        binding.switchVaultLock.isChecked = VaultSecurityManager.isVaultLockEnabled(this)

        // 1. Fingerprint Switch State
        val isFingerprintEnabled = prefs.getBoolean("pref_fingerprint_lock", false)
        binding.switchFingerprintLock.isChecked = isFingerprintEnabled

        // 2. Dark Mode State
        val currentThemeMode = ThemeManager.currentMode.value
        val isDarkModeEnabled = currentThemeMode == ThemeMode.DARK ||
                (currentThemeMode == ThemeMode.SYSTEM && (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)
        binding.switchDarkMode.isChecked = isDarkModeEnabled

        // 3. Smart Compression (Storage Saver)
        val compressionMode = ImageUtils.getSelectedCompressionMode(this)
        binding.switchStorageSaver.isChecked = (compressionMode == CompressionMode.STORAGE_SAVER)

        // 4. Wi-Fi Only Auto Camera Backup
        val isWifiOnly = CameraBackupObserver.isWifiOnlyBackup(this)
        binding.switchWifiOnly.isChecked = isWifiOnly
    }

    private fun setupListeners() {
        binding.btnBackProfile.setOnClickListener {
            triggerSwitchHaptic(it)
            finish()
        }

        binding.btnUpgradePro.setOnClickListener {
            triggerSwitchHaptic(it)
            showProPaywallBottomSheet()
        }

        binding.cardAnantGalleryPro.setOnClickListener {
            triggerSwitchHaptic(it)
            showProPaywallBottomSheet()
        }

        binding.imgAvatarProfile.setOnClickListener {
            triggerSwitchHaptic(it)
            pickAvatarMedia.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        binding.cardCameraBadge.setOnClickListener {
            triggerSwitchHaptic(it)
            pickAvatarMedia.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        binding.btnEditName.setOnClickListener {
            triggerSwitchHaptic(it)
            showEditNameDialog()
        }

        // Smart ON / OFF Toggle for Main App Lock
        binding.switchAppLock.setOnCheckedChangeListener { buttonView, isChecked ->
            triggerSwitchHaptic(buttonView)
            val currentlyEnabled = AppLockManager.isAppLockEnabled(this)
            if (isChecked == currentlyEnabled) return@setOnCheckedChangeListener

            if (isChecked) {
                val hasAppPin = !getSharedPreferences("anant_gallery_prefs", MODE_PRIVATE).getString("pref_app_pin", "").isNullOrEmpty()
                if (!hasAppPin) {
                    buttonView.isChecked = false
                    VaultLockDialogHelper.showSetAppPinDialog(
                        activity = this,
                        onSet = {
                            AppLockManager.setAppLockEnabled(this, true)
                            buttonView.isChecked = true
                        },
                        onCancelled = {
                            buttonView.isChecked = false
                        }
                    )
                } else {
                    AppLockManager.setAppLockEnabled(this, true)
                    Toast.makeText(this, "App Lock Enabled", Toast.LENGTH_SHORT).show()
                }
            } else {
                buttonView.isChecked = true
                VaultLockDialogHelper.promptSecurityGuardForAppLockDisable(
                    activity = this,
                    onVerified = {
                        AppLockManager.setAppLockEnabled(this, false)
                        buttonView.isChecked = false
                        Toast.makeText(this, "App Lock Disabled / Removed", Toast.LENGTH_SHORT).show()
                    },
                    onCancelled = {
                        buttonView.isChecked = true
                        Toast.makeText(this, "Authentication required to disable App Lock", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }

        // Smart ON / OFF Toggle for Private Vault Lock
        binding.switchVaultLock.setOnCheckedChangeListener { buttonView, isChecked ->
            triggerSwitchHaptic(buttonView)
            val currentlyEnabled = VaultSecurityManager.isVaultLockEnabled(this)
            if (isChecked == currentlyEnabled) return@setOnCheckedChangeListener

            if (isChecked) {
                if (!VaultSecurityManager.hasVaultPin(this)) {
                    buttonView.isChecked = false
                    VaultLockDialogHelper.showSetVaultPinDialog(
                        activity = this,
                        title = "Set Private Vault Security PIN",
                        subtitle = "Create a 4-digit PIN for your Vault lock",
                        onSet = {
                            VaultSecurityManager.setVaultLockEnabled(this, true)
                            buttonView.isChecked = true
                        },
                        onCancelled = {
                            buttonView.isChecked = false
                        }
                    )
                } else {
                    VaultSecurityManager.setVaultLockEnabled(this, true)
                    Toast.makeText(this, "Private Vault Lock Enabled", Toast.LENGTH_SHORT).show()
                }
            } else {
                buttonView.isChecked = true
                VaultLockDialogHelper.promptSecurityGuardForDisable(
                    activity = this,
                    onVerified = {
                        VaultSecurityManager.setVaultLockEnabled(this, false)
                        buttonView.isChecked = false
                        Toast.makeText(this, "Private Vault Lock Disabled", Toast.LENGTH_SHORT).show()
                    },
                    onCancelled = {
                        buttonView.isChecked = true
                        Toast.makeText(this, "Authentication required to disable Vault Lock", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }

        binding.switchFingerprintLock.setOnCheckedChangeListener { buttonView, isChecked ->
            triggerSwitchHaptic(buttonView)
            if (isChecked) {
                val biometricManager = BiometricManager.from(this)
                val canAuth = biometricManager.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
                if (canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
                    savePref("pref_fingerprint_lock", true)
                    Toast.makeText(this, "Biometric Lock Enabled", Toast.LENGTH_SHORT).show()
                } else {
                    binding.switchFingerprintLock.isChecked = false
                    Toast.makeText(this, "Biometric sensor not enrolled or unavailable", Toast.LENGTH_SHORT).show()
                }
            } else {
                savePref("pref_fingerprint_lock", false)
                Toast.makeText(this, "Biometric Lock Disabled", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnChangeAppPin.setOnClickListener {
            triggerSwitchHaptic(it)
            VaultLockDialogHelper.showChangeAppPinDialog(this) {
                Toast.makeText(this, "App Passcode PIN updated successfully!", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnChangeVaultPin.setOnClickListener {
            triggerSwitchHaptic(it)
            VaultLockDialogHelper.showChangeVaultPinDialog(this) {
                Toast.makeText(this, "Private Vault PIN updated with SHA-256 encryption!", Toast.LENGTH_SHORT).show()
            }
        }

        binding.switchDarkMode.setOnCheckedChangeListener { buttonView, isChecked ->
            triggerSwitchHaptic(buttonView)
            val targetTheme = if (isChecked) ThemeMode.DARK else ThemeMode.LIGHT
            ThemeManager.applyTheme(this, targetTheme)
        }

        binding.switchStorageSaver.setOnCheckedChangeListener { buttonView, isChecked ->
            triggerSwitchHaptic(buttonView)
            val mode = if (isChecked) CompressionMode.STORAGE_SAVER else CompressionMode.ORIGINAL
            ImageUtils.setSelectedCompressionMode(this, mode)
            val msg = if (isChecked) "Storage Saver Enabled (~1MB compressed photos)" else "Original Quality Enabled"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.switchWifiOnly.setOnCheckedChangeListener { buttonView, isChecked ->
            triggerSwitchHaptic(buttonView)
            CameraBackupObserver.setWifiOnlyBackup(this, isChecked)
            val msg = if (isChecked) "Camera Backup set to Wi-Fi Only" else "Camera Backup set to Wi-Fi & Mobile Data"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnShareApp.setOnClickListener {
            triggerSwitchHaptic(it)
            shareAnantGalleryApp(this)
        }

        binding.btnRateApp.setOnClickListener {
            triggerSwitchHaptic(it)
            rateAnantGalleryApp(this)
        }

        binding.btnSupportDesk.setOnClickListener {
            triggerSwitchHaptic(it)
            openSupportEmail()
        }

        binding.btnAboutApp.setOnClickListener {
            triggerSwitchHaptic(it)
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(Intent(this, AboutActivity::class.java))
        }

        binding.btnExportAllPhotos.setOnClickListener {
            triggerSwitchHaptic(it)
            val uid = auth.currentUser?.uid ?: return@setOnClickListener
            ModernDialogHelper.showConfirmDialog(
                context = this,
                title = "Download Everything (1-Tap Export)?",
                message = "All your cloud backed-up photos will be downloaded and saved directly to your phone's Gallery storage.",
                iconRes = R.drawable.ic_download,
                isDangerous = false,
                confirmButtonText = "Start 1-Tap Export",
                cancelButtonText = "Cancel"
            ) {
                Toast.makeText(this, "Exporting cloud photos to phone storage...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val count = repository.exportAllCloudPhotosToStorage(this@ProfileActivity, uid)
                    Toast.makeText(this@ProfileActivity, "Export Complete! $count photos saved to device storage", Toast.LENGTH_LONG).show()
                }
            }
        }

        binding.btnPrivacyPolicyProfile.setOnClickListener {
            triggerSwitchHaptic(it)
            openPrivacyPolicy()
        }

        binding.btnDeleteAccount.setOnClickListener {
            triggerSwitchHaptic(it)
            showDeleteAccountConfirmationDialog()
        }

        binding.btnLogoutProfile.setOnClickListener {
            triggerSwitchHaptic(it)
            showLogoutConfirmationDialog()
        }

        // Live Stats Navigation Clicks
        binding.cardStatPhotos.setOnClickListener {
            triggerSwitchHaptic(it)
            navigateToMain("PHOTOS")
        }
        binding.cardStatFavorites.setOnClickListener {
            triggerSwitchHaptic(it)
            navigateToMain("FAVORITES")
        }
        binding.cardStatTrash.setOnClickListener {
            triggerSwitchHaptic(it)
            navigateToMain("TRASH")
        }
        binding.cardStatVault.setOnClickListener {
            triggerSwitchHaptic(it)
            navigateToMain("VAULT")
        }
    }

    private fun setupBentoTactileFeedback() {
        val bentoCards = listOf(
            binding.cardStatPhotos,
            binding.cardStatFavorites,
            binding.cardStatTrash,
            binding.cardStatVault
        )
        bentoCards.forEach { applyTactilePressFeedback(it) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun applyTactilePressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).setInterpolator(OvershootInterpolator(1.2f)).start()
                }
            }
            false
        }
    }

    private fun animateCountUp(textView: TextView, targetValue: Int) {
        val currentValue = textView.text.toString().toIntOrNull() ?: 0
        if (currentValue == targetValue) {
            textView.text = targetValue.toString()
            return
        }

        val animator = ValueAnimator.ofInt(currentValue, targetValue)
        animator.duration = 600L
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { anim ->
            textView.text = anim.animatedValue.toString()
        }
        animator.start()
    }

    private fun animateProgress(progressBar: ProgressBar, targetProgress: Int) {
        val animator = ObjectAnimator.ofInt(progressBar, "progress", progressBar.progress, targetProgress)
        animator.duration = 800L
        animator.interpolator = DecelerateInterpolator()
        animator.start()
    }

    private fun animateStaggeredCardEntry() {
        val cards = listOf(
            binding.cardHeroProfile,
            binding.layoutBentoStatsGroup,
            binding.cardStorageSaved,
            binding.cardSecurity,
            binding.cardPreferences,
            binding.cardCommunitySupport,
            binding.cardAccountSupport,
            binding.cardDangerZone,
            binding.btnLogoutProfile
        )

        cards.forEachIndexed { index, card ->
            if (card.visibility == View.VISIBLE) {
                card.translationY = 50f
                card.alpha = 0f
                card.animate()
                    .translationY(0f)
                    .alpha(1.0f)
                    .setStartDelay(40L * index)
                    .setDuration(320L)
                    .setInterpolator(OvershootInterpolator(1.05f))
                    .start()
            }
        }
    }

    private fun triggerSwitchHaptic(view: View) {
        try {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } catch (_: Exception) {}
    }

    private fun navigateToMain(tab: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra("TARGET_TAB", tab)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }

    private fun observeStatsAndStorage() {
        val uid = auth.currentUser?.uid ?: return

        lifecycleScope.launch {
            repository.getPhotosFlow(uid).collect { photos ->
                val activePhotos = photos.filter { !it.isDeleted && !it.isTrashed && !it.isHidden }
                val favorites = photos.filter { it.isFavorite && !it.isDeleted && !it.isTrashed && !it.isHidden }
                val trash = photos.filter { it.isTrashed || it.isDeleted }
                val vault = photos.filter { it.isHidden && !it.isDeleted && !it.isTrashed }

                animateCountUp(binding.txtStatPhotosCount, activePhotos.size)
                animateCountUp(binding.txtStatFavoritesCount, favorites.size)
                animateCountUp(binding.txtStatTrashCount, trash.size)
                binding.txtStatVaultCount.text = if (vault.isEmpty()) "Locked" else "${vault.size} Locked"

                // Calculate Storage Saved
                var totalBytes = photos.sumOf { it.fileSize }
                if (totalBytes <= 0 && photos.isNotEmpty()) {
                    totalBytes = photos.size * 3_500_000L // 3.5 MB fallback per photo
                }

                val df = DecimalFormat("#,##0.0")
                val targetProgress: Int
                if (totalBytes >= 1_073_741_824L) {
                    val gb = totalBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
                    binding.txtStorageFreed.text = "${df.format(gb)} GB phone memory freed"
                    targetProgress = ((gb * 10).toInt()).coerceIn(10, 100)
                } else {
                    val mb = totalBytes.toDouble() / (1024.0 * 1024.0)
                    binding.txtStorageFreed.text = "${df.format(mb)} MB phone memory freed"
                    targetProgress = ((mb / 2).toInt()).coerceIn(5, 100)
                }

                animateProgress(binding.progressStorageFreed, targetProgress)

                // Smart Free Up Storage Space CTA Pill Button
                if (photos.isNotEmpty()) {
                    binding.cardFreeUpSpace.setCardBackgroundColor(Color.parseColor("#7C3AED"))
                    binding.txtFreeUpSpaceTitle.text = "Free Up Storage Space"
                    binding.txtFreeUpSpaceSub.text = "Remove local copies of backed-up photos"
                    binding.ivFreeUpSpaceIcon.setImageResource(R.drawable.ic_download)

                    binding.cardFreeUpSpace.setOnClickListener {
                        triggerSwitchHaptic(it)
                        ModernDialogHelper.showConfirmDialog(
                            context = this@ProfileActivity,
                            title = "Free Up Storage Space?",
                            message = "Local copies of backed-up photos will be removed from your device storage. All photos remain 100% safe & accessible on Anant Cloud!",
                            iconRes = R.drawable.ic_download,
                            isDangerous = false,
                            confirmButtonText = "Free Up Space Now",
                            cancelButtonText = "Cancel"
                        ) {
                            lifecycleScope.launch {
                                val result = repository.freeUpDeviceSpace(this@ProfileActivity, uid)
                                try {
                                    cacheDir.resolve("anant_image_cache").deleteRecursively()
                                } catch (_: Exception) {}

                                if (result.deletePendingIntent != null) {
                                    val request = IntentSenderRequest.Builder(result.deletePendingIntent.intentSender).build()
                                    deleteMediaLauncher.launch(request)
                                } else {
                                    val freedMb = result.freedBytes.toDouble() / (1024.0 * 1024.0)
                                    val msg = if (result.countFreed > 0) {
                                        "Successfully freed %.1f MB by removing %d local photos!".format(freedMb, result.countFreed)
                                    } else {
                                        "Freed up local cache! All backed-up photos are secure on Anant Cloud"
                                    }
                                    Toast.makeText(this@ProfileActivity, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                } else {
                    binding.cardFreeUpSpace.setCardBackgroundColor(Color.parseColor("#10B981"))
                    binding.txtFreeUpSpaceTitle.text = "All Storage Space Optimized"
                    binding.txtFreeUpSpaceSub.text = "0 local copies to remove • Cloud in sync"
                    binding.ivFreeUpSpaceIcon.setImageResource(R.drawable.ic_check)
                }
            }
        }
    }

    private fun uploadAndSetAvatar(uri: Uri) {
        val user = auth.currentUser ?: return
        val uid = user.uid

        binding.imgAvatarProfile.clearColorFilter()
        binding.imgAvatarProfile.load(uri) {
            crossfade(true)
        }

        Toast.makeText(this, "Updating profile picture...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val result = repository.uploadProfileAvatar(
                context = this@ProfileActivity,
                uri = uri,
                uid = uid
            )

            if (result.isSuccess) {
                val imageUrl = result.getOrNull()
                if (!imageUrl.isNullOrEmpty()) {
                    binding.imgAvatarProfile.clearColorFilter()
                    binding.imgAvatarProfile.load(imageUrl) {
                        crossfade(true)
                    }
                }
                Toast.makeText(this@ProfileActivity, "Profile picture updated & saved!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@ProfileActivity, "Avatar update failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showEditNameDialog() {
        val user = auth.currentUser ?: return
        ModernDialogHelper.showInputDialog(
            context = this,
            title = "Edit Display Name",
            message = "This name appears on your cloud profile and in Anant Secure Chat.",
            hint = "Enter your full name",
            prefillValue = user.displayName ?: "",
            iconRes = R.drawable.ic_edit,
            confirmButtonText = "Save Name"
        ) { newName ->
            if (newName.isNotEmpty()) {
                lifecycleScope.launch {
                    try {
                        val updates = UserProfileChangeRequest.Builder()
                            .setDisplayName(newName)
                            .build()
                        user.updateProfile(updates).await()

                        firestore.collection("users").document(user.uid)
                            .update("name", newName)

                        binding.txtDisplayNameProfile.text = newName
                        Toast.makeText(this@ProfileActivity, "Name updated to $newName", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@ProfileActivity, "Failed to update name", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun openSupportEmail() {
        try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:anantgalleryogr@gmail.com")
                putExtra(Intent.EXTRA_SUBJECT, "Anant Gallery Support & Feedback")
                putExtra(Intent.EXTRA_TEXT, "Hello Anant Gallery Support Team,\n\nI need assistance with:\n")
            }
            startActivity(Intent.createChooser(intent, "Send Email via..."))
        } catch (_: Exception) {
            Toast.makeText(this, "No email app found. Contact: anantgalleryogr@gmail.com", Toast.LENGTH_LONG).show()
        }
    }

    private fun showDeleteAccountConfirmationDialog() {
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Delete Account & Data",
            message = "This will permanently delete your Anant Gallery account and remove all backed-up photos from Firestore and Cloud storage.\n\nThis action CANNOT be undone!",
            iconRes = R.drawable.ic_warning,
            isDangerous = true,
            confirmButtonText = "Delete Permanently",
            cancelButtonText = "Cancel"
        ) {
            performAccountDeletion()
        }
    }

    private fun performAccountDeletion() {
        val user = auth.currentUser ?: return
        val uid = user.uid

        Toast.makeText(this, "Deleting account and cloud backups...", Toast.LENGTH_LONG).show()

        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val photoDocs = firestore.collection("user_photos")
                        .whereEqualTo("uid", uid)
                        .get()
                        .await()
                    for (doc in photoDocs.documents) {
                        doc.reference.delete()
                    }

                    val albumDocs = firestore.collection("user_albums")
                        .whereEqualTo("uid", uid)
                        .get()
                        .await()
                    for (doc in albumDocs.documents) {
                        doc.reference.delete()
                    }

                    val db = AppDatabase.getInstance(this@ProfileActivity)
                    db.photoDao().deleteAllForUser(uid)

                    user.delete().await()
                } catch (_: Exception) {
                    // Safe catch
                }
            }

            try {
                auth.signOut()
            } catch (_: Exception) {
                // Safe catch
            }

            Toast.makeText(this@ProfileActivity, "Account deleted successfully", Toast.LENGTH_SHORT).show()
            val intent = Intent(this@ProfileActivity, AuthActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            PrivacyShieldHelper.markInAppNavigation()
            startActivity(intent)
            finish()
        }
    }

    private fun showLogoutConfirmationDialog() {
        ModernDialogHelper.showConfirmDialog(
            context = this,
            title = "Log Out",
            message = "Are you sure you want to log out of Anant Gallery?",
            iconRes = R.drawable.ic_logout,
            isDangerous = false,
            confirmButtonText = "Log Out",
            cancelButtonText = "Cancel"
        ) {
            try {
                SecureChatNotificationManager.stopListening()
                AnantNotificationHelper.clearAllBuffers()
                auth.signOut()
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
    }

    private fun savePref(key: String, value: Boolean) {
        getSharedPreferences("anant_gallery_prefs", MODE_PRIVATE)
            .edit()
            .putBoolean(key, value)
            .apply()
    }

    private fun openPrivacyPolicy() {
        val url = "https://anant-gallery.vercel.app/privacy.html"
        try {
            PrivacyShieldHelper.markInAppNavigation()

            val primaryColor = MaterialColors.getColor(
                this,
                androidx.appcompat.R.attr.colorPrimary,
                Color.parseColor("#6750A4")
            )

            val colorParams = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(primaryColor)
                .build()

            val customTabsIntent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(colorParams)
                .setShowTitle(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .build()

            customTabsIntent.launchUrl(this, Uri.parse(url))
        } catch (_: Exception) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Privacy Policy: $url", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showProPaywallBottomSheet() {
        val bottomSheet = AnantProBottomSheetFragment.newInstance()
        bottomSheet.onPayClickedListener = { planName, amountInRupees ->
            startRazorpayPayment(planName, amountInRupees)
        }
        bottomSheet.show(supportFragmentManager, AnantProBottomSheetFragment.TAG)
    }

    private fun startRazorpayPayment(planName: String, amountInRupees: Int) {
        val userEmail = auth.currentUser?.email ?: "user@anantgallery.com"
        val checkout = Checkout()
        checkout.setKeyID("rzp_live_ANANT_GALLERY_PRO")

        try {
            val options = JSONObject().apply {
                put("name", "Anant Gallery")
                put("description", "Anant Gallery PRO - $planName")
                put("theme.color", "#4338CA")
                put("currency", "INR")
                put("amount", amountInRupees * 100)
                put("prefill.email", userEmail)
            }
            checkout.open(this, options)
        } catch (_: Exception) {
            Toast.makeText(this, "Proceeding to checkout for $planName (₹$amountInRupees)...", Toast.LENGTH_LONG).show()
        }
    }

    override fun onPaymentSuccess(p0: String?) {
        val uid = auth.currentUser?.uid ?: return
        val planName = "1 Year PRO Plan"
        val expiresAtMillis = System.currentTimeMillis() + (365L * 24L * 60L * 60L * 1000L)

        firestore.collection("users").document(uid)
            .update(
                mapOf(
                    "isPro" to true,
                    "proPlanName" to planName,
                    "proExpiresAt" to expiresAtMillis,
                    "proPaymentId" to (p0 ?: ""),
                    "proActivatedAt" to System.currentTimeMillis()
                )
            )
        Toast.makeText(this, "Payment Successful! You are now an Anant Gallery PRO VIP member.", Toast.LENGTH_LONG).show()
    }

    override fun onPaymentError(p0: Int, p1: String?) {
        Toast.makeText(this, "Payment cancelled or incomplete.", Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val PLAY_STORE_APP_ID = "app.vercel.anant_gallery.twa"
        const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=app.vercel.anant_gallery.twa"

        fun shareAnantGalleryApp(context: Context) {
            MainActivity.shareAnantGalleryApp(context)
        }

        fun rateAnantGalleryApp(context: Context) {
            PlayStoreUtils.openPlayStore(context, PLAY_STORE_APP_ID)
        }
    }
}
