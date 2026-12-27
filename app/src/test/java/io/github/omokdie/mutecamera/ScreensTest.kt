package io.github.omokdie.mutecamera

import android.Manifest
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.children
import androidx.core.view.isVisible
import io.github.omokdie.mutecamera.ui.CameraLayout
import io.github.omokdie.mutecamera.ui.EvenRow
import io.github.omokdie.mutecamera.ui.FinderOverlay
import io.github.omokdie.mutecamera.ui.ShutterButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 여러 화면 크기에서 촬영 · 설정 화면을 실제로 그려 본다. 그림은 app/build/shots 에 남는다.
 * 여기에는 카메라가 없으므로 미리보기 자리에 그린 풍경을 넣는다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class ScreensTest {
    private val sizes12 = listOf(PhotoSize(4000, 3000))
    private val finder = Finder(
        front = false, canFlip = true, mode = Mode.PHOTO, modes = listOf(Mode.PHOTO, Mode.HDR, Mode.NIGHT),
        ratio = Ratio.R4_3, ratios = Ratio.entries, size = sizes12[0], sizes = sizes12,
        stops = Zoom.stops(listOf(Lens("0", 1f, 0.6f, 30f, listOf(0.6f, 1f, 3f)))), hasFlash = true, sideways = true,
    )

    private fun main(finder: Finder?, inset: Insets = Insets.of(0, 100, 0, 72), more: (MainActivity) -> Unit = {}): MainActivity {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.find<CameraLayout>().inset = inset
        if (finder != null) {
            a.onTrouble(null)
            val cover = a.field<ImageView>("cover")
            cover.setImageBitmap(scenery())
            cover.isVisible = true
            a.onFinder(finder)
        }
        more(a)
        shadowOf(Looper.getMainLooper()).idle()
        return a
    }

    // ── 촬영 화면 ──

    @Test fun phone() {
        val a = main(finder) {
            it.onZoom(1f)
            it.showPhoto()
        }
        checkPlaces(a)
        a.shoot("phone")
    }

    @Test fun phoneWide() {
        val a = main(finder.copy(ratio = Ratio.R16_9, size = PhotoSize(4000, 2252))) { it.onZoom(3f); it.showPhoto() }
        checkPlaces(a)
        a.shoot("phone_16_9")
    }

    @Test fun phoneSquare() {
        val a = main(finder.copy(ratio = Ratio.R1_1, size = PhotoSize(2992, 2992), modes = listOf(Mode.PHOTO))) { it.onZoom(0.6f) }
        checkPlaces(a)
        a.shoot("phone_1_1")
    }

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun smallPhone() {
        for (r in Ratio.entries) {
            val a = main(finder.copy(ratio = r), Insets.of(0, 0, 0, 96)) { it.onZoom(1f) }
            checkPlaces(a)
            a.shoot("small_${r.name}")
        }
    }

    @Test @Config(qualifiers = "w831dp-h714dp-land-xhdpi") fun foldOpen() {
        val a = main(finder.copy(sideways = false), Insets.of(0, 60, 0, 48)) { it.onZoom(1f); it.showPhoto() }
        checkPlaces(a)
        a.shoot("fold_open_land")
    }

    @Test @Config(qualifiers = "w714dp-h831dp-xhdpi") fun foldOpenPortrait() {
        val a = main(finder, Insets.of(0, 60, 0, 48)) { it.onZoom(1f); it.showPhoto() }
        checkPlaces(a)
        a.shoot("fold_open_port")
    }

    @Test @Config(qualifiers = "w800dp-h1280dp-hdpi") fun tablet() {
        val a = main(finder, Insets.of(0, 36, 0, 36)) { it.onZoom(1f) }
        checkPlaces(a)
        a.shoot("tablet")
    }

    @Test @Config(qualifiers = "w360dp-h380dp-xhdpi") fun flipCover() {
        val a = main(finder, Insets.of(0, 0, 0, 40)) { it.onZoom(1f) }
        checkPlaces(a)
        a.shoot("flip_cover")
    }

    @Test fun focusAndNotice() {
        val a = main(finder.copy(front = true, hasFlash = false, stops = finder.stops.take(2))) {
            Prefs(it).run { flash = Flash.ON; timer = 3; grid = true }
            it.field<FinderOverlay>("glass").run { grid = true; canExpose = true }
            it.onZoom(1f)
            it.onFinder(it.fakeFinder().copy(front = true, hasFlash = false))
            it.onNotice(R.string.focus_locked)
            it.onNightHint(true)
            val glass = it.field<FinderOverlay>("glass")
            glass.layout(0, 0, 1236, 1648)
            FinderOverlay::class.java.getDeclaredMethod("focusAt", Float::class.java, Float::class.java, Boolean::class.java)
                .apply { isAccessible = true }.invoke(glass, 520f, 700f, true)
            it.field<View>("banner").isVisible = true
            it.field<TextView>("bannerText").text = "새 버전 1.0.1"
        }
        a.shoot("focus")
    }

    @Test fun noCamera() {
        val a = main(null)
        a.onTrouble(R.string.trouble_busy)
        a.shoot("trouble")
    }

    @Test fun welcome() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.shoot("welcome")
        Prefs(a).welcomed = true
        Robolectric.buildActivity(MainActivity::class.java).setup().get().shoot("permission")
    }

    @Test fun `눌러도 소리가 나는 뷰가 하나도 없다`() {
        val loud = mutableListOf<String>()
        fun walk(v: View) {
            if (v.isSoundEffectsEnabled) loud += "$v"
            if (v is ViewGroup) v.children.forEach(::walk)
        }
        walk(main(finder).window.decorView.findViewById(android.R.id.content))
        walk(Robolectric.buildActivity(SettingsActivity::class.java).setup().get().window.decorView.findViewById(android.R.id.content))
        assertEquals(emptyList<String>(), loud.filter { "ContentFrameLayout" !in it && "android:id/content" !in it })
    }

    // ── 설정 화면 ──

    @Test @Config(qualifiers = "w412dp-h1500dp-xhdpi") fun settings() {
        Robolectric.buildActivity(SettingsActivity::class.java).setup().get().shoot("settings")
    }

    @Test @Config(qualifiers = "w412dp-h1500dp-night-xhdpi") fun settingsNight() {
        Robolectric.buildActivity(SettingsActivity::class.java).setup().get().shoot("settings_night")
    }

    /** 갤럭시에서 글자를 가장 크게 한 좁은 화면: 잘리는 글이 없어야 한다 */
    @Test @Config(qualifiers = "w360dp-h780dp-xhdpi") fun biggestFont() {
        RuntimeEnvironment.setFontScale(2f)
        val settings = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        settings.shoot("big_settings")
        checkTexts(settings)
        Robolectric.buildActivity(MainActivity::class.java).setup().get().run { shoot("big_welcome"); checkTexts(this) }
        val a = main(finder, Insets.of(0, 80, 0, 96)) { it.onZoom(1f); it.onNightHint(true) }
        a.shoot("big_camera")
        checkPlaces(a)
        checkTexts(a)
    }

    @Test fun updateDialog() {
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val prefs = Prefs(a)
        MainActivity.showUpdate(a, Updater(a, prefs), Release("1.0.1", 2, "· 야간 촬영이 더 빨라졌어요\n· 셀카 저장 방향을 고를 수 있어요", "https://example.com/a.apk"))
        shadowOf(Looper.getMainLooper()).idle()
        val window = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!
        val v = window.decorView
        val b = createBitmap(v.width, v.height)
        PixelCopy.request(window, b, {}, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        File("build/shots/dialog.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ── 도우미 ──

    private fun checkPlaces(a: MainActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        val layout = a.find<CameraLayout>()
        val whole = Rect(0, 0, layout.width, layout.height)
        fun at(v: View) = Rect().also { v.getDrawingRect(it); layout.offsetDescendantRectToMyCoords(v, it) }
        val shutter = at(a.find<ShutterButton>())
        assertTrue("셔터가 화면 밖 $shutter / $whole", whole.contains(shutter))
        assertTrue("셔터가 너무 작음 $shutter", shutter.width() >= 70 * a.resources.displayMetrics.density)
        // 단추끼리 겹치지 않는다
        val buttons = layout.descendants().filter { it.isClickable && it.isShown && it !is FinderOverlay && it !is ViewGroup && it.width > 0 }.toList()
        for (i in buttons.indices) for (j in 0 until i) {
            val (p, q) = at(buttons[i]) to at(buttons[j])
            assertFalse("${buttons[i].contentDescription ?: buttons[i]} $p 와 ${buttons[j].contentDescription ?: buttons[j]} $q 가 겹침", Rect.intersects(p, q))
        }
        // 미리보기는 찍히는 비율 그대로
        val f = a.field<ImageView>("cover").parent as View
        assertEquals(layout.aspect.toDouble(), f.width.toDouble() / f.height, 0.01)
        for (row in layout.children.filterIsInstance<EvenRow>()) assertTrue(whole.contains(at(row)))
    }

    private fun checkTexts(a: Activity) {
        for (t in a.window.decorView.descendants().filterIsInstance<TextView>().filter { it.isShown && it.text.isNotEmpty() && it.width > 0 }) {
            val text = t.layout
            assertTrue("글이 위아래로 잘림: ${t.text}", text.height <= t.height - t.compoundPaddingTop - t.compoundPaddingBottom + 1)
            for (i in 0 until text.lineCount) assertTrue("글이 옆으로 잘림: ${t.text}", text.getLineMax(i) <= t.width - t.compoundPaddingLeft - t.compoundPaddingRight + 1)
            assertEquals("글을 줄임표로 줄임: ${t.text}", 0, (0 until text.lineCount).sumOf { text.getEllipsisCount(it) })
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) for (c in children) yieldAll(c.descendants())
    }

    private inline fun <reified T : View> Activity.find(): T = window.decorView.descendants().filterIsInstance<T>().first()

    @Suppress("UNCHECKED_CAST")
    private fun <T> MainActivity.field(name: String): T =
        MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T

    private fun MainActivity.fakeFinder() = finder

    private fun MainActivity.showPhoto() {
        MainActivity::class.java.getDeclaredMethod("showThumb", Bitmap::class.java, Boolean::class.java)
            .apply { isAccessible = true }.invoke(this, scenery(200, 200), false)
    }

    private fun Activity.shoot(name: String) {
        shadowOf(Looper.getMainLooper()).idle()
        val v = window.decorView
        val b = createBitmap(v.width, v.height)
        PixelCopy.request(window, b, {}, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        val dir = File("build/shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 미리보기 대신 보여 줄 해 질 녘 산 */
    private fun scenery(w: Int = 900, h: Int = 1200): Bitmap {
        val b = createBitmap(w, h)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h * 0.7f, intArrayOf(0xFF27406B.toInt(), 0xFFB5739A.toInt(), 0xFFF7B267.toInt()), null, Shader.TileMode.CLAMP)
        c.drawPaint(p)
        p.shader = null
        p.color = 0xFFFFE3B0.toInt()
        c.drawCircle(w * 0.68f, h * 0.5f, w * 0.07f, p)
        for ((i, color) in intArrayOf(0xFF7A5C86.toInt(), 0xFF4A4670.toInt(), 0xFF232A47.toInt()).withIndex()) {
            val base = h * (0.56f + i * 0.13f)
            val path = Path().apply {
                moveTo(0f, h.toFloat()); lineTo(0f, base)
                for (k in 0..6) lineTo(w * (k + 0.5f) / 7f, base - h * (if (k % 2 == i % 2) 0.11f else 0.02f))
                lineTo(w.toFloat(), base); lineTo(w.toFloat(), h.toFloat()); close()
            }
            p.color = color
            c.drawPath(path, p)
        }
        return b
    }
}
