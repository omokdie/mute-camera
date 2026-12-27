package io.github.omokdie.mutecamera.ui

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.children
import androidx.core.view.isVisible
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 촬영 화면 조각들의 자리 (px) */
class Places(
    val finder: Rect,
    val top: Rect,
    val controls: Rect,
    val modes: Rect,
    val zoom: Rect,
    /** 단추들이 화면 옆에 세로로 서는가 (펼친 폴드 · 태블릿 · 눕힌 화면) */
    val side: Boolean,
) {
    companion object {
        /**
         * 화면 크기에 맞춰 자리를 정한다. 폰은 위에 설정 줄 · 가운데 미리보기 · 아래 셔터, 넓은 화면은 양옆으로.
         * 미리보기는 **찍히는 범위와 똑같은 비율**로만 둔다 (보이는 대로 찍히게).
         *
         * @param aspect 미리보기의 가로 ÷ 세로
         */
        fun of(w: Int, h: Int, inset: Insets, aspect: Float, modes: Boolean, d: Float): Places {
            fun dp(v: Int) = (v * d).roundToInt()
            val bar = dp(52)
            val modeH = if (modes) dp(42) else 0
            val zoomH = dp(44)
            val left = inset.left
            val right = w - inset.right

            if (w > h * 0.8f) {
                val rail = dp(56)
                val deck = dp(112)
                val area = Rect(left + rail, inset.top, right - deck, h - inset.bottom)
                val finder = fit(area, aspect)
                val zoomBottom = finder.bottom - dp(12) - if (modes) modeH else 0
                return Places(
                    finder = finder,
                    top = Rect(left, area.top, left + rail, area.bottom),
                    controls = Rect(right - deck, area.top, right, area.bottom),
                    modes = Rect(finder.left, finder.bottom - dp(6) - modeH, finder.right, finder.bottom - dp(6)),
                    zoom = Rect(finder.left, zoomBottom - zoomH, finder.right, zoomBottom),
                    side = true,
                )
            }

            val deck = dp(108)
            val block = modeH + deck
            val topBar = Rect(left, inset.top, right, inset.top + bar)
            val floor = h - inset.bottom - dp(6)
            // 3:4 보다 넓적한 비율(1:1)은 3:4 가 놓일 자리의 가운데에
            val width = right - left
            val tall = min((width / min(aspect, 0.75f)).roundToInt(), h)
            val height = min((width / aspect).roundToInt(), h)
            val roomBelow = floor - block - topBar.bottom
            val start = when {
                tall <= roomBelow -> topBar.bottom + min((roomBelow - tall) / 4, dp(28))
                topBar.bottom + tall <= h -> topBar.bottom          // 아래 단추가 미리보기에 조금 겹침
                else -> max(0, min(topBar.bottom, h - tall))        // 9:16 화면: 위아래 모두 겹침
            }
            val top = start + (tall - height) / 2
            // 화면이 아주 낮으면 폭을 줄여서라도 전체가 보이게
            val shownW = min(width, (height * aspect).roundToInt())
            val x = left + (width - shownW) / 2
            val finder = Rect(x, top, x + shownW, top + height)

            val free = floor - (start + tall) - block
            val deckTop = if (free > 0) floor - deck - free * 3 / 5 else floor - deck
            val modesTop = if (free > 0) start + tall + (deckTop - modeH - (start + tall)) / 2 else deckTop - modeH
            val zoomBottom = min(finder.bottom, if (modes) modesTop else deckTop) - dp(12)
            return Places(
                finder = finder,
                top = topBar,
                controls = Rect(left, deckTop, right, deckTop + deck),
                modes = Rect(left, modesTop, right, modesTop + modeH),
                zoom = Rect(left, zoomBottom - zoomH, right, zoomBottom),
                side = false,
            )
        }

        private fun fit(area: Rect, aspect: Float): Rect {
            val w = max(1, area.width())
            val h = max(1, area.height())
            val fw = min(w, (h * aspect).roundToInt())
            val fh = min(h, (w / aspect).roundToInt())
            val x = area.left + (w - fw) / 2
            val y = area.top + (h - fh) / 2
            return Rect(x, y, x + fw, y + fh)
        }
    }
}

