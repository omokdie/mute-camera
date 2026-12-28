package io.github.omokdie.mutecamera

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.omokdie.mutecamera.ui.dp
import io.github.omokdie.mutecamera.ui.keepWords
import io.github.omokdie.mutecamera.ui.open
import io.github.omokdie.mutecamera.ui.ripple
import io.github.omokdie.mutecamera.ui.round
import io.github.omokdie.mutecamera.ui.silence
import io.github.omokdie.mutecamera.ui.weight

/** 설정 화면. 바꾸는 즉시 저장되고, 촬영 화면은 돌아왔을 때 달라진 것만 다시 적용한다. */
class SettingsActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var updater: Updater
    private lateinit var page: LinearLayout
    private lateinit var versionLine: TextView

    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(state)
        prefs = Prefs(this)
        updater = Updater(applicationContext, prefs)

        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(32))
        }
        val scroll = ScrollView(this).apply {
            // 넓은 화면에서는 가운데에 폰 폭만큼만
            addView(FrameLayout(context).apply {
                val wide = resources.displayMetrics.widthPixels > dp(640)
                addView(page, FrameLayout.LayoutParams(if (wide) dp(600) else MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            clipToPadding = false
        }
        val frame = FrameLayout(this).apply { addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, windowInsets ->
            val i = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, 0)              // 올린 글이 위의 시계와 겹치지 않게
            scroll.setPadding(0, 0, 0, i.bottom)                 // 아래는 단추 줄 뒤로 비쳐 지나간다
            windowInsets
        }
        fill()
        setContentView(frame)
        frame.silence()
    }

    private fun fill() {
        header()

        group(R.string.group_quality) {
            toggle(R.string.best_quality, { getString(if (it) R.string.best_quality_on else R.string.best_quality_off) }, prefs.bestQuality) { prefs.bestQuality = it }
            val hdr = hasUltraHdr()
            toggle(
                R.string.ultra_hdr, { getString(if (hdr) R.string.ultra_hdr_body else R.string.ultra_hdr_none) },
                hdr && prefs.ultraHdr, enabled = hdr,
            ) {
                prefs.ultraHdr = it
                if (it) prefs.forgetUltraHdrBroken()              // 다시 켜면 한 번 더 시도
            }
            toggle(R.string.mirror_selfie, { getString(R.string.mirror_selfie_body) }, prefs.mirrorSelfie) { prefs.mirrorSelfie = it }
        }
        group(R.string.group_shoot) {
            toggle(R.string.grid, { null }, prefs.grid) { prefs.grid = it }
            toggle(R.string.volume_shutter, { null }, prefs.volumeShutter) { prefs.volumeShutter = it }
            toggle(R.string.haptic, { getString(R.string.haptic_body) }, prefs.haptic) { prefs.haptic = it }
        }
        group(R.string.group_save) {
            toggle(R.string.own_album, { getString(if (it) R.string.own_album_on else R.string.own_album_off) }, prefs.ownAlbum) { prefs.ownAlbum = it }
        }
        group(R.string.group_trouble) {
            toggle(R.string.quiet_request, { getString(R.string.quiet_request_body) }, prefs.quietRequest) { prefs.quietRequest = it }
        }
        group(R.string.group_app) {
            toggle(R.string.auto_update, { getString(R.string.auto_update_body) }, prefs.autoUpdate) { prefs.autoUpdate = it }
            versionLine = action(R.string.check_now, versionText()) { checkNow() }
            action(R.string.diagnostics, getString(R.string.diagnostics_body)) { copyDiagnostics() }
            action(R.string.about, null) { about() }
        }
    }

    // ── 새 버전 ──

    private fun versionText(): String = updater.known()?.let { getString(R.string.version_new, it.version, BuildConfig.VERSION_NAME) }
        ?: getString(R.string.version_now, BuildConfig.VERSION_NAME)

    private fun checkNow() {
        updater.known()?.let { return MainActivity.showUpdate(this, updater, it) }
        versionLine.setText(R.string.checking)
        updater.check { ok ->
            if (isDestroyed) return@check
            val found = updater.known()
            versionLine.text = when {
                !ok -> getString(R.string.check_failed)
                found != null -> versionText()
                else -> getString(R.string.up_to_date, BuildConfig.VERSION_NAME)
            }
            if (ok && found != null) MainActivity.showUpdate(this, updater, found)
        }
    }

    private fun copyDiagnostics() {
        val text = Diagnostics.text(this, prefs)
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("뮤트 카메라 진단", text))
        // 안드로이드 13+ 는 복사했다는 표시를 시스템이 직접 띄운다
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun about() {
        AlertDialog.Builder(this)
            .setTitle("${getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}")
            .setMessage(R.string.about_body)
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton(R.string.source) { _, _ -> Updater.open(this, BuildConfig.RELEASES.removeSuffix("/releases")) }
            .open()
    }

    /** 카메라를 열지 않고 이 휴대폰이 울트라 HDR 촬영을 열어 주는지만 본다. */
    private fun hasUltraHdr(): Boolean = Build.VERSION.SDK_INT >= 34 && runCatching {
        val manager = getSystemService(CameraManager::class.java)
        manager.cameraIdList.any { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.outputFormats?.contains(android.graphics.ImageFormat.JPEG_R) == true
        }
    }.getOrDefault(false)

    // ── 줄 만들기 ──

    private fun text(size: Float, color: Int, weight: Int, text: CharSequence?) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(getColor(color))
        typeface = weight(weight)
        keepWords()
        this.text = text
    }

    private fun header() = page.addView(
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(20), dp(10))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_back)
                imageTintList = ColorStateList.valueOf(getColor(R.color.ink))
                scaleType = ImageView.ScaleType.CENTER
                background = ripple(null, dp(24).toFloat(), 0x33888888)
                contentDescription = getString(R.string.back)
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(text(21f, R.color.ink, 700, getString(R.string.settings)).apply { setPadding(dp(6), 0, 0, 0) })
        },
    )

    private fun group(title: Int, rows: LinearLayout.() -> Unit) {
        page.addView(
            text(13.5f, R.color.ink_soft, 600, getString(title)).apply { ViewCompat.setAccessibilityHeading(this, true) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(28), dp(18), dp(28), dp(8)) },
        )
        page.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = round(getColor(R.color.card), dp(24).toFloat())
                clipToOutline = true
                rows()
                for (i in childCount - 1 downTo 1) addView(
                    View(context).apply { setBackgroundColor(getColor(R.color.line)) }, i,
                    LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { setMargins(dp(22), 0, dp(22), 0) },
                )
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(10), 0, dp(10), 0) },
        )
    }

    private fun LinearLayout.row(title: Int, body: String?, onClick: (View) -> Unit): Pair<LinearLayout, TextView> {
        val detail = text(13.5f, R.color.ink_soft, 400, body).apply {
            setLineSpacing(0f, 1.15f)
            visibility = if (body == null) View.GONE else View.VISIBLE
        }
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(22), dp(13), dp(18), dp(13))
            background = ripple(null, 0f, 0x22888888)
            isClickable = true
            isFocusable = true
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(16.5f, R.color.ink, 500, getString(title)))
                addView(detail, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(3) })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            setOnClickListener(onClick)
        }
        addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return row to detail
    }

    private fun LinearLayout.toggle(title: Int, body: (Boolean) -> String?, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
        lateinit var switch: Switch
        val (row, detail) = row(title, body(on)) { switch.toggle() }
        switch = Switch(this@SettingsActivity).apply {
            isChecked = on
            isEnabled = enabled
            isClickable = false                                   // 줄 어디를 눌러도 되게 줄이 대신 받는다
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setTrackResource(R.drawable.switch_track)
            setThumbResource(R.drawable.switch_thumb)
            background = null
            setOnCheckedChangeListener { _, v ->
                change(v)
                detail.text = body(v)
                ViewCompat.setStateDescription(row, stateText(v))
            }
        }
        ViewCompat.setStateDescription(row, stateText(on))
        row.isEnabled = enabled
        row.alpha = if (enabled) 1f else 0.55f
        row.addView(switch, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(14) })
    }

    private fun stateText(on: Boolean) = getString(if (on) R.string.state_on else R.string.state_off)

    private fun LinearLayout.action(title: Int, body: String?, run: () -> Unit): TextView {
        val (row, detail) = row(title, body) { run() }
        row.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron)
            imageTintList = ColorStateList.valueOf(getColor(R.color.ink_soft))
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(10) })
        return detail
    }
}
