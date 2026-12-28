package io.github.omokdie.mutecamera

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.graphics.scale
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import io.github.omokdie.mutecamera.ui.CameraLayout
import io.github.omokdie.mutecamera.ui.ChipButton
import io.github.omokdie.mutecamera.ui.EvenRow
import io.github.omokdie.mutecamera.ui.FinderOverlay
import io.github.omokdie.mutecamera.ui.IconButton
import io.github.omokdie.mutecamera.ui.ModeBar
import io.github.omokdie.mutecamera.ui.SHADE
import io.github.omokdie.mutecamera.ui.ShutterButton
import io.github.omokdie.mutecamera.ui.ZoomBar
import io.github.omokdie.mutecamera.ui.dp
import io.github.omokdie.mutecamera.ui.label
import io.github.omokdie.mutecamera.ui.open
import io.github.omokdie.mutecamera.ui.ripple
import io.github.omokdie.mutecamera.ui.round
import io.github.omokdie.mutecamera.ui.silence
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** 촬영 화면 */
class MainActivity : ComponentActivity(), CameraEngine.Events {
    private lateinit var prefs: Prefs
    private lateinit var saver: PhotoSaver
    private lateinit var updater: Updater
    private lateinit var engine: CameraEngine

    private lateinit var root: FrameLayout
    private lateinit var layout: CameraLayout
    private lateinit var preview: PreviewView
    private lateinit var cover: ImageView
    private lateinit var glass: FinderOverlay
    private lateinit var trouble: TextView
    private lateinit var flash: IconButton
    private lateinit var timer: IconButton
    private lateinit var ratio: ChipButton
    private lateinit var size: ChipButton
    private lateinit var gear: IconButton
    private lateinit var thumb: ImageView
    private lateinit var shutter: ShutterButton
    private lateinit var flip: IconButton
    private lateinit var zoom: ZoomBar
    private lateinit var modes: ModeBar
    private lateinit var notice: TextView
    private lateinit var count: TextView
    private lateinit var banner: LinearLayout
    private lateinit var bannerText: TextView
    private lateinit var nightHint: TextView
    private lateinit var flashSheet: View
    private var welcome: View? = null

    private val handler = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private var started = false
    private var last: Uri? = null
    private var turn = 0f
    private var applied = ""

