package io.github.omokdie.mutecamera

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import io.github.omokdie.mutecamera.TestJpeg.jpeg
import io.github.omokdie.mutecamera.TestJpeg.picture
import io.github.omokdie.mutecamera.TestJpeg.withExif
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.util.TimeZone

/** 카메라가 준 바이트가 한 바이트도 바뀌지 않고 갤러리로 가는가 */
@RunWith(RobolectricTestRunner::class)
class PhotoSaverTest {
    private val at = 1_798_409_730_000L          // 2026-12-28 07:15:30 (한국)
    private val zone = TimeZone.getDefault()
    private val saver by lazy { PhotoSaver(RuntimeEnvironment.getApplication()) }
    private lateinit var media: FakeMedia

    @Before fun start() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"))
        media = Robolectric.setupContentProvider(FakeMedia::class.java, MediaStore.AUTHORITY)
    }

    @After fun end() = TimeZone.setDefault(zone)

    /** 카메라가 다 적어 준 사진 (찍은 때까지) */
    private fun complete(): ByteArray {
        val file = File.createTempFile("photo", ".jpg").apply { writeBytes(withExif(jpeg(picture(320, 240), 1f), 6, 320, 240)) }
        ExifInterface(file).run {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:12:28 07:15:30")
            saveAttributes()
        }
        return file.readBytes().also { file.delete() }
    }

    /** 압축된 그림 자료 (머리 조각을 뺀 나머지) */
    private fun scan(b: ByteArray): ByteArray {
        var start = 0
        Jpeg.segments(b, b.size) { marker, at, _ -> if (marker == 0xDA) start = at; true }
        check(start > 0)
        return b.copyOfRange(start, b.size)
    }

    @Test fun `카메라가 준 그대로 저장한다`() {
        val photo = complete()
        val padded = photo.copyOf(photo.size + 3000)                          // 뒤에 0 이 붙은 버퍼
        val uri = saver.save(padded, Jpeg.length(padded), "20261228_071530.jpg", at, ownAlbum = false)
        val row = media.row(uri)
        assertArrayEquals(photo, row.file.readBytes())
        assertEquals("DCIM/Camera/", row.values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals("20261228_071530.jpg", row.values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
        assertEquals("image/jpeg", row.values.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertEquals(at, row.values.getAsLong(MediaStore.MediaColumns.DATE_TAKEN))
        assertEquals("세워 찍은 사진의 회전값은 갤러리의 칸에도", 90, row.values.getAsInteger(MediaStore.MediaColumns.ORIENTATION))
        assertEquals("다 쓴 뒤 보이게 해야 함", 0, row.values.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
        assertEquals("쓰는 동안은 숨겨야 함", listOf(1), row.pendingWhenWritten)

        assertEquals("DCIM/뮤트 카메라/", media.row(saver.save(photo, photo.size, "b.jpg", at, ownAlbum = true)).values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
    }

    @Test fun `저장에 실패하면 쓰다 만 것을 남기지 않는다`() {
        media.broken = true
        assertThrows(Exception::class.java) { saver.save(complete(), 100, "a.jpg", at, false) }
        assertTrue(media.rows.isEmpty())
    }

    @Test @Config(sdk = [28]) fun `옛 안드로이드에서도 그대로 · 이름이 겹치면 번호를 붙인다`() {
        val dir = File(Environment.getExternalStorageDirectory(), "DCIM/Camera")
        val photo = complete()
        repeat(3) { saver.save(photo, photo.size, "20261228_071530.jpg", at, false) }
        assertEquals(listOf("20261228_071530.jpg", "20261228_071530_1.jpg", "20261228_071530_2.jpg"), dir.list()!!.sorted())
        for (f in dir.listFiles()!!) assertArrayEquals(photo, f.readBytes())
    }

    @Test @Config(sdk = [28]) fun `빠진 찍은 때와 회전값만 채우고 그림은 건드리지 않는다`() {
        val dir = File(Environment.getExternalStorageDirectory(), "DCIM/Camera")
        val bare = jpeg(picture(320, 240), 1f)
        saver.save(bare, bare.size, "bare.jpg", at, false, fixOrientation = 6)
        val saved = File(dir, "bare.jpg").readBytes()
        assertArrayEquals("그림이 다시 압축됐다", scan(bare), scan(saved))
        val exif = ExifInterface(ByteArrayInputStream(saved))
        assertEquals("2026:12:28 07:15:30", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("+09:00", exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
        assertEquals(90, exif.rotationDegrees)
        assertNotNull(exif.getAttribute(ExifInterface.TAG_MODEL))

        // 회전값이 이미 있으면 그대로 두고 때만 적는다
        val turned = withExif(bare, 8, 320, 240)
        saver.save(turned, turned.size, "turned.jpg", at, false)
        val again = File(dir, "turned.jpg").readBytes()
        assertArrayEquals(scan(bare), scan(again))
        assertEquals(270, ExifInterface(ByteArrayInputStream(again)).rotationDegrees)
        assertTrue(Tiff.find(again)!!.dated)
    }

    @Test fun `뒤집은 셀카의 EXIF`() {
        // 옛 모습 그대로인 작은 그림은 떼고, 줄어든 크기는 고쳐 적는다
        val src = withExif(jpeg(picture(325, 243), 1f), 1, 325, 243)
        assertTrue(ExifInterface(ByteArrayInputStream(src)).hasThumbnail())
        for (little in listOf(true, false)) {
            val out = JpegFlip.mirror(withExif(jpeg(picture(325, 243), 1f), 1, 325, 243, little))!!
            val exif = ExifInterface(ByteArrayInputStream(out))
            assertFalse("뒤집기 전의 작은 그림이 남았다", exif.hasThumbnail())
            assertEquals(320, exif.getAttributeInt(ExifInterface.TAG_PIXEL_X_DIMENSION, 0))
            assertEquals(243, exif.getAttributeInt(ExifInterface.TAG_PIXEL_Y_DIMENSION, 0))
        }
        assertFalse(Tiff.find(src)!!.dated)
        assertTrue(Tiff.find(complete())!!.dated)
    }

    @Test fun `작은 그림은 바로 선 정사각형`() {
        val photo = withExif(jpeg(picture(1600, 1200), 0.9f), 6, 1600, 1200)
        val small = PhotoSaver.thumbnail(photo, photo.size, 100)!!
        assertEquals(small.width, small.height)
        assertTrue("${small.width}", small.width in 100..200)
        assertNull(PhotoSaver.thumbnail(ByteArray(50), 50, 100))
    }

    @Test fun `파일 이름`() {
        assertEquals("20261228_071530.jpg", PhotoSaver.fileName(at))
        assertEquals("20261228_071530_007.jpg", PhotoSaver.fileName(at, burst = 7))
    }

    /** 갤러리(MediaStore) 흉내: 줄 하나에 파일 하나 */
    class FakeMedia : ContentProvider() {
        class Row(val id: Long, val values: ContentValues, val file: File) { val pendingWhenWritten = mutableListOf<Int?>() }

        val rows = mutableListOf<Row>()
        var broken = false
        fun row(uri: Uri) = rows.first { it.id == uri.lastPathSegment!!.toLong() }

        override fun onCreate() = true
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val row = Row((rows.maxOfOrNull { it.id } ?: 0) + 1, ContentValues(values), File.createTempFile("media", ".jpg").apply { deleteOnExit() })
            rows += row
            return Uri.withAppendedPath(uri, "${row.id}")
        }
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?): Int { row(uri).values.putAll(values); return 1 }
        override fun delete(uri: Uri, where: String?, args: Array<String>?): Int { rows.remove(row(uri)); return 1 }
        override fun getType(uri: Uri) = "image/jpeg"
        override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor = MatrixCursor(columns ?: arrayOf("_id"))
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (broken) throw FileNotFoundException("저장 공간 없음")
            row(uri).let { it.pendingWhenWritten += it.values.getAsInteger(MediaStore.MediaColumns.IS_PENDING) }
            return ParcelFileDescriptor.open(row(uri).file, ParcelFileDescriptor.parseMode(mode))
        }
    }
}
