package io.github.omokdie.mutecamera.devicetest

import android.hardware.camera2.CameraMetadata
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 밖에서 폰을 돌려 놓고(가속도 센서 값을 바꿔 놓고) 부른다: run.py. turned = 시계 방향으로 돌린 각도 */
@RunWith(AndroidJUnit4::class)
class TurnedTest {
    private val phone = Phone()

    @Test fun photoIsUpright() {
        val turned = InstrumentationRegistry.getArguments().getString("turned")!!.toInt()
        phone.device.wakeUp()
        phone.fresh()
        phone.open()
        for (facing in listOf(CameraMetadata.LENS_FACING_BACK, CameraMetadata.LENS_FACING_FRONT)) {
            val id = phone.camera(facing) ?: continue
            val front = facing == CameraMetadata.LENS_FACING_FRONT
            if (front) { phone.tap(By.desc("앞뒤 카메라 바꾸기")); Thread.sleep(2500) }
            val photo = phone.takePhoto()
            Thread.sleep(600)
            phone.shot("20_돌림${turned}_${if (front) "앞" else "뒤"}")
            // 센서가 붙은 각도 + 폰을 돌린 각도 = 바로 보려면 돌려야 하는 각도
            val sensor = phone.sensorDegrees(id)
            val want = (if (front) sensor - turned + 360 else sensor + turned) % 360
            phone.log("${turned}° 돌려 찍음 ${if (front) "앞" else "뒤"}: $photo · 센서 $sensor° · EXIF ${photo.exif.rotationDegrees}° · 기대 $want°")
            assertEquals(phone.expected(id), photo.size)
            assertEquals("사진이 바로 서지 않음", want, photo.exif.rotationDegrees)
        }
    }
}

/** 시험용 안내 파일(devicetest/update-sample.json)을 보게 만든 APK 에서: 새 버전 알림 → 안내 창 → 브라우저 */
@RunWith(AndroidJUnit4::class)
class UpdateTest {
    private val phone = Phone()

    @Test fun newVersionIsAnnounced() {
        phone.device.wakeUp()
        phone.fresh()
        // GitHub 가 잠깐 503 을 줄 때가 있다. 앱은 다음에 열 때 다시 물어본다
        phone.open()
        repeat(3) { if (phone.maybe(By.text("새 버전 9.9.9"), 15) == null) phone.open() }
        phone.shot("30_새버전")
        phone.tap(By.text("새 버전 9.9.9"))
        phone.find(By.text("받기"))
        phone.shot("31_안내창")
        phone.sh("logcat -c")
        phone.tap(By.text("받기"))
        // 넘긴 주소. 크롬이 첫 안내를 띄우면 화면 목록에는 없고 '열어라' 기록에만 있다 (기록에서는 뒷부분이 가려진다)
        fun opened() = (phone.sh("dumpsys activity activities").lineSequence().filter { "MuteCamera-9.9.9.apk" in it } +
            phone.sh("logcat -d -v brief").lineSequence().filter { "START u0" in it && "action.VIEW" in it && "dat=https://github.com/" in it })
            .map { it.trim().take(260) }.distinct().toList()
        val until = System.currentTimeMillis() + 15_000
        while (opened().isEmpty() && System.currentTimeMillis() < until) Thread.sleep(500)
        phone.log("브라우저로 넘긴 주소: ${opened()}")
        Thread.sleep(1500)
        phone.shot("32_브라우저")
        assertTrue("브라우저가 열리지 않음: ${phone.screen()}", opened().isNotEmpty())

        // 닫은 버전은 다시 알리지 않는다
        phone.open()
        phone.tap(By.desc("이 버전 알림 닫기"))
        assertTrue(phone.device.wait(Until.gone(By.text("새 버전 9.9.9")), 3000))
        Thread.sleep(1000)                                 // 바로 강제로 죽이면 기억이 디스크에 적히기 전일 수 있다
        phone.open()
        assertNull(phone.maybe(By.text("새 버전 9.9.9"), 3))
    }
}
