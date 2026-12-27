package io.github.omokdie.mutecamera

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 카메라(렌즈) 하나.
 *
 * [factor] 는 같은 방향의 기본 렌즈를 1배로 봤을 때 이 렌즈의 배율. 요즘 폰은 뒤쪽 카메라 하나([minZoom] < 1)가
 * 초광각 · 망원까지 알아서 바꿔 주지만, 초광각을 따로 내놓는 폰도 있어서 둘 다 다룬다.
 */
data class Lens(
    val id: String,
    val factor: Float,
    val minZoom: Float,
    val maxZoom: Float,
    /** 이 카메라가 안에서 바꿔 쓰는 진짜 렌즈들의 배율 */
    val inside: List<Float> = emptyList(),
)

/** 화면의 배율 단추 하나: 누르면 [lens] 로 바꾸고 그 렌즈의 줌을 [ratio] 로 맞춘다. */
data class ZoomStop(val value: Float, val lens: String, val ratio: Float) {
    val label get() = Zoom.label(value)
}

object Zoom {
    /** ".6" "1" "2.5" "10" — 1보다 작으면 갤럭시처럼 앞의 0 을 뺀다. */
    fun label(value: Float): String {
        val tenths = (value * 10).roundToInt()
        return when {
            tenths < 10 -> ".$tenths"
            tenths % 10 == 0 || tenths >= 100 -> "${(tenths / 10f).roundToInt()}"
            else -> "${tenths / 10}.${tenths % 10}"
        }
    }

    /** 한 방향(뒤/앞)의 렌즈들로 배율 단추를 정한다. [lenses] 의 첫 번째가 기본 렌즈. */
    fun stops(lenses: List<Lens>, front: Boolean = false): List<ZoomStop> {
        val main = lenses.firstOrNull() ?: return emptyList()
        val out = mutableListOf(ZoomStop(1f, main.id, 1f))

        // 초광각: 기본 카메라가 1배보다 넓게 갈 수 있으면 그대로, 아니면 따로 있는 초광각 카메라로
        if (main.minZoom < 0.95f) {
            // 진짜 초광각 렌즈의 배율이 있으면 그 값(0.6), 없으면 갈 수 있는 끝
            val wide = main.inside.filter { it < 0.95f }.maxOrNull()?.coerceAtLeast(main.minZoom) ?: main.minZoom
            out += ZoomStop(wide, main.id, wide)
        } else {
            lenses.drop(1).filter { it.factor < 0.95f }.maxByOrNull { it.factor }
                ?.let { out += ZoomStop(it.factor, it.id, 1f) }
        }

        // 앞 카메라는 더 넓게 찍는 것만 (당겨 찍는 렌즈가 없어서 화질만 떨어진다)
        if (front) return out.sortedBy { it.value }

        // 망원: 렌즈가 바뀌는 배율이 가장 선명하다
        val tele = main.inside.filter { it > 1.4f && it <= main.maxZoom }.map { ZoomStop(it, main.id, it) } +
            lenses.drop(1).filter { it.factor > 1.4f }.map { ZoomStop(it.factor, it.id, 1f) }
        for (t in tele.sortedBy { it.value }) if (out.none { near(it.value, t.value) }) out += t

        // 망원이 없거나 멀면 2배(센서 가운데를 쓰는 배율)를 끼워 넣음
        if (main.maxZoom >= 2f && out.none { it.value in 1.5f..2.6f }) out += ZoomStop(2f, main.id, 2f)
        return out.sortedBy { it.value }.takeLast(6)
    }

    /** 지금 배율에서 켜져 있어야 하는 단추: 나보다 크지 않은 것 중 가장 큰 것 */
    fun active(stops: List<ZoomStop>, value: Float): Int =
        stops.indexOfLast { it.value <= value * 1.01f }.coerceAtLeast(0)

    private fun near(a: Float, b: Float) = abs(a / b - 1) < 0.15f
}
