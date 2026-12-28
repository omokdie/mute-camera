package io.github.omokdie.mutecamera.devicetest

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.math.abs

const val APP = "io.github.omokdie.mutecamera"

/** 사람이 하듯 화면을 보고 누르는 손, 그리고 갤러리에 무엇이 생겼는지 보는 눈 */
class Phone {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context: Context = instrumentation.context
    val device: UiDevice = UiDevice.getInstance(instrumentation)

    fun sh(command: String): String = device.executeShellCommand(command)

    fun log(text: String) {
        android.util.Log.i("MuteTest", text)
        println(text)
    }

    // ── 앱 ──

    fun open(clean: Boolean = true) {
        if (clean) close()
        start()
        find(SHUTTER, 20)
        // 미리보기가 실제로 나오기 시작할 때까지 (크기 단추는 카메라가 연결돼야 나타난다)
        find(By.descStartsWith("사진 크기"), 20)
        Thread.sleep(1200)
    }

    /** 앱을 연다. 'am start -W' 는 막 지운 앱을 열 때 영영 기다리는 일이 있어 쓰지 않는다. */
    fun start() {
        sh("am start -n $APP/.MainActivity")
        if (!device.wait(Until.hasObject(By.pkg(APP)), 12_000)) sh("am start -n $APP/.MainActivity")
    }

    /** 앞에 떠 있는 채로 죽이면 화면 정리와 다시 열기가 꼬이므로 홈으로 나간 뒤에 */
    private fun close() {
        device.pressHome()
        device.wait(Until.gone(By.pkg(APP)), 3000)
        sh("am force-stop $APP")
        Thread.sleep(300)
    }

    /** 앱의 기억(설정)을 지운다. 권한도 처음으로 돌아간다. */
    fun wipe() {
        close()
        sh("pm clear $APP")
        Thread.sleep(300)
    }

    /** 앱의 기억(설정)을 지우되 카메라 권한은 준다. */
    fun fresh() {
        wipe()
        sh("pm grant $APP android.permission.CAMERA")
        allowStorage()
    }

    /** 안드로이드 9 까지는 저장공간 권한이 한 묶음(읽기 · 쓰기)이라, 사람이 허용하면 둘 다 켜진다. */
    fun allowStorage() {
        if (Build.VERSION.SDK_INT <= 28) for (what in listOf("READ", "WRITE")) sh("pm grant $APP android.permission.${what}_EXTERNAL_STORAGE")
    }

    fun find(what: BySelector, seconds: Int = 8): UiObject2 = device.wait(Until.findObject(what), seconds * 1000L)
        ?: run { shot("못찾음"); throw AssertionError("화면에서 찾지 못함: $what\n${screen()}") }

    fun maybe(what: BySelector, seconds: Int = 2): UiObject2? = device.wait(Until.findObject(what), seconds * 1000L)

    fun tap(what: BySelector) = find(what).click()

    /** 화면에 보이는 글과 설명 (못 찾았을 때 까닭을 알기 위해) */
    fun screen(): String = device.findObjects(By.pkg(Pattern.compile(".*"))).mapNotNull { o ->
        runCatching { listOfNotNull(o.text, o.contentDescription).filter { it.isNotBlank() }.joinToString("/") }.getOrNull()?.takeIf { it.isNotEmpty() }
    }.distinct().joinToString(" | ").take(1500)

