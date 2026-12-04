package com.anantgallery.anantgallery

import android.animation.ValueAnimator
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import androidx.annotation.Keep
import androidx.appcompat.widget.AppCompatImageView

@Keep
class ZoomableImageView : AppCompatImageView,
    ScaleGestureDetector.OnScaleGestureListener,
    GestureDetector.OnDoubleTapListener {

    constructor(context: Context) : super(context) {
        initView()
    }

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs) {
        initView()
    }

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(context, attrs, defStyleAttr) {
        initView()
    }

    var onZoomChanged: ((isZoomed: Boolean) -> Unit)? = null
    var onPhotoTap: (() -> Unit)? = null

    private var scaleDetector: ScaleGestureDetector? = null
    private var gestureDetector: GestureDetector? = null

    private var currentScale = 1.0f
    private val minScale = 1.0f
    private val maxScale = 5.0f

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private var zoomAnimator: ValueAnimator? = null

    private fun initView() {
        try {
            scaleType = ScaleType.FIT_CENTER
        } catch (_: Throwable) {}
    }

    private fun ensureDetectors(ctx: Context = context) {
        if (scaleDetector != null && gestureDetector != null) return
        try {
            val mainLooper = Looper.getMainLooper()
            val handler = Handler(mainLooper)

            if (scaleDetector == null) {
                scaleDetector = try {
                    ScaleGestureDetector(ctx, this, handler)
                } catch (_: Throwable) {
                    try {
                        ScaleGestureDetector(ctx, this)
                    } catch (_: Throwable) {
                        null
                    }
                }
            }

            if (gestureDetector == null) {
                gestureDetector = try {
                    val listener = GestureListener()
                    val gd = GestureDetector(ctx, listener, handler)
                    gd.setOnDoubleTapListener(this)
                    gd
                } catch (_: Throwable) {
                    try {
                        val listener = GestureListener()
                        val gd = GestureDetector(ctx, listener)
                        gd.setOnDoubleTapListener(this)
                        gd
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        } catch (_: Throwable) {
            // Guarantee zero exception thrown during view inflation / constructor
        }
    }

    val isZoomed: Boolean
        get() = currentScale > 1.05f

    fun resetZoom(animate: Boolean = false) {
        try {
            zoomAnimator?.cancel()
            if (animate && isZoomed) {
                val startScale = currentScale
                val startTransX = translationX
                val startTransY = translationY

                zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 200
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        val fraction = anim.animatedValue as Float
                        val s = startScale + (1.0f - startScale) * fraction
                        scaleX = s
                        scaleY = s
                        translationX = startTransX * (1.0f - fraction)
                        translationY = startTransY * (1.0f - fraction)
                    }
                }
                zoomAnimator?.start()
            } else {
                scaleX = 1.0f
                scaleY = 1.0f
                translationX = 0f
                translationY = 0f
            }
            currentScale = 1.0f
            onZoomChanged?.invoke(false)
        } catch (_: Throwable) {}
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (drawable == null) return super.onTouchEvent(event)

        ensureDetectors(context)
        zoomAnimator?.cancel()

        try {
            scaleDetector?.onTouchEvent(event)
        } catch (_: Throwable) {}

        try {
            gestureDetector?.onTouchEvent(event)
        } catch (_: Throwable) {}

        val pointerCount = event.pointerCount
        if (pointerCount > 1 || isZoomed) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }

        try {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    activePointerId = event.getPointerId(0)
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val index = event.actionIndex
                    if (index in 0 until event.pointerCount) {
                        lastTouchX = event.getX(index)
                        lastTouchY = event.getY(index)
                        activePointerId = event.getPointerId(index)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val isScaling = scaleDetector?.isInProgress == true
                    if (!isScaling && isZoomed && pointerCount == 1) {
                        val pointerIndex = event.findPointerIndex(activePointerId)
                        if (pointerIndex != -1 && pointerIndex in 0 until event.pointerCount) {
                            val x = event.getX(pointerIndex)
                            val y = event.getY(pointerIndex)
                            val dx = x - lastTouchX
                            val dy = y - lastTouchY

                            translationX += dx
                            translationY += dy
                            clampTranslation()

                            lastTouchX = x
                            lastTouchY = y
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val pointerIndex = event.actionIndex
                    if (pointerIndex in 0 until event.pointerCount) {
                        val pointerId = event.getPointerId(pointerIndex)
                        if (pointerId == activePointerId) {
                            val newPointerIndex = if (pointerIndex == 0) 1 else 0
                            if (newPointerIndex in 0 until event.pointerCount) {
                                lastTouchX = event.getX(newPointerIndex)
                                lastTouchY = event.getY(newPointerIndex)
                                activePointerId = event.getPointerId(newPointerIndex)
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    performClick()
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    if (currentScale < minScale) {
                        resetZoom(animate = true)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    if (currentScale < minScale) {
                        resetZoom(animate = true)
                    }
                }
            }
        } catch (_: Throwable) {}
        return true
    }

    private fun clampTranslation() {
        try {
            val maxTransX = (width * (currentScale - 1f)) / 2f
            val maxTransY = (height * (currentScale - 1f)) / 2f

            translationX = translationX.coerceIn(-maxTransX, maxTransX)
            translationY = translationY.coerceIn(-maxTransY, maxTransY)
        } catch (_: Throwable) {}
    }

    override fun onScale(detector: ScaleGestureDetector): Boolean {
        try {
            val scaleFactor = detector.scaleFactor
            val newScale = (currentScale * scaleFactor).coerceIn(minScale, maxScale)

            scaleX = newScale
            scaleY = newScale
            currentScale = newScale

            clampTranslation()
            onZoomChanged?.invoke(isZoomed)
        } catch (_: Throwable) {}
        return true
    }

    override fun onScaleBegin(detector: ScaleGestureDetector): Boolean = true

    override fun onScaleEnd(detector: ScaleGestureDetector) {
        try {
            if (currentScale < minScale) {
                resetZoom(animate = true)
            }
        } catch (_: Throwable) {}
    }

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
        try {
            onPhotoTap?.invoke()
        } catch (_: Throwable) {}
        return true
    }

    override fun onDoubleTap(e: MotionEvent): Boolean {
        try {
            val targetScale = if (isZoomed) 1.0f else 2.8f
            val startScale = currentScale
            val startTransX = translationX
            val startTransY = translationY

            zoomAnimator?.cancel()
            zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val fraction = anim.animatedValue as Float
                    val s = startScale + (targetScale - startScale) * fraction
                    scaleX = s
                    scaleY = s
                    currentScale = s

                    if (targetScale == 1.0f) {
                        translationX = startTransX * (1.0f - fraction)
                        translationY = startTransY * (1.0f - fraction)
                    } else {
                        clampTranslation()
                    }

                    onZoomChanged?.invoke(isZoomed)
                }
                start()
            }
        } catch (_: Throwable) {}
        return true
    }

    override fun onDoubleTapEvent(e: MotionEvent): Boolean = false

    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            try {
                onPhotoTap?.invoke()
            } catch (_: Throwable) {}
            return true
        }
    }
}
