package io.github.omokdie.mutecamera.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.text.LineBreakConfig
import android.graphics.text.LineBreaker
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.view.children
import java.util.Locale

/** 화면을 만드는 데 쓰는 작은 도구들 */

const val MINT = 0xFF5CE8B8.toInt()
const val SHADE = 0x73000000

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dp(v: Int): Int = dp(v.toFloat())
fun View.dp(v: Int): Int = context.dp(v)
fun View.dp(v: Float): Int = context.dp(v)

fun round(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius }

/** 누르면 은은하게 번지는 바탕 */
fun ripple(content: GradientDrawable?, radius: Float, tint: Int = 0x40FFFFFF): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(tint), content, round(Color.WHITE, radius))

/**
 * '무음' 앱이므로 휴대폰의 터치 소리 설정이 켜져 있어도 이 앱의 단추에서는 소리가 나지 않게 한다.
 * (코드로 만든 뷰는 테마의 soundEffectsEnabled 를 읽지 않는 것이 있어 직접 끈다)
 */
fun View.silence() {
    isSoundEffectsEnabled = false
    if (this is ViewGroup) children.forEach { it.silence() }
}

/** 안드로이드 9+ 의 굵기 조절, 그 전에는 가장 가까운 글꼴 */
fun weight(w: Int): Typeface = when {
    Build.VERSION.SDK_INT >= 28 -> Typeface.create(Typeface.DEFAULT, w, false)
    w >= 600 -> Typeface.DEFAULT_BOLD
    w >= 500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
    else -> Typeface.DEFAULT
}

@SuppressLint("InlinedApi")          // 줄 바꿈 상수는 숫자로 박혀서 옛 안드로이드에서도 된다
fun Context.label(size: Float, color: Int = Color.WHITE, weight: Int = 500, text: CharSequence? = null) = TextView(this).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)     // 촬영 화면은 자리가 정해져 있어 글꼴 크기 설정을 따르지 않음
    setTextColor(color)
    typeface = weight(weight)
    includeFontPadding = false
    gravity = Gravity.CENTER
    breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
    keepWords()
    this.text = text
}

/** 줄을 바꿀 때 낱말 가운데("켜집/니다")가 아니라 띄어쓰기에서 (안드로이드 13+) */
fun TextView.keepWords() {
    textLocale = Locale.KOREAN                          // 휴대폰 언어가 달라도 이 앱의 글은 한국어
    if (Build.VERSION.SDK_INT >= 33) lineBreakWordStyle = LineBreakConfig.LINE_BREAK_WORD_STYLE_PHRASE
}

/** 대화창을 띄우고, 단추 소리와 줄 바꿈을 이 앱의 다른 화면과 같게 맞춘다. */
fun AlertDialog.Builder.open() {
    val dialog = show()
    dialog.window?.decorView?.silence()
    dialog.findViewById<TextView>(android.R.id.message)?.keepWords()
}

/** 아이콘 단추. 손가락이 닿는 곳은 48dp 이상 */
class IconButton(context: Context, @DrawableRes icon: Int, description: CharSequence) : ImageView(context) {
    init {
        setImageResource(icon)
        contentDescription = description
        scaleType = ScaleType.CENTER
        background = ripple(null, dp(24).toFloat())
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        isClickable = true
        isFocusable = true
    }

    /** 켜져 있으면 민트색 */
    fun lit(on: Boolean) = setColorFilter(if (on) MINT else Color.WHITE)
}

/** 테두리 안에 글자가 든 단추 (3:4 · 12M) */
class ChipButton(context: Context) : android.widget.FrameLayout(context) {
    private val text = context.label(12.5f, weight = 600)
    private val pad = dp(6)

    init {
        text.background = GradientDrawable().apply {
            cornerRadius = dp(7).toFloat()
            setStroke(dp(1.4f), Color.WHITE)
        }
        text.minWidth = dp(34)
        text.setPadding(pad, dp(5), pad, dp(5))
        addView(text, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        background = ripple(null, dp(24).toFloat())
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        isClickable = true
        isFocusable = true
    }

    fun show(label: String, description: CharSequence) {
        text.text = label
        contentDescription = description
    }
}
