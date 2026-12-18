package com.keralatechreach.mobigpt.image

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/** Lightweight animated skeleton for the generated-image preview; no extra library required. */
class ImagePreviewShimmerView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shift = -1f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) startShimmer()
    }

    override fun onDetachedFromWindow() {
        stopShimmer()
        super.onDetachedFromWindow()
    }

    fun startShimmer() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(-1f, 2f).apply {
            duration = 1350L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                shift = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopShimmer() {
        animator?.cancel()
        animator = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        paint.shader = null
        paint.color = 0xff252a32.toInt()
        canvas.drawRoundRect(RectF(0f, 0f, w, h), 18f, 18f, paint)
        val band = w * 0.48f
        val center = shift * (w + band) - band
        paint.shader = LinearGradient(
            center - band, 0f, center + band, h,
            intArrayOf(0x002f3947, 0x665e6c7d, 0x002f3947),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(RectF(0f, 0f, w, h), 18f, 18f, paint)
        paint.shader = null
        paint.color = 0x553f4855
        val left = w * 0.07f
        canvas.drawRoundRect(left, h * 0.76f, w * 0.52f, h * 0.80f, 8f, 8f, paint)
        canvas.drawRoundRect(left, h * 0.85f, w * 0.34f, h * 0.89f, 8f, 8f, paint)
    }
}
