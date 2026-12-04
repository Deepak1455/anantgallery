package com.anantgallery.anantgallery

import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

class DragSelectTouchListener(
    private val recyclerView: RecyclerView,
    private val onDragSelectRangeChanged: (startPosition: Int, currentPosition: Int) -> Unit
) : RecyclerView.OnItemTouchListener {

    private var isDragging = false
    private var startPosition = RecyclerView.NO_POSITION
    private var lastPosition = RecyclerView.NO_POSITION

    private var lastX = 0f
    private var lastY = 0f

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isDragging) return

            val rvHeight = recyclerView.height
            if (rvHeight <= 0) return

            val density = recyclerView.resources.displayMetrics.density
            val topHotspot = 140 * density
            val bottomHotspot = rvHeight - (180 * density)

            var scrollDistance = 0f
            if (lastY < topHotspot) {
                val depthRatio = ((topHotspot - lastY) / topHotspot).coerceIn(0f, 1f)
                scrollDistance = -(8f + depthRatio * 40f) // 8px to 48px per frame
            } else if (lastY > bottomHotspot) {
                val depthRatio = ((lastY - bottomHotspot) / (rvHeight - bottomHotspot)).coerceIn(0f, 1f)
                scrollDistance = (8f + depthRatio * 40f) // 8px to 48px per frame
            }

            if (scrollDistance != 0f) {
                recyclerView.scrollBy(0, scrollDistance.toInt())
                updateSelectionForTouch(lastX, lastY)
            }

            if (isDragging) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    fun startDragSelection(position: Int) {
        if (position == RecyclerView.NO_POSITION) return
        isDragging = true
        startPosition = position
        lastPosition = position
        triggerHapticTick()
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun stopDragSelection() {
        if (!isDragging) return
        isDragging = false
        startPosition = RecyclerView.NO_POSITION
        lastPosition = RecyclerView.NO_POSITION
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun updateSelectionForTouch(x: Float, y: Float) {
        val clampedY = y.coerceIn(0f, recyclerView.height.toFloat())
        val child = recyclerView.findChildViewUnder(x, clampedY) ?: return
        val currentPosition = recyclerView.getChildAdapterPosition(child)

        if (currentPosition != RecyclerView.NO_POSITION && currentPosition != lastPosition) {
            lastPosition = currentPosition
            triggerHapticTick()
            onDragSelectRangeChanged(startPosition, currentPosition)
        }
    }

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
        if (!isDragging) return false

        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                lastX = e.x
                lastY = e.y
                updateSelectionForTouch(e.x, e.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                stopDragSelection()
                return false
            }
        }
        return false
    }

    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
        if (!isDragging) return

        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                lastX = e.x
                lastY = e.y
                updateSelectionForTouch(e.x, e.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                stopDragSelection()
            }
        }
    }

    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept) {
            stopDragSelection()
        }
    }

    private fun triggerHapticTick() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                recyclerView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val vibrator = ContextCompat.getSystemService(recyclerView.context, Vibrator::class.java)
                vibrator?.vibrate(VibrationEffect.createOneShot(12, 40))
            } else {
                recyclerView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        } catch (_: Exception) {
            // Safe catch
        }
    }
}
