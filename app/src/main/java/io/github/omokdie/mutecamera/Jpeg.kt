package io.github.omokdie.mutecamera

/**
 * 카메라가 준 JPEG 을 **다시 압축하지 않고** 다루는 도구.
 *
 * 비트맵으로 풀었다가 다시 JPEG 으로 만들면 화질이 떨어지므로, 여기서는 압축된 바이트만 읽고 옮긴다.
 */
object Jpeg {
    /**
     * 실제 사진이 끝나는 곳. 일부 기기는 넉넉히 잡은 버퍼를 통째로 줘서 뒤에 0 이 수 MB 붙는다.
     * 첫 번째 끝 표시(EOI)에서 자르면 안 된다: 울트라 HDR 사진은 뒤에 밝기 지도 그림이 하나 더 붙어 있다.
     */
    fun length(b: ByteArray, size: Int = b.size): Int {
        var n = size
        while (n > 2 && b[n - 1].toInt() == 0) n--
        // 0 을 걷어 낸 끝이 EOI(FF D9)가 아니면 덧붙은 자료의 끝이 우연히 0 인 것일 수 있어 건드리지 않음
        return if (n >= 4 && u8(b, n - 2) == 0xFF && u8(b, n - 1) == 0xD9) n else size
    }

    /** 사진 크기 (센서 방향, 회전 정보는 빼고). JPEG 이 아니면 null */
    fun size(b: ByteArray, size: Int = b.size): PhotoSize? {
        var found: PhotoSize? = null
        segments(b, size) { marker, at, _ ->
            if (marker in SOF_MARKERS) found = PhotoSize(u16(b, at + 3), u16(b, at + 1))
            found == null
        }
        return found
    }

    /** EXIF 회전값 1~8. 적혀 있지 않으면 0 */
    fun orientation(b: ByteArray, size: Int = b.size): Int {
        val tiff = Tiff.find(b, size) ?: return 0
        val at = tiff.entry(tiff.ifd0(), TAG_ORIENTATION) ?: return 0
        return tiff.short(at + 8).takeIf { it in 1..8 } ?: 0
    }

    /** 시계 방향으로 이만큼 돌려야 바로 보인다는 EXIF 회전값 */
    fun orientationOf(degrees: Int) = when (((degrees % 360) + 360) % 360) {
        90 -> 6
        180 -> 3
        270 -> 8
        else -> 1
    }

    fun degreesOf(orientation: Int) = when (orientation) {
        3, 4 -> 180
        5, 6 -> 90
        7, 8 -> 270
        else -> 0
    }

    /** 머리 부분의 조각들을 차례로. [each] 가 false 를 주면 멈춘다. at = 길이 두 바이트 다음 자리 */
    internal inline fun segments(b: ByteArray, size: Int, each: (marker: Int, at: Int, length: Int) -> Boolean) {
        if (size < 4 || u8(b, 0) != 0xFF || u8(b, 1) != 0xD8) return
        var p = 2
        while (p + 4 <= size) {
            if (u8(b, p) != 0xFF) return
            val marker = u8(b, p + 1)
            if (marker == 0xFF) { p++; continue }            // 채움 바이트
            if (marker == 0xD9) return
            val len = u16(b, p + 2)
            if (len < 2 || p + 2 + len > size) return
            if (!each(marker, p + 4, len - 2) || marker == 0xDA) return
            p += 2 + len
        }
    }

    internal fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    internal fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)

    /** 앞에서부터 바이트가 [s] 와 같은가 (조각 이름 확인용) */
    internal fun starts(b: ByteArray, at: Int, length: Int, s: String) =
        length >= s.length && s.indices.all { b[at + it].toInt() == s[it].code }

    // 04 · 08 · 0C 는 같은 줄에 있지만 크기를 담은 조각이 아니다
    private val SOF_MARKERS = (0xC0..0xCF) - setOf(0xC4, 0xC8, 0xCC)
    internal const val TAG_ORIENTATION = 0x0112
}

/** EXIF 안의 표(TIFF)를 자리에서 읽고 고친다. 길이를 바꾸지 않으므로 나머지 자료는 그대로다. */
internal class Tiff private constructor(private val b: ByteArray, private val start: Int, private val end: Int) {
    private val little = b[start].toInt() == 'I'.code

    fun ifd0() = start + int(start + 4)

    /** [ifd] 표에서 [tag] 항목이 있는 자리 */
    fun entry(ifd: Int, tag: Int): Int? {
        if (!inside(ifd, 2)) return null
        for (i in 0 until short(ifd)) {
            val at = ifd + 2 + i * 12
            if (!inside(at, 12)) return null
            if (short(at) == tag) return at
        }
        return null
    }

    /** EXIF 안에 든 작은 미리보기 그림을 떼어 낸다 (첫 표의 '다음 표' 주소를 0 으로). */
    fun dropThumbnail() {
        val ifd = ifd0()
        if (!inside(ifd, 2)) return
        val next = ifd + 2 + short(ifd) * 12
        if (inside(next, 4)) putInt(next, 0)
    }

    /** 찍은 때(DateTimeOriginal)가 적혀 있는가 */
    val dated: Boolean get() = entry(ifd0(), 0x8769)?.let { entry(start + int(it + 8), 0x9003) } != null

    /** EXIF 에 적힌 사진 크기를 고친다. */
    fun setSize(width: Int, height: Int) {
        val exif = entry(ifd0(), 0x8769)?.let { start + int(it + 8) } ?: return
        for ((tag, v) in listOf(0xA002 to width, 0xA003 to height)) {
            val at = entry(exif, tag) ?: continue
            if (short(at + 2) == 3) putShort(at + 8, v) else putInt(at + 8, v)
        }
    }

    fun short(i: Int): Int =
        if (little) Jpeg.u8(b, i) or (Jpeg.u8(b, i + 1) shl 8) else Jpeg.u16(b, i)

    private fun int(i: Int): Int =
        if (little) short(i) or (short(i + 2) shl 16) else (short(i) shl 16) or short(i + 2)

    private fun putShort(i: Int, v: Int) {
        val (hi, lo) = (v shr 8).toByte() to v.toByte()
        b[i] = if (little) lo else hi
        b[i + 1] = if (little) hi else lo
    }

    private fun putInt(i: Int, v: Int) {
        putShort(if (little) i else i + 2, v and 0xFFFF)
        putShort(if (little) i + 2 else i, v ushr 16)
    }

    private fun inside(at: Int, length: Int) = at >= start && at + length <= end

    companion object {
        fun find(b: ByteArray, size: Int = b.size): Tiff? {
            var found: Tiff? = null
            Jpeg.segments(b, size) { marker, at, length ->
                if (marker == 0xE1 && length > 14 && Jpeg.starts(b, at, length, "Exif\u0000\u0000")) {
                    found = Tiff(b, at + 6, at + length)
                }
                found == null
            }
            return found?.takeIf { it.inside(it.ifd0(), 2) }
        }
    }
}
