package io.github.omokdie.mutecamera

import io.github.omokdie.mutecamera.Jpeg.u16
import io.github.omokdie.mutecamera.Jpeg.u8

/**
 * 셀카를 '화면에 보이던 대로'(좌우 반전) 저장하기 — **화질 손실 없이**.
 *
 * JPEG 은 8×8 칸마다 무늬의 세기(계수)를 적어 둔 것이라, 칸의 순서를 뒤집고 홀수 번째 무늬의 부호만 바꾸면
 * 다시 압축하지 않고도 정확히 뒤집힌 사진이 된다. (jpegtran -flip 과 같은 원리)
 *
 * 부호는 허프만 부호 뒤에 붙는 값 비트만 뒤집으면 바뀌고 부호의 종류는 그대로라서, 원래 압축 비트를
 * 거의 그대로 옮겨 적는다. 칸 묶음(MCU) 줄마다 재시작 표시를 넣어 줄 단위로 따로 만들므로 메모리도 적게 쓴다.
 *
 * 카메라가 내놓는 보통 JPEG(baseline, 한 번 훑기)만 다루고, 다른 모양이면 null 을 준다(부르는 쪽은 원본을 저장).
 */
class JpegFlip private constructor(private val src: ByteArray, private val size: Int) {

    private class Component(val id: Int, val h: Int, val v: Int) {
        var dc = 0
        var ac = 0
        var pred = 0
    }

    private var width = 0
    private var height = 0
    private var frameAt = 0
    private var restart = 0
    private var scanAt = 0
    private var components = emptyList<Component>()
    private val dcTables = arrayOfNulls<Huffman>(4)
    private val acTables = arrayOfNulls<Huffman>(4)

    private fun parse(): Boolean {
        var ok = true
        Jpeg.segments(src, size) { marker, at, length ->
            when (marker) {
                0xC0, 0xC1 -> {
                    ok = u8(src, at) == 8 && length >= 6
                    if (ok) {
                        frameAt = at
                        height = u16(src, at + 1)
                        width = u16(src, at + 3)
                        val n = u8(src, at + 5)
                        ok = n in 1..4 && length >= 6 + n * 3
                        if (ok) components = List(n) {
                            val c = at + 6 + it * 3
                            Component(u8(src, c), u8(src, c + 1) shr 4, u8(src, c + 1) and 15)
                        }
                    }
                }
                0xC4 -> ok = readTables(at, length)
                0xDD -> restart = u16(src, at)
                0xDA -> {
                    val n = u8(src, at)
                    ok = n == components.size && length >= n * 2 + 4 &&
                        u8(src, at + 1 + n * 2) == 0 && u8(src, at + 2 + n * 2) == 63
                    if (ok) for (i in 0 until n) {
                        val c = components[i]
                        if (u8(src, at + 1 + i * 2) != c.id) { ok = false; break }
                        c.dc = u8(src, at + 2 + i * 2) shr 4
                        c.ac = u8(src, at + 2 + i * 2) and 15
                        if (c.dc > 3 || c.ac > 3 || dcTables[c.dc] == null || acTables[c.ac] == null) ok = false
                    }
                    scanAt = at + length
                }
                // 점진(progressive) · 산술 부호 등은 다루지 않음
                0xC2, 0xC3, in 0xC5..0xC7, in 0xC9..0xCB, in 0xCD..0xCF -> ok = false
            }
            ok
        }
        return ok && scanAt > 0 && width > 0 && height > 0 && components.isNotEmpty() &&
            components.all { it.h in 1..4 && it.v in 1..4 }
    }

    private fun readTables(from: Int, length: Int): Boolean {
        var at = from
        val end = from + length
        while (at + 17 <= end) {
            val id = u8(src, at) and 15
            val isAc = u8(src, at) shr 4 == 1
            val counts = IntArray(17) { if (it == 0) 0 else u8(src, at + it) }
            val n = counts.sum()
            if (id > 3 || n > 256 || at + 17 + n > end) return false
            val table = Huffman(counts, ByteArray(n) { src[at + 17 + it] })
            if (isAc) acTables[id] = table else dcTables[id] = table
            at += 17 + n
        }
        return at == end
    }

