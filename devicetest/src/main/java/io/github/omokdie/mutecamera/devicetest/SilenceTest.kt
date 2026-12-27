@file:Suppress("DEPRECATION")

package io.github.omokdie.mutecamera.devicetest

import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.media.MediaActionSound
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import io.github.omokdie.mutecamera.devicetest.Phone.Companion.SHUTTER
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 정말 아무 소리도 나지 않는가.
 *
 * 귀 대신 안드로이드의 소리 섞는 곳(AudioFlinger)을 본다. 어떤 앱이 어떤 방법으로 소리를 내든 거기를 거치고,
 * 스피커로 내보낸 양(Total writes)이 늘어난다. 잡아내는 방법이 맞는지는 일부러 소리를 내서 먼저 확인한다.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class SilenceTest {
    private val phone = Phone()

    @Before fun start() {
        phone.device.wakeUp()
        phone.sh("settings put system sound_effects_enabled 1")          // 휴대폰의 '터치 소리'를 켠 채로
        for (stream in listOf(1, 2, 3, 5)) phone.sh("cmd media_session volume --stream $stream --set 5")
        phone.fresh()
    }

    @After fun end() { phone.sh("am force-stop $APP") }

    /** 지금까지 스피커 쪽으로 내보낸 덩어리 수 */
    private fun written(): Long = phone.sh("dumpsys media.audio_flinger").lineSequence()
        .mapNotNull { Regex("""^\s*(?:Total writes|Frames written): (\d+)""").find(it)?.groupValues?.get(1)?.toLong() }.sum()

    /** 아무도 소리를 내지 않아 잠잠해질 때까지 */
    private fun settle(): Long {
        var before = written()
        var still = 0
        repeat(40) {
            Thread.sleep(500)
            val now = written()
            if (now == before) still++ else still = 0
            before = now
            if (still >= 4) return now
        }
        throw AssertionError("시작 전부터 계속 소리가 나고 있음")
    }

    private fun during(what: String, run: () -> Unit): Long {
        val before = settle()
        run()
        Thread.sleep(1500)
        return (written() - before).also { phone.log("$what → 내보낸 소리 $it") }
    }

    @Test fun a_detectorWorks() {
        assertTrue("셔터 소리를 틀었는데 못 잡음", during("일부러 튼 셔터 소리") {
            MediaActionSound().run { load(MediaActionSound.SHUTTER_CLICK); Thread.sleep(500); play(MediaActionSound.SHUTTER_CLICK); Thread.sleep(800); release() }
        } > 0)
        during("다른 앱(설정)의 단추 누르기 — 터치 소리") {
            phone.sh("am start -W -a android.settings.SETTINGS")
            Thread.sleep(1000)
            phone.device.click(phone.device.displayWidth / 2, phone.device.displayHeight / 2)
            Thread.sleep(1000)
            phone.device.pressHome()
        }
        if (Build.VERSION.SDK_INT >= 33) phone.log("셔터 소리를 꼭 내야 하는 휴대폰인가: ${MediaActionSound.mustPlayShutterSound()}")
        val old = during("옛 방식(Camera1)으로 찍기") { oldCamera() }
        // 안드로이드 9 까지의 가상 기기는 '꼭 내야 하는' 설정이 먹지 않아 옛 방식도 조용할 수 있다
        assertTrue("옛 방식 촬영에서 나는 강제 셔터 소리를 못 잡음", old > 0 || Build.VERSION.SDK_INT <= 28)
    }

    /** 셔터 소리를 끄려고 해도 휴대폰이 강제로 내는 옛 방식 */
    private fun oldCamera() {
        val taken = CountDownLatch(1)
        val camera = Camera.open(0)
        try {
            val off = camera.enableShutterSound(false)
            phone.log("옛 방식에서 소리 끄기 허락: $off")
            if (off) camera.enableShutterSound(true)
            camera.setPreviewTexture(SurfaceTexture(0))
            camera.startPreview()
            Thread.sleep(1000)
            camera.takePicture(null, null, { _, _ -> taken.countDown() })
            assertTrue("옛 방식 촬영 실패", taken.await(15, TimeUnit.SECONDS))
        } finally {
            camera.release()
        }
    }

    @Test fun b_muteCameraIsSilent() {
        phone.open()
        val before = phone.newest()
        assertEquals("찍을 때 소리가 났다", 0L, during("뮤트 카메라로 5장") {
            repeat(5) { phone.find(SHUTTER).click(); Thread.sleep(1200) }
        })
        assertTrue(phone.photosAfter(before).size >= 4)

        assertEquals("길게 눌러 찍을 때 소리가 났다", 0L, during("연속 촬영") {
            val s = phone.find(SHUTTER).visibleCenter
            phone.device.swipe(s.x, s.y, s.x, s.y, 400)
            Thread.sleep(2000)
        })
        assertEquals("음량 버튼으로 찍을 때 소리가 났다", 0L, during("음량 버튼") {
            repeat(2) { phone.device.pressKeyCode(android.view.KeyEvent.KEYCODE_VOLUME_DOWN); Thread.sleep(1200) }
        })
        assertEquals("앞 카메라 · 타이머에서 소리가 났다", 0L, during("앞 카메라와 타이머") {
            phone.maybe(By.desc("앞뒤 카메라 바꾸기"))?.click()
            Thread.sleep(2000)
            phone.tap(By.desc("타이머 끔"))
            Thread.sleep(500)
            phone.find(SHUTTER).click()
            Thread.sleep(4500)
        })
    }

    @Test fun c_buttonsAreSilent() {
        phone.open()
        assertEquals("단추를 누를 때 소리가 났다", 0L, during("앱의 모든 단추") {
            phone.device.findObjects(By.desc(java.util.regex.Pattern.compile("플래시.*|타이머.*|사진 비율.*|사진 크기.*"))).map { it.visibleCenter }.forEach {
                phone.device.click(it.x, it.y)
                Thread.sleep(700)
            }
            phone.device.click(phone.device.displayWidth / 2, phone.device.displayHeight * 2 / 5)
            Thread.sleep(500)
            phone.setting("격자선", true)
            phone.setting("다른 방식으로 찍기", true)
            phone.find(SHUTTER).click()
            Thread.sleep(1500)
        })
    }
}
