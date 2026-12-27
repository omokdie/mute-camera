package io.github.omokdie.mutecamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File

/** 새 버전 안내 파일을 읽는 규칙. 이미 깔린 앱들이 이대로 읽으므로 모양이 바뀌면 안 된다. */
@RunWith(RobolectricTestRunner::class)
class UpdaterTest {
    private val good = "https://github.com/omokdie/mute-camera/releases/download/v1.1.0/MuteCamera-1.1.0.apk"
    private fun json(url: String = good, code: Int = 2, version: String = "1.1.0") =
        """{"version":"$version","versionCode":$code,"notes":" · 고친 것 ","url":"$url","나중에 더할 칸":1}"""

    @Test fun `안내 파일을 읽는다`() {
        assertEquals(Release("1.1.0", 2, "· 고친 것", good), Release.parse(json()))
    }

    @Test fun `우리 저장소의 설치 파일이 아니면 받지 않는다`() {
        for (url in listOf(
            "http://github.com/omokdie/mute-camera/releases/download/v1.1.0/MuteCamera-1.1.0.apk",
            "https://github.com/someone/mute-camera/releases/download/v1.1.0/a.apk",
            "https://github.com.example.com/omokdie/mute-camera/releases/download/v1/a.apk",
            "https://github.com/omokdie/mute-camera/releases/download/../../../../other/a.apk",
            "https://github.com/omokdie/mute-camera/releases/download/v1.1.0/a.exe",
            "",
        )) assertNull(url, Release.parse(json(url)))
        for (bad in listOf("", "<html>404</html>", "{}", "[]", json(code = 0), json(version = " "))) assertNull(bad, Release.parse(bad))
    }

    @Test fun `더 새 버전만, 닫은 버전은 빼고 알린다`() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = Prefs(context)
        val updater = Updater(context, prefs)
        assertNull(updater.banner())
        prefs.updateFound = json(code = BuildConfig.VERSION_CODE)
        assertNull(updater.known())
        prefs.updateFound = json(code = BuildConfig.VERSION_CODE + 1)
        val release = updater.banner()!!
        updater.dismiss(release)
        assertNull(updater.banner())
        assertNotNull("설정에서는 계속 보여야 함", updater.known())
        prefs.updateFound = json(code = BuildConfig.VERSION_CODE + 2)
        assertNotNull("다음 버전은 다시 알림", updater.banner())

        assertTrue(updater.download(release))
        assertEquals(good, shadowOf(context).nextStartedActivity.dataString)
    }

    @Test fun `저장소에 있는 안내 파일이 바르다`() {
        val file = File("../update/latest.json")
        if (!file.exists()) return                       // 첫 릴리스 전
        val release = Release.parse(file.readText())
        assertNotNull("앱이 읽지 못하는 안내 파일", release)
        assertTrue("아직 만들지 않은 버전을 알리고 있음", release!!.code <= BuildConfig.VERSION_CODE)
        assertTrue(release.url.endsWith("/v${release.version}/MuteCamera-${release.version}.apk"))
        assertTrue(release.notes.isNotEmpty())
    }
}
