package io.github.omokdie.mutecamera.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import io.github.omokdie.mutecamera.R
import io.github.omokdie.mutecamera.Zoom
import io.github.omokdie.mutecamera.ZoomStop

/** 배율 단추 줄 (.6 · 1x · 2 · 3) */
class ZoomBar(context: Context) : LinearLayout(context) {
    var onPick: (ZoomStop) -> Unit = {}
    private var stops = emptyList<ZoomStop>()
    private var active = -1
    private var value = 1f

    init {
        gravity = Gravity.CENTER
        background = round(0x59000000, dp(22).toFloat())
        val p = dp(3)
        setPadding(p, p, p, p)
    }

    fun show(stops: List<ZoomStop>) {
        if (stops == this.stops) return
        this.stops = stops
        removeAllViews()
        for (stop in stops) addView(
            context.label(12.5f, weight = 600).apply {
                isClickable = true
                isFocusable = true
                isSoundEffectsEnabled = false
                contentDescription = context.getString(R.string.zoom_to, stop.label)
                setOnClickListener { onPick(stop) }
            },
            LayoutParams(dp(38), dp(38)),
        )
        // 배율이 하나뿐이면 보여 줄 것이 없다 (당겨 찍는 동안만 나타남)
        active = -1
        value(value)
    }

    fun value(v: Float) {
        value = v
        val now = Zoom.active(stops, v)
        children { i, t ->
            val on = i == now
            t.text = if (on) "${Zoom.label(v)}x" else stops[i].label
            if (active != now) {
                t.background = ripple(round(if (on) 0x99000000.toInt() else Color.TRANSPARENT, dp(19).toFloat()), dp(19).toFloat())
                t.setTextColor(if (on) MINT else Color.WHITE)
            }
        }
        active = now
    }

    fun turn(degrees: Float) = children { _, t -> t.animate().rotation(degrees).setDuration(250).start() }

    private inline fun children(each: (Int, TextView) -> Unit) {
        for (i in 0 until childCount) each(i, getChildAt(i) as TextView)
    }
}

/** 글자로 고르는 줄 (사진 · HDR · 야간) */
class ModeBar(context: Context) : LinearLayout(context) {
    var onPick: (Int) -> Unit = {}
    private var labels = emptyList<String>()

    /** 미리보기 위에 겹쳐 놓이면 밝은 장면에서도 읽히게 뒤를 어둡게 */
    var over = false
        set(v) { if (field != v) { field = v; background = if (v) round(0x59000000, dp(17).toFloat()) else null } }

    init { gravity = Gravity.CENTER }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        for (side in listOf(15, 9, 5)) {                      // 좁은 화면(플립 커버)에서는 글자 사이를 좁힌다
            for (i in 0 until childCount) getChildAt(i).setPadding(dp(side), 0, dp(side), 0)
            super.onMeasure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), heightSpec)
            if (measuredWidth <= MeasureSpec.getSize(widthSpec)) return
        }
    }

    fun show(labels: List<String>, selected: Int) {
        if (labels != this.labels) {
            this.labels = labels
            removeAllViews()
            labels.forEachIndexed { i, text ->
                addView(context.label(14f, weight = 600, text = text).apply {
                    maxLines = 1
                    minHeight = dp(34)
                    isClickable = true
                    isFocusable = true
                    isSoundEffectsEnabled = false
                    setOnClickListener { onPick(i) }
                }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)))
            }
        }
        for (i in 0 until childCount) (getChildAt(i) as TextView).run {
            val on = i == selected
            isSelected = on
            setTextColor(if (on) 0xFF15181C.toInt() else Color.WHITE)
            background = ripple(round(if (on) Color.WHITE else Color.TRANSPARENT, dp(17).toFloat()), dp(17).toFloat())
        }
        visibility = if (labels.size > 1) View.VISIBLE else View.GONE
    }
}