    /** 화면 그림. 기록에 글자로 적어 둘 것이라 작은 JPEG 으로 남긴다. */
    fun shot(name: String) {
        val screen = instrumentation.uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false) ?: return
        keep(name, screen)
    }

    /** 미리보기 자리(화면 위쪽 가운데)에 정말 무언가 비치는가. 까맣기만 하면 [seconds] 초까지 기다려 본다. */
    fun seesPreview(seconds: Int = 8): Boolean {
        val until = System.currentTimeMillis() + seconds * 1000L
        do {
            val screen = instrumentation.uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false)
            if (screen != null) {
                val lit = (1..19).sumOf { x -> (4..11).count { y ->
                    val c = screen.getPixel(screen.width * x / 20, screen.height * y / 20)
                    maxOf(Color.red(c), Color.green(c), Color.blue(c)) > 40
                } }
                if (lit > 19 * 8 / 5) return true
            }
            Thread.sleep(500)
        } while (System.currentTimeMillis() < until)
        return false
    }

    fun keep(name: String, picture: Bitmap, width: Int = 480) {
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        val small = Bitmap.createScaledBitmap(picture, width, picture.height * width / picture.width, true)
        File(dir, "$name.jpg").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 72, it) }
    }

    /** 찾는 것이 보일 때까지 화면을 조금씩 올린다. */
    fun scrollTo(what: String, look: () -> UiObject2?): UiObject2 {
        repeat(9) {
            look()?.let { return it }
            device.swipe(device.displayWidth / 2, device.displayHeight * 6 / 10, device.displayWidth / 2, device.displayHeight * 3 / 10, 30)
            Thread.sleep(400)
        }
        throw AssertionError("화면에 $what 없음: ${screen()}")
    }

    /** 설정 화면의 켬/끔 줄 */
    fun setting(title: String, on: Boolean) {
        tap(By.desc("설정"))
        find(By.text("화질"))
        // 줄의 글만 화면 끝에 걸치고 스위치는 아직 가려져 있을 수 있다
        val found = scrollTo(title) { maybe(By.text(title), 1)?.parent?.parent?.findObject(By.checkable(true)) }
        if (found.isChecked != on) { found.parent.click(); Thread.sleep(300) }
        device.pressBack()
        find(SHUTTER)
        Thread.sleep(1500)
    }

    // ── 갤러리 ──

    inner class Photo(val id: Long, val uri: Uri, val name: String, val folder: String, val bytes: ByteArray, val takenAt: Long, val columns: Size, val orientation: Int) {
        val size: Size by lazy {
            BitmapFactory.Options().run {
                inJustDecodeBounds = true
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
                Size(outWidth, outHeight)
            }
        }
        val exif by lazy { ExifInterface(bytes.inputStream()) }

        fun decode(): Bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "풀리지 않는 사진 $name" }

        fun quantizer() = quantizer(bytes)

        override fun toString() = "$folder$name $size EXIF회전 $orientation ${bytes.size / 1024}KB"
    }

    private val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun newest(): Long = context.contentResolver.query(images, arrayOf(MediaStore.Images.Media._ID), null, null, "_id DESC")!!
        .use { if (it.moveToFirst()) it.getLong(0) else 0 }

    /** [after] 다음에 앱이 넣은 사진들 */
    fun photosAfter(after: Long): List<Photo> {
        val modern = Build.VERSION.SDK_INT >= 29
        val columns = arrayOf("_id", "_display_name", if (modern) "relative_path" else "_data", "datetaken", "width", "height", "orientation")
        return context.contentResolver.query(images, columns, "_id > ?", arrayOf("$after"), "_id ASC")!!.use { c ->
            generateSequence { if (c.moveToNext()) c else null }.map {
                val uri = ContentUris.withAppendedId(images, it.getLong(0))
                val folder = if (modern) it.getString(2) else it.getString(2).substringAfter("/0/").substringBeforeLast('/') + "/"
                Photo(
                    it.getLong(0), uri, it.getString(1), folder,
                    context.contentResolver.openInputStream(uri)!!.use { s -> s.readBytes() },
                    it.getLong(3), Size(it.getInt(4), it.getInt(5)), it.getInt(6),
                )
            }.toList()
        }
    }

    fun waitPhotos(after: Long, count: Int = 1, seconds: Int = 25): List<Photo> {
        val until = System.currentTimeMillis() + seconds * 1000L
        var found = emptyList<Photo>()
        while (System.currentTimeMillis() < until) {
            found = runCatching { photosAfter(after) }.getOrDefault(emptyList())
            if (found.size >= count) return found
            Thread.sleep(150)
        }
        shot("사진없음")
        throw AssertionError("사진이 ${count}장 생겨야 하는데 ${found.size}장: ${screen()}")
    }

    fun takePhoto(): Photo {
        val before = newest()
        find(SHUTTER).click()
        return waitPhotos(before).last()
    }

    /** 밝기 양자화 표의 평균 = 얼마나 뭉갰나. 압축 100 이면 1, 95 면 5 안팎, 80 이면 20 안팎 */
    fun quantizer(jpeg: ByteArray): Double {
        var p = 2
        while (p + 4 < jpeg.size) {
            val marker = jpeg[p + 1].toInt() and 0xFF
            val length = ((jpeg[p + 2].toInt() and 0xFF) shl 8) or (jpeg[p + 3].toInt() and 0xFF)
            if (marker == 0xDB) return (0 until 64).map { jpeg[p + 5 + it].toInt() and 0xFF }.average()
            if (marker == 0xDA) break
            p += 2 + length
        }
        error("양자화 표가 없음")
    }

    // ── 이 휴대폰의 카메라 ──

    private val manager = context.getSystemService(CameraManager::class.java)
    fun camera(facing: Int): String? = manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing }

    /** 이 카메라가 [long]:[short] 비율로 내놓는 가장 큰 JPEG 크기 (늘려 만든 고화소는 빼고) */
    fun biggest(id: String, long: Int, short: Int): Size? {
        val c = manager.getCameraCharacteristics(id)
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        val all = map.getOutputSizes(ImageFormat.JPEG).toList() + map.getHighResolutionOutputSizes(ImageFormat.JPEG).orEmpty()
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)!!.let { it.width.toLong() * it.height }
        val fit = all.filter { abs(maxOf(it.width, it.height).toDouble() / minOf(it.width, it.height) * short / long - 1) < 0.015 }
            .sortedByDescending { it.width.toLong() * it.height }
        return fit.firstOrNull { it.width.toLong() * it.height <= sensor * 1.1 } ?: fit.lastOrNull()
    }

    /** 화면의 비율 단추에 적힌 대로일 때 나와야 하는 크기 */
    fun expected(id: String): Size {
        val (short, long) = ratio().split(':').map { it.toInt() }
        return biggest(id, long, short)!!
    }

    fun ratio(): String = find(By.descStartsWith("사진 비율")).contentDescription.removePrefix("사진 비율 ")

    /**
     * 앱을 거치지 않고 안드로이드의 카메라에 바로 부탁해 받은 JPEG. 앱이 저장한 사진과 견줄 기준이 된다.
     * (가상 카메라는 압축 값을 100 으로 부탁해도 제 마음대로 주므로 '100 이면 1' 이라고 못박을 수 없다)
     */
    fun direct(id: String, size: Size, quality: Int): ByteArray {
        sh("am force-stop $APP")
        val thread = HandlerThread("direct").apply { start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
        val opened = CompletableFuture<CameraDevice>()
        val ready = CompletableFuture<CameraCaptureSession>()
        val taken = CompletableFuture<ByteArray>()
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) { opened.complete(camera) }
                override fun onDisconnected(camera: CameraDevice) { opened.completeExceptionally(IllegalStateException("카메라가 끊김")) }
                override fun onError(camera: CameraDevice, error: Int) { opened.completeExceptionally(IllegalStateException("카메라 오류 $error")) }
            }, handler)
            val camera = opened.get(20, TimeUnit.SECONDS)
            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) { ready.complete(session) }
                override fun onConfigureFailed(session: CameraCaptureSession) { ready.completeExceptionally(IllegalStateException("연결 실패")) }
            }, handler)
            reader.setOnImageAvailableListener({ from ->
                from.acquireNextImage().use { image -> taken.complete(image.planes[0].buffer.run { ByteArray(remaining()).also(::get) }) }
            }, handler)
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.JPEG_QUALITY, quality.toByte())
            }
            ready.get(20, TimeUnit.SECONDS).capture(request.build(), null, handler)
            return taken.get(20, TimeUnit.SECONDS)
        } finally {
            opened.getNow(null)?.close()
            reader.close()
            thread.quitSafely()
        }
    }

    /** 지금 앱이 카메라를 쥐고 있는가 (안드로이드의 카메라 담당에게 묻는다) */
    fun holdsCamera(): Boolean {
        val dump = sh("dumpsys media.camera")
        // "[]" (아무도 없음) 또는 "[\n(Camera ID: 0, … Client Package Name: 앱, …)\n]"
        val from = dump.indexOf("Active Camera Clients:")
        val to = dump.indexOf("Allowed user IDs", from)
        check(from in 0 until to) { "카메라 목록을 읽지 못함: ${dump.take(900)}" }
        return APP in dump.substring(from, to)
    }

    fun sensorDegrees(id: String) = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_ORIENTATION)!!

    fun sizes(id: String) = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        .getOutputSizes(ImageFormat.JPEG).joinToString()

    companion object {
        val SHUTTER: BySelector = By.desc("사진 찍기")
    }
}
