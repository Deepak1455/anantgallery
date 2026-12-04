package com.anantgallery.anantgallery

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.animation.Animation
import android.view.animation.TranslateAnimation
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import com.anantgallery.anantgallery.R
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.anantgallery.anantgallery.databinding.ActivityAppLockBinding
import com.google.android.material.color.MaterialColors
import com.google.firebase.auth.FirebaseAuth

class AppLockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppLockBinding
    private val enteredPin = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setWindowAnimations(0)
        binding = ActivityAppLockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupWindowInsets()

        // Block Back button from bypassing lock screen
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Minimize app to home screen on back press
                moveTaskToBack(true)
            }
        })

        setupKeypad()
        setupBiometric()

        // 0.1 Second Auto-Biometric Fingerprint Prompt
        Handler(Looper.getMainLooper()).postDelayed({
            val prefs = getSharedPreferences("anant_gallery_prefs", MODE_PRIVATE)
            val isFingerprintEnabled = prefs.getBoolean("pref_fingerprint_lock", false)
            if (isFingerprintEnabled) {
                promptBiometric()
            }
        }, 100)
    }

    private fun setupWindowInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootViewAppLock) { v, insets ->
            val statusBarInsets = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBarInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())

            v.setPadding(
                statusBarInsets.left + 24,
                statusBarInsets.top + 16,
                statusBarInsets.right + 24,
                navBarInsets.bottom + 16
            )
            insets
        }
    }

    private fun setupKeypad() {
        val keys = listOf(
            binding.btnKey0 to "0",
            binding.btnKey1 to "1",
            binding.btnKey2 to "2",
            binding.btnKey3 to "3",
            binding.btnKey4 to "4",
            binding.btnKey5 to "5",
            binding.btnKey6 to "6",
            binding.btnKey7 to "7",
            binding.btnKey8 to "8",
            binding.btnKey9 to "9"
        )

        keys.forEach { (btn, digit) ->
            btn.setOnClickListener {
                if (enteredPin.length < 4) {
                    enteredPin.append(digit)
                    triggerLightHaptic()
                    updateDots()

                    if (enteredPin.length == 4) {
                        verifyPin()
                    }
                }
            }
        }

        binding.btnKeyDelete.setOnClickListener {
            if (enteredPin.isNotEmpty()) {
                enteredPin.deleteCharAt(enteredPin.length - 1)
                triggerLightHaptic()
                updateDots()
            }
        }

        binding.btnBiometric.setOnClickListener {
            promptBiometric()
        }

        binding.btnForgotPin.setOnClickListener {
            handleForgotAppPinFlow()
        }
    }

    private fun handleForgotAppPinFlow() {
        val biometricManager = BiometricManager.from(this)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )

        if (canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
            promptBiometric(
                title = "Fingerprint Identity Reset",
                subtitle = "Scan your fingerprint to reset App Passcode PIN",
                onSuccess = {
                    showSetNewAppPinAndUnlock()
                }
            )
        } else {
            Toast.makeText(this, "Biometric sensor unavailable or not enrolled on device", Toast.LENGTH_LONG).show()
        }
    }

    private fun showSetNewAppPinAndUnlock() {
        ModernDialogHelper.showInputDialog(
            context = this,
            title = "Set New App Passcode PIN",
            message = "Fingerprint verified! Enter new 4-digit PIN.",
            hint = "4-Digit PIN",
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
            maxLength = 4,
            iconRes = R.drawable.ic_lock,
            confirmButtonText = "Save New PIN"
        ) { newPin ->
            if (newPin.length == 4) {
                getSharedPreferences("anant_gallery_prefs", MODE_PRIVATE)
                    .edit()
                    .putString("pref_app_pin", newPin)
                    .putBoolean("pref_app_lock_enabled", true)
                    .apply()
                Toast.makeText(this, "App Passcode PIN updated successfully!", Toast.LENGTH_SHORT).show()
                unlockAppAndDismiss()
            } else {
                Toast.makeText(this, "PIN must be exactly 4 digits", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateDots() {
        val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)
        val primaryColor = MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)
        val outlineColor = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOutlineVariant)

        dots.forEachIndexed { index, dot ->
            if (index < enteredPin.length) {
                dot.backgroundTintList = ColorStateList.valueOf(primaryColor)
            } else {
                dot.backgroundTintList = ColorStateList.valueOf(outlineColor)
            }
        }
    }

    private fun verifyPin() {
        val prefs = getSharedPreferences("anant_gallery_prefs", MODE_PRIVATE)
        val savedPin = prefs.getString("pref_app_pin", "")

        val isValid = if (!savedPin.isNullOrEmpty()) {
            enteredPin.toString() == savedPin
        } else {
            true
        }

        if (isValid) {
            triggerLightHaptic()
            unlockAppAndDismiss()
        } else {
            triggerIncorrectPinShake()
        }
    }

    private fun triggerIncorrectPinShake() {
        triggerHeavyErrorVibration()

        val errorColor = Color.parseColor("#FF3B30")
        val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)
        dots.forEach { dot ->
            dot.backgroundTintList = ColorStateList.valueOf(errorColor)
        }

        val shake = TranslateAnimation(-25f, 25f, 0f, 0f).apply {
            duration = 60
            repeatCount = 5
            repeatMode = Animation.REVERSE
        }
        binding.layoutDotsContainer.startAnimation(shake)

        Handler(Looper.getMainLooper()).postDelayed({
            enteredPin.clear()
            updateDots()
        }, 500)
    }

    private fun setupBiometric() {
        val prefs = getSharedPreferences("anant_gallery_prefs", MODE_PRIVATE)
        val isFingerprintEnabled = prefs.getBoolean("pref_fingerprint_lock", false)
        val biometricManager = BiometricManager.from(this)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )

        if (isFingerprintEnabled && canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
            binding.btnBiometric.visibility = View.VISIBLE
        } else {
            binding.btnBiometric.visibility = View.INVISIBLE
        }
    }

    private fun promptBiometric(
        title: String = "Anant Gallery Unlock",
        subtitle: String = "Use your fingerprint to access your gallery",
        onSuccess: (() -> Unit)? = null
    ) {
        AnantBiometricManager.promptBiometric(
            activity = this,
            title = title,
            subtitle = subtitle,
            negativeButtonText = "Use PIN",
            onSuccess = {
                triggerLightHaptic()
                if (onSuccess != null) {
                    onSuccess.invoke()
                } else {
                    unlockAppAndDismiss()
                }
            }
        )
    }

    private fun unlockAppAndDismiss() {
        AppLockManager.isAppLocked = false
        AppLockManager.isLockScreenShowing = false
        binding.rootViewAppLock.visibility = View.GONE
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        super.onDestroy()
        AppLockManager.isLockScreenShowing = false
    }

    private fun triggerLightHaptic() {
        try {
            val vibrator = getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(40)
            }
        } catch (_: Exception) {
            // Safe catch
        }
    }

    private fun triggerHeavyErrorVibration() {
        try {
            val vibrator = getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val pattern = longArrayOf(0, 100, 50, 100)
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(250)
            }
        } catch (_: Exception) {
            // Safe catch
        }
    }
}
