package io.github.omokdie.mutecamera.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SweepGradient
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.min

/**
 * 셔터. 앱 아이콘과 같은 무지개빛 고리 안에 흰 원.
 * 짧게 누르면 [onTap], 길게 누르고 있으면 [onHold] (연속 촬영) → 떼면 [onRelease]
 */
class ShutterButton(context: Context) : View(context) {
    var onTap: () -> Unit = {}
    var onHold: () -> Boolean = { false }
    var onRelease: () -> Unit = {}

    /** 원 안에 적을 글자 (연속 촬영한 장수). 비어 있으면 그냥 흰 원 */
    var count = 0
        set(v) { field = v; invalidate() }

    /** 타이머가 가는 동안은 네모(멈춤) */
    var stop = false
        set(v) { field = v; invalidate() }

    /** 0~100: 야간 처리 진행. -1: 얼마나 걸릴지 모르는 처리 중. null: 쉬는 중 */
    var progress: Int? = null
        set(v) {
            if (field == v) return
            field = v
            if (v != null && v < 0) spin.start() else spin.cancel()
            invalidate()
        }

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x40FFFFFF }
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF15181C.toInt(); textAlign = Paint.Align.CENTER; typeface = weight(700); textSize = dp(24).toFloat()
    }
    private var press = 0f
    private var pressing: ValueAnimator? = null
    private var angle = 0f
    private val spin = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { angle = it.animatedValue as Float; invalidate() }
    }
    private var holding = false
    private val hold = Runnable {
        holding = isPressed && onHold()
    }

    init {
        isClickable = true
        isFocusable = true
        isLongClickable = true
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(dp(84), w), resolveSize(dp(84), h))

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // 빛이 왼쪽 아래 초록에서 시작해 노랑 · 청록 · 파랑으로 한 바퀴 (아이콘과 같은 색)
        ring.shader = SweepGradient(w / 2f, h / 2f, COLORS, STOPS).apply {
            setLocalMatrix(Matrix().apply { setRotate(120f, w / 2f, h / 2f) })
        }
    }

    override fun onDraw(c: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = min(width, height) / 2f - dp(3)
        val w = dp(4.5f).toFloat()
        ring.strokeWidth = w
        track.strokeWidth = w
        val busy = progress
        if (busy == null) c.drawCircle(x, y, r - w / 2, ring) else {
            c.drawCircle(x, y, r - w / 2, track)
            val o = r - w / 2
            if (busy < 0) c.drawArc(x - o, y - o, x + o, y + o, angle - 90, 100f, false, ring)
            else c.drawArc(x - o, y - o, x + o, y + o, -90f, busy * 3.6f, false, ring)
        }
        val inner = r - w - dp(4)
        if (stop) {
            val s = dp(13).toFloat()
            c.drawRoundRect(x - s, y - s, x + s, y + s, dp(5).toFloat(), dp(5).toFloat(), disc)
        } else {
            disc.alpha = if (busy != null) 150 else 255
            c.drawCircle(x, y, inner * (1 - 0.12f * press), disc)
            disc.alpha = 255
            if (count > 0) c.drawText("$count", x, y - (number.ascent() + number.descent()) / 2, number)
        }
    }

    @SuppressLint("ClickableViewAccessibility")          // performClick 은 아래에서 부른다
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isPressed = true
                animatePress(1f, 70)
                holding = false
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (!holding && (e.x < -width / 2f || e.x > width * 1.5f || e.y < -height / 2f || e.y > height * 1.5f)) cancelPress()
            MotionEvent.ACTION_UP -> {
                val tap = isPressed && !holding
                cancelPress()
                if (tap) performClick()
            }
            MotionEvent.ACTION_CANCEL -> cancelPress()
        }
        return true
    }

    private fun cancelPress() {
        removeCallbacks(hold)
        isPressed = false
        animatePress(0f, 160)
        if (holding) { holding = false; onRelease() }
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap()
        return true
    }

    private fun animatePress(to: Float, ms: Long) {
        pressing?.cancel()
        pressing = ValueAnimator.ofFloat(press, to).apply {
            duration = ms
            interpolator = EASE
            addUpdateListener { press = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(hold)
        spin.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if ((progress ?: 0) < 0) spin.start()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
    }

    companion object {
        val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
        private val COLORS = intArrayOf(
            0xFF2FD89F.toInt(), 0xFF8FD65A.toInt(), 0xFFFFC21A.toInt(), 0xFF6FD070.toInt(),
            0xFF12B5E8.toInt(), 0xFF2F6BFF.toInt(), 0xFF20A4F3.toInt(), 0xFF2FD89F.toInt(),
        )
        private val STOPS = floatArrayOf(0f, 0.18f, 0.34f, 0.48f, 0.60f, 0.74f, 0.88f, 1f)
    }
}