    private fun run(horizontal: Boolean): ByteArray? {
        if (!parse()) return null
        // 성분이 하나뿐인 흑백은 표본 비율과 상관없이 칸 하나가 묶음 하나
        val single = components.size == 1
        val hMax = if (single) 1 else components.maxOf { it.h }
        val vMax = if (single) 1 else components.maxOf { it.v }
        val mcuW = hMax * 8
        val mcuH = vMax * 8
        val cols = (width + mcuW - 1) / mcuW
        val rows = (height + mcuH - 1) / mcuH

        // 끝의 채우다 만 묶음은 뒤집으면 반대편 가장자리로 가서 잘라 낼 수 없으므로 뺀다 (많아야 몇 줄, 0.3% 안팎)
        val keepCols = if (horizontal) width / mcuW else cols
        val keepRows = if (horizontal) rows else height / mcuH
        if (keepCols == 0 || keepRows == 0) return null
        val outW = if (horizontal) keepCols * mcuW else width
        val outH = if (horizontal) height else keepRows * mcuH

        // 묶음 하나에 든 칸들: 어느 성분의 몇 번째 칸인가 → 뒤집은 뒤의 자리
        val blockOf = ArrayList<Component>()
        val target = ArrayList<Int>()
        for (c in components) {
            val (h, v) = if (single) 1 to 1 else c.h to c.v
            val first = blockOf.size
            for (y in 0 until v) for (x in 0 until h) {
                blockOf += c
                target += first + if (horizontal) y * h + (h - 1 - x) else (v - 1 - y) * h + x
            }
        }
        val perMcu = blockOf.size
        val comps = blockOf.toTypedArray()
        val order = target.toIntArray()
        val odd = if (horizontal) ODD_ACROSS else ODD_DOWN

        val lines = arrayOfNulls<ByteArray>(keepRows)
        val bits = BitReader(src, scanAt, size)
        val symbols = IntArray(cols * perMcu * 64)       // 옮겨 적을 비트 묶음: 길이 5비트 + 비트 최대 26비트
        val from = IntArray(cols * perMcu + 1)
        val dc = IntArray(cols * perMcu)
        val writer = BitWriter(cols * 256)
        var untilRestart = restart

        for (row in 0 until keepRows) {
            var n = 0
            var block = 0
            for (col in 0 until cols) {
                if (restart > 0 && untilRestart == 0) {
                    if (!bits.restart()) return null
                    components.forEach { it.pred = 0 }
                    untilRestart = restart
                }
                untilRestart--
                for (i in 0 until perMcu) {
                    val c = comps[i]
                    from[block] = n
                    val s = bits.symbol(dcTables[c.dc]!!)
                    if (s < 0 || s > 11) return null
                    c.pred += bits.value(s)
                    dc[block] = c.pred
                    val table = acTables[c.ac]!!
                    var k = 1
                    while (k < 64) {
                        val rs = bits.symbol(table)
                        if (rs < 0) return null
                        val codeLength = bits.lastLength
                        val code = bits.lastCode
                        val v = rs and 15
                        if (v == 0) {
                            symbols[n++] = (codeLength shl 26) or code
                            if (rs != 0xF0) break                  // EOB: 나머지는 모두 0
                            k += 16
                            continue
                        }
                        k += rs shr 4
                        if (k > 63 || v > 10) return null
                        var raw = bits.take(v)
                        // 음수는 1의 보수로 적혀 있어서, 비트를 모두 뒤집으면 부호만 바뀐다
                        if (odd[k]) raw = raw xor ((1 shl v) - 1)
                        symbols[n++] = ((codeLength + v) shl 26) or (code shl v) or raw
                        k++
                    }
                    block++
                }
            }
            if (bits.failed) return null
            from[block] = n

            writer.reset()
            components.forEach { it.pred = 0 }
            for (col in 0 until keepCols) {
                val mcu = (if (horizontal) keepCols - 1 - col else col) * perMcu
                for (i in 0 until perMcu) {
                    val b = mcu + order[i]
                    val c = comps[i]
                    writer.dc(STANDARD_DC, dc[b] - c.pred)
                    c.pred = dc[b]
                    for (j in from[b] until from[b + 1]) writer.put(symbols[j] and 0x3FFFFFF, symbols[j] ushr 26)
                }
            }
            components.forEach { it.pred = 0 }
            // 원본의 예측값은 줄이 바뀌어도 이어지므로 되돌려 놓는다
            for (i in 0 until perMcu) comps[i].pred = dc[block - perMcu + i]
            lines[if (horizontal) row else keepRows - 1 - row] = writer.finish()
        }
        return assemble(lines, keepCols, outW, outH)
    }

