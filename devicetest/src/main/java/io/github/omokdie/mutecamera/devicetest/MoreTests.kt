package io.github.omokdie.mutecamera.devicetest

import android.hardware.camera2.CameraMetadata
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 밖에서 폰을 눕혀 놓고(가속도 센서 값을 바꿔 놓고) 부른다: run.sh */
@RunWith(AndroidJUnit4::class)
class LandscapeTest {
    private val phone = Phone()

    @Test fun landscapePhotoIsUpright() {
        phone.device.wakeUp()
        phone.fresh()
        phone.open()
        val photo = phone.takePhoto()
        phone.shot("20_눕힘")
        phone.log("눕혀 찍은 사진: $photo (EXIF ${photo.exif.rotationDegrees}°)")
        assertEquals(phone.biggest(phone.camera(CameraMetadata.LENS_FACING_BACK)!!, 4, 3), photo.size)
        val turned = photo.exif.rotationDegrees % 180 != 0
        val (w, h) = if (turned) photo.size.height to photo.size.width else photo.size.width to photo.size.height
        assertTrue("눕혀 찍었는데 서 있음", w > h)
    }
}

/** 시험용 안내 파일(devicetest/update-sample.json)을 보게 만든 APK 에서: 새 버전 알림 → 안내 창 → 브라우저 */
@RunWith(AndroidJUnit4::class)
class UpdateTest {
    private val phone = Phone()

    @Test fun newVersionIsAnnounced() {
        phone.device.wakeUp()
        phone.fresh()
        phone.open()
        phone.find(By.text("새 버전 9.9.9"), 20)
        phone.shot("30_새버전")
        phone.tap(By.text("새 버전 9.9.9"))
        phone.find(By.text("받기"))
        phone.shot("31_안내창")
        phone.tap(By.text("받기"))
        Thread.sleep(3000)
        val opened = phone.sh("dumpsys activity activities").lineSequence().filter { "MuteCamera-9.9.9.apk" in it }.toList()
        phone.log("브라우저로 넘긴 주소: ${opened.firstOrNull()?.trim()}")
        phone.shot("32_브라우저")
        assertTrue("브라우저가 열리지 않음: ${phone.screen()}", opened.any { "releases/download/v9.9.9/MuteCamera-9.9.9.apk" in it })

        // 닫은 버전은 다시 알리지 않는다
        phone.open()
        phone.tap(By.desc("이 버전 알림 닫기"))
        assertTrue(phone.device.wait(Until.gone(By.text("새 버전 9.9.9")), 3000))
        phone.open()
        assertNull(phone.maybe(By.text("새 버전 9.9.9"), 3))
    }
}
