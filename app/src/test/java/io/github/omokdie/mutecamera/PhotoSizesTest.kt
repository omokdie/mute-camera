package io.github.omokdie.mutecamera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoSizesTest {
    private fun sizes(vararg s: String) = s.map { PhotoSize.parse(it)!! }

    /** 갤럭시 S 시리즈 뒤쪽 카메라가 흔히 내놓는 목록 */
    private val galaxy = sizes(
        "4000x3000", "4000x2252", "4000x1868", "2992x2992", "3264x2448", "1920x1080", "1440x1440", "1280x960", "640x480",
    )

    @Test fun `센서를 다 쓰는 크기가 기본`() {
        assertEquals("4000x3000", PhotoSizes.default(galaxy, Ratio.R4_3, 12_000_000).toString())
        assertEquals("4000x2252", PhotoSizes.default(galaxy, Ratio.R16_9, 12_000_000).toString())
        assertEquals("2992x2992", PhotoSizes.default(galaxy, Ratio.R1_1, 12_000_000).toString())
        assertEquals(listOf("4000x3000"), PhotoSizes.choices(galaxy, Ratio.R4_3, 12_000_000).map { "$it" })
    }

    @Test fun `고화소를 열어 주는 폰에서는 고를 수 있고 기본은 그대로`() {
        val all = galaxy + sizes("8160x6120")
        assertEquals("4000x3000", PhotoSizes.default(all, Ratio.R4_3, 12_212_224).toString())
        assertEquals(listOf("8160x6120", "4000x3000"), PhotoSizes.choices(all, Ratio.R4_3, 12_212_224).map { "$it" })
        assertEquals(listOf("50M", "12M"), PhotoSizes.choices(all, Ratio.R4_3, 12_212_224).map { it.label })
    }

    @Test fun `센서 자체가 고화소로 알려진 폰은 그것이 기본이고 픽셀 묶기 크기도 준다`() {
        val all = galaxy + sizes("8160x6120")
        assertEquals("8160x6120", PhotoSizes.default(all, Ratio.R4_3, 8160L * 6144).toString())
        assertEquals(listOf("8160x6120", "4000x3000"), PhotoSizes.choices(all, Ratio.R4_3, 8160L * 6144).map { "$it" })
    }

    @Test fun `센서 크기를 모르거나 목록이 이상해도 죽지 않는다`() {
        assertEquals("4000x3000", PhotoSizes.default(galaxy, Ratio.R4_3, 0).toString())
        assertEquals("640x480", PhotoSizes.default(sizes("1280x960", "640x480"), Ratio.R4_3, 100).toString())
        assertNull(PhotoSizes.default(emptyList(), Ratio.R4_3, 100))
        assertEquals(emptyList<PhotoSize>(), PhotoSizes.choices(sizes("1920x1080"), Ratio.R4_3, 2_000_000))
    }

    @Test fun `정사각형은 센서 높이를 다 쓰는 크기가 있을 때만`() {
        assertEquals(listOf(Ratio.R4_3, Ratio.R16_9, Ratio.R1_1), PhotoSizes.ratios(galaxy, 12_000_000))
        val small = sizes("4000x3000", "4000x2252", "1440x1440")
        assertEquals(listOf(Ratio.R4_3, Ratio.R16_9), PhotoSizes.ratios(small, 12_000_000))
        assertEquals(listOf(Ratio.R4_3), PhotoSizes.ratios(sizes("1280x960"), 1_228_800))
    }

    @Test fun `비율을 고르기 전에는 화소가 가장 많은 비율`() {
        fun first(all: List<PhotoSize>, sensor: Long) = PhotoSizes.widest(PhotoSizes.ratios(all, sensor), all, sensor)
        assertEquals(Ratio.R4_3, first(galaxy, 12_000_000))
        // 센서가 16:9 인 카메라 (3:4 로 찍으면 양옆을 버린다)
        assertEquals(Ratio.R16_9, first(sizes("5312x2988", "3984x2988", "1920x1080"), 5312L * 2988))
        assertEquals(Ratio.R16_9, first(sizes("1280x720", "640x480"), 1280L * 720))
        // 엇비슷하면 3:4
        assertEquals(Ratio.R4_3, first(sizes("4000x3000", "4624x2600"), 12_100_000))
        assertEquals(Ratio.R4_3, PhotoSizes.widest(emptyList(), emptyList(), 0))
    }

    @Test fun `표기`() {
        assertEquals("12M", PhotoSize(4032, 3024).label)
        assertEquals("9M", PhotoSize(4000, 2252).label)
        assertEquals("200M", PhotoSize(16320, 12240).label)
        assertEquals("0.3M", PhotoSize(640, 480).label)
        assertEquals("3:4", Ratio.R4_3.label)
        assertNull(PhotoSize.parse("4000"))
        assertNull(PhotoSize.parse(null))
        assertNull(PhotoSize.parse("0x3"))
    }
}
