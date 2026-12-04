package com.anantgallery.anantgallery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView

/**
 * WhatsApp/Instagram-Style Swipe-To-Reply Controller for Anant Secure Chat.
 * Features strict 72dp horizontal clamping with resistance so bubbles never slide off screen,
 * 54dp haptic trigger, smooth scaling emerald reply icon, and spring snap-back.
 */
class MessageSwipeController(
    context: Context,
    private val onReplyTriggered: (position: Int) -> Unit
) : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.RIGHT) {

    private val density = context.resources.displayMetrics.density
    private val maxSwipePx = 72f * density
    private val triggerThresholdPx = 54f * density

    private val iconDrawable = ContextCompat.getDrawable(context, R.drawable.ic_reply_arrow)?.mutate()?.apply {
        setTint(Color.parseColor("#00D084"))
    }

    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#162321")
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00D084")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }

    private var hasTriggeredHaptic = false
    private var swipeBack = false

    override fun onMove(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        target: RecyclerView.ViewHolder
    ): Boolean = false

    override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

    override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder): Float = 2.0f

    override fun getSwipeEscapeVelocity(defaultValue: Float): Float = Float.MAX_VALUE

    override fun getSwipeVelocityThreshold(defaultValue: Float): Float = Float.MAX_VALUE

    override fun onChildDraw(
        c: Canvas,
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        dX: Float,
        dY: Float,
        actionState: Int,
        isCurrentlyActive: Boolean
    ) {
        val itemView = viewHolder.itemView

        // Strictly clamp dX with resistance to max 72dp so right-aligned purple bubbles NEVER slide off screen!
        val clampedDX = minOf(dX * 0.65f, maxSwipePx).coerceAtLeast(0f)

        // Set translation directly on child view for crisp 120Hz smooth movement
        itemView.translationX = clampedDX

        if (clampedDX >= triggerThresholdPx && !hasTriggeredHaptic) {
            hasTriggeredHaptic = true
            try {
                itemView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            } catch (_: Exception) {}
        } else if (clampedDX < triggerThresholdPx) {
            hasTriggeredHaptic = false
        }

        val progress = (clampedDX / maxSwipePx).coerceIn(0f, 1f)
        val iconScale = 0.4f + (0.6f * progress)

        val circleRadius = 18f * density * iconScale
        val centerX = itemView.left + (28f * density)
        val centerY = itemView.top + (itemView.height / 2f)

        if (clampedDX > 4f) {
            c.drawCircle(centerX, centerY, circleRadius, circlePaint)
            c.drawCircle(centerX, centerY, circleRadius, borderPaint)

            iconDrawable?.let { icon ->
                val iconSize = (20f * density * iconScale).toInt()
                if (iconSize > 2) {
                    val bounds = Rect(
                        (centerX - iconSize / 2).toInt(),
                        (centerY - iconSize / 2).toInt(),
                        (centerX + iconSize / 2).toInt(),
                        (centerY + iconSize / 2).toInt()
                    )
                    icon.bounds = bounds
                    icon.draw(c)
                }
            }
        }

        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
            setTouchListener(recyclerView, viewHolder, clampedDX)
        }
    }

    private fun setTouchListener(
        recyclerView: RecyclerView,
        viewHolder: RecyclerView.ViewHolder,
        clampedDX: Float
    ) {
        recyclerView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP || event.action == MotionEvent.ACTION_CANCEL) {
                swipeBack = true
                val pos = viewHolder.bindingAdapterPosition
                if (hasTriggeredHaptic && pos != RecyclerView.NO_POSITION) {
                    onReplyTriggered(pos)
                }
                hasTriggeredHaptic = false
                recyclerView.setOnTouchListener(null)
            }
            false
        }
    }

    override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
        super.clearView(recyclerView, viewHolder)
        viewHolder.itemView.translationX = 0f
        hasTriggeredHaptic = false
    }
}
