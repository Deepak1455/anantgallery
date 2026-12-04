package com.anantgallery.anantgallery

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

object AnimationUtils {

    /**
     * 120Hz Elastic Spring Physics Touch Feedback:
     * When touched down, scales down smoothly to 0.95x.
     * On release/cancel, springs back with elastic overshoot to 1.0x.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun applySpringTouchEffect(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(0.95f)
                        .scaleY(0.95f)
                        .setDuration(90)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(220)
                        .setInterpolator(OvershootInterpolator(2.5f))
                        .start()
                }
            }
            false
        }
    }

    /**
     * Animated Scale Pop Effect for Favorite Heart Icon with Subtle Haptic Vibration.
     */
    fun animateHeartPop(view: View, context: Context) {
        view.animate().cancel()
        view.scaleX = 0.6f
        view.scaleY = 0.6f
        view.animate()
            .scaleX(1.3f)
            .scaleY(1.3f)
            .setDuration(160)
            .setInterpolator(OvershootInterpolator(3.0f))
            .withEndAction {
                view.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(120)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            .start()

        triggerHapticVibration(context)
    }

    /**
     * Staggered Cascade Entrance (Floating wave animation for lists and bottom sheets).
     */
    fun applyCascadeEntrance(view: View, position: Int, baseDelay: Long = 35L) {
        view.alpha = 0f
        view.translationY = 70f
        view.scaleX = 0.94f
        view.scaleY = 0.94f

        view.animate()
            .alpha(1.0f)
            .translationY(0f)
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setStartDelay((position * baseDelay).coerceAtMost(350L))
            .setDuration(320)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun triggerHapticVibration(context: Context) {
        try {
            val vibrator = context.getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(35)
            }
        } catch (_: Exception) {}
    }
}