/** 미리보기와 단추들을 [Places] 가 정한 자리에 놓는다. */
class CameraLayout(
    context: Context,
    private val finder: View,
    private val top: EvenRow,
    private val controls: EvenRow,
    private val modes: ModeBar,
    private val zoom: View,
    /** 미리보기 위에 뜨는 것들: 새 버전 알림, 안내 말, 카운트다운 */
    private val banner: View,
    private val notice: View,
    private val center: View,
) : ViewGroup(context) {
    var aspect = 0.75f
        set(v) { if (field != v) { field = v; requestLayout() } }
    var inset: Insets = Insets.NONE
        set(v) { if (field != v) { field = v; requestLayout() } }

    private var places: Places? = null
    private var shaded = false

    init {
        for (v in listOf(finder, zoom, modes, top, controls, center, notice, banner)) addView(v)
        clipChildren = false
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        val p = Places.of(w, h, inset, aspect, modes.isVisible, resources.displayMetrics.density)
        places = p
        val along = if (p.side) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        top.orientation = along
        controls.orientation = along
        exactly(finder, p.finder)
        exactly(top, p.top)
        exactly(controls, p.controls)
        for (v in listOf(modes, zoom, banner, notice, center)) {
            measureChild(v, MeasureSpec.makeMeasureSpec(p.finder.width() - dp(12), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
        }
        setMeasuredDimension(w, h)
    }

    private fun exactly(v: View, r: Rect) = v.measure(
        MeasureSpec.makeMeasureSpec(r.width(), MeasureSpec.EXACTLY),
        MeasureSpec.makeMeasureSpec(r.height(), MeasureSpec.EXACTLY),
    )

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val p = places ?: return
        for ((v, at) in listOf(finder to p.finder, top to p.top, controls to p.controls)) v.layout(at.left, at.top, at.right, at.bottom)
        within(modes, p.modes)
        modes.over = Rect.intersects(p.modes, p.finder)
        val covers = !p.side && Rect.intersects(p.top, p.finder)
        if (covers != shaded) {
            shaded = covers
            top.background = if (covers) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x80000000.toInt(), 0)) else null
        }
        within(zoom, p.zoom)
        within(center, p.finder)
        // 설정 줄에 미리보기가 가려지는 화면에서는 그 아래에
        val under = max(p.finder.top, if (p.side) 0 else p.top.bottom) + dp(12)
        within(banner, Rect(p.finder.left, under, p.finder.right, under + banner.measuredHeight))
        val below = under + if (banner.isVisible) banner.measuredHeight + dp(8) else 0
        within(notice, Rect(p.finder.left, below, p.finder.right, below + notice.measuredHeight))
    }

    private fun within(v: View, r: Rect) {
        val x = r.left + (r.width() - v.measuredWidth) / 2
        val y = r.top + (r.height() - v.measuredHeight) / 2
        v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
    }
}

/** 칸을 똑같이 나눠 단추를 가운데에 놓는 줄. 가로 · 세로 어느 쪽으로도 선다. */
class EvenRow(context: Context, vararg items: View) : LinearLayout(context) {
    init {
        clipChildren = false
        for (item in items) addView(
            FrameLayout(context).apply {
                clipChildren = false
                addView(item, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            },
            LayoutParams(0, LayoutParams.MATCH_PARENT, 1f),
        )
    }

    override fun setOrientation(orientation: Int) {
        if (orientation == this.orientation) return
        super.setOrientation(orientation)
        for (cell in children) cell.layoutParams =
            if (orientation == HORIZONTAL) LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            else LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
    }
}
