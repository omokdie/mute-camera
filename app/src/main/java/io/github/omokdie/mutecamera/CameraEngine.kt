package io.github.omokdie.mutecamera

import android.animation.ValueAnimator
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.camera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.NightModeIndicator
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionSessionConfig
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ln
import kotlin.math.pow

/** 찍는 방식. HDR · 야간은 휴대폰 회사가 넣어 둔 처리(Camera Extensions)를 그대로 쓴다. */
enum class Mode(val extension: Int) {
    PHOTO(ExtensionMode.NONE), HDR(ExtensionMode.HDR), NIGHT(ExtensionMode.NIGHT)
}

/** 지금 연결된 카메라의 모습. 화면은 이것만 보고 그린다. */
data class Finder(
    val front: Boolean,
    val canFlip: Boolean,
    val mode: Mode,
    val modes: List<Mode>,
    val ratio: Ratio,
    val ratios: List<Ratio>,
    val size: PhotoSize,
    val sizes: List<PhotoSize>,
    val stops: List<ZoomStop>,
    /** 뒤 카메라의 플래시 전구를 쓸 수 있는가 */
    val hasFlash: Boolean,
    /** 센서가 화면에 대해 누워 있는가 (폰을 세로로 들면 보통 true) */
    val sideways: Boolean,
)

/** 저장이 끝난 사진 */
class Saved(val uri: Uri, val thumbnail: android.graphics.Bitmap?)

/**
 * 카메라를 연결하고, 찍고, 저장한다.
 *
 * **소리가 나지 않는 이유**: 안드로이드가 억지로 내는 셔터 소리는 옛 카메라 방식(android.hardware.Camera)의 takePicture 에만
 * 붙어 있다. 여기서 쓰는 CameraX(Camera2)는 소리를 앱이 직접 틀어야 나는데, 이 앱은 틀지 않는다.
 *
 * **화질이 그대로인 이유**: 화면을 갈무리하거나 동영상에서 한 장을 뽑는 것이 아니라 진짜 '사진 찍기'를 요청하고,
 * 카메라(ISP)가 만들어 준 JPEG 바이트를 풀었다 다시 압축하지 않고 그대로 저장한다.
 */