    // ── 시작 · 끝 ──

    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(state)
        allowTurning()
        prefs = Prefs(this)
        saver = PhotoSaver(applicationContext)
        updater = Updater(applicationContext, prefs)
        if (Build.VERSION.SDK_INT >= 30) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        build()
        setContentView(root)
        root.silence()
        engine = CameraEngine(this, preview, prefs, saver, screenFlash, this)
        followDisplay()
        preview.previewStreamState.observe(this) { if (it == PreviewView.StreamState.STREAMING) onStreaming() }
        if (allowed()) begin(intent) else showWelcome()
    }

    private fun begin(intent: Intent?) {
        started = true
        applied = look()
        engine.wantFront = intent?.getBooleanExtra(EXTRA_FRONT, false) == true
        engine.start()
        stayAwake()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (started && intent.hasExtra(EXTRA_FRONT)) engine.lookFront(intent.getBooleanExtra(EXTRA_FRONT, false))
    }

    override fun onStart() {
        super.onStart()
        loadLatest()
    }

    override fun onResume() {
        super.onResume()
        if (!started && allowed()) {                       // 설정에서 권한을 켜고 돌아옴
            hideWelcome()
            begin(intent)
        }
        hideBars()
        tilt.enable()
        stayAwake()
        glass.grid = prefs.grid
        if (started && applied != look()) {                // 설정 화면에서 바꾸고 돌아옴
            applied = look()
            engine.bind()
        }
        showBanner()
        updater.checkIfDue { if (!isDestroyed) showBanner() }
    }

    override fun onPause() {
        super.onPause()
        tilt.disable()
        cancelTimer()
        burst = null
        shutter.count = 0
        handler.removeCallbacks(sleep)
        glass.clearFocus(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        loader.shutdown()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        allowTurning()
        glass.clearFocus(false)
        if (!tilt.canDetectOrientation()) followDisplay()
        turnIcons(false)
        // 화면이 돌아가면 미리보기의 가로세로도 바뀐다. 새 방향이 반영된 다음 차례에
        root.post { if (!isDestroyed) engine.displayTurned() }
    }

    /** 폰은 세로로 고정하고 아이콘만 돌린다(카메라 앱들이 하듯). 태블릿 · 펼친 폴드는 화면째 돌아간다. */
    @SuppressLint("SourceLockedOrientationActivity")
    private fun allowTurning() {
        requestedOrientation = if (resources.configuration.smallestScreenWidthDp < 600) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    private fun hideBars() = WindowCompat.getInsetsController(window, root).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.statusBars())
    }

    /** 바뀌면 카메라를 다시 연결해야 하는 설정들 */
    private fun look() = "${prefs.bestQuality} ${prefs.ultraHdr} ${prefs.mirrorSelfie} ${prefs.quietRequest}"

    // ── 화면 켜 두기: 만지지 않고 2분이 지나면 휴대폰의 화면 꺼짐 시간을 따른다 ──

    private val sleep = Runnable { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    private fun stayAwake() {
        if (!started) return
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handler.removeCallbacks(sleep)
        handler.postDelayed(sleep, 2 * 60 * 1000L)
    }

    override fun onUserInteraction() = stayAwake()

    // ── 화면 만들기 ──

    @SuppressLint("ClickableViewAccessibility")
    private fun build() {
        preview = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER          // 1:1 은 3:4 미리보기의 가운데
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        cover = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; isVisible = false }
        glass = FinderOverlay(this).apply {
            onFocus = { x, y, hold ->
                engine.focus(x, y) { focused(it) }
                if (hold) say(R.string.focus_locked)
                canExpose = engine.exposureRange.let { it.first < it.last }
            }
            onExposure = { v ->
                val r = engine.exposureRange
                engine.expose((if (v >= 0) v * r.last else -v * r.first).roundToInt())
            }
            onRelease = { engine.unfocus() }
            onZoom = { engine.zoomBy(it) }
            onZoomEnd = { engine.zoomDone() }
        }
        trouble = label(15f).apply {
            val p = dp(28)
            setPadding(p, p, p, p)
            setLineSpacing(0f, 1.35f)
            isVisible = false
            setOnClickListener { if (started) engine.bind() }
        }
        val finder = FrameLayout(this).apply {
            for (v in listOf<View>(preview, cover, glass, trouble)) addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }

        flash = IconButton(this, R.drawable.ic_flash_off, "").apply { setOnClickListener { cycleFlash() } }
        timer = IconButton(this, R.drawable.ic_timer, "").apply { setOnClickListener { cycleTimer() } }
        ratio = ChipButton(this).apply { setOnClickListener { cycleRatio() } }
        size = ChipButton(this).apply { setOnClickListener { cycleSize() } }
        gear = IconButton(this, R.drawable.ic_settings, getString(R.string.settings)).apply {
            setOnClickListener { startActivity(Intent(context, SettingsActivity::class.java)) }
        }
        val top = EvenRow(this, flash, timer, ratio, size, gear)

        thumb = ImageView(this).apply {
            minimumWidth = dp(54); minimumHeight = dp(54)
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(R.drawable.ic_photo)
            background = round(0xFF1C1F24.toInt(), dp(27).toFloat())
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
            }
            clipToOutline = true
            foreground = ripple(round(Color.TRANSPARENT, dp(27).toFloat()).apply { setStroke(dp(1.5f), 0x59FFFFFF) }, dp(27).toFloat())
            contentDescription = getString(R.string.open_gallery)
            isClickable = true
            isFocusable = true
            setOnClickListener { openPhoto() }
        }
        shutter = ShutterButton(this).apply {
            contentDescription = getString(R.string.shutter)
            onTap = { press() }
            onHold = { startBurst() }
            onRelease = { burst = null }
        }
        flip = IconButton(this, R.drawable.ic_flip, getString(R.string.flip)).apply {
            minimumWidth = dp(54); minimumHeight = dp(54)
            background = ripple(round(0xFF1C1F24.toInt(), dp(27).toFloat()), dp(27).toFloat())
            setOnClickListener { changing { engine.flip() } }
        }
        val controls = EvenRow(this, thumb, shutter, flip)

        zoom = ZoomBar(this).apply {
            isVisible = false
            onPick = { stop -> if (engine.isLens(stop)) engine.zoomTo(stop) else changing { engine.zoomTo(stop) } }
        }
        modes = ModeBar(this).apply {
            isVisible = false
            onPick = { i -> engine.finder?.modes?.getOrNull(i)?.let { changing { engine.changeMode(it) } } }
        }
        notice = label(13f).apply {
            background = round(SHADE, dp(17).toFloat())
            setPadding(dp(16), dp(9), dp(16), dp(9))
            alpha = 0f
        }
        count = label(120f, weight = 300).apply { setShadowLayer(dp(8).toFloat(), 0f, 0f, 0x66000000); isVisible = false }
        bannerText = label(13f, weight = 600).apply {
            setPadding(dp(16), 0, dp(4), 0)
            minHeight = dp(38)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_download, 0, 0, 0)
            compoundDrawablePadding = dp(6)
        }
        banner = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = ripple(round(0xE60E9F6E.toInt(), dp(19).toFloat()), dp(19).toFloat())
            isVisible = false
            isClickable = true
            setOnClickListener { updater.known()?.let { showUpdate(this@MainActivity, updater, it) } }
            addView(bannerText, LinearLayout.LayoutParams(WRAP_CONTENT, dp(38)))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_close)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(9), dp(9), dp(12), dp(9))
                contentDescription = getString(R.string.update_dismiss)
                isClickable = true
                setOnClickListener {
                    updater.known()?.let(updater::dismiss)
                    showBanner()
                }
            }, LinearLayout.LayoutParams(dp(42), dp(38)))
        }
        nightHint = label(13f, weight = 600, text = getString(R.string.night_hint)).apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_night, 0, 0, 0)
            compoundDrawablePadding = dp(6)
            setPadding(dp(14), dp(6), dp(16), dp(6))
            background = ripple(round(SHADE, dp(18).toFloat()), dp(18).toFloat())
            isVisible = false
            setOnClickListener { changing { engine.changeMode(Mode.NIGHT) } }
        }
        // 배율 줄 위에 야간 안내
        val lower = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            clipChildren = false
            addView(nightHint, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = dp(10) })
            addView(zoom, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        layout = CameraLayout(this, finder, top, controls, modes, lower, banner, notice, count)

        flashSheet = View(this).apply { setBackgroundColor(Color.WHITE); isVisible = false; isClickable = true }
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(layout, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(flashSheet, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, windowInsets ->
            val i = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            layout.inset = Insets.of(i.left, max(i.top, dp(6)), i.right, i.bottom)
            welcome?.setPadding(i.left, i.top, i.right, i.bottom)
            windowInsets
        }
        showFlash()
        showTimer()
        (prefs.ratio ?: Ratio.R4_3).label.let { ratio.show(it, getString(R.string.ratio_is, it)) }
        size.show("12M", "")
        size.alpha = 0f                                            // 카메라가 알려 줄 때까지
    }

    // ── 카메라가 알려 주는 것 ──

    override fun onFinder(finder: Finder) {
        layout.aspect = if (finder.sideways) finder.ratio.short.toFloat() / finder.ratio.long else finder.ratio.long.toFloat() / finder.ratio.short
        ratio.show(finder.ratio.label, getString(R.string.ratio_is, finder.ratio.label))
        size.show(finder.size.label, sizeText(finder.size))
        if (size.alpha == 0f) size.animate().alpha(1f).start()
        flip.isVisible = finder.canFlip
        zoom.show(finder.stops)
        zoom.isVisible = finder.stops.size > 1
        modes.show(finder.modes.map { getString(MODE_NAMES.getValue(it)) }, finder.modes.indexOf(finder.mode))
        glass.clearFocus(false)
        showFlash()
        if (finder.mode != Mode.PHOTO) nightHint.isVisible = false
        turnIcons(false)
        root.silence()
    }

    override fun onZoom(value: Float) = zoom.value(value)

    override fun onNightHint(dark: Boolean) {
        val f = engine.finder
        nightHint.isVisible = dark && f?.mode == Mode.PHOTO && Mode.NIGHT in f.modes
    }

    override fun onTrouble(message: Int?) {
        trouble.isVisible = message != null
        if (message != null) {
            trouble.setText(message)
            cover.isVisible = false
        }
    }

    override fun onNotice(message: Int) = say(message)

    private fun onStreaming() {
        trouble.isVisible = false
        if (cover.isVisible) cover.animate().alpha(0f).setDuration(180).withEndAction { cover.isVisible = false; cover.setImageDrawable(null) }.start()
        engine.findModes()
    }

    /** 렌즈 · 방식을 바꾸는 동안 까만 화면 대신 마지막 장면을 흐리게 보여 준다. */
    private fun changing(change: () -> Unit) {
        cancelTimer()
        if (burst != null || busy) return
        val shot = runCatching { preview.bitmap }.getOrNull()
        if (shot != null && shot.width > 0) {
            // 아주 작게 줄였다가 늘리면 흐려진다
            cover.setImageBitmap(shot.scale(max(1, shot.width / 28), max(1, shot.height / 28)))
            cover.animate().cancel()
            cover.alpha = 1f
            cover.isVisible = true
        }
        change()
    }

    // ── 설정 줄 ──

    private fun cycleFlash() {
        val f = engine.finder ?: return
        if (f.mode != Mode.PHOTO) return
        prefs.flash = when {
            // 전구가 없는 앞 카메라는 화면을 밝히는 것뿐이라 켬/끔만
            f.front && !f.hasFlash -> if (prefs.flash == Flash.ON) Flash.OFF else Flash.ON
            else -> Flash.entries[(prefs.flash.ordinal + 1) % Flash.entries.size]
        }
        engine.applyFlash()
        showFlash()
        say(flashText())
    }

    private fun flashNow(): Flash {
        val f = engine.finder ?: return prefs.flash
        return when {
            f.mode != Mode.PHOTO -> Flash.OFF
            f.front && !f.hasFlash && prefs.flash == Flash.AUTO -> Flash.OFF
            else -> prefs.flash
        }
    }

    private fun flashText() = when (flashNow()) {
        Flash.OFF -> R.string.flash_off
        Flash.AUTO -> R.string.flash_auto
        Flash.ON -> if (engine.finder?.run { front && !hasFlash } == true) R.string.flash_screen else R.string.flash_on
    }

    private fun showFlash() {
        if (!::engine.isInitialized) return
        val now = flashNow()
        flash.setImageResource(when (now) { Flash.OFF -> R.drawable.ic_flash_off; Flash.AUTO -> R.drawable.ic_flash_auto; Flash.ON -> R.drawable.ic_flash_on })
        flash.lit(now == Flash.ON)
        flash.contentDescription = getString(flashText())
        val f = engine.finder
        val usable = f == null || f.mode == Mode.PHOTO && (f.hasFlash || f.front)
        flash.isEnabled = usable
        flash.alpha = if (usable) 1f else 0.35f
    }

    private fun cycleTimer() {
        prefs.timer = when (prefs.timer) { 0 -> 3; 3 -> 10; else -> 0 }
        showTimer()
        say(timerText())
    }

    private fun timerText() = if (prefs.timer == 0) getString(R.string.timer_off) else getString(R.string.timer_on, prefs.timer)

    private fun showTimer() {
        timer.setImageResource(when (prefs.timer) { 0 -> R.drawable.ic_timer; 3 -> R.drawable.ic_timer_3; else -> R.drawable.ic_timer_10 })
        timer.lit(prefs.timer > 0)
        timer.contentDescription = timerText()
    }

    private fun cycleRatio() {
        val f = engine.finder ?: return
        if (f.ratios.size < 2 || busy) return
        changing { engine.changeRatio(f.ratios[(f.ratios.indexOf(f.ratio) + 1) % f.ratios.size]) }
    }

    private fun cycleSize() {
        val f = engine.finder ?: return
        if (busy) return
        if (f.sizes.size < 2 || f.mode != Mode.PHOTO) return say(getString(R.string.size_only, f.size.width, f.size.height))
        changing { engine.changeSize(f.sizes[(f.sizes.indexOf(f.size) + 1) % f.sizes.size]) }
        engine.finder?.let { say(sizeText(it.size)) }
    }

    private fun sizeText(s: PhotoSize) = getString(R.string.size_is, s.label, s.width, s.height)

    // ── 짧은 안내 말 ──

    private fun say(message: Int) = say(getString(message))
    private val quiet = Runnable { notice.animate().alpha(0f).setDuration(200).start() }
    private fun say(message: String, ms: Long = 1700) {
        notice.text = message
        notice.contentDescription = message
        handler.removeCallbacks(quiet)
        notice.animate().alpha(1f).setDuration(120).start()
        handler.postDelayed(quiet, ms)
    }

    // ── 찍기 ──

    private var inFlight = 0
    private var ticking = 0
    private var burst: Burst? = null
    private val busy get() = inFlight > 0

    private class Burst(val at: Long) { var next = 1; var waiting = false }

    private fun press() {
        when {
            ticking > 0 -> cancelTimer()
            !started || welcome != null -> Unit
            prefs.timer > 0 -> { ticking = prefs.timer; tick() }
            else -> take()
        }
    }

    private fun tick() {
        if (ticking == 0) {
            glass.keep = false
            count.isVisible = false
            shutter.stop = false
            shutter.contentDescription = getString(R.string.shutter)
            return take()
        }
        glass.keep = true
        shutter.stop = true
        shutter.contentDescription = getString(R.string.shutter_cancel)
        count.text = "$ticking"
        count.isVisible = true
        count.scaleX = 1.25f; count.scaleY = 1.25f; count.alpha = 0.2f
        count.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).withLayer().start()
        ticking--
        handler.postDelayed(ticker, 1000)
    }
    private val ticker = Runnable(::tickOn)
    private fun tickOn() = tick()

    private fun cancelTimer() {
        if (ticking == 0 && !shutter.stop) return
        handler.removeCallbacks(ticker)
        ticking = 0
        glass.keep = false
        count.isVisible = false
        shutter.stop = false
        shutter.contentDescription = getString(R.string.shutter)
    }

    private fun take(burst: Burst? = null) {
        // 저장이 밀렸을 때 계속 받으면 메모리가 모자라 앱이 꺼질 수 있다
        if (burst == null && (inFlight >= 3 || engine.saving.get() >= MAX_SAVING)) return
        inFlight++
        burst?.waiting = true
        val slow = Runnable { if (this.burst == null && busy) shutter.progress = shutter.progress ?: -1 }
        handler.postDelayed(slow, 500)
        if (engine.mode != Mode.PHOTO) say(getString(R.string.hold_still), 2500)
        val at = burst?.at ?: System.currentTimeMillis()
        engine.shoot(at, burst?.next ?: 0, object : CameraEngine.Shot {
            override fun started() {
                glass.blink()
                if (prefs.haptic) shutter.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }

            override fun progress(percent: Int) {
                if (percent in 1..99) shutter.progress = percent
            }

            override fun captured() = finished()

            override fun saved(photo: Saved) {
                last = photo.uri
                photo.thumbnail?.let { showThumb(it, true) }
                pump()
            }

            override fun failed(message: Int) {
                this@MainActivity.burst = null
                finished()
                say(getString(message), 3000)
            }

            private var over = false
            private fun finished() {
                if (over) return                              // 받은 뒤 저장에서 실패하면 두 번 온다
                over = true
                handler.removeCallbacks(slow)
                inFlight--
                burst?.waiting = false
                if (!busy) shutter.progress = null
                pump()
            }
        })
        if (burst != null) {
            shutter.count = burst.next
            burst.next++
        }
    }

    /** 셔터를 누르고 있는 동안 연속 촬영 */
    private fun startBurst(): Boolean {
        if (prefs.timer > 0 || busy || !started || engine.mode != Mode.PHOTO || engine.finder == null) return false
        burst = Burst(System.currentTimeMillis())
        pump()
        return true
    }

    private fun pump() {
        val b = burst ?: run { if (shutter.count > 0 && !busy) handler.postDelayed({ if (burst == null) shutter.count = 0 }, 500); return }
        if (b.next > MAX_BURST) { burst = null; return }
        if (!b.waiting && engine.saving.get() < MAX_SAVING) take(b)
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean = when {
        shutterKey(code) -> { if (event.repeatCount == 0) press(); true }
        else -> super.onKeyDown(code, event)
    }

    // 떼는 신호까지 먹어야 음량 화면이나 '삑' 소리가 나지 않는다
    override fun onKeyUp(code: Int, event: KeyEvent): Boolean = shutterKey(code) || super.onKeyUp(code, event)

    private fun shutterKey(code: Int) = started && when (code) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> prefs.volumeShutter
        KeyEvent.KEYCODE_CAMERA -> true
        else -> false
    }

    /** 전구가 없는 앞 카메라: 화면 전체를 하얗고 가장 밝게 */
    private val screenFlash = object : ImageCapture.ScreenFlash {
        override fun apply(expirationTimeMillis: Long, listener: ImageCapture.ScreenFlashListener) {
            flashSheet.isVisible = true
            brightness(1f)
            handler.postDelayed({ listener.onCompleted() }, 300)       // 화면이 실제로 밝아질 시간
        }

        override fun clear() {
            flashSheet.isVisible = false
            brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }

        private fun brightness(v: Float) { window.attributes = window.attributes.apply { screenBrightness = v } }
    }

    // ── 찍은 사진 ──

    private fun loadLatest() {
        if (!started) return
        loader.execute {
            val uri = saver.latest() ?: return@execute
            if (uri == last) return@execute
            val small = saver.thumbnail(uri, CameraEngine.THUMBNAIL) ?: return@execute
            handler.post { if (!isDestroyed && !busy && engine.saving.get() == 0) { last = uri; showThumb(small, false) } }
        }
    }

    private fun showThumb(small: Bitmap, animated: Boolean) {
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.setImageBitmap(small)
        thumb.contentDescription = getString(R.string.open_photo)
        thumb.layoutParams = thumb.layoutParams.apply { width = dp(54); height = dp(54) }
        if (animated) {
            thumb.scaleX = 0.7f; thumb.scaleY = 0.7f
            thumb.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(ShutterButton.EASE).start()
        }
    }

    private fun openPhoto() {
        val uri = last
        val intent = if (uri != null) Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        else Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            say(R.string.no_gallery)
        }
    }

    // ── 폰을 든 방향 ──

    /** 화면이 돌아가 있는 각도 (폰을 시계 방향으로 돌린 만큼) */
    private fun displayTurn() = when (ContextCompat.getDisplayOrDefault(this).rotation) {
        Surface.ROTATION_90 -> 270
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 90
        else -> 0
    }

    private fun surfaceRotation(turned: Int) = when (turned) {
        90 -> Surface.ROTATION_270
        180 -> Surface.ROTATION_180
        270 -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }

    private var held = 0
    private val tilt by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                // 비스듬할 때 왔다 갔다 하지 않게, 60° 넘게 기울었을 때만 바꾼다
                if (abs((degrees - held + 540) % 360 - 180) < 60) return
                held = (degrees + 45) / 90 * 90 % 360
                engine.turned(surfaceRotation(held))
                turnIcons(true)
            }
        }
    }

    /** 기울기를 아직 모를 때(막 켰을 때 · 센서가 없는 기기)는 화면이 돌아간 대로 들고 있다고 본다. */
    private fun followDisplay() {
        held = displayTurn()
        engine.turned(surfaceRotation(held))
    }

    private fun turnIcons(animated: Boolean) {
        val to = ((displayTurn() - held) % 360 + 540) % 360 - 180f
        if (to == turn && animated) return
        turn = to
        glass.turn = to
        for (v in listOf<View>(flash, timer, ratio, size, gear, thumb, flip, count)) {
            val from = v.rotation
            val target = from + ((to - from) % 360 + 540) % 360 - 180          // 가까운 쪽으로 돈다
            if (animated) v.animate().rotation(target).setDuration(250).start() else v.rotation = to
        }
        zoom.turn(to)
    }

    // ── 새 버전 ──

    private fun showBanner() {
        val release = if (welcome == null) updater.banner() else null
        banner.isVisible = release != null
        if (release != null) bannerText.text = getString(R.string.update_banner, release.version)
    }

    // ── 처음 화면 · 권한 ──

    private val needed = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    private fun allowed() = needed.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        prefs.welcomed = true
        if (allowed()) {
            if (!started) { hideWelcome(); begin(intent) }
        } else showWelcome()
    }

    private fun showWelcome() {
        hideWelcome()
        layout.isVisible = false
        val first = !prefs.welcomed
        // 두 번 거절하면 안드로이드가 더는 묻지 않으므로 설정 화면으로 보낸다
        val blocked = !first && needed.none { ActivityCompat.shouldShowRequestPermissionRationale(this, it) }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            isClickable = true
        }
        val big = resources.configuration.fontScale.coerceIn(1f, 1.4f)      // 여기는 읽는 화면이라 글자 크기 설정을 따른다
        fun text(size: Float, color: Int, weight: Int, id: Int, below: Int) = page.addView(
            label(size * big, color, weight, getString(id)).apply { setLineSpacing(0f, 1.4f) },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(dp(32), 0, dp(32), dp(below)) },
        )
        page.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(dp(92), dp(92)).apply { bottomMargin = dp(28) })
        if (first) {
            text(24f, Color.WHITE, 700, R.string.intro_title, 14)
            text(15f, 0xFFB9C0C9.toInt(), 400, R.string.intro_body, 18)
            text(14f, 0xFFB9C0C9.toInt(), 600, R.string.intro_consent, 36)
        } else {
            text(22f, Color.WHITE, 700, R.string.permission_title, 14)
            text(15f, 0xFFB9C0C9.toInt(), 400, if (needed.size > 1) R.string.permission_body_storage else R.string.permission_body, 36)
        }
        page.addView(
            label(16f * big, 0xFF0C0D10.toInt(), 700, getString(if (first) R.string.intro_start else if (blocked) R.string.permission_settings else R.string.permission_allow)).apply {
                background = ripple(round(Color.WHITE, dp(27).toFloat()), dp(27).toFloat(), 0x33000000)
                minHeight = dp(54)
                setPadding(dp(40), 0, dp(40), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (blocked) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                    else ask.launch(needed.toTypedArray())
                }
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, dp(54)),
        )
        page.silence()
        welcome = page
        root.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        ViewCompat.requestApplyInsets(root)
    }

    private fun hideWelcome() {
        welcome?.let(root::removeView)
        welcome = null
        layout.isVisible = true
    }

    companion object {
        const val EXTRA_FRONT = "front"
        private const val MAX_BURST = 30
        private const val MAX_SAVING = 4
        private val MODE_NAMES = mapOf(Mode.PHOTO to R.string.mode_photo, Mode.HDR to R.string.mode_hdr, Mode.NIGHT to R.string.mode_night)

        /** 새 버전 안내 창 (촬영 화면과 설정 화면에서 함께 쓴다) */
        fun showUpdate(from: android.app.Activity, updater: Updater, release: Release) {
            val body = listOf(release.notes, from.getString(R.string.update_how)).filter { it.isNotEmpty() }.joinToString("\n\n")
            AlertDialog.Builder(from)
                .setTitle(from.getString(R.string.update_title, release.version))
                .setMessage(body)
                .setPositiveButton(R.string.update_get) { _, _ ->
                    if (!updater.download(release)) android.widget.Toast.makeText(from, R.string.no_browser, android.widget.Toast.LENGTH_LONG).show()
                }
                .setNegativeButton(R.string.update_later, null)
                .open()
        }
    }
}
