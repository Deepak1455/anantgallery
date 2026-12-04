package com.anantgallery.anantgallery

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.animation.LinearInterpolator

class ShimmerDrawable(context: Context? = null) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaderMatrix = Matrix()
    private var animator: ValueAnimator? = null
    private var animatedValue = 0f

    private val isDark = context?.let {
        (it.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    } ?: false

    // Soft pastel purple/lavender (#F3EEFF) in light mode, #1A1A24 in AMOLED dark mode
    private val baseColor = if (isDark) Color.parseColor("#1A1A24") else Color.parseColor("#F3EEFF")
    private val highlightColor = if (isDark) Color.parseColor("#2A2A3D") else Color.parseColor("#E6DBFF")

    init {
        paint.isAntiAlias = true
        startAnimation()
    }

    private fun startAnimation() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(-1f, 2f).apply {
            duration = 1200
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                this@ShimmerDrawable.animatedValue = anim.animatedValue as Float
                invalidateSelf()
            }
            start()
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) return

        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()

        val gradient = LinearGradient(
            0f, 0f, width * 0.7f, height * 0.7f,
            intArrayOf(baseColor, highlightColor, baseColor),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.shader = gradient
    }

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        if (bounds.width() <= 0 || bounds.height() <= 0) return

        val width = bounds.width().toFloat()
        val translateDx = animatedValue * width

        shaderMatrix.reset()
        shaderMatrix.setTranslate(translateDx, 0f)
        paint.shader?.setLocalMatrix(shaderMatrix)

        canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    fun stop() {
        animator?.cancel()
        animator = null
    }
}
