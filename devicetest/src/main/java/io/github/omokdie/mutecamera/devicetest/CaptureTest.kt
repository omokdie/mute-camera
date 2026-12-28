package io.github.omokdie.mutecamera.devicetest

import android.hardware.camera2.CameraMetadata
import android.media.AudioManager
import android.view.KeyEvent
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import io.github.omokdie.mutecamera.devicetest.Phone.Companion.SHUTTER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.regex.Pattern
import kotlin.math.abs

/** 찍은 사진이 정말 카메라가 낼 수 있는 화소 그대로, 다시 압축되지 않고 갤러리에 들어가는가 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class CaptureTest {
    private val phone = Phone()
    private val device = phone.device

    @Before fun start() {
        device.wakeUp()
        phone.fresh()
    }

    @Test fun a_firstRun() {
        // 권한이 없는 처음 상태에서 안내 → 허용 → 바로 찍기까지
        phone.wipe()
        phone.start()
        phone.find(By.text("소리 없이, 화질 그대로"), 15)
        phone.shot("01_처음화면")
        phone.tap(By.text("시작하기"))
        answer("permission_allow_(foreground_only_)?button")
        phone.find(By.descStartsWith("사진 크기"), 20)
        Thread.sleep(1500)
        val seen = phone.seesPreview()
        phone.shot("02_촬영화면")
        assertTrue("미리보기가 까맣기만 함", seen)
        val photo = phone.takePhoto()
        phone.log("처음 찍은 사진: $photo")
        Thread.sleep(700)
        phone.shot("03_찍은뒤")
        assertNotNull(phone.maybe(By.desc("방금 찍은 사진 열기")))
    }

    /** 권한을 묻는 창에 답한다. 창이 다 올라오기 전에 누르면 먹지 않아 사라질 때까지 누른다 (옛 안드로이드는 저장공간까지 두 번 묻는다) */
    private fun answer(button: String) {
        val what = By.res(Pattern.compile(".*:id/$button"))
        phone.find(what, 10)
        repeat(5) {
            Thread.sleep(700)
            phone.maybe(what, 1)?.let { runCatching { it.click() } } ?: return
        }
    }

    @Test fun b_denied() {
        phone.wipe()
        phone.start()
        phone.tap(By.text("시작하기"))
        answer("permission_deny_button")
        phone.find(By.text("카메라 권한이 필요해요"))
        phone.shot("04_권한거절")
        phone.sh("pm grant $APP android.permission.CAMERA")
        phone.allowStorage()
        // 설정에서 켜고 돌아온 것처럼
        device.pressHome()
        phone.open(clean = false)
        phone.takePhoto()
    }

    @Test fun c_fullSizeEveryRatio() {
        val back = phone.camera(CameraMetadata.LENS_FACING_BACK)!!
        phone.log("뒤 카메라 $back 크기: ${phone.sizes(back)}")
        val asked = phone.quantizer(phone.direct(back, phone.biggest(back, 4, 3)!!, 100))
        phone.log("앱을 거치지 않고 압축 100 으로 부탁한 사진의 양자화: $asked")
        phone.open()
        val seen = mutableSetOf<String>()
        for (turn in 0 until 3) {
            val chip = phone.ratio()
            if (!seen.add(chip)) break
            val want = phone.expected(back)
            if (turn == 0) {
                val most = listOf(4 to 3, 16 to 9).mapNotNull { (l, s) -> phone.biggest(back, l, s) }.maxOf { it.width * it.height }
                assertTrue("처음 비율 $chip 이 화소를 버림", want.width * want.height * 1.15 >= most)
            }
            val before = System.currentTimeMillis()
            val photo = phone.takePhoto()
            phone.log("비율 $chip: $photo · 기대 $want · 양자화 ${photo.quantizer()} · ${System.currentTimeMillis() - before}ms")
            phone.shot("05_비율_${chip.replace(':', '_')}")

            assertEquals("화소가 줄었다", want, photo.size)
            assertEquals("DCIM/Camera/", photo.folder)
            assertTrue(photo.name, photo.name.matches(Regex("""\d{8}_\d{6}( \(\d+\))?\.jpg""")))
            assertEquals("압축 100 으로 받은 그대로가 아님", asked, photo.quantizer(), 0.01)
            assertTrue("찍은 때가 이상함", abs(photo.takenAt - System.currentTimeMillis()) < 60_000)
            assertNotNull("EXIF 에 찍은 때가 없음", photo.exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            // 끝까지 온전히 풀리고, 텅 빈 그림이 아니다
            val picture = photo.decode()
            val colors = (1..40).map { picture.getPixel(picture.width * it / 41, picture.height * it / 41) }.toSet()
            assertTrue("그림이 비어 있음", colors.size > 3)
            // 세로로 들고 찍었으니 바로 세웠을 때 세로가 길다 (정사각형은 빼고)
            val turned = photo.exif.rotationDegrees % 180 != 0
            val (w, h) = if (turned) photo.size.height to photo.size.width else photo.size.width to photo.size.height
            assertTrue("세로로 찍었는데 누워 있음 $photo", h >= w)

            phone.tap(By.descStartsWith("사진 비율"))
            Thread.sleep(2000)
        }
        assertTrue("비율이 하나뿐: $seen", seen.size >= 2)
    }

    @Test fun d_burst() {
        phone.open()
        val before = phone.newest()
        val s = phone.find(SHUTTER).visibleCenter
        device.swipe(s.x, s.y, s.x, s.y, 700)            // 3.5초쯤 누르고 있기
        val photos = phone.waitPhotos(before, 3, 30)
        Thread.sleep(3000)
        val all = phone.photosAfter(before)
        phone.log("연속 촬영: ${all.size}장 ${all.map { it.name }}")
        assertTrue(photos.size >= 3)
        assertEquals(all.size, all.map { it.name }.toSet().size)
        assertTrue(all.all { it.name.matches(Regex("""\d{8}_\d{6}_\d{3}\.jpg""")) })
        val want = phone.expected(phone.camera(CameraMetadata.LENS_FACING_BACK)!!)
        for (p in all) { assertEquals(want, p.size); p.decode().recycle() }
        // 손을 뗐으니 더 늘지 않는다
        Thread.sleep(2500)
        assertEquals(all.size, phone.photosAfter(before).size)
        phone.takePhoto()                                  // 이어서 한 장씩도 잘 찍힌다
    }

    @Test fun e_selfieMirror() {
        val front = phone.camera(CameraMetadata.LENS_FACING_FRONT)
        assumeTrue("앞 카메라가 없음", front != null)
        phone.open()
        phone.tap(By.desc("앞뒤 카메라 바꾸기"))
        Thread.sleep(2500)
        val plain = phone.takePhoto()
        phone.shot("06_셀카")
        val want = phone.expected(front!!)
        phone.log("셀카: $plain · 기대 $want")
        assertEquals(want, plain.size)
        plain.decode().recycle()

        phone.setting("셀카를 화면에 보이는 대로 저장", true)
        val mirrored = phone.takePhoto()
        phone.log("뒤집은 셀카: $mirrored · 양자화 ${mirrored.quantizer()}")
        // 다시 압축하지 않았다 = 양자화 표가 원본과 같다. 크기는 칸이 딱 떨어지지 않을 때만 15줄 안쪽으로 준다
        assertEquals(plain.quantizer(), mirrored.quantizer(), 0.0)
        assertTrue(plain.size.width - mirrored.size.width in 0..15 && plain.size.height - mirrored.size.height in 0..15)
        assertEquals(plain.exif.rotationDegrees, mirrored.exif.rotationDegrees)
        assertFalse(mirrored.exif.hasThumbnail())
        mirrored.decode().recycle()
    }

    @Test fun f_timer() {
        phone.open()
        phone.tap(By.desc("타이머 끔"))
        phone.tap(By.desc("타이머 3초"))
        phone.find(By.desc("타이머 10초"))
        val before = phone.newest()
        val at = System.currentTimeMillis()
        phone.find(SHUTTER).click()
        phone.find(By.desc("타이머 취소"), 6)
        phone.shot("07_타이머")
        if (System.currentTimeMillis() - at < 9000) assertEquals("너무 일찍 찍힘", 0, phone.photosAfter(before).size)
        phone.waitPhotos(before)
        assertTrue(System.currentTimeMillis() - at >= 9900)
        // 취소하면 찍히지 않는다
        val again = phone.newest()
        phone.find(SHUTTER).click()
        phone.find(By.desc("타이머 취소"), 6).click()
        phone.find(SHUTTER)
        Thread.sleep(11_000)
        assertEquals(0, phone.photosAfter(again).size)
    }

    @Test fun g_volumeKeyShutter() {
        val audio = phone.context.getSystemService(AudioManager::class.java)
        fun volumes() = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_SYSTEM).map(audio::getStreamVolume)
        phone.open()
        val volume = volumes()
        for (key in listOf(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP)) {
            val before = phone.newest()
            device.pressKeyCode(key)
            phone.waitPhotos(before)
        }
        assertEquals("음량이 바뀌었다", volume, volumes())
        phone.setting("음량 버튼으로 찍기", false)
        val before = phone.newest()
        device.pressKeyCode(KeyEvent.KEYCODE_VOLUME_DOWN)
        Thread.sleep(2500)
        assertEquals(0, phone.photosAfter(before).size)
        device.pressKeyCode(KeyEvent.KEYCODE_VOLUME_UP)
    }

    @Test fun h_leaveAndComeBack() {
        phone.open()
        phone.takePhoto()
        phone.tap(By.desc("방금 찍은 사진 열기"))
        assertTrue("사진 앱이 열리지 않음: ${phone.screen()}", device.wait(Until.gone(By.pkg(APP)), 10_000))
        phone.shot("08_사진열기")
        device.pressBack()
        phone.maybe(SHUTTER, 5) ?: phone.open(clean = false)
        Thread.sleep(1500)
        phone.takePhoto()

        // 찍자마자 홈으로 · 뒤로 나가도 그 사진은 남는다
        val want = phone.expected(phone.camera(CameraMetadata.LENS_FACING_BACK)!!)
        for ((how, leave) in listOf<Pair<String, () -> Unit>>(
            "바로 홈" to { device.pressHome() },
            "잠깐 뒤 홈" to { Thread.sleep(600); device.pressHome() },
            "바로 뒤로" to { device.pressBack() },
        )) {
            assertTrue("쥐고 있는 것을 알아보지 못함", phone.holdsCamera())
            val before = phone.newest()
            phone.find(SHUTTER).click()
            leave()
            if (!device.wait(Until.gone(By.pkg(APP)), 4000)) { phone.log("    느려서 단추가 먹지 않음 → 다시 홈"); device.pressHome() }
            val left = phone.waitPhotos(before, 1, 20).single()
            phone.log("찍고 $how: $left")
            assertEquals(want, left.size)
            left.decode().recycle()
            // 사진을 받은 뒤에는 카메라를 놓아 준다
            val since = System.currentTimeMillis()
            while (phone.holdsCamera() && System.currentTimeMillis() - since < 8000) Thread.sleep(200)
            phone.log("    카메라를 놓기까지 ${System.currentTimeMillis() - since}ms")
            assertFalse("떠난 뒤에도 카메라를 쥐고 있음", phone.holdsCamera())
            phone.open(clean = false)
            phone.takePhoto()
        }
        repeat(4) {                                        // 앞뒤를 빠르게 바꿔도 멈추지 않는다
            phone.maybe(By.desc("앞뒤 카메라 바꾸기"))?.click()
            Thread.sleep(350)
        }
        Thread.sleep(2500)
        phone.takePhoto()
    }

    @Test fun i_everySetting() {
        val back = phone.camera(CameraMetadata.LENS_FACING_BACK)!!
        val (best, less) = listOf(100, 95).map { phone.quantizer(phone.direct(back, phone.biggest(back, 4, 3)!!, it)) }
        phone.open()
        phone.setting("최고 화질로 저장", false)
        val small = phone.takePhoto()
        phone.log("용량 절약: $small · 양자화 ${small.quantizer()} · 앱을 거치지 않은 95 는 $less")
        assertEquals(less, small.quantizer(), 0.01)
        phone.setting("최고 화질로 저장", true)

        phone.setting("‘뮤트 카메라’ 앨범에 따로 저장", true)
        assertEquals("DCIM/뮤트 카메라/", phone.takePhoto().folder)

        phone.setting("다른 방식으로 찍기", true)
        val other = phone.takePhoto()
        phone.log("다른 방식: $other · 양자화 ${other.quantizer()}")
        assertEquals("다른 방식에서 화소가 줄었다", phone.expected(back), other.size)
        assertEquals(best, other.quantizer(), 0.01)

        phone.setting("격자선", true)
        phone.shot("09_격자")
        phone.tap(By.desc("설정"))
        phone.find(By.text("화질"))
        phone.shot("10_설정")
        val copy = phone.scrollTo("진단 정보 복사") { phone.maybe(By.text("진단 정보 복사"), 1) }
        phone.shot("11_설정아래")
        copy.click()
        Thread.sleep(800)
        phone.shot("12_진단복사")
        device.pressBack()
    }

    @Test fun j_zoomAndFocus() {
        phone.open()
        val center = device.displayWidth / 2 to device.displayHeight * 2 / 5
        device.click(center.first, center.second)
        Thread.sleep(500)
        phone.shot("13_초점")
        device.swipe(center.first, center.second, center.first, center.second - 200, 20)      // 밝기 올리기
        Thread.sleep(400)
        phone.shot("14_밝기")
        val stops = device.findObjects(By.desc(Pattern.compile("""[\d.]+배""")))
        phone.log("배율 단추: ${stops.map { it.contentDescription }}")
        stops.lastOrNull()?.let { far ->
            val name = far.contentDescription
            val since = System.currentTimeMillis()
            far.click()
            // 고른 단추에는 'x' 가 붙는다 (2 → 2x)
            fun there() = device.findObject(By.desc(name))?.text == name.removeSuffix("배") + "x"
            while (!there() && System.currentTimeMillis() - since < 15_000) Thread.sleep(100)
            phone.log("$name 로 바뀌기까지 ${System.currentTimeMillis() - since}ms")
            assertTrue("배율이 바뀌지 않음: ${phone.screen()}", there())
        }
        Thread.sleep(600)
        phone.shot("15_배율")
        val zoomed = phone.takePhoto()
        assertEquals("당겨 찍어도 화소는 같아야 함", phone.expected(phone.camera(CameraMetadata.LENS_FACING_BACK)!!), zoomed.size)
        for (mode in listOf("HDR", "야간")) {
            val button = phone.maybe(By.text(mode), 1) ?: continue
            button.click()
            Thread.sleep(3000)
            val before = phone.newest()
            phone.find(SHUTTER).click()
            val photo = phone.waitPhotos(before, 1, 60).last()
            phone.log("$mode: $photo")
            phone.shot("16_$mode")
            photo.decode().recycle()
        }
    }
}
