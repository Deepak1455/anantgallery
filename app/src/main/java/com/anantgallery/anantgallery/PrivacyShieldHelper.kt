package com.anantgallery.anantgallery

import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.card.MaterialCardView

object PrivacyShieldHelper : Application.ActivityLifecycleCallbacks {

    private const val PRIVACY_OVERLAY_TAG = "ANANT_PRIVACY_SHIELD_OVERLAY"

    private var isNavigatingInApp = false

    fun init(application: Application) {
        application.registerActivityLifecycleCallbacks(this)
    }

    /**
     * Call this before starting another activity in the same app.
     */
    fun markInAppNavigation() {
        isNavigatingInApp = true
    }

    /**
     * Triggered by activity onUserLeaveHint() when user presses Home or swipes to Recent Apps.
     */
    fun onUserLeaveHint(activity: Activity) {
        if (!isNavigatingInApp && !activity.isFinishing) {
            showPrivacyShield(activity)
        }
    }

    /**
     * Triggered by activity onPause().
     */
    fun onPause(activity: Activity) {
        if (!isNavigatingInApp && !activity.isFinishing) {
            showPrivacyShield(activity)
        }
    }

    /**
     * Triggered by activity onResume().
     */
    fun onResume(activity: Activity) {
        isNavigatingInApp = false
        hidePrivacyShield(activity)
    }

    // --- Application.ActivityLifecycleCallbacks ---

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        clearFlagSecure(activity)
        attachPrivacyShield(activity)
    }

    override fun onActivityStarted(activity: Activity) {
        clearFlagSecure(activity)
    }

    override fun onActivityResumed(activity: Activity) {
        isNavigatingInApp = false
        hidePrivacyShield(activity)
        clearFlagSecure(activity)
    }

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {}

    /**
     * Clears FLAG_SECURE from the window so Vivo, Oppo, Xiaomi, and stock Android OS
     * allow capturing the actual dark 3D logo privacy shield view for Recent Apps preview.
     */
    private fun clearFlagSecure(activity: Activity) {
        try {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } catch (_: Exception) {
            // Safe catch
        }
    }

    fun attachPrivacyShield(activity: Activity) {
        try {
            if (activity is AppLockActivity) return
            val rootView = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
            var privacyOverlay = rootView.findViewWithTag<View>(PRIVACY_OVERLAY_TAG)

            if (privacyOverlay == null) {
                privacyOverlay = createPrivacyOverlayView(activity)
                privacyOverlay.tag = PRIVACY_OVERLAY_TAG
                rootView.addView(
                    privacyOverlay,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
            }
            privacyOverlay.visibility = View.GONE
        } catch (_: Exception) {
            // Safe catch
        }
    }

    fun showPrivacyShield(activity: Activity) {
        try {
            if (activity is AppLockActivity) return
            val rootView = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
            var privacyOverlay = rootView.findViewWithTag<View>(PRIVACY_OVERLAY_TAG)
            if (privacyOverlay == null) {
                attachPrivacyShield(activity)
                privacyOverlay = rootView.findViewWithTag(PRIVACY_OVERLAY_TAG)
            }

            privacyOverlay?.let { overlay ->
                overlay.bringToFront()
                overlay.visibility = View.VISIBLE
                overlay.alpha = 1.0f

                // Force immediate layout & invalidate so surface buffer repaints synchronously before OS snapshot
                if (rootView.width > 0 && rootView.height > 0) {
                    overlay.measure(
                        View.MeasureSpec.makeMeasureSpec(rootView.width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(rootView.height, View.MeasureSpec.EXACTLY)
                    )
                    overlay.layout(0, 0, rootView.width, rootView.height)
                }
                overlay.invalidate()
                rootView.invalidate()
            }
        } catch (_: Exception) {
            // Safe catch
        }
    }

    fun hidePrivacyShield(activity: Activity) {
        try {
            if (activity is AppLockActivity) return
            val rootView = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
            val privacyOverlay = rootView.findViewWithTag<View>(PRIVACY_OVERLAY_TAG)
            privacyOverlay?.visibility = View.GONE
        } catch (_: Exception) {
            // Safe catch
        }
    }

    private fun createPrivacyOverlayView(activity: Activity): View {
        val context = activity

        val container = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#0B0E14")) // OLED Pitch Dark Ambient Background
            isClickable = true
            isFocusable = true
        }

        val cardLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }

        // 1. Glowing 3D App Infinity Logo Card using app_logo.png
        val logoCard = MaterialCardView(context).apply {
            radius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 28f, resources.displayMetrics)
            cardElevation = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 12f, resources.displayMetrics)
            setCardBackgroundColor(Color.parseColor("#1E293B"))
            strokeWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 2f, resources.displayMetrics).toInt()
            strokeColor = Color.parseColor("#3B82F6")

            val img = ImageView(context).apply {
                setImageResource(R.drawable.app_logo)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val p = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 10f, resources.displayMetrics).toInt()
                setPadding(p, p, p, p)
            }
            val cardSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 100f, resources.displayMetrics).toInt()
            addView(img, FrameLayout.LayoutParams(cardSize, cardSize, Gravity.CENTER))
        }

        // 2. Title "Anant Gallery"
        val titleTv = TextView(context).apply {
            text = "Anant Gallery"
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 36, 0, 0)
        }

        // 3. Subtitle "🔒 Protected for Privacy"
        val subtitleTv = TextView(context).apply {
            text = "Protected for Privacy"
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 0)
        }

        cardLayout.addView(logoCard)
        cardLayout.addView(titleTv)
        cardLayout.addView(subtitleTv)

        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )

        container.addView(cardLayout, params)
        return container
    }
}
