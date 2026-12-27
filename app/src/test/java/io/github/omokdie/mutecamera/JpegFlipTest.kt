package io.github.omokdie.mutecamera

import io.github.omokdie.mutecamera.TestJpeg.jpeg
import io.github.omokdie.mutecamera.TestJpeg.picture
import io.github.omokdie.mutecamera.TestJpeg.withExif
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Random
import javax.imageio.ImageIO
import kotlin.math.abs

/** 다시 압축하지 않고 뒤집기: 뒤집은 결과를 풀면 원본을 푼 뒤 뒤집은 것과 같아야 한다. */
class JpegFlipTest {
    private fun decode(b: ByteArray): BufferedImage = ImageIO.read(ByteArrayInputStream(b))

    private fun assertMirrored(src: ByteArray, flipped: ByteArray, horizontal: Boolean = true) {
        val a = decode(src)
        val b = decode(flipped)
        if (horizontal) assertEquals(a.height, b.height) else assertEquals(a.width, b.width)
        var worst = 0
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val want = Color(a.getRGB(if (horizontal) b.width - 1 - x else x, if (horizontal) y else b.height - 1 - y))
            val got = Color(b.getRGB(x, y))
            worst = maxOf(worst, abs(want.red - got.red), abs(want.green - got.green), abs(want.blue - got.blue))
        }
        // 푸는 쪽의 반올림 때문에 1~2 정도는 다를 수 있다 (압축을 다시 했다면 수십까지 벌어짐)
        assertTrue("가장 큰 차이 $worst", worst <= 3)
    }

    @Test fun `모든 표본 비율과 품질에서 정확히 뒤집힌다`() {
        for (sampling in listOf(0x22, 0x21, 0x12, 0x11)) for (q in listOf(0.3f, 0.9f, 1f)) {
            val src = jpeg(picture(320, 256), q, sampling)
            val out = JpegFlip.mirror(src)
            assertNotNull("$sampling $q", out)
            assertMirrored(src, out!!)
        }
    }

    @Test fun `두 번 뒤집으면 원본과 한 점도 다르지 않다`() {
        for (sampling in listOf(0x22, 0x11)) {
            val src = jpeg(picture(480, 320, noise = 120), 1f, sampling)
            val twice = JpegFlip.mirror(JpegFlip.mirror(src)!!)!!
            val a = decode(src)
            val b = decode(twice)
            assertArrayEquals(a.getRGB(0, 0, a.width, a.height, null, 0, a.width), b.getRGB(0, 0, b.width, b.height, null, 0, b.width))
        }
    }

    @Test fun `재시작 표시와 최적화한 부호표가 있어도 된다`() {
        for (restart in listOf(1, 7, 20, 33)) {
            val src = jpeg(picture(320, 240), 0.95f, 0x22, restart)
            assertMirrored(src, JpegFlip.mirror(src)!!)
        }
        val src = jpeg(picture(320, 240, noise = 0), 0.5f, 0x22, optimize = true)
        assertMirrored(src, JpegFlip.mirror(src)!!)
    }

    @Test fun `칸이 딱 떨어지지 않으면 채우다 만 가장자리만 빠진다`() {
        val src = jpeg(picture(325, 243), 0.95f)
        val out = JpegFlip.mirror(src)!!
        assertEquals(PhotoSize(320, 243), Jpeg.size(out))
        assertMirrored(src, out)

        // 세로로 찍은 셀카: 저장된 그림은 누워 있으므로 위아래가 뒤집힌다 (4000×3000 → 4000×2992)
        val sideways = withExif(jpeg(picture(400, 300), 0.95f), orientation = 6, 400, 300)
        val up = JpegFlip.mirror(sideways)!!
        assertEquals(PhotoSize(400, 288), Jpeg.size(up))
        assertEquals(6, Jpeg.orientation(up))
        assertMirrored(sideways, up, horizontal = false)
    }

    @Test fun `흑백도 된다`() {
        val gray = BufferedImage(200, 120, BufferedImage.TYPE_BYTE_GRAY)
        gray.createGraphics().run { drawImage(picture(200, 120), 0, 0, null); dispose() }
        val out = ByteArrayOutputStream().also { ImageIO.write(gray, "jpeg", it) }.toByteArray()
        assertMirrored(out, JpegFlip.mirror(out)!!)
    }

    @Test fun `다룰 수 없는 파일은 null`() {
        assertNull(JpegFlip.mirror(jpeg(picture(160, 120), 0.8f, progressive = true)))
        assertNull(JpegFlip.mirror(ByteArray(100)))
        assertNull(JpegFlip.mirror(ByteArray(0)))
        val src = jpeg(picture(320, 240), 0.9f)
        assertNull(JpegFlip.mirror(src.copyOf(src.size / 3)))      // 쓰다 만 파일
        val r = Random(1)
        repeat(200) {                                              // 아무 데나 깨져도 죽거나 멈추지 않는다
            val broken = src.clone()
            repeat(5) { broken[r.nextInt(broken.size)] = r.nextInt().toByte() }
            JpegFlip.mirror(broken)
        }
    }

    @Test fun `큰 사진도 금방`() {
        val src = jpeg(picture(4000, 3000, noise = 24), 1f)
        val t = System.nanoTime()
        val out = JpegFlip.mirror(src)!!
        val ms = (System.nanoTime() - t) / 1_000_000
        println("12M 뒤집기: ${src.size / 1024}KB → ${out.size / 1024}KB, ${ms}ms")
        assertEquals(PhotoSize(4000, 3000), Jpeg.size(out))
        assertTrue(abs(out.size - src.size) < src.size / 100)
    }

    // ── 머리 조각 읽기 ──

    @Test fun `뒤에 붙은 0 만 걷어 낸다`() {
        val src = jpeg(picture(64, 48), 0.9f)
        assertEquals(src.size, Jpeg.length(src))
        assertEquals(src.size, Jpeg.length(src.copyOf(src.size + 5000)))
        // 울트라 HDR: 두 번째 그림까지 남아야 함
        val two = src + src
        assertEquals(two.size, Jpeg.length(two.copyOf(two.size + 100)))
        // 끝이 EOI 가 아닌 자료는 그대로
        val tail = src + byteArrayOf(1, 2, 0, 0)
        assertEquals(tail.size, Jpeg.length(tail))
        assertEquals(PhotoSize(64, 48), Jpeg.size(src))
        assertNull(Jpeg.size(byteArrayOf(1, 2, 3)))
    }

    @Test fun `회전값`() {
        val src = jpeg(picture(64, 48), 0.9f)
        assertEquals(0, Jpeg.orientation(src))
        for (o in 1..8) for (little in listOf(true, false)) assertEquals(o, Jpeg.orientation(withExif(src, o, 64, 48, little)))
        for (d in listOf(0, 90, 180, 270)) assertEquals(d, Jpeg.degreesOf(Jpeg.orientationOf(d)))
        assertEquals(8, Jpeg.orientationOf(-90))
    }
}
