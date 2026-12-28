package io.github.omokdie.mutecamera

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 찍은 바이트를 그대로 갤러리(MediaStore)에 넣는다. */
class PhotoSaver(private val context: Context) {
    private val resolver = context.contentResolver

    /**
     * @param fixOrientation 카메라가 회전값을 적어 주지 않은 폰에서만 0 이 아님 → 저장한 뒤 EXIF 에 적어 넣는다
     * @return 갤러리에서 열 수 있는 주소
     */
    fun save(jpeg: ByteArray, length: Int, name: String, takenAt: Long, ownAlbum: Boolean, fixOrientation: Int = 0): Uri {
        val folder = if (ownAlbum) "${Environment.DIRECTORY_DCIM}/$ALBUM" else "${Environment.DIRECTORY_DCIM}/Camera"
        // 확장(야간) 촬영처럼 찍은 때가 빠진 사진은 갤러리에서 순서가 뒤섞이지 않게 채워 넣는다
        val undated = Tiff.find(jpeg, length)?.dated != true
        val patch = if (fixOrientation == 0 && !undated) null else { exif: ExifInterface ->
            if (fixOrientation > 0) exif.setAttribute(ExifInterface.TAG_ORIENTATION, "$fixOrientation")
            if (undated) date(exif, takenAt)
            exif.saveAttributes()                                    // EXIF 만 바뀌고 사진은 다시 압축되지 않는다
        }
        val row = ContentValues().apply {
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.ImageColumns.DATE_TAKEN, takenAt)
            // 갤러리가 사진을 훑어 알아내기 전에 열어도 누워 보이지 않게 미리 적어 둔다
            put(MediaStore.Images.ImageColumns.ORIENTATION, Jpeg.degreesOf(if (fixOrientation > 0) fixOrientation else Jpeg.orientation(jpeg, length)))
        }
        return if (Build.VERSION.SDK_INT >= 29) insert(jpeg, length, name, folder, row, patch)
        else legacy(jpeg, length, name, folder, row, patch)
    }

    @RequiresApi(29)
    private fun insert(jpeg: ByteArray, length: Int, name: String, folder: String, row: ContentValues, patch: ((ExifInterface) -> Unit)?): Uri {
        val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(images, row.apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)               // 다 쓸 때까지 갤러리에 안 보이게
        }) ?: throw IOException("갤러리에 자리를 만들지 못함")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("파일을 열지 못함")).use { it.write(jpeg, 0, length) }
            if (patch != null) resolver.openFileDescriptor(uri, "rw")?.use { patch(ExifInterface(it.fileDescriptor)) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }         // 쓰다 만 파일을 남기지 않음
            throw e
        }
    }

    /** 안드로이드 8 · 9: 파일을 직접 쓰고 갤러리에 알린다. */
    @Suppress("DEPRECATION")
    private fun legacy(jpeg: ByteArray, length: Int, name: String, folder: String, row: ContentValues, patch: ((ExifInterface) -> Unit)?): Uri {
        val dir = File(Environment.getExternalStorageDirectory(), folder)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("폴더를 만들지 못함: $dir")
        val stem = name.removeSuffix(".jpg")
        val file = generateSequence(0) { it + 1 }.map { File(dir, if (it == 0) name else "${stem}_$it.jpg") }.first { !it.exists() }
        try {
            file.outputStream().use { it.write(jpeg, 0, length) }
            if (patch != null) patch(ExifInterface(file))
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, row.apply {
            put(MediaStore.MediaColumns.DATA, file.path)
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
        })
        MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf("image/jpeg"), null)
        return uri ?: Uri.fromFile(file)
    }

    private fun date(exif: ExifInterface, at: Long) {
        val time = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date(at))
        val zone = SimpleDateFormat("XXX", Locale.US).format(Date(at)).replace("Z", "+00:00")
        exif.setAttribute(ExifInterface.TAG_DATETIME, time)
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, time)
        exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, time)
        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, zone)
        if (exif.getAttribute(ExifInterface.TAG_MAKE) == null) exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        if (exif.getAttribute(ExifInterface.TAG_MODEL) == null) exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
    }

    /** 이 앱이 마지막으로 찍은 사진. 권한 없이도 자기가 만든 사진은 볼 수 있다. */
    fun latest(): Uri? = runCatching {
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val mine = Build.VERSION.SDK_INT >= 29
        // 갤러리 전체를 볼 수 있는 옛 안드로이드에서는 남의 사진을 내 것처럼 보여 주지 않는다
        if (!mine) return null
        resolver.query(
            images, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
            arrayOf(context.packageName), "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC",
        )?.use { if (it.moveToFirst()) ContentUris.withAppendedId(images, it.getLong(0)) else null }
    }.getOrNull()

    /** 저장된 사진의 작은 그림 (앱을 다시 열었을 때) */
    fun thumbnail(uri: Uri, side: Int): Bitmap? = runCatching {
        resolver.openInputStream(uri)?.use { it.readBytes() }?.let { thumbnail(it, it.size, side) }
    }.getOrNull()

    companion object {
        const val ALBUM = "뮤트 카메라"

        /** 갤럭시 기본 카메라와 같은 이름(20261228_071530.jpg)이라 갤러리에서 함께 정렬된다. */
        fun fileName(at: Long, burst: Int = 0): String {
            val time = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(at))
            return if (burst > 0) "%s_%03d.jpg".format(Locale.US, time, burst) else "$time.jpg"
        }

        /** 화면에 띄울 작은 그림. 큰 사진을 통째로 풀지 않고 8분의 1 · 16분의 1 로 줄여 푼다. */
        fun thumbnail(jpeg: ByteArray, length: Int, side: Int, orientation: Int = Jpeg.orientation(jpeg, length)): Bitmap? {
            val full = Jpeg.size(jpeg, length) ?: return null
            var sample = 1
            while (minOf(full.width, full.height) / (sample * 2) >= side) sample *= 2
            val small = BitmapFactory.decodeByteArray(jpeg, 0, length, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            // 가운데를 정사각형으로 자르고, 바로 보이게 돌린다
            val cut = minOf(small.width, small.height)
            val turn = Matrix().apply { postRotate(Jpeg.degreesOf(orientation).toFloat()) }
            return Bitmap.createBitmap(small, (small.width - cut) / 2, (small.height - cut) / 2, cut, cut, turn, true)
        }
    }
}
