package com.anantgallery.anantgallery

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.Animation
import android.view.animation.OvershootInterpolator
import android.view.animation.TranslateAnimation
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.anantgallery.anantgallery.databinding.DialogVaultLockBinding

object VaultLockDialogHelper {

    fun showUnlockVaultDialog(
        activity: AppCompatActivity,
        onUnlocked: () -> Unit,
        onCancelled: (() -> Unit)? = null
    ) {
        if (!VaultSecurityManager.hasVaultPin(activity)) {
            showSetVaultPinDialog(
                activity = activity,
                title = "Set Private Vault PIN",
                subtitle = "Create a 4-digit PIN to secure your private photos",
                onSet = {
                    onUnlocked()
                },
                onCancelled = onCancelled
            )
            return
        }

        val binding = DialogVaultLockBinding.inflate(LayoutInflater.from(activity))
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val metrics = activity.resources.displayMetrics
            val width = (metrics.widthPixels * 0.90).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        dialog.setOnCancelListener {
            onCancelled?.invoke()
        }

        binding.btnVaultLockClose.setOnClickListener {
            dialog.dismiss()
            onCancelled?.invoke()
        }

        binding.txtStepPill.visibility = View.GONE

        val enteredPin = StringBuilder()
        val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)

        fun updateDots() {
            dots.forEachIndexed { index, dot ->
                if (index < enteredPin.length) {
                    if (dot.tag != "filled_$index") {
                        dot.tag = "filled_$index"
                        dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                        animateDotPop(dot)
                    }
                } else {
                    dot.tag = "empty_$index"
                    dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E6E0F4"))
                }
            }
        }

        fun triggerIncorrectPinShake() {
            triggerHeavyErrorVibration(activity)
            val errorColor = Color.parseColor("#EF4444")
            dots.forEach { dot ->
                dot.backgroundTintList = ColorStateList.valueOf(errorColor)
            }

            val shake = TranslateAnimation(-28f, 28f, 0f, 0f).apply {
                duration = 50
                repeatCount = 5
                repeatMode = Animation.REVERSE
            }
            binding.layoutDotsContainer.startAnimation(shake)

            Handler(Looper.getMainLooper()).postDelayed({
                enteredPin.clear()
                updateDots()
            }, 500)
        }

