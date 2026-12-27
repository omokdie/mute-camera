package io.github.omokdie.mutecamera

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.net.toUri
import org.json.JSONException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** 저장소의 update/latest.json 에 적힌 새 버전 */
data class Release(val version: String, val code: Int, val notes: String, val url: String) {
    companion object {
        /**
         * 받을 주소는 이 앱의 GitHub 릴리스만 받아들인다. 안내 파일이 잘못되거나 바뀌어도
         * 엉뚱한 곳의 파일을 받게 하지 않으려는 것.
         */
        fun parse(json: String, downloads: String = "${BuildConfig.RELEASES}/download/"): Release? = try {
            val o = JSONObject(json)
            Release(o.getString("version"), o.getInt("versionCode"), o.optString("notes").trim(), o.getString("url"))
                .takeIf { it.code > 0 && it.version.isNotBlank() && it.url.startsWith(downloads) && ".." !in it.url && it.url.endsWith(".apk") }
        } catch (e: JSONException) {
            null
        }
    }
}

/**
 * 새 버전 알림 (울림과 같은 방식).
 *
 * 앱이 직접 설치하지 않고 브라우저로 설치 파일을 받게 한다. 앱 안에서 다른 앱을 설치하는 권한
 * (REQUEST_INSTALL_PACKAGES)을 넣으면 구글 Play 프로텍트가 '유해한 앱'으로 막는 일이 있어서다.
 */
class Updater(private val context: Context, private val prefs: Prefs) {

    /** 이미 알고 있는 새 버전. 최신이거나 사용자가 닫은 버전이면 null */
    fun known(): Release? = Release.parse(prefs.updateFound)?.takeIf { it.code > BuildConfig.VERSION_CODE }
    fun banner(): Release? = known()?.takeIf { it.code != prefs.updateSeen }
    fun dismiss(release: Release) { prefs.updateSeen = release.code }

    /** 켤 때마다 묻지 않고 6시간에 한 번만 */
    fun checkIfDue(done: () -> Unit) {
        if (!prefs.autoUpdate) return
        val since = System.currentTimeMillis() - prefs.updateCheckedAt
        if (since in 0 until EVERY) return
        check { if (it) done() }
    }

    /** 지금 확인. [done] 은 확인이 됐는지 (새 버전이 있는지는 [known]) */
    fun check(done: (Boolean) -> Unit) {
        thread(name = "새 버전 확인") {
            val text = runCatching { fetch(BuildConfig.UPDATE_URL) }.onFailure { Log.i("MuteCamera", "새 버전 확인 실패: $it") }.getOrNull()
            val ok = text != null && Release.parse(text) != null
            if (ok) {
                prefs.updateFound = text!!
                prefs.updateCheckedAt = System.currentTimeMillis()
            }
            Handler(Looper.getMainLooper()).post { done(ok) }
        }
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "MuteCamera/${BuildConfig.VERSION_NAME}")
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            return c.inputStream.use { it.readNBytesCompat(64 * 1024) }.toString(Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    /** 안내 파일은 수백 바이트. 그보다 훨씬 큰 것이 오면 읽다 만다. */
    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    /** 브라우저로 설치 파일을 받는다. */
    fun download(release: Release): Boolean = open(context, release.url)

    companion object {
        private const val EVERY = 6 * 60 * 60 * 1000L

        fun open(context: Context, url: String): Boolean = try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }
}
