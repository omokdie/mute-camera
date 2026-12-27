package io.github.omokdie.mutecamera

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.FrameLayout
import io.github.omokdie.mutecamera.ui.FinderOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** 미리보기를 만질 때: 누르면 초점, 끌면 밝기, 가만두면 저절로 풀림 */
@RunWith(RobolectricTestRunner::class)
class FinderOverlayTest {
    private val log = mutableListOf<String>()
    private lateinit var glass: FinderOverlay
    private var bright = 0f

    @Before fun start() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        glass = FinderOverlay(a).apply {
            canExpose = true
            onFocus = { x, y, hold -> log += "초점 ${x.toInt()},${y.toInt()}${if (hold) " 고정" else ""}" }
            onExposure = { bright = it }
            onRelease = { log += "풀림" }
        }
        a.setContentView(FrameLayout(a).apply { addView(glass, FrameLayout.LayoutParams(900, 1200)) })
        idle(0)
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun touch(vararg points: Pair<Float, Float>, hold: Long = 20) {
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, p: Pair<Float, Float>) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, p.first, p.second, 0)
            .let { glass.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, points.first())
        idle(hold)
        for (p in points.drop(1)) { send(MotionEvent.ACTION_MOVE, p); idle(16) }
        send(MotionEvent.ACTION_UP, points.last())
    }

    @Test fun `누른 곳에 맞추고 4초 뒤 한 번만 풀린다`() {
        touch(300f to 400f)
        assertEquals(listOf("초점 300,400"), log)
        idle(3800)
        assertEquals(1, log.size)
        idle(5000)
        assertEquals(listOf("초점 300,400", "풀림"), log)
    }

    @Test fun `밝기를 끄는 동안에는 풀리지 않는다`() {
        touch(300f to 600f)
        repeat(3) { idle(3000); touch(300f to 600f, 300f to 560f, 300f to 500f) }
        assertTrue("위로 끌었는데 밝아지지 않음 $bright", bright > 0.3f)
        assertEquals(listOf("초점 300,600"), log)
        idle(5000)
        assertEquals("풀림", log.last())
    }

    @Test fun `타이머가 도는 동안에는 풀리지 않는다`() {
        touch(300f to 400f)
        idle(2000)
        glass.keep = true
        idle(10_000)
        assertEquals(listOf("초점 300,400"), log)
        glass.keep = false
        idle(3000)
        assertEquals(1, log.size)
        idle(2000)
        assertEquals("풀림", log.last())
        // 초점을 잡지 않았을 때는 아무 일도 없다
        glass.keep = true; glass.keep = false
        idle(6000)
        assertEquals(2, log.size)
    }

    @Test fun `길게 누르면 풀라고 할 때까지 고정`() {
        touch(300f to 400f, hold = 900)
        assertEquals(listOf("초점 300,400 고정"), log)
        idle(60_000)
        assertEquals(1, log.size)
        repeat(2) { glass.clearFocus(false) }
        assertEquals(listOf("초점 300,400 고정", "풀림"), log)
    }

    @Test fun `초점을 잡지 않고 끌면 밝기는 그대로`() {
        touch(300f to 900f, 300f to 800f, 300f to 500f)
        assertEquals(0f, bright)
        assertEquals(emptyList<String>(), log)
    }
}