        fun verifyAndUnlock() {
            if (VaultSecurityManager.verifyVaultPin(activity, enteredPin.toString())) {
                triggerLightHaptic(activity)
                dialog.dismiss()
                onUnlocked()
            } else {
                triggerIncorrectPinShake()
            }
        }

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
            applyKeypadBounceAndHaptic(activity, btn)
            btn.setOnClickListener {
                if (enteredPin.length < 4) {
                    enteredPin.append(digit)
                    updateDots()

                    if (enteredPin.length == 4) {
                        verifyAndUnlock()
                    }
                }
            }
        }

        applyKeypadBounceAndHaptic(activity, binding.btnKeyDelete)
        binding.btnKeyDelete.setOnClickListener {
            if (enteredPin.isNotEmpty()) {
                enteredPin.deleteCharAt(enteredPin.length - 1)
                updateDots()
            }
        }

        val prefs = activity.getSharedPreferences("anant_gallery_prefs", AppCompatActivity.MODE_PRIVATE)
        val isFingerprintEnabled = prefs.getBoolean("pref_fingerprint_lock", false)
        val biometricManager = BiometricManager.from(activity)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )

        val canUseBiometric = isFingerprintEnabled && (canAuth == BiometricManager.BIOMETRIC_SUCCESS)

        if (canUseBiometric) {
            binding.btnBiometric.visibility = View.VISIBLE
            applyKeypadBounceAndHaptic(activity, binding.btnBiometric)
            binding.btnBiometric.setOnClickListener {
                promptBiometric(activity) {
                    dialog.dismiss()
                    onUnlocked()
                }
            }
            Handler(Looper.getMainLooper()).postDelayed({
                if (dialog.isShowing) {
                    promptBiometric(activity) {
                        dialog.dismiss()
                        onUnlocked()
                    }
                }
            }, 150)
        } else {
            binding.btnBiometric.visibility = View.INVISIBLE
        }

        binding.btnForgotPin.text = "Forgot current PIN? Reset"
        binding.btnForgotPin.setOnClickListener {
            dialog.dismiss()
            handleForgotPinFlow(activity) {
                onUnlocked()
            }
        }

        animateDialogEntrance(binding.cardVaultLockRoot)
        dialog.show()
    }

    private fun handleForgotPinFlow(
        activity: AppCompatActivity,
        onUnlocked: () -> Unit
    ) {
        val biometricManager = BiometricManager.from(activity)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )

        if (canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
            promptBiometric(
                activity = activity,
                title = "Fingerprint Identity Reset",
                subtitle = "Scan your fingerprint to reset Private Vault PIN"
            ) {
                VaultSecurityManager.clearVaultPin(activity)
                Toast.makeText(activity, "Fingerprint Verified! Set your new 4-digit Vault PIN", Toast.LENGTH_SHORT).show()
                showSetVaultPinDialog(
                    activity = activity,
                    title = "Set New Vault PIN",
                    subtitle = "All 22+ private photos remain 100% safe & intact!",
                    onSet = {
                        onUnlocked()
                    }
                )
            }
        } else {
            Toast.makeText(activity, "Biometric sensor unavailable or not enrolled on device", Toast.LENGTH_LONG).show()
        }
    }

    fun showSetVaultPinDialog(
        activity: AppCompatActivity,
        title: String = "Set Private Vault PIN",
        subtitle: String = "Enter 4 digits to secure your private photos",
        onSet: () -> Unit,
        onCancelled: (() -> Unit)? = null
    ) {
        var firstEnteredPin: String? = null

        fun promptStep(isConfirmation: Boolean) {
            val stepTitle = if (isConfirmation) "Confirm New Vault PIN" else title
            val stepSubtitle = if (isConfirmation) "Re-enter the 4 digits to confirm" else subtitle
            val stepPill = if (isConfirmation) "Step 2 of 2" else "Step 1 of 2"

            val binding = DialogVaultLockBinding.inflate(LayoutInflater.from(activity))
            val dialog = Dialog(activity)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(binding.root)

            dialog.window?.let { window ->
                window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                val metrics = activity.resources.displayMetrics
                val width = (metrics.widthPixels * 0.90).toInt()
                window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            binding.txtStepPill.visibility = View.VISIBLE
            binding.txtStepPill.text = stepPill
            binding.txtVaultTitle.text = stepTitle
            binding.txtVaultSubtitle.text = stepSubtitle
            binding.btnBiometric.visibility = View.INVISIBLE
            binding.btnForgotPin.visibility = View.GONE

            binding.btnVaultLockClose.setOnClickListener {
                dialog.dismiss()
                onCancelled?.invoke()
            }

            val enteredPin = StringBuilder()
            val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)

            fun updateDots() {
                dots.forEachIndexed { index, dot ->
                    if (index < enteredPin.length) {
                        if (dot.tag != "filled_$index") {
                            dot.tag = "filled_$index"
                            dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                            animateDotPop(dot)
                        }
                    } else {
                        dot.tag = "empty_$index"
                        dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E6E0F4"))
                    }
                }
            }

            fun processStepCompletion() {
                val pin = enteredPin.toString()
                if (!isConfirmation) {
                    firstEnteredPin = pin
                    dialog.dismiss()
                    promptStep(isConfirmation = true)
                } else {
                    if (pin == firstEnteredPin) {
                        triggerLightHaptic(activity)
                        VaultSecurityManager.saveVaultPin(activity, pin)
                        dialog.dismiss()
                        Toast.makeText(activity, "Private Vault PIN Set Successfully!", Toast.LENGTH_SHORT).show()
                        onSet()
                    } else {
                        triggerHeavyErrorVibration(activity)
                        val errorColor = Color.parseColor("#EF4444")
                        dots.forEach { dot ->
                            dot.backgroundTintList = ColorStateList.valueOf(errorColor)
                        }
                        val shake = TranslateAnimation(-28f, 28f, 0f, 0f).apply {
                            duration = 50
                            repeatCount = 5
                            repeatMode = Animation.REVERSE
                        }
                        binding.layoutDotsContainer.startAnimation(shake)
                        Toast.makeText(activity, "PINs did not match. Please try again.", Toast.LENGTH_SHORT).show()

                        Handler(Looper.getMainLooper()).postDelayed({
                            dialog.dismiss()
                            firstEnteredPin = null
                            promptStep(isConfirmation = false)
                        }, 600)
                    }
                }
            }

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
                applyKeypadBounceAndHaptic(activity, btn)
                btn.setOnClickListener {
                    if (enteredPin.length < 4) {
                        enteredPin.append(digit)
                        updateDots()

                        if (enteredPin.length == 4) {
                            processStepCompletion()
                        }
                    }
                }
            }

            applyKeypadBounceAndHaptic(activity, binding.btnKeyDelete)
            binding.btnKeyDelete.setOnClickListener {
                if (enteredPin.isNotEmpty()) {
                    enteredPin.deleteCharAt(enteredPin.length - 1)
                    updateDots()
                }
            }

            animateDialogEntrance(binding.cardVaultLockRoot)
            dialog.show()
        }

        promptStep(isConfirmation = false)
    }

    fun showChangeVaultPinDialog(
        activity: AppCompatActivity,
        onSuccess: () -> Unit
    ) {
        fun verifyCurrentPinStep() {
            if (!VaultSecurityManager.hasVaultPin(activity)) {
                showSetVaultPinDialog(activity, onSet = onSuccess)
                return
            }

            val binding = DialogVaultLockBinding.inflate(LayoutInflater.from(activity))
            val dialog = Dialog(activity)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(binding.root)

            dialog.window?.let { window ->
                window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                val metrics = activity.resources.displayMetrics
                val width = (metrics.widthPixels * 0.90).toInt()
                window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            binding.txtStepPill.visibility = View.VISIBLE
            binding.txtStepPill.text = "Step 1 of 3"
            binding.txtVaultTitle.text = "Current Vault PIN"
            binding.txtVaultSubtitle.text = "Enter current Vault PIN or use Fingerprint"
            binding.btnForgotPin.text = "Forgot current PIN? Reset"

            binding.btnVaultLockClose.setOnClickListener { dialog.dismiss() }

            val enteredPin = StringBuilder()
            val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)

            fun updateDots() {
                dots.forEachIndexed { index, dot ->
                    if (index < enteredPin.length) {
                        if (dot.tag != "filled_$index") {
                            dot.tag = "filled_$index"
                            dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                            animateDotPop(dot)
                        }
                    } else {
                        dot.tag = "empty_$index"
                        dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E6E0F4"))
                    }
                }
            }

            fun verifyAndProceed() {
                if (VaultSecurityManager.verifyVaultPin(activity, enteredPin.toString())) {
                    triggerLightHaptic(activity)
                    dialog.dismiss()
                    showSetVaultPinDialog(
                        activity = activity,
                        title = "New Vault PIN",
                        subtitle = "Enter new 4-digit Vault PIN",
                        onSet = onSuccess
                    )
                } else {
                    triggerHeavyErrorVibration(activity)
                    val errorColor = Color.parseColor("#EF4444")
                    dots.forEach { dot -> dot.backgroundTintList = ColorStateList.valueOf(errorColor) }
                    val shake = TranslateAnimation(-28f, 28f, 0f, 0f).apply {
                        duration = 50
                        repeatCount = 5
                        repeatMode = Animation.REVERSE
                    }
                    binding.layoutDotsContainer.startAnimation(shake)
                    Handler(Looper.getMainLooper()).postDelayed({
                        enteredPin.clear()
                        updateDots()
                    }, 500)
                }
            }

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
                applyKeypadBounceAndHaptic(activity, btn)
                btn.setOnClickListener {
                    if (enteredPin.length < 4) {
                        enteredPin.append(digit)
                        updateDots()
                        if (enteredPin.length == 4) verifyAndProceed()
                    }
                }
            }

            applyKeypadBounceAndHaptic(activity, binding.btnKeyDelete)
            binding.btnKeyDelete.setOnClickListener {
                if (enteredPin.isNotEmpty()) {
                    enteredPin.deleteCharAt(enteredPin.length - 1)
                    updateDots()
                }
            }

            val prefs = activity.getSharedPreferences("anant_gallery_prefs", AppCompatActivity.MODE_PRIVATE)
            val isFingerprintEnabled = prefs.getBoolean("pref_fingerprint_lock", false)
            val biometricManager = BiometricManager.from(activity)
            val canAuth = biometricManager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )

            if (isFingerprintEnabled && canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
                binding.btnBiometric.visibility = View.VISIBLE
                applyKeypadBounceAndHaptic(activity, binding.btnBiometric)
                binding.btnBiometric.setOnClickListener {
                    promptBiometric(activity) {
                        dialog.dismiss()
                        showSetVaultPinDialog(
                            activity = activity,
                            title = "New Vault PIN",
                            subtitle = "Enter new 4-digit Vault PIN",
                            onSet = onSuccess
                        )
                    }
                }
            } else {
                binding.btnBiometric.visibility = View.INVISIBLE
            }

            binding.btnForgotPin.setOnClickListener {
                dialog.dismiss()
                handleForgotPinFlow(activity) {
                    showSetVaultPinDialog(
                        activity = activity,
                        title = "New Vault PIN",
                        subtitle = "Enter new 4-digit Vault PIN",
                        onSet = onSuccess
                    )
                }
            }

            animateDialogEntrance(binding.cardVaultLockRoot)
            dialog.show()
        }

        verifyCurrentPinStep()
    }

    fun showChangeAppPinDialog(
        activity: AppCompatActivity,
        onSuccess: () -> Unit
    ) {
        val prefs = activity.getSharedPreferences("anant_gallery_prefs", AppCompatActivity.MODE_PRIVATE)
        val savedPin = prefs.getString("pref_app_pin", "")

        fun verifyCurrentAppPinStep() {
            if (savedPin.isNullOrEmpty()) {
                showSetAppPinDialog(activity, onSuccess)
                return
            }

            val binding = DialogVaultLockBinding.inflate(LayoutInflater.from(activity))
            val dialog = Dialog(activity)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(binding.root)

            dialog.window?.let { window ->
                window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                val metrics = activity.resources.displayMetrics
                val width = (metrics.widthPixels * 0.90).toInt()
                window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            binding.txtVaultBadgeTitle.text = "App Passcode Protection"
            binding.txtStepPill.visibility = View.VISIBLE
            binding.txtStepPill.text = "Step 1 of 3"
            binding.txtVaultTitle.text = "Current App PIN"
            binding.txtVaultSubtitle.text = "Enter current App PIN or use Fingerprint"
            binding.btnForgotPin.text = "Forgot current PIN? Reset"

            binding.btnVaultLockClose.setOnClickListener { dialog.dismiss() }

            val enteredPin = StringBuilder()
            val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)

            fun updateDots() {
                dots.forEachIndexed { index, dot ->
                    if (index < enteredPin.length) {
                        if (dot.tag != "filled_$index") {
                            dot.tag = "filled_$index"
                            dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                            animateDotPop(dot)
                        }
                    } else {
                        dot.tag = "empty_$index"
                        dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E6E0F4"))
                    }
                }
            }

            fun verifyAndProceed() {
                val currentSaved = prefs.getString("pref_app_pin", "")
                if (enteredPin.toString() == currentSaved) {
                    triggerLightHaptic(activity)
                    dialog.dismiss()
                    showSetAppPinDialog(activity, onSuccess)
                } else {
                    triggerHeavyErrorVibration(activity)
                    val errorColor = Color.parseColor("#EF4444")
                    dots.forEach { dot -> dot.backgroundTintList = ColorStateList.valueOf(errorColor) }
                    val shake = TranslateAnimation(-28f, 28f, 0f, 0f).apply {
                        duration = 50
                        repeatCount = 5
                        repeatMode = Animation.REVERSE
                    }
                    binding.layoutDotsContainer.startAnimation(shake)
                    Handler(Looper.getMainLooper()).postDelayed({
                        enteredPin.clear()
                        updateDots()
                    }, 500)
                }
            }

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
                applyKeypadBounceAndHaptic(activity, btn)
                btn.setOnClickListener {
                    if (enteredPin.length < 4) {
                        enteredPin.append(digit)
                        updateDots()
                        if (enteredPin.length == 4) verifyAndProceed()
                    }
                }
            }

            applyKeypadBounceAndHaptic(activity, binding.btnKeyDelete)
            binding.btnKeyDelete.setOnClickListener {
                if (enteredPin.isNotEmpty()) {
                    enteredPin.deleteCharAt(enteredPin.length - 1)
                    updateDots()
                }
            }

            val isFingerprintEnabled = prefs.getBoolean("pref_fingerprint_lock", false)
            val biometricManager = BiometricManager.from(activity)
            val canAuth = biometricManager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )

            if (isFingerprintEnabled && canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
                binding.btnBiometric.visibility = View.VISIBLE
                applyKeypadBounceAndHaptic(activity, binding.btnBiometric)
                binding.btnBiometric.setOnClickListener {
                    promptBiometric(activity, title = "App Passcode Unlock") {
                        dialog.dismiss()
                        showSetAppPinDialog(activity, onSuccess)
                    }
                }
            } else {
                binding.btnBiometric.visibility = View.INVISIBLE
            }

            binding.btnForgotPin.setOnClickListener {
                dialog.dismiss()
                handleForgotAppPinFlowHelper(activity) {
                    showSetAppPinDialog(activity, onSuccess)
                }
            }

            animateDialogEntrance(binding.cardVaultLockRoot)
            dialog.show()
        }

        verifyCurrentAppPinStep()
    }

    fun showSetAppPinDialog(
        activity: AppCompatActivity,
        onSet: () -> Unit,
        onCancelled: (() -> Unit)? = null
    ) {
        var firstEnteredPin: String? = null

        fun promptStep(isConfirmation: Boolean) {
            val stepTitle = if (isConfirmation) "Confirm New App PIN" else "New App PIN"
            val stepSubtitle = if (isConfirmation) "Re-enter the 4 digits to confirm" else "Enter new 4-digit App Passcode PIN"
            val stepPill = if (isConfirmation) "Step 3 of 3" else "Step 2 of 3"

            val binding = DialogVaultLockBinding.inflate(LayoutInflater.from(activity))
            val dialog = Dialog(activity)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(binding.root)

            dialog.window?.let { window ->
                window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                val metrics = activity.resources.displayMetrics
                val width = (metrics.widthPixels * 0.90).toInt()
                window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

            binding.txtVaultBadgeTitle.text = "App Passcode Protection"
            binding.txtStepPill.visibility = View.VISIBLE
            binding.txtStepPill.text = stepPill
            binding.txtVaultTitle.text = stepTitle
            binding.txtVaultSubtitle.text = stepSubtitle
            binding.btnBiometric.visibility = View.INVISIBLE
            binding.btnForgotPin.visibility = View.GONE

            binding.btnVaultLockClose.setOnClickListener {
                dialog.dismiss()
                onCancelled?.invoke()
            }

            val enteredPin = StringBuilder()
            val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)

            fun updateDots() {
                dots.forEachIndexed { index, dot ->
                    if (index < enteredPin.length) {
                        if (dot.tag != "filled_$index") {
                            dot.tag = "filled_$index"
                            dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                            animateDotPop(dot)
                        }
                    } else {
                        dot.tag = "empty_$index"
                        dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E6E0F4"))
                    }
                }
            }

            fun processStepCompletion() {
                val pin = enteredPin.toString()
                if (!isConfirmation) {
                    firstEnteredPin = pin
                    dialog.dismiss()
                    promptStep(isConfirmation = true)
                } else {
                    if (pin == firstEnteredPin) {
                        triggerLightHaptic(activity)
                        activity.getSharedPreferences("anant_gallery_prefs", AppCompatActivity.MODE_PRIVATE)
                            .edit()
                            .putString("pref_app_pin", pin)
                            .putBoolean("pref_app_lock_enabled", true)
                            .apply()
                        AppLockManager.isAppLocked = false
                        dialog.dismiss()
                        Toast.makeText(activity, "App Passcode PIN updated successfully!", Toast.LENGTH_SHORT).show()
                        onSet()
                    } else {
                        triggerHeavyErrorVibration(activity)
                        val errorColor = Color.parseColor("#EF4444")
                        dots.forEach { dot -> dot.backgroundTintList = ColorStateList.valueOf(errorColor) }
                        val shake = TranslateAnimation(-28f, 28f, 0f, 0f).apply {
                            duration = 50
                            repeatCount = 5
                            repeatMode = Animation.REVERSE
                        }
                        binding.layoutDotsContainer.startAnimation(shake)
                        Toast.makeText(activity, "PINs did not match. Please try again.", Toast.LENGTH_SHORT).show()

                        Handler(Looper.getMainLooper()).postDelayed({
                            dialog.dismiss()
                            firstEnteredPin = null
                            promptStep(isConfirmation = false)
                        }, 600)
                    }
                }
            }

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
                applyKeypadBounceAndHaptic(activity, btn)
                btn.setOnClickListener {
                    if (enteredPin.length < 4) {
                        enteredPin.append(digit)
                        updateDots()
                        if (enteredPin.length == 4) processStepCompletion()
                    }
                }
            }

            applyKeypadBounceAndHaptic(activity, binding.btnKeyDelete)
            binding.btnKeyDelete.setOnClickListener {
                if (enteredPin.isNotEmpty()) {
                    enteredPin.deleteCharAt(enteredPin.length - 1)
                    updateDots()
                }
            }

            animateDialogEntrance(binding.cardVaultLockRoot)
            dialog.show()
        }

        promptStep(isConfirmation = false)
    }

    private fun handleForgotAppPinFlowHelper(
        activity: AppCompatActivity,
        onVerified: () -> Unit
    ) {
        val biometricManager = BiometricManager.from(activity)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )

        if (canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
            promptBiometric(
                activity = activity,
                title = "Fingerprint Identity Reset",
                subtitle = "Scan your fingerprint to reset App Passcode PIN"
            ) {
                Toast.makeText(activity, "Fingerprint Verified! Set your new App Passcode PIN", Toast.LENGTH_SHORT).show()
                onVerified()
            }
        } else {
            Toast.makeText(activity, "Biometric sensor unavailable or not enrolled on device", Toast.LENGTH_LONG).show()
        }
    }

    fun promptSecurityGuardForAppLockDisable(
        activity: AppCompatActivity,
        onVerified: () -> Unit,
        onCancelled: () -> Unit
    ) {
        val prefs = activity.getSharedPreferences("anant_gallery_prefs", AppCompatActivity.MODE_PRIVATE)
        val savedPin = prefs.getString("pref_app_pin", "")

        if (savedPin.isNullOrEmpty()) {
            onVerified()
            return
        }

        val binding = DialogVaultLockBinding.inflate(LayoutInflater.from(activity))
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val metrics = activity.resources.displayMetrics
            val width = (metrics.widthPixels * 0.90).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        binding.txtVaultBadgeTitle.text = "App Lock Security Guard"
        binding.txtStepPill.visibility = View.GONE
        binding.txtVaultTitle.text = "Security Guard Verification"
        binding.txtVaultSubtitle.text = "Enter current App PIN or Fingerprint to turn OFF App Lock"
        binding.btnForgotPin.text = "Forgot current PIN? Reset"

        dialog.setOnCancelListener { onCancelled() }
        binding.btnVaultLockClose.setOnClickListener {
            dialog.dismiss()
            onCancelled()
        }

        val enteredPin = StringBuilder()
        val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)

        fun updateDots() {
            dots.forEachIndexed { index, dot ->
                if (index < enteredPin.length) {
                    if (dot.tag != "filled_$index") {
                        dot.tag = "filled_$index"
                        dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                        animateDotPop(dot)
                    }
                } else {
                    dot.tag = "empty_$index"
                    dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E6E0F4"))
                }
            }
        }

        fun verifyAndProceed() {
            val currentSaved = prefs.getString("pref_app_pin", "")
            if (enteredPin.toString() == currentSaved) {
                triggerLightHaptic(activity)
                dialog.dismiss()
                onVerified()
            } else {
                triggerHeavyErrorVibration(activity)
                val errorColor = Color.parseColor("#EF4444")
                dots.forEach { dot -> dot.backgroundTintList = ColorStateList.valueOf(errorColor) }
                val shake = TranslateAnimation(-28f, 28f, 0f, 0f).apply {
                    duration = 50
                    repeatCount = 5
                    repeatMode = Animation.REVERSE
                }
                binding.layoutDotsContainer.startAnimation(shake)
                Handler(Looper.getMainLooper()).postDelayed({
                    enteredPin.clear()
                    updateDots()
                }, 500)
            }
        }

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
            applyKeypadBounceAndHaptic(activity, btn)
            btn.setOnClickListener {
                if (enteredPin.length < 4) {
                    enteredPin.append(digit)
                    updateDots()
                    if (enteredPin.length == 4) verifyAndProceed()
                }
            }
        }

        applyKeypadBounceAndHaptic(activity, binding.btnKeyDelete)
        binding.btnKeyDelete.setOnClickListener {
            if (enteredPin.isNotEmpty()) {
                enteredPin.deleteCharAt(enteredPin.length - 1)
                updateDots()
            }
        }

        val isFingerprintEnabled = prefs.getBoolean("pref_fingerprint_lock", false)
        val biometricManager = BiometricManager.from(activity)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )

        if (isFingerprintEnabled && canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
            binding.btnBiometric.visibility = View.VISIBLE
            applyKeypadBounceAndHaptic(activity, binding.btnBiometric)
            binding.btnBiometric.setOnClickListener {
                promptBiometric(activity, title = "App Lock Verification") {
                    dialog.dismiss()
                    onVerified()
                }
            }
        } else {
            binding.btnBiometric.visibility = View.INVISIBLE
        }

        binding.btnForgotPin.setOnClickListener {
            dialog.dismiss()
            handleForgotAppPinFlowHelper(activity) {
                onVerified()
            }
        }

        animateDialogEntrance(binding.cardVaultLockRoot)
        dialog.show()
    }

    fun promptSecurityGuardForDisable(
        activity: AppCompatActivity,
        onVerified: () -> Unit,
        onCancelled: () -> Unit
    ) {
        if (!VaultSecurityManager.hasVaultPin(activity)) {
            onVerified()
            return
        }

        val binding = DialogVaultLockBinding.inflate(LayoutInflater.from(activity))
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(binding.root)

        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val metrics = activity.resources.displayMetrics
            val width = (metrics.widthPixels * 0.90).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        binding.txtStepPill.visibility = View.GONE
        binding.txtVaultTitle.text = "Security Guard Verification"
        binding.txtVaultSubtitle.text = "Enter current PIN or Fingerprint to turn OFF Vault Lock"
        binding.btnForgotPin.text = "Forgot current PIN? Reset"

        dialog.setOnCancelListener { onCancelled() }
        binding.btnVaultLockClose.setOnClickListener {
            dialog.dismiss()
            onCancelled()
        }

        val enteredPin = StringBuilder()
        val dots = listOf(binding.dot1, binding.dot2, binding.dot3, binding.dot4)

        fun updateDots() {
            dots.forEachIndexed { index, dot ->
                if (index < enteredPin.length) {
                    if (dot.tag != "filled_$index") {
                        dot.tag = "filled_$index"
                        dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#10B981"))
                        animateDotPop(dot)
                    }
                } else {
                    dot.tag = "empty_$index"
                    dot.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#E6E0F4"))
                }
            }
        }

        fun verifyAndProceed() {
            if (VaultSecurityManager.verifyVaultPin(activity, enteredPin.toString())) {
                triggerLightHaptic(activity)
                dialog.dismiss()
                onVerified()
            } else {
                triggerHeavyErrorVibration(activity)
                val errorColor = Color.parseColor("#EF4444")
                dots.forEach { dot -> dot.backgroundTintList = ColorStateList.valueOf(errorColor) }
                val shake = TranslateAnimation(-28f, 28f, 0f, 0f).apply {
                    duration = 50
                    repeatCount = 5
                    repeatMode = Animation.REVERSE
                }
                binding.layoutDotsContainer.startAnimation(shake)
                Handler(Looper.getMainLooper()).postDelayed({
                    enteredPin.clear()
                    updateDots()
                }, 500)
            }
        }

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
            applyKeypadBounceAndHaptic(activity, btn)
            btn.setOnClickListener {
                if (enteredPin.length < 4) {
                    enteredPin.append(digit)
                    updateDots()
                    if (enteredPin.length == 4) verifyAndProceed()
                }
            }
        }

        applyKeypadBounceAndHaptic(activity, binding.btnKeyDelete)
        binding.btnKeyDelete.setOnClickListener {
            if (enteredPin.isNotEmpty()) {
                enteredPin.deleteCharAt(enteredPin.length - 1)
                updateDots()
            }
        }

        val prefs = activity.getSharedPreferences("anant_gallery_prefs", AppCompatActivity.MODE_PRIVATE)
        val isFingerprintEnabled = prefs.getBoolean("pref_fingerprint_lock", false)
        val biometricManager = BiometricManager.from(activity)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )

        if (isFingerprintEnabled && canAuth == BiometricManager.BIOMETRIC_SUCCESS) {
            binding.btnBiometric.visibility = View.VISIBLE
            applyKeypadBounceAndHaptic(activity, binding.btnBiometric)
            binding.btnBiometric.setOnClickListener {
                promptBiometric(activity) {
                    dialog.dismiss()
                    onVerified()
                }
            }
            Handler(Looper.getMainLooper()).postDelayed({
                if (dialog.isShowing) {
                    promptBiometric(activity) {
                        dialog.dismiss()
                        onVerified()
                    }
                }
            }, 150)
        } else {
            binding.btnBiometric.visibility = View.INVISIBLE
        }

        binding.btnForgotPin.setOnClickListener {
            dialog.dismiss()
            handleForgotPinFlow(activity) {
                onVerified()
            }
        }

        animateDialogEntrance(binding.cardVaultLockRoot)
        dialog.show()
    }

    private fun promptBiometric(
        activity: AppCompatActivity,
        title: String = "Unlock Private Vault",
        subtitle: String = "Scan your fingerprint to access private photos",
        onSuccess: () -> Unit
    ) {
        AnantBiometricManager.promptBiometric(
            activity = activity,
            title = title,
            subtitle = subtitle,
            negativeButtonText = "Use PIN",
            onSuccess = {
                triggerLightHaptic(activity)
                onSuccess()
            }
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun applyKeypadBounceAndHaptic(activity: AppCompatActivity, view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    triggerLightHaptic(activity)
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(60).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).setInterpolator(OvershootInterpolator(1.2f)).start()
                }
            }
            false
        }
    }

    private fun animateDotPop(dotView: View) {
        dotView.scaleX = 1.35f
        dotView.scaleY = 1.35f
        dotView.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setDuration(180)
            .setInterpolator(OvershootInterpolator(1.4f))
            .start()
    }

    private fun triggerLightHaptic(activity: AppCompatActivity) {
        try {
            val vibrator = activity.getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(35)
            }
        } catch (_: Exception) {
            // Safe catch
        }
    }

    private fun triggerHeavyErrorVibration(activity: AppCompatActivity) {
        try {
            val vibrator = activity.getSystemService(Vibrator::class.java)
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

    private fun animateDialogEntrance(view: View) {
        view.alpha = 0f
        view.scaleX = 0.82f
        view.scaleY = 0.82f
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(280)
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()
    }
}
