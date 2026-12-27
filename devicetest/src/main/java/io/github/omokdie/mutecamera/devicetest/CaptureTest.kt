package io.github.omokdie.mutecamera.devicetest

import android.hardware.camera2.CameraMetadata
import android.media.AudioManager
import android.os.Build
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
        phone.sh("pm clear $APP")
        phone.sh("am start -W -n $APP/.MainActivity")
        phone.find(By.text("소리 없이, 화질 그대로"), 15)
        phone.shot("01_처음화면")
        phone.tap(By.text("시작하기"))
        // 옛 안드로이드는 저장공간 권한까지 두 번 묻는다
        repeat(2) {
            phone.maybe(By.res(Pattern.compile(".*:id/permission_allow_(foreground_only_)?button")), if (it == 0) 10 else 2)?.click()
        }
        phone.find(By.descStartsWith("사진 크기"), 20)
        Thread.sleep(1500)
        phone.shot("02_촬영화면")
        val photo = phone.takePhoto()
        phone.log("처음 찍은 사진: $photo")
        Thread.sleep(700)
        phone.shot("03_찍은뒤")
        assertNotNull(phone.maybe(By.desc("방금 찍은 사진 열기")))
    }

    @Test fun b_denied() {
        phone.sh("pm clear $APP")
        phone.sh("am start -W -n $APP/.MainActivity")
        phone.tap(By.text("시작하기"))
        phone.find(By.res(Pattern.compile(".*:id/permission_deny_button")), 10).click()
        phone.maybe(By.res(Pattern.compile(".*:id/permission_deny_button")), 2)?.click()
        phone.find(By.text("카메라 권한이 필요해요"))
        phone.shot("04_권한거절")
        phone.sh("pm grant $APP android.permission.CAMERA")
        if (Build.VERSION.SDK_INT <= 28) phone.sh("pm grant $APP android.permission.WRITE_EXTERNAL_STORAGE")
        // 설정에서 켜고 돌아온 것처럼
        device.pressHome()
        phone.open(clean = false)
        phone.takePhoto()
    }

    @Test fun c_fullSizeEveryRatio() {
        val back = phone.camera(CameraMetadata.LENS_FACING_BACK)!!
        phone.log("뒤 카메라 $back 크기: ${phone.sizes(back)}")
        phone.open()
        val seen = mutableSetOf<String>()
        for (turn in 0 until 3) {
            val chip = phone.find(By.descStartsWith("사진 비율")).contentDescription.removePrefix("사진 비율 ")
            if (!seen.add(chip)) break
            val (short, long) = chip.split(':').map { it.toInt() }
            val want = phone.biggest(back, long, short)!!
            val before = System.currentTimeMillis()
            val photo = phone.takePhoto()
            phone.log("비율 $chip: $photo · 기대 $want · 양자화 ${photo.quantizer()} · ${System.currentTimeMillis() - before}ms")
            phone.shot("05_비율_${chip.replace(':', '_')}")

            assertEquals("화소가 줄었다", want, photo.size)
            assertEquals("DCIM/Camera/", photo.folder)
            assertTrue(photo.name, photo.name.matches(Regex("""\d{8}_\d{6}( \(\d+\))?\.jpg""")))
            assertTrue("압축이 100 이 아님: ${photo.quantizer()}", photo.quantizer() < 1.6)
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
        val want = phone.biggest(phone.camera(CameraMetadata.LENS_FACING_BACK)!!, 4, 3)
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
        val want = phone.biggest(front!!, 4, 3)!!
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
        phone.find(By.desc("타이머 3초"))
        val before = phone.newest()
        val at = System.currentTimeMillis()
        phone.find(SHUTTER).click()
        phone.find(By.desc("타이머 취소"), 2)
        Thread.sleep(900)
        phone.shot("07_타이머")
        assertEquals("너무 일찍 찍힘", 0, phone.photosAfter(before).size)
        phone.waitPhotos(before)
        assertTrue(System.currentTimeMillis() - at >= 2900)
        // 취소하면 찍히지 않는다
        val again = phone.newest()
        phone.find(SHUTTER).click()
        Thread.sleep(800)
        phone.find(By.desc("타이머 취소"), 2).click()
        Thread.sleep(4500)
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

        // 찍자마자 나가도 저장은 끝까지
        val before = phone.newest()
        phone.find(SHUTTER).click()
        Thread.sleep(600)
        device.pressHome()
        val left = runCatching { phone.waitPhotos(before, 1, 10).single() }.getOrNull()
        phone.log("찍자마자 나감: ${left ?: "저장 안 됨"}")
        left?.decode()?.recycle()
        phone.open(clean = false)
        phone.takePhoto()
        repeat(4) {                                        // 앞뒤를 빠르게 바꿔도 멈추지 않는다
            phone.maybe(By.desc("앞뒤 카메라 바꾸기"))?.click()
            Thread.sleep(350)
        }
        Thread.sleep(2500)
        phone.takePhoto()
    }

    @Test fun i_everySetting() {
        phone.open()
        phone.setting("최고 화질로 저장", false)
        val small = phone.takePhoto()
        phone.log("용량 절약: $small · 양자화 ${small.quantizer()}")
        assertTrue(small.quantizer() in 1.6..12.0)
        phone.setting("최고 화질로 저장", true)

        phone.setting("‘뮤트 카메라’ 앨범에 따로 저장", true)
        assertEquals("DCIM/뮤트 카메라/", phone.takePhoto().folder)

        phone.setting("다른 방식으로 찍기", true)
        val other = phone.takePhoto()
        phone.log("다른 방식: $other · 양자화 ${other.quantizer()}")
        assertEquals("다른 방식에서 화소가 줄었다", phone.biggest(phone.camera(CameraMetadata.LENS_FACING_BACK)!!, 4, 3), other.size)
        assertTrue(other.quantizer() < 1.6)

        phone.setting("격자선", true)
        phone.shot("09_격자")
        phone.tap(By.desc("설정"))
        phone.find(By.text("화질"))
        phone.shot("10_설정")
        device.swipe(540, device.displayHeight * 3 / 4, 540, device.displayHeight / 5, 20)
        Thread.sleep(600)
        phone.shot("11_설정아래")
        phone.tap(By.text("진단 정보 복사"))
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
        stops.lastOrNull()?.click()
        Thread.sleep(900)
        phone.shot("15_배율")
        val zoomed = phone.takePhoto()
        assertEquals("당겨 찍어도 화소는 같아야 함", phone.biggest(phone.camera(CameraMetadata.LENS_FACING_BACK)!!, 4, 3), zoomed.size)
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
