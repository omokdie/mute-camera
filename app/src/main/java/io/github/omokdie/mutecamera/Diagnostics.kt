package io.github.omokdie.mutecamera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import androidx.core.content.edit
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 문제가 생겼을 때 사용자가 복사해 보내 줄 글. 사진 · 위치 · 계정 같은 것은 넣지 않는다. */
object Diagnostics {
    fun text(context: Context, prefs: Prefs): String = buildString {
        appendLine("뮤트 카메라 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL} · 안드로이드 ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.DISPLAY}")
        appendLine("설정: 비율 ${prefs.ratio?.label ?: "기본"} 화질 ${if (prefs.bestQuality) 100 else 95} 울트라HDR ${prefs.ultraHdr} 뒤집기 ${prefs.mirrorSelfie} 다른방식 ${prefs.quietRequest}")
        if (prefs.lastShot.isNotEmpty()) appendLine("마지막 촬영: ${prefs.lastShot}")
        val manager = context.getSystemService(CameraManager::class.java)
        val ids = runCatching { manager.cameraIdList.toList() }.getOrElse { appendLine("카메라 목록을 읽지 못함: $it"); emptyList() }
        for (id in ids) appendLine(runCatching { camera(manager, id) }.getOrElse { "카메라 $id: $it" })
        if (prefs.lastCrash.isNotEmpty()) appendLine().appendLine("마지막 오류:").appendLine(prefs.lastCrash)
    }.trimEnd()

    private fun camera(manager: CameraManager, id: String): String {
        val c = manager.getCameraCharacteristics(id)
        val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraMetadata.LENS_FACING_FRONT -> "앞"
            CameraMetadata.LENS_FACING_BACK -> "뒤"
            else -> "외부"
        }
        val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "3"
            else -> "EXTERNAL"
        }
        val sizes = CameraEngine.jpegSizes(c)
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val best = Ratio.entries.mapNotNull { r ->
            PhotoSizes.choices(sizes, r, sensor?.let { it.width.toLong() * it.height } ?: 0).takeIf { it.isNotEmpty() }?.let { "${r.label} ${it.joinToString("/")}" }
        }
        val zoom = if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.toString() else null
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString("/")
        val inside = if (Build.VERSION.SDK_INT >= 28) c.physicalCameraIds.takeIf { it.isNotEmpty() }?.joinToString(",") else null
        val formats = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.outputFormats?.toList().orEmpty()
        // 50M · 200M 을 다른 앱에도 열어 준 휴대폰인지 (갤럭시는 대개 기본 카메라에만 열어 둔다)
        val big = if (Build.VERSION.SDK_INT >= 31) c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.let { size ->
            val open = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)?.getOutputSizes(ImageFormat.JPEG).orEmpty()
            "고화소 센서 $size 열린 크기 ${open.take(3).joinToString("/").ifEmpty { "없음" }}"
        } else null
        val extensions = if (Build.VERSION.SDK_INT >= 31) runCatching {
            manager.getCameraExtensionCharacteristics(id).supportedExtensions.joinToString(",") {
                when (it) {
                    CameraExtensionCharacteristics.EXTENSION_NIGHT -> "야간"
                    CameraExtensionCharacteristics.EXTENSION_HDR -> "HDR"
                    CameraExtensionCharacteristics.EXTENSION_AUTOMATIC -> "자동"
                    CameraExtensionCharacteristics.EXTENSION_BOKEH -> "배경흐림"
                    else -> "$it"
                }
            }
        }.getOrNull() else null
        return listOfNotNull(
            "카메라 $id($facing) $level", "센서 ${sensor ?: "?"}", big, best.joinToString(" "),
            focal?.let { "초점거리 $it" }, zoom?.let { "줌 $it" }, inside?.let { "렌즈 $it" },
            if (JPEG_R in formats) "울트라HDR ${CameraEngine.jpegSizes(c, JPEG_R).firstOrNull()}" else null, extensions?.takeIf { it.isNotEmpty() }?.let { "확장 $it" },
        ).joinToString(" · ")
    }

    /** 앱이 죽으면 이유를 적어 두었다가 진단 정보에 넣는다. 그다음은 시스템이 하던 대로. */
    fun rememberCrashes(prefs: Prefs) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val trace = StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString()
                val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                // apply() 는 앱이 끝나기 전에 못 쓸 수 있어 바로 쓴다
                prefs.store.edit(commit = true) { putString("lastCrash", "$at ${BuildConfig.VERSION_NAME} [${thread.name}]\n${trace.take(4000)}") }
            }
            before?.uncaughtException(thread, e)
        }
    }

    private const val JPEG_R = 0x1005
}