class CameraEngine(
    private val owner: ComponentActivity,
    private val view: PreviewView,
    private val prefs: Prefs,
    private val saver: PhotoSaver,
    private val screenFlash: ImageCapture.ScreenFlash,
    private val events: Events,
) {
    interface Events {
        fun onFinder(finder: Finder)
        fun onZoom(value: Float)
        fun onNightHint(dark: Boolean)
        /** 카메라를 못 쓰는 동안 보여 줄 말. null 이면 다시 됨 */
        fun onTrouble(message: Int?)
        fun onNotice(message: Int)
    }

    interface Shot {
        /** 셔터가 열린 순간 (화면을 깜빡일 때) */
        fun started()
        /** 야간처럼 오래 걸리는 촬영의 진행 0~100 */
        fun progress(percent: Int)
        /** 카메라에서 사진을 받음 = 다음 장을 찍어도 됨 */
        fun captured()
        fun saved(photo: Saved)
        fun failed(message: Int)
    }

    /** 처음부터 셀카로 열기 (앱 아이콘을 길게 눌러 '셀카') */
    var wantFront = false
    var front = false
        private set
    var mode = Mode.PHOTO
        private set
    var finder: Finder? = null
        private set

    private var lensId: String? = null
    private var bound: String? = null
    private var provider: ProcessCameraProvider? = null
    private var extensions: ExtensionsManager? = null
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var ultraHdrOn = false
    private var rotation = Surface.ROTATION_0
    private var zoomAnimator: ValueAnimator? = null
    private var pendingZoom: Float? = null

    private val main = ContextCompat.getMainExecutor(owner)

    /**
     * 카메라의 수명. 화면(액티비티)을 그대로 따라가되, 찍는 중에 떠나면 그 사진을 받을 때까지만 조금 더 산다.
     * 셔터를 누르자마자 화면을 끄거나 홈으로 나가도 사진이 남는다.
     */
    private val life = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }
    private val handler = Handler(Looper.getMainLooper())
    private var taking = 0
    private var letGo = false
    private var screen = Lifecycle.State.INITIALIZED
    private val catchUp = Runnable { life.lifecycle.currentState = screen }

    private fun follow(state: Lifecycle.State) {
        screen = state
        handler.removeCallbacks(catchUp)
        if (taking == 0 || state.isAtLeast(Lifecycle.State.STARTED)) catchUp.run()
        else handler.postDelayed(catchUp, LINGER)
    }

    /** 카메라에서 사진을 받음(또는 실패) = 이 장 때문에 카메라를 붙들 까닭이 없어짐 */
    private fun taken() {
        taking--
        if (taking > 0) return
        if (letGo) unfocus()
        if (!screen.isAtLeast(Lifecycle.State.STARTED)) follow(screen)
    }

    init {
        owner.lifecycle.addObserver(LifecycleEventObserver { _, event -> follow(event.targetState) })
    }

    private val facts = HashMap<String, Facts>()
    private val lenses = HashMap<Boolean, List<Lens>>()
    private val modes = HashMap<String, List<Mode>>()

    /** 카메라가 알려 주는 것 중 바뀌지 않는 것들 */
    private class Facts(info: CameraInfo) {
        val chars: CameraCharacteristics = Camera2Interop.getCameraCharacteristics(info)
        val sizes: List<PhotoSize> = jpegSizes(chars)
        val sensorPixels = chars.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            ?.let { it.width.toLong() * it.height } ?: 0L
        val ratios = PhotoSizes.ratios(sizes, sensorPixels).ifEmpty { listOf(Ratio.R4_3) }
        /** 울트라 HDR 로도 찍을 수 있는 크기들. 안 되는 카메라는 비어 있음 */
        val ultraHdr: List<PhotoSize> =
            if (Build.VERSION.SDK_INT >= 34 && ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR in ImageCapture.getImageCaptureCapabilities(info).supportedOutputFormats)
                jpegSizes(chars, ImageFormat.JPEG_R)
            else emptyList()
    }

    fun start() {
        val future = ProcessCameraProvider.getInstance(owner)
        future.addListener({
            if (owner.isDestroyed) return@addListener
            try {
                provider = future.get()
                front = if (wantFront) has(CameraSelector.DEFAULT_FRONT_CAMERA) else !has(CameraSelector.DEFAULT_BACK_CAMERA)
                bind()
            } catch (e: Exception) {
                Log.e(TAG, "카메라를 준비하지 못함", e)
                events.onTrouble(R.string.trouble_none)
            }
        }, main)
    }

    private fun has(selector: CameraSelector) = provider?.hasCamera(selector) == true

    // ── 연결 ──

    /** 지금 설정대로 카메라를 (다시) 연결한다. */
    fun bind() {
        val provider = provider ?: return
        if (owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val group = lensesOf(front)
        val base = group.firstOrNull() ?: return events.onTrouble(R.string.trouble_none)
        // HDR · 야간은 기본 렌즈에서만
        val lens = group.firstOrNull { it.id == lensId && mode == Mode.PHOTO } ?: base
        // 비율이나 크기만 바꿀 때는 당겨 둔 배율을 그대로 이어 간다
        if (lens.id == bound && pendingZoom == null) pendingZoom = camera?.cameraInfo?.zoomState?.value?.zoomRatio
        lensId = lens.id
        val selector = Camera2Interop.getCameraSelectorFromCameraId(lens.id)
        val known = factsOf(lens.id)
        val ratio = prefs.ratio?.takeIf { it in known.ratios } ?: PhotoSizes.widest(known.ratios, known.sizes, known.sensorPixels)
        val wanted = prefs.size(lens.id, ratio)?.takeIf { it in known.sizes }
            ?: PhotoSizes.default(known.sizes, ratio, known.sensorPixels)

        forget()
        val mirrored = front && prefs.mirrorSelfie
        for (hdr in listOf(true, false)) {
            // 울트라 HDR 은 화소가 줄지 않을 때만. 뒤집어 저장할 때는 밝기 지도까지 뒤집을 수 없어 끈다.
            if (hdr && (!prefs.ultraHdr || wanted !in known.ultraHdr || mirrored || mode != Mode.PHOTO || prefs.ultraHdrBroken(lens.id))) continue
            try {
                val preview = buildPreview(ratio)
                val capture = buildCapture(known, ratio, wanted, hdr)
                val config = when (mode) {
                    Mode.PHOTO -> SessionConfig(preview, capture)
                    else -> ExtensionSessionConfig(mode.extension, extensions ?: error("확장 없음"), preview, capture)
                }
                provider.unbindAll()
                val camera = provider.bindToLifecycle(life, selector, config)
                val got = capture.resolutionInfo?.resolution
                check(!hdr || got == null || PhotoSize(got.width, got.height) == wanted) { "울트라 HDR 로는 $got 뿐" }
                this.camera = camera
                this.capture = capture
                ultraHdrOn = hdr
                break
            } catch (e: Exception) {
                Log.w(TAG, "연결 실패 (${lens.id}, $mode, 울트라 HDR=$hdr)", e)
                provider.unbindAll()
            }
        }
        val camera = camera
        if (camera == null) {
            if (mode != Mode.PHOTO) {
                // 이 폰에서는 안 되는 방식이면 목록에서 빼고 사진으로 돌아간다
                modes[lens.id] = modes[lens.id].orEmpty() - mode
                mode = Mode.PHOTO
                events.onNotice(R.string.notice_mode_failed)
                return bind()
            }
            return events.onTrouble(R.string.trouble_open)
        }
        bound = lens.id
        watch(camera, lens)
        applyFlash()
        pendingZoom?.let(::setZoom)

        val actual = capture?.resolutionInfo?.resolution?.let { PhotoSize(it.width, it.height) } ?: wanted ?: PhotoSize(4, 3)
        finder = Finder(
            front = front,
            canFlip = has(CameraSelector.DEFAULT_BACK_CAMERA) && has(CameraSelector.DEFAULT_FRONT_CAMERA),
            mode = mode,
            modes = modes[base.id] ?: listOf(Mode.PHOTO),
            ratio = Ratio.entries.firstOrNull { it.matches(actual) } ?: ratio,
            ratios = known.ratios,
            size = actual,
            sizes = PhotoSizes.choices(known.sizes, ratio, known.sensorPixels),
            stops = Zoom.stops(if (mode == Mode.PHOTO) group else listOf(base), front),
            hasFlash = mode == Mode.PHOTO && camera.cameraInfo.hasFlashUnit(),
            sideways = camera.cameraInfo.getSensorRotationDegrees(displayRotation()) % 180 != 0,
        ).also(events::onFinder)
    }

    private fun buildPreview(ratio: Ratio) = Preview.Builder()
        .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(strategy(ratio)).build())
        .build().also { it.surfaceProvider = view.surfaceProvider }

    private fun buildCapture(known: Facts, ratio: Ratio, wanted: PhotoSize?, ultraHdr: Boolean): ImageCapture {
        val builder = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setJpegQuality(if (prefs.bestQuality) 100 else 95)
            .setTargetRotation(rotation)
            .setScreenFlash(screenFlash)
            .setOutputFormat(if (ultraHdr) ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR else ImageCapture.OUTPUT_FORMAT_JPEG)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(strategy(ratio))
                    // 연사 속도를 위해 숨겨 둔 고화소 크기까지 쓸 수 있게
                    .setAllowedResolutionMode(ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE)
                    .setResolutionFilter { sizes, _ -> order(sizes, ratio, wanted) }
                    .build(),
            )
        // '그래도 소리가 나면' — 사진이 아니라 미리보기 한 장을 (사진 크기 그대로) 달라고 하는 방식
        if (prefs.quietRequest) builder.camera2Interop {
            stillCaptureRequestTemplateType = CameraDevice.TEMPLATE_PREVIEW
            setStillCaptureRequestOption(CaptureRequest.CONTROL_CAPTURE_INTENT, CameraMetadata.CONTROL_CAPTURE_INTENT_PREVIEW)
            if (known.offers(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)) {
                setStillCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            }
            if (known.offers(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES, CameraMetadata.EDGE_MODE_HIGH_QUALITY)) {
                setStillCaptureRequestOption(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY)
            }
        }
        return builder.build()
    }

    private fun Facts.offers(key: CameraCharacteristics.Key<IntArray>, value: Int) = chars.get(key)?.contains(value) == true

    /** 원하는 크기를 맨 앞에. 확장(야간 · HDR)처럼 그 크기가 없으면 같은 비율에서 가장 큰 것 */
    private fun order(sizes: List<Size>, ratio: Ratio, wanted: PhotoSize?): List<Size> {
        fun Size.photo() = PhotoSize(width, height)
        return sizes.sortedWith(
            compareByDescending<Size> { it.photo() == wanted }
                .thenByDescending { ratio.matches(it.photo()) }
                .thenByDescending { it.photo().pixels },
        )
    }

    private fun strategy(ratio: Ratio) = AspectRatioStrategy(
        if (ratio == Ratio.R16_9) AspectRatio.RATIO_16_9 else AspectRatio.RATIO_4_3,
        AspectRatioStrategy.FALLBACK_RULE_AUTO,
    )

    private fun displayRotation() = view.display?.rotation ?: Surface.ROTATION_0

    private fun forget() {
        zoomAnimator?.cancel()
        camera?.cameraInfo?.run {
            zoomState.removeObservers(owner)
            cameraState.removeObservers(owner)
            if (isNightModeIndicatorSupported) nightModeIndicator.removeObservers(owner)
        }
        camera = null
        capture = null
        pinch = null
    }

    private fun watch(camera: Camera, lens: Lens) {
        val info = camera.cameraInfo
        info.zoomState.observe(owner) { events.onZoom(lens.factor * it.zoomRatio) }
        info.cameraState.observe(owner) { state ->
            val error = state.error
            events.onTrouble(
                when {
                    state.type == CameraState.Type.OPEN -> {
                        // 카메라가 열리기 전에 한 배율 요청은 버려질 수 있어 열린 뒤 한 번 더
                        pendingZoom?.let { z -> pendingZoom = null; setZoom(z) }
                        null
                    }
                    error == null -> return@observe
                    error.code == CameraState.ERROR_CAMERA_IN_USE || error.code == CameraState.ERROR_MAX_CAMERAS_IN_USE -> R.string.trouble_busy
                    error.code == CameraState.ERROR_CAMERA_DISABLED -> R.string.trouble_disabled
                    error.code == CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> return@observe      // 스스로 다시 연다
                    error.code == CameraState.ERROR_STREAM_CONFIG && ultraHdrOn -> { main.execute { dropUltraHdr(lens.id) }; return@observe }
                    retry() -> return@observe
                    else -> R.string.trouble_open
                },
            )
        }
        if (info.isNightModeIndicatorSupported) {
            info.nightModeIndicator.observe(owner) { events.onNightHint(it == NightModeIndicator.RECOMMENDED) }
        } else events.onNightHint(false)
    }

    /** 앞서 쓰던 카메라가 늦게 닫히는 것처럼 잠깐 꼬인 것일 수 있어, 못 열었다고 말하기 전에 한 번은 다시 연결해 본다. */
    private fun retry(): Boolean {
        if (retrying) return true
        val now = SystemClock.elapsedRealtime()
        if (retriedAt > 0 && now - retriedAt < 20_000) return false
        retriedAt = now
        retrying = true
        handler.postDelayed({
            retrying = false
            if (screen.isAtLeast(Lifecycle.State.STARTED)) bind()
        }, 1000)
        return true
    }
    private var retrying = false
    private var retriedAt = 0L

    private fun dropUltraHdr(lens: String) {
        prefs.setUltraHdrBroken(lens)
        bind()
    }

    // ── 렌즈 ──

    private fun factsOf(id: String): Facts = facts.getOrPut(id) {
        Facts(provider!!.getCameraInfo(Camera2Interop.getCameraSelectorFromCameraId(id)))
    }

    private fun lensesOf(front: Boolean): List<Lens> = lenses.getOrPut(front) {
        val provider = provider ?: return emptyList()
        val default = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if (!provider.hasCamera(default)) return emptyList()
        val main = provider.getCameraInfo(default)
        val others = provider.availableCameraInfos.filter {
            it.lensFacing == main.lensFacing && Camera2Interop.getCameraId(it) != Camera2Interop.getCameraId(main)
        }
        (listOf(main) + others).mapNotNull { info ->
            runCatching {
                val zoom = info.zoomState.value
                Lens(
                    id = Camera2Interop.getCameraId(info),
                    factor = if (info === main) 1f else info.intrinsicZoomRatio,
                    minZoom = zoom?.minZoomRatio ?: 1f,
                    maxZoom = zoom?.maxZoomRatio ?: 1f,
                    inside = info.physicalCameraInfos.mapNotNull { p -> runCatching { p.intrinsicZoomRatio }.getOrNull() }.sorted(),
                )
            }.getOrNull()
        }
    }

    /** 야간 · HDR 을 쓸 수 있는지 알아본다. 오래 걸릴 수 있어 화면이 뜬 뒤 뒤에서 한 번만. */
    fun findModes() {
        val provider = provider ?: return
        if (looking) return
        looking = true
        val ids = listOf(false, true).mapNotNull { lensesOf(it).firstOrNull()?.id }
        background.execute {
            // getInstanceAsync 는 이름과 달리 부른 자리에서 제조사 서비스에 연결해 본다. 처음에는 1~2초 걸리기도 해서
            // 화면이 멈추지 않게 여기서 부른다
            val manager = runCatching { ExtensionsManager.getInstanceAsync(owner, provider).get() }.getOrNull()
            val found = if (manager == null) emptyMap() else ids.associateWith { id ->
                val selector = Camera2Interop.getCameraSelectorFromCameraId(id)
                Mode.entries.filter { runCatching { manager.isExtensionAvailable(selector, it.extension) }.getOrDefault(false) }
            }
            main.execute {
                if (owner.isDestroyed) return@execute
                if (manager == null) { looking = false; return@execute }
                extensions = manager
                modes += found
                finder?.let { f ->
                    val mine = modes[lensesOf(front).firstOrNull()?.id] ?: listOf(Mode.PHOTO)
                    finder = f.copy(modes = mine).also(events::onFinder)
                }
            }
        }
    }
    private var looking = false

    fun flip() {
        front = !front
        lensId = null
        if (mode !in modes[lensesOf(front).firstOrNull()?.id].orEmpty()) mode = Mode.PHOTO
        bind()
    }

    fun lookFront(yes: Boolean) {
        if (provider == null) return
        if (front != yes && has(if (yes) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA)) flip()
    }

    fun changeMode(to: Mode) {
        if (mode == to) return
        mode = to
        lensId = null
        bind()
    }

    fun changeRatio(to: Ratio) {
        prefs.ratio = to
        bind()
    }

    fun changeSize(to: PhotoSize) {
        val id = lensId ?: return
        val known = factsOf(id)
        val ratio = finder?.ratio ?: return
        // 기본값을 고르면 '기본'으로 되돌려 둔다 (다음에 기준이 바뀌어도 따라가게)
        prefs.setSize(id, ratio, to.takeIf { it != PhotoSizes.default(known.sizes, ratio, known.sensorPixels) })
        bind()
    }

    /** 화면이 돌아가면 미리보기의 가로세로가 바뀐다 (태블릿 · 펼친 폴드) */
    fun displayTurned() {
        val sideways = camera?.cameraInfo?.getSensorRotationDegrees(displayRotation())?.let { it % 180 != 0 } ?: return
        finder?.takeIf { it.sideways != sideways }?.let { finder = it.copy(sideways = sideways).also(events::onFinder) }
    }

    // ── 줌 ──

    /** 렌즈를 바꾸지 않고 갈 수 있는 배율인가 */
    fun isLens(stop: ZoomStop) = stop.lens == lensId

    fun zoomTo(stop: ZoomStop) {
        if (stop.lens != lensId) {
            lensId = stop.lens
            pendingZoom = stop.ratio
            bind()
            return
        }
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        val from = ln(state.zoomRatio)
        val to = ln(stop.ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio))
        zoomAnimator?.cancel()
        zoomAnimator = ValueAnimator.ofFloat(from, to).apply {
            duration = 260
            addUpdateListener { setZoom(Math.E.pow((it.animatedValue as Float).toDouble()).toFloat()) }
            start()
        }
    }

    fun zoomBy(scale: Float) {
        zoomAnimator?.cancel()
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        setZoom((pinch ?: state.zoomRatio) * scale)
    }

    /** 손가락을 떼면 다음 벌리기는 그때의 배율에서 다시 시작 */
    fun zoomDone() { pinch = null }
    private var pinch: Float? = null

    private fun setZoom(ratio: Float) {
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        val to = ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        pinch = to
        camera?.cameraControl?.setZoomRatio(to)
    }

    // ── 초점 · 밝기 ──

    /** 화면의 (x, y) 에 초점 · 밝기 · 색을 맞춘다. [unfocus] 할 때까지 그대로 (언제 풀지는 화면의 고리가 정한다) */
    fun focus(x: Float, y: Float, done: (Boolean) -> Unit) {
        val camera = camera ?: return done(false)
        letGo = false
        expose(0)
        val point = view.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point).disableAutoCancel().build()
        val future = runCatching { camera.cameraControl.startFocusAndMetering(action) }.getOrNull() ?: return done(false)
        future.addListener({ done(runCatching { future.get().isFocusSuccessful }.getOrDefault(false)) }, main)
    }

    fun unfocus() {
        // 찍는 중에 풀면 맞춰 둔 초점 · 밝기가 그 사진에 담기지 않을 수 있다 → 받은 다음에
        letGo = taking > 0
        if (letGo) return
        expose(0)
        camera?.cameraControl?.cancelFocusAndMetering()
    }

    /** 밝기 조절 단계의 범위. 못 하는 카메라는 0..0 */
    val exposureRange: IntRange
        get() = camera?.cameraInfo?.exposureState?.takeIf { it.isExposureCompensationSupported }
            ?.exposureCompensationRange?.let { it.lower..it.upper } ?: 0..0

    fun expose(index: Int) {
        val state = camera?.cameraInfo?.exposureState ?: return
        if (!state.isExposureCompensationSupported || state.exposureCompensationIndex == index) return
        camera?.cameraControl?.setExposureCompensationIndex(index.coerceIn(exposureRange))
    }

    // ── 찍기 ──

    /** 폰을 든 방향 → 사진의 회전값 */
    fun turned(to: Int) {
        rotation = to
        capture?.targetRotation = to
    }

    fun applyFlash() {
        val info = camera?.cameraInfo ?: return
        capture?.flashMode = when {
            mode != Mode.PHOTO || prefs.flash == Flash.OFF -> ImageCapture.FLASH_MODE_OFF
            info.hasFlashUnit() -> if (prefs.flash == Flash.ON) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_AUTO
            // 전구가 없는 앞 카메라는 화면을 하얗게 밝혀서
            front && prefs.flash == Flash.ON -> ImageCapture.FLASH_MODE_SCREEN
            else -> ImageCapture.FLASH_MODE_OFF
        }
    }

    /** 아직 저장이 끝나지 않은 장수. 너무 쌓이면 메모리가 모자라므로 부르는 쪽에서 기다린다. */
    val saving = AtomicInteger()

    /** @param burst 연속 촬영의 몇 번째 장인가 (한 장씩 찍을 때는 0) */
    fun shoot(takenAt: Long, burst: Int, shot: Shot) {
        val capture = capture ?: return shot.failed(R.string.shot_not_ready)
        val lens = lensId ?: return shot.failed(R.string.shot_not_ready)
        val mirrored = front && prefs.mirrorSelfie
        val hdr = ultraHdrOn
        val quality = if (prefs.bestQuality) 100 else 95
        val pressed = SystemClock.elapsedRealtime()
        var opened = 0L
        saving.incrementAndGet()
        taking++
        capture.takePicture(receiver, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureStarted() {
                opened = SystemClock.elapsedRealtime()
                main.execute(shot::started)
            }

            override fun onCaptureProcessProgressed(progress: Int) = main.execute { shot.progress(progress) }

            override fun onCaptureSuccess(image: ImageProxy) {
                val degrees = image.imageInfo.rotationDegrees
                val bytes = try {
                    image.use { it.planes[0].buffer.run { rewind(); ByteArray(remaining()).also(::get) } }
                } catch (e: Throwable) {
                    main.execute(::taken)
                    return fail(R.string.shot_failed, e)
                }
                val received = SystemClock.elapsedRealtime()
                main.execute { taken(); shot.captured() }
                writer.execute { store(bytes, degrees, received) }
            }

            private fun store(bytes: ByteArray, degrees: Int, received: Long) {
                try {
                    var jpeg = bytes
                    var length = Jpeg.length(jpeg)
                    val size = Jpeg.size(jpeg, length) ?: throw IllegalStateException("JPEG 이 아님 (${bytes.size} 바이트)")
                    if (mirrored) JpegFlip.mirror(jpeg, length, degrees)?.let { jpeg = it; length = it.size }
                    // 회전값을 사진에 적어 주지 않는 폰이 드물게 있다
                    val written = Jpeg.orientation(jpeg, length)
                    val orientation = if (Jpeg.degreesOf(written) == degrees) written else Jpeg.orientationOf(degrees)
                    val uri = saver.save(
                        jpeg, length, PhotoSaver.fileName(takenAt, burst), takenAt, prefs.ownAlbum,
                        fixOrientation = if (orientation == written) 0 else orientation,
                    )
                    val thumbnail = runCatching { PhotoSaver.thumbnail(jpeg, length, THUMBNAIL, orientation) }.getOrNull()
                    prefs.lastShot = "$size · 압축 $quality · ${length / 1024}KB · 카메라 $lens · ${mode.name}" +
                        (if (hdr) " · 울트라HDR" else "") + (if (mirrored) " · 뒤집음" else "") +
                        " · 셔터 ${opened - pressed}ms · 받음 ${received - pressed}ms · 저장 ${SystemClock.elapsedRealtime() - pressed}ms"
                    done()
                    main.execute { shot.saved(Saved(uri, thumbnail)) }
                } catch (e: Throwable) {
                    val full = generateSequence(e) { it.cause }.any { it.message?.contains("ENOSPC") == true }
                    fail(if (full) R.string.shot_no_space else R.string.shot_save_failed, e)
                }
            }

            override fun onError(e: ImageCaptureException) {
                main.execute(::taken)
                // 찍는 사이에 앱을 벗어나 카메라가 닫힌 것은 고장이 아니다
                fail(if (e.imageCaptureError == ImageCapture.ERROR_CAMERA_CLOSED) R.string.shot_closed else R.string.shot_failed, e)
            }

            private fun fail(message: Int, e: Throwable) {
                Log.w(TAG, "찍지 못함", e)
                prefs.lastShot = "실패: $e"
                done()
                main.execute {
                    shot.failed(message)
                    // 울트라 HDR 로 찍다 실패하면 이 카메라는 보통 JPEG 으로 바꿔 둔다
                    if (hdr && message == R.string.shot_failed && !owner.isDestroyed && !prefs.ultraHdrBroken(lens)) dropUltraHdr(lens)
                }
            }

            private fun done() { saving.decrementAndGet() }
        })
    }

    companion object {
        private const val TAG = "MuteCamera"
        /** 화면을 떠난 뒤 찍던 사진을 기다려 주는 가장 긴 시간 (야간 처리는 몇 초가 걸린다) */
        private const val LINGER = 8000L
        const val THUMBNAIL = 192

        // 앱을 벗어나도 저장은 끝까지 하도록 화면(액티비티)과 상관없이 산다
        private val receiver = Executors.newSingleThreadExecutor { Thread(it, "사진 받기") }
        private val writer = Executors.newSingleThreadExecutor { Thread(it, "사진 저장") }
        private val background = Executors.newSingleThreadExecutor { Thread(it, "카메라 알아보기") }

        /** 이 카메라가 내놓는 JPEG 크기 전부 (연사가 느려지는 고화소 포함) */
        fun jpegSizes(chars: CameraCharacteristics, format: Int = ImageFormat.JPEG): List<PhotoSize> {
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
            val sizes = map.getOutputSizes(format).orEmpty().toList() + map.getHighResolutionOutputSizes(format).orEmpty()
            return sizes.map { PhotoSize(it.width, it.height) }.distinct().sortedByDescending { it.pixels }
        }
    }
}
