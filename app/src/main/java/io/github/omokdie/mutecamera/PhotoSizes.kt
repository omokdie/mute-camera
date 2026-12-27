package io.github.omokdie.mutecamera

import kotlin.math.abs
import kotlin.math.roundToInt

/** 사진 비율. 카메라 센서 방향(긴 쪽이 가로)으로 적고, 화면에는 폰을 세로로 든 모양(3:4)으로 보여 준다. */
enum class Ratio(val long: Int, val short: Int) {
    R4_3(4, 3), R16_9(16, 9), R1_1(1, 1);

    val label get() = "$short:$long"

    /** 4000×2252 처럼 16의 배수에 맞추느라 살짝 어긋난 크기도 같은 비율로 본다. */
    fun matches(size: PhotoSize): Boolean {
        val want = long.toDouble() / short
        val got = maxOf(size.width, size.height).toDouble() / minOf(size.width, size.height)
        return abs(got / want - 1) < 0.015
    }
}

/** 카메라가 내놓는 사진 한 장의 크기 (센서 방향). */
data class PhotoSize(val width: Int, val height: Int) {
    val pixels get() = width.toLong() * height

    /** "12M" — 갤럭시 기본 카메라가 쓰는 표기 */
    val label get() = if (pixels < 950_000) "%.1fM".format(pixels / 1e6) else "${(pixels / 1e6).roundToInt()}M"

    override fun toString() = "${width}x$height"

    companion object {
        fun parse(s: String?): PhotoSize? {
            val (w, h) = s?.split('x')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: return null
            return if (w > 0 && h > 0) PhotoSize(w, h) else null
        }
    }
}

/**
 * 고를 수 있는 사진 크기.
 *
 * 카메라가 직접 내놓는 크기만 쓴다. 앱이 잘라 내거나 줄여서 만든 크기는 다시 압축해야 해서 화질이 떨어진다.
 */
object PhotoSizes {
    /** 큰 것부터. 첫 번째가 아니라 [default] 가 기본값이다. */
    fun choices(all: Collection<PhotoSize>, ratio: Ratio, sensorPixels: Long): List<PhotoSize> {
        val fit = fitting(all, ratio)
        val base = default(all, ratio, sensorPixels) ?: return emptyList()
        val out = linkedSetOf(base)
        // 센서를 잘게 나눠 찍는 고화소(50M · 200M)를 카메라가 열어 주면 그것도 고를 수 있게
        fit.first().takeIf { it.pixels > base.pixels * 1.3 }?.let { out += it }
        // 기본값이 이미 고화소면, 어두운 곳에 강한 '픽셀 묶기' 크기(4분의 1)도
        if (base.pixels > 20_000_000) fit.firstOrNull { it.pixels <= base.pixels / 3 }?.let { out += it }
        return out.sortedByDescending { it.pixels }
    }

    /**
     * 기본 크기 = 센서가 평소에 읽어 내는 화소 수를 그대로 다 쓰는 크기.
     * 그보다 큰 크기는 늘려 만든 것이거나 어두운 곳에서 약한 고화소라서 고를 때만 쓴다.
     */
    fun default(all: Collection<PhotoSize>, ratio: Ratio, sensorPixels: Long): PhotoSize? {
        val fit = fitting(all, ratio)
        if (sensorPixels <= 0) return fit.firstOrNull()
        return fit.firstOrNull { it.pixels <= sensorPixels * 1.1 } ?: fit.lastOrNull()
    }

    /** 이 카메라가 자르지 않고 내놓을 수 있는 비율들 */
    fun ratios(all: Collection<PhotoSize>, sensorPixels: Long): List<Ratio> = Ratio.entries.filter { r ->
        // 1:1 은 센서 세로(짧은 쪽)를 거의 다 쓰는 크기가 있을 때만. 미리보기용 작은 정사각형뿐이면 뺀다.
        val best = default(all, r, sensorPixels) ?: return@filter false
        val four = default(all, Ratio.R4_3, sensorPixels) ?: return@filter true
        minOf(best.width, best.height) >= minOf(four.width, four.height) * if (r == Ratio.R1_1) 0.9 else 0.5
    }

    /**
     * 아직 비율을 고르지 않았을 때 쓸 비율 = 화소가 가장 많은 비율. 거의 모든 폰에서 3:4 이지만,
     * 센서 자체가 16:9 인 카메라에서 3:4 로 찍으면 화소를 버리게 된다. 엇비슷하면 3:4.
     */
    fun widest(ratios: List<Ratio>, all: Collection<PhotoSize>, sensorPixels: Long): Ratio {
        val pixels = ratios.associateWith { default(all, it, sensorPixels)?.pixels ?: 0 }
        val best = pixels.maxByOrNull { it.value } ?: return Ratio.R4_3
        return if ((pixels[Ratio.R4_3] ?: 0) * 1.15 >= best.value) Ratio.R4_3 else best.key
    }

    private fun fitting(all: Collection<PhotoSize>, ratio: Ratio) =
        all.filter(ratio::matches).distinct().sortedByDescending { it.pixels }
}
