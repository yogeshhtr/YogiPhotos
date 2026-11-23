package com.yogi.photos

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView

/** Photo that you can pinch, double-tap to zoom and drag around. At normal size, sideways swipes go to the pager. */
class ZoomImageView(ctx: Context) : ImageView(ctx) {
    private val m = Matrix()
    private var base = 1f
    var onTap: (() -> Unit)? = null
    /** vertical fling at normal size (close the viewer) */
    var onSwipeDown: (() -> Unit)? = null

    init { scaleType = ScaleType.MATRIX }

    val zoomed: Boolean get() = scale() > base * 1.02f

    private fun scale(): Float {
        val v = FloatArray(9)
        m.getValues(v)
        return v[Matrix.MSCALE_X]
    }

    /** Fits the picture to the screen. */
    fun reset() {
        val d = drawable ?: return
        if (width == 0 || height == 0) return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        base = minOf(width / dw, height / dh)
        m.reset()
        m.postScale(base, base)
        m.postTranslate((width - dw * base) / 2, (height - dh * base) / 2)
        imageMatrix = m
    }

    override fun setImageBitmap(bm: android.graphics.Bitmap?) {
        super.setImageBitmap(bm)
        post { reset() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        reset()
    }

    /** keeps the picture on screen and centred when smaller than the screen */
    private fun clamp() {
        val d = drawable ?: return
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        m.mapRect(r)
        var dx = 0f
        var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2 - r.left
        else if (r.left > 0) dx = -r.left else if (r.right < width) dx = width - r.right
        if (r.height() <= height) dy = (height - r.height()) / 2 - r.top
        else if (r.top > 0) dy = -r.top else if (r.bottom < height) dy = height - r.bottom
        m.postTranslate(dx, dy)
        imageMatrix = m
    }

    private fun animateTo(target: Float, fx: Float, fy: Float) {
        val from = scale()
        ValueAnimator.ofFloat(from, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            var last = from
            addUpdateListener {
                val s = it.animatedValue as Float
                m.postScale(s / last, s / last, fx, fy)
                last = s
                clamp()
            }
            start()
        }
    }

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val s = scale()
            var f = d.scaleFactor
            val ns = (s * f).coerceIn(base * 0.8f, base * 8f)
            f = ns / s
            m.postScale(f, f, d.focusX, d.focusY)
            clamp()
            return true
        }

        override fun onScaleEnd(d: ScaleGestureDetector) {
            if (scale() < base) animateTo(base, width / 2f, height / 2f)
        }
    })

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onTap?.invoke(); return true }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            animateTo(if (zoomed) base else base * 2.5f, e.x, e.y)
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!zoomed) return false
            m.postTranslate(-dx, -dy)
            clamp()
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (!zoomed && e1 != null && vy > 1500 && vy > kotlin.math.abs(vx) * 1.5f && e2.y - e1.y > 120) {
                onSwipeDown?.invoke()
                return true
            }
            return false
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // while zoomed (or pinching) the picture keeps the touch; at normal size the pager may take sideways swipes
        if (zoomed || e.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true)
        scaler.onTouchEvent(e)
        if (!scaler.isInProgress) gestures.onTouchEvent(e)
        return true
    }
}
