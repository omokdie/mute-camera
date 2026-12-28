package io.github.omokdie.mutecamera.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.withRotation
import io.github.omokdie.mutecamera.R
import kotlin.math.abs

/** 미리보기 위에 얹는 것들: 격자, 초점 고리와 밝기 막대, 찍는 순간의 깜빡임. 손가락 동작도 여기서 받는다. */
@SuppressLint("ClickableViewAccessibility")
class FinderOverlay(context: Context) : View(context) {
    var onFocus: (x: Float, y: Float, hold: Boolean) -> Unit = { _, _, _ -> }
    /** 밝기 막대 -1..1 */
    var onExposure: (Float) -> Unit = {}
    /** 고리가 사라짐 = 초점 · 밝기를 다시 카메라에 맡길 때 */
    var onRelease: () -> Unit = {}
    var onZoom: (Float) -> Unit = {}
    var onZoomEnd: () -> Unit = {}
    var canExpose = false

    /** 타이머가 도는 동안에는 맞춰 둔 초점 · 밝기가 풀리지 않게 */
    var keep = false
        set(v) { if (field != v) { field = v; if (fx >= 0) stay() } }

    var grid = false
        set(v) { field = v; invalidate() }

    /** 폰을 눕히면 밝기 막대가 고리 옆에 서 있도록 돌린다 */
    var turn = 0f
        set(v) { field = v; invalidate() }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66FFFFFF; strokeWidth = dp(0.8f).coerceAtLeast(1).toFloat() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = dp(1.5f).toFloat()
    }
    /** 밝은 장면에서도 보이게 고리 뒤에 까는 어두운 테. 번지는 그림자(setShadowLayer)는 그릴 때마다 무거워 쓰지 않는다 */
    private val edge = Paint(ring).apply { color = Color.BLACK; strokeWidth = ring.strokeWidth + dp(2) }
    private val sun = ContextCompat.getDrawable(context, R.drawable.ic_sun)!!.mutate()
    private val lock = ContextCompat.getDrawable(context, R.drawable.ic_lock)!!.mutate()

    private var fx = -1f
    private var fy = -1f
    private var held = false
    private var exposure = 0f
    private var pop = 1f
    private var alphaNow = 0f
    private var animator: ValueAnimator? = null
    private var blink = 0f
    private val fade = Runnable {
        onRelease()
        animateFocus(alphaNow, 0f, 300) { fx = -1f }
    }

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { onZoom(d.scaleFactor); return true }
        override fun onScaleEnd(d: ScaleGestureDetector) = onZoomEnd()
    }).apply { isQuickScaleEnabled = false }

    private var dragging = false
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean { focusAt(e.x, e.y, false); return true }
        override fun onLongPress(e: MotionEvent) { if (!scale.isInProgress) focusAt(e.x, e.y, true) }
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            // 초점을 잡은 뒤 위아래로 끌면 밝기
            if (fx < 0 || !canExpose || b.pointerCount > 1 || scale.isInProgress) return false
            val along = when (turn) { 90f -> -dx; -90f, 270f -> dx; 180f, -180f -> -dy; else -> dy }
            if (!dragging && a != null && abs(b.x - a.x) + abs(b.y - a.y) < dp(12)) return false
            dragging = true
            exposure = (exposure + along / dp(150)).coerceIn(-1f, 1f)
            // 가운데 근처에서는 0 에 붙는다
            onExposure(if (abs(exposure) < 0.06f) 0f else exposure)
            stay()
            invalidate()
            return true
        }
    })

    init {
        setLayerType(LAYER_TYPE_NONE, null)
        isClickable = true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) dragging = false
        scale.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }

    private fun focusAt(x: Float, y: Float, hold: Boolean) {
        fx = x; fy = y; held = hold; exposure = 0f
        ring.color = Color.WHITE
        animateFocus(0f, 1f, 220) {}
        onFocus(x, y, hold)
        stay()
    }

    /** 카메라가 초점을 맞췄다고 알려 줌 */
    fun focused(ok: Boolean) {
        if (fx < 0) return
        ring.color = if (ok) MINT else Color.WHITE
        invalidate()
    }

    /** 고정하지 않은 초점은 만지지 않고 몇 초가 지나면 저절로 풀린다 */
    private fun stay() {
        removeCallbacks(fade)
        if (!held && !keep) postDelayed(fade, 4000)
    }

    fun clearFocus(animated: Boolean) {
        removeCallbacks(fade)
        held = false
        if (fx < 0) return
        if (animated) return fade.run()
        animator?.cancel()
        fx = -1f
        onRelease()
        invalidate()
    }

    fun blink() {
        ValueAnimator.ofFloat(0.75f, 0f).apply {
            duration = 170
            addUpdateListener { blink = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun animateFocus(from: Float, to: Float, ms: Long, end: () -> Unit) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = ShutterButton.EASE
            addUpdateListener {
                alphaNow = it.animatedValue as Float
                pop = if (to > from) 1.35f - 0.35f * it.animatedFraction else 1f
                if (it.animatedFraction == 1f) end()
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        if (grid) for (i in 1..2) {
            c.drawLine(width * i / 3f, 0f, width * i / 3f, height.toFloat(), line)
            c.drawLine(0f, height * i / 3f, width.toFloat(), height * i / 3f, line)
        }
        if (fx >= 0) drawFocus(c)
        if (blink > 0f) c.drawColor(Color.argb((blink * 255).toInt(), 0, 0, 0))
    }

    private fun drawFocus(c: Canvas) = c.withRotation(turn, fx, fy) {
        val a = (alphaNow * 255).toInt()
        val r = dp(34) * pop
        ring.alpha = a
        edge.alpha = a / 4
        drawCircle(fx, fy, r, edge)
        drawCircle(fx, fy, r, ring)
        if (held) {
            val s = dp(9)
            lock.setTint(ring.color)
            lock.setBounds((fx - s).toInt(), (fy - r - s * 2 - dp(6)).toInt(), (fx + s).toInt(), (fy - r - dp(6)).toInt())
            lock.alpha = a
            lock.draw(this)
        }
        if (canExpose) {
            // 고리가 화면 오른쪽 끝에 붙어 있으면 막대를 왼쪽에
            val room = when (turn) {
                90f, -270f -> this@FinderOverlay.height - fy
                -90f, 270f -> fy
                180f, -180f -> fx
                else -> this@FinderOverlay.width - fx
            }
            val x = if (room > r + dp(40)) fx + r + dp(22) else fx - r - dp(22)
            val half = dp(44)
            val y = fy - exposure * half
            val s = dp(10)
            val gap = s + dp(4)
            for (paint in listOf(edge, ring)) {
                if (y - gap > fy - half) drawLine(x, fy - half, x, y - gap, paint)
                if (y + gap < fy + half) drawLine(x, y + gap, x, fy + half, paint)
            }
            sun.setBounds((x - s).toInt(), (y - s).toInt(), (x + s).toInt(), (y + s).toInt())
            sun.alpha = a
            sun.draw(this)
        }
    }
}
