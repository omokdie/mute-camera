package io.github.omokdie.mutecamera.devicetest

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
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
        if (clean) sh("am force-stop $APP")
        sh("am start -W -n $APP/.MainActivity")
        find(SHUTTER, 20)
        // 미리보기가 실제로 나오기 시작할 때까지 (크기 단추는 카메라가 연결돼야 나타난다)
        find(By.descStartsWith("사진 크기"), 20)
        Thread.sleep(1200)
    }

    /** 앱의 기억(설정)을 지우되 카메라 권한은 준다. */
    fun fresh() {
        sh("pm clear $APP")
        sh("pm grant $APP android.permission.CAMERA")
        if (android.os.Build.VERSION.SDK_INT <= 28) sh("pm grant $APP android.permission.WRITE_EXTERNAL_STORAGE")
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

    fun keep(name: String, picture: Bitmap, width: Int = 480) {
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        val small = Bitmap.createScaledBitmap(picture, width, picture.height * width / picture.width, true)
        File(dir, "$name.jpg").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 72, it) }
    }

    /** 설정 화면의 켬/끔 줄 */
    fun setting(title: String, on: Boolean) {
        tap(By.desc("설정"))
        find(By.text("화질"))
        var row = maybe(By.text(title), 1)
        repeat(4) { if (row == null) { device.swipe(540, device.displayHeight * 3 / 4, 540, device.displayHeight / 4, 20); row = maybe(By.text(title), 1) } }
        checkNotNull(row) { "설정에 $title 없음: ${screen()}" }
        val line = row!!.parent.parent
        val switch = line.findObject(By.checkable(true)) ?: line.findObject(By.clazz("android.widget.Switch"))
        if (switch.isChecked != on) { line.click(); Thread.sleep(300) }
        device.pressBack()
        find(SHUTTER)
        Thread.sleep(1500)
    }

    // ── 갤러리 ──

    class Photo(val id: Long, val uri: Uri, val name: String, val folder: String, val bytes: ByteArray, val takenAt: Long, val columns: Size, val orientation: Int) {
        val size: Size by lazy {
            BitmapFactory.Options().run {
                inJustDecodeBounds = true
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
                Size(outWidth, outHeight)
            }
        }
        val exif by lazy { ExifInterface(bytes.inputStream()) }

        fun decode(): Bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "풀리지 않는 사진 $name" }

        /** 밝기 양자화 표의 평균. 압축 100 이면 1, 95 면 5 안팎, 화면 캡처 앱이 흔히 쓰는 80 이면 20 안팎 */
        fun quantizer(): Double {
            var p = 2
            while (p + 4 < bytes.size) {
                val marker = bytes[p + 1].toInt() and 0xFF
                val length = ((bytes[p + 2].toInt() and 0xFF) shl 8) or (bytes[p + 3].toInt() and 0xFF)
                if (marker == 0xDB) return (0 until 64).map { bytes[p + 5 + it].toInt() and 0xFF }.average()
                if (marker == 0xDA) break
                p += 2 + length
            }
            error("양자화 표가 없음")
        }

        override fun toString() = "$folder$name $size EXIF회전 $orientation ${bytes.size / 1024}KB"
    }

    private val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun newest(): Long = context.contentResolver.query(images, arrayOf(MediaStore.Images.Media._ID), null, null, "_id DESC")!!
        .use { if (it.moveToFirst()) it.getLong(0) else 0 }

    /** [after] 다음에 앱이 넣은 사진들 */
    fun photosAfter(after: Long): List<Photo> {
        val modern = android.os.Build.VERSION.SDK_INT >= 29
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

    fun sensorDegrees(id: String) = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SENSOR_ORIENTATION)!!

    fun sizes(id: String) = manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        .getOutputSizes(ImageFormat.JPEG).joinToString()

    companion object {
        val SHUTTER: BySelector = By.desc("사진 찍기")
    }
}
