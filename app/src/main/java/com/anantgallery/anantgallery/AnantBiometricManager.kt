package com.anantgallery.anantgallery

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.annotation.Keep
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import java.util.WeakHashMap

/**
 * Global Lifecycle-Safe Biometric Prompt Manager for Anant Gallery.
 * Pre-registers BiometricPrompt inside onActivityCreated before state reaches STARTED,
 * preventing `IllegalStateException: LifecycleOwner is attempting to register while current state is STARTED`.
 */
@Keep
object AnantBiometricManager : Application.ActivityLifecycleCallbacks {

    private val promptMap = WeakHashMap<FragmentActivity, BiometricPrompt>()
    private val callbackMap = WeakHashMap<FragmentActivity, () -> Unit>()

    fun init(application: Application) {
        application.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity is FragmentActivity) {
            getOrCreateBiometricPrompt(activity)
        }
    }

    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {
        if (activity is FragmentActivity) {
            promptMap.remove(activity)
            callbackMap.remove(activity)
        }
    }

    fun getOrCreateBiometricPrompt(activity: FragmentActivity): BiometricPrompt? {
        promptMap[activity]?.let { return it }

        if (activity.isFinishing || activity.isDestroyed) return null
        if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            // Safety guard: registerForActivityResult cannot be invoked while STARTED or RESUMED
            return null
        }

        return try {
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        super.onAuthenticationSucceeded(result)
                        val cb = callbackMap[activity]
                        cb?.invoke()
                    }
                }
            )
            promptMap[activity] = prompt
            prompt
        } catch (_: Exception) {
            null
        }
    }

    fun promptBiometric(
        activity: FragmentActivity,
        title: String = "Anant Gallery Unlock",
        subtitle: String = "Scan your fingerprint to proceed",
        negativeButtonText: String = "Use PIN",
        onSuccess: () -> Unit
    ): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false

        val biometricManager = BiometricManager.from(activity)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) return false

        val prompt = getOrCreateBiometricPrompt(activity) ?: return false

        return try {
            callbackMap[activity] = onSuccess
            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButtonText(negativeButtonText)
                .build()

            prompt.authenticate(promptInfo)
            true
        } catch (_: Exception) {
            false
        }
    }
}