    /** 머리 조각들은 그대로 옮기되, 크기 · 부호표 · 재시작 간격만 새로 적고 줄들을 이어 붙인다. */
    private fun assemble(lines: Array<ByteArray?>, cols: Int, outW: Int, outH: Int): ByteArray {
        val out = Out(lines.sumOf { it!!.size + 2 } + scanAt + 1024)
        out.u16(0xFFD8)
        Jpeg.segments(src, size) { marker, at, length ->
            when {
                marker == 0xC4 || marker == 0xDD -> Unit                       // 아래에서 새로 적음
                // 뒤에 붙은 다른 그림(밝기 지도 · 미리보기)의 주소표. 그 그림들은 버리므로 함께 뺀다
                marker == 0xE2 && Jpeg.starts(src, at, length, "MPF\u0000") -> Unit
                marker == 0xE2 && Jpeg.starts(src, at, length, "urn:iso:std:iso:ts:21496") -> Unit
                marker == 0xE1 && Jpeg.starts(src, at, length, "http://ns.adobe.com/x") -> Unit
                marker == 0xDA -> {
                    dht(out, 0x00, STANDARD_DC)
                    for (id in components.map { it.ac }.distinct()) dht(out, 0x10 or id, acTables[id]!!)
                    out.u16(0xFFDD); out.u16(4); out.u16(cols)
                    out.u16(0xFFDA); out.u16(length + 2)
                    val scan = src.copyOfRange(at, at + length)
                    components.forEachIndexed { i, c -> scan[2 + i * 2] = c.ac.toByte() }   // DC 표는 모두 0번
                    out.bytes(scan)
                }
                else -> {
                    out.u16(0xFF00 or marker); out.u16(length + 2)
                    val start = out.size
                    out.bytes(src, at, length)
                    if (at == frameAt) { out.setU16(start + 1, outH); out.setU16(start + 3, outW) }
                }
            }
            true
        }
        for ((i, line) in lines.withIndex()) {
            if (i > 0) out.u16(0xFFD0 or ((i - 1) and 7))
            out.bytes(line!!)
        }
        out.u16(0xFFD9)
        return out.done().also { jpeg ->
            Tiff.find(jpeg)?.run {
                dropThumbnail()                 // 갤러리 목록이 뒤집히지 않은 작은 그림을 보여 주지 않게
                setSize(outW, outH)
            }
        }
    }

    private fun dht(out: Out, id: Int, t: Huffman) {
        out.u16(0xFFC4); out.u16(2 + 17 + t.values.size)
        out.u8(id)
        for (i in 1..16) out.u8(t.counts[i])
        out.bytes(t.values)
    }

    /** 허프만 부호표. 16비트를 한 번에 찾아보는 표를 만들어 빠르게 읽는다. */
    private class Huffman(val counts: IntArray, val values: ByteArray) {
        /** 앞 [FAST]비트 → 부호 길이 shl 8 | 값. 더 긴 부호는 0 */
        val fast = IntArray(1 shl FAST)
        /** 길이별 마지막 부호(왼쪽 정렬 16비트, 그 다음 값) · 첫 값의 자리 */
        val limit = IntArray(18)
        val offset = IntArray(17)
        /** 값 → 부호 길이 shl 16 | 부호 (적을 때) */
        val codes = IntArray(256)

        init {
            var code = 0
            var k = 0
            for (length in 1..16) {
                offset[length] = k - code
                for (i in 0 until counts[length]) {
                    val value = values[k].toInt() and 0xFF
                    codes[value] = (length shl 16) or code
                    if (length <= FAST) {
                        val at = code shl (FAST - length)
                        for (j in 0 until (1 shl (FAST - length))) if (at + j < fast.size) fast[at + j] = (length shl 8) or value
                    }
                    code++; k++
                }
                limit[length] = code shl (16 - length)
                code = code shl 1
            }
            limit[17] = Int.MAX_VALUE
        }
    }

    private class BitReader(private val b: ByteArray, private var at: Int, private val end: Int) {
        private var hold = 0L
        private var count = 0
        private var padded = 0
        var lastLength = 0
            private set
        var lastCode = 0
            private set

        /** 자료가 끝났는데도 한참 더 읽었다 = 깨진 파일 */
        val failed get() = padded > 64

        private fun fill() {
            while (count <= 48) {
                var v = 0
                if (at < end) {
                    v = b[at].toInt() and 0xFF
                    if (v == 0xFF) {
                        if (at + 1 < end && b[at + 1].toInt() == 0) at += 2
                        else { v = 0; padded++ }              // 표시(RST · EOI)를 만남: 0 을 채워 줌
                    } else at++
                } else padded++
                hold = (hold shl 8) or v.toLong()
                count += 8
            }
        }

        fun symbol(t: Huffman): Int {
            if (count < 32) fill()
            val peek = (hold ushr (count - 16)).toInt() and 0xFFFF
            val f = t.fast[peek ushr (16 - FAST)]
            if (f != 0) {
                lastLength = f ushr 8
                lastCode = peek ushr (16 - lastLength)
                count -= lastLength
                return f and 0xFF
            }
            var length = FAST + 1
            while (peek >= t.limit[length]) length++
            if (length > 16) return -1
            lastLength = length
            lastCode = peek ushr (16 - length)
            count -= length
            return t.values[t.offset[length] + lastCode].toInt() and 0xFF
        }

        fun take(n: Int): Int {
            if (count < n) fill()
            count -= n
            return (hold ushr count).toInt() and ((1 shl n) - 1)
        }

        /** 길이 [n] 인 값 비트를 부호 있는 수로 */
        fun value(n: Int): Int {
            if (n == 0) return 0
            val raw = take(n)
            return if (raw < 1 shl (n - 1)) raw - (1 shl n) + 1 else raw
        }

        /** 재시작 표시를 지나간다. */
        fun restart(): Boolean {
            hold = 0; count = 0; padded = 0
            while (at + 1 < end) {
                if (u8(b, at) == 0xFF && u8(b, at + 1) in 0xD0..0xD7) { at += 2; return true }
                if (u8(b, at) == 0xFF && u8(b, at + 1) == 0xD9) return false
                at++
            }
            return false
        }
    }

    private class BitWriter(capacity: Int) {
        private var out = ByteArray(capacity)
        private var size = 0
        private var hold = 0L
        private var count = 0

        fun reset() { size = 0; hold = 0; count = 0 }

        fun put(bits: Int, length: Int) {
            hold = (hold shl length) or bits.toLong()
            count += length
            while (count >= 8) {
                count -= 8
                byte((hold ushr count).toInt() and 0xFF)
            }
        }

        fun dc(t: Huffman, diff: Int) {
            val n = 32 - Integer.numberOfLeadingZeros(if (diff < 0) -diff else diff)
            val code = t.codes[n]
            put(code and 0xFFFF, code ushr 16)
            if (n > 0) put((if (diff < 0) diff - 1 else diff) and ((1 shl n) - 1), n)
        }

        /** 남은 자리는 1 로 채우고 끝낸다. */
        fun finish(): ByteArray {
            if (count > 0) put((1 shl (8 - count)) - 1, 8 - count)
            return out.copyOf(size)
        }

        private fun byte(v: Int) {
            if (size + 2 > out.size) out = out.copyOf(out.size * 2)
            out[size++] = v.toByte()
            if (v == 0xFF) out[size++] = 0
        }
    }

    private class Out(capacity: Int) {
        private var b = ByteArray(capacity)
        var size = 0
            private set

        fun u8(v: Int) { room(1); b[size++] = v.toByte() }
        fun u16(v: Int) { u8(v ushr 8 and 0xFF); u8(v and 0xFF) }
        fun setU16(at: Int, v: Int) { b[at] = (v ushr 8).toByte(); b[at + 1] = v.toByte() }
        fun bytes(s: ByteArray, at: Int = 0, length: Int = s.size) {
            room(length)
            System.arraycopy(s, at, b, size, length)
            size += length
        }
        fun done(): ByteArray = b.copyOf(size)
        private fun room(n: Int) { if (size + n > b.size) b = b.copyOf(maxOf(b.size * 2, size + n)) }
    }

    companion object {
        private const val FAST = 10

        /** 표준(JPEG 규격 부록 K) DC 부호표. 뒤집으면 이웃한 칸의 차이가 달라져서, 모든 크기를 적을 수 있는 표가 필요하다. */
        private val STANDARD_DC = Huffman(
            intArrayOf(0, 0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0),
            ByteArray(12) { it.toByte() },
        )

        /** 지그재그 순서 k → 가로 · 세로로 홀수 번째 무늬인가 */
        private val ODD_ACROSS = BooleanArray(64)
        private val ODD_DOWN = BooleanArray(64)

        init {
            var x = 0
            var y = 0
            var up = true
            for (k in 0 until 64) {
                ODD_ACROSS[k] = x and 1 == 1
                ODD_DOWN[k] = y and 1 == 1
                if (up) when {
                    x == 7 -> { y++; up = false }
                    y == 0 -> { x++; up = false }
                    else -> { x++; y-- }
                } else when {
                    y == 7 -> { x++; up = true }
                    x == 0 -> { y++; up = true }
                    else -> { x--; y++ }
                }
            }
        }

        /**
         * 화면에서 볼 때 좌우가 바뀐 JPEG. 회전값은 그대로 두므로, 옆으로 누운 채 저장된 사진([degrees] 90° · 270°)은
         * 저장된 방향으로는 위아래를 뒤집는다. 다룰 수 없는 모양이면 null
         */
        fun mirror(
            jpeg: ByteArray,
            size: Int = jpeg.size,
            degrees: Int = Jpeg.degreesOf(Jpeg.orientation(jpeg, size)),
        ): ByteArray? = try {
            JpegFlip(jpeg, size).run(horizontal = degrees % 180 == 0)
        } catch (e: IndexOutOfBoundsException) {
            null                                              // 깨진 파일
        }
    }
}
