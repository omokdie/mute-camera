package io.github.omokdie.mutecamera

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomTest {
    private fun labels(vararg l: Lens) = Zoom.stops(l.toList()).map { it.label }

    @Test fun `렌즈를 알아서 바꾸는 카메라 하나`() {
        // 갤럭시 울트라: 초광각 · 광각 · 3배 · 5배
        assertEquals(
            listOf(".6", "1", "2", "3", "5"),
            labels(Lens("0", 1f, 0.6f, 100f, listOf(0.58f, 1f, 2.96f, 5.02f))),
        )
        // 망원 없는 폰
        assertEquals(listOf(".6", "1", "2"), labels(Lens("0", 1f, 0.6f, 10f, listOf(0.62f, 1f))))
        // 안에 든 렌즈를 알려 주지 않는 폰
        assertEquals(listOf(".5", "1", "2"), labels(Lens("0", 1f, 0.5f, 8f)))
    }

    @Test fun `초광각이 따로 있는 폰`() {
        val stops = Zoom.stops(listOf(Lens("0", 1f, 1f, 10f), Lens("2", 0.5f, 1f, 8f)))
        assertEquals(listOf(".5", "1", "2"), stops.map { it.label })
        assertEquals(ZoomStop(0.5f, "2", 1f), stops[0])
        assertEquals("0", stops[1].lens)
    }

    @Test fun `망원이 따로 있는 폰`() {
        val stops = Zoom.stops(listOf(Lens("0", 1f, 1f, 8f), Lens("3", 2.1f, 1f, 8f), Lens("2", 0.6f, 1f, 8f)))
        assertEquals(listOf(".6", "1", "2.1"), stops.map { it.label })
        assertEquals("3", stops[2].lens)
    }

    @Test fun `줌이 안 되는 앞 카메라`() {
        assertEquals(listOf("1"), labels(Lens("1", 1f, 1f, 1f)))
        assertEquals(emptyList<String>(), labels())
    }

    @Test fun `켜져 있을 단추`() {
        val s = Zoom.stops(listOf(Lens("0", 1f, 0.6f, 10f, listOf(0.6f, 1f, 3f))))
        assertEquals(listOf(".6", "1", "2", "3"), s.map { it.label })
        assertEquals(0, Zoom.active(s, 0.6f))
        assertEquals(0, Zoom.active(s, 0.98f))
        assertEquals(1, Zoom.active(s, 1f))
        assertEquals(1, Zoom.active(s, 1.9f))
        assertEquals(3, Zoom.active(s, 10f))
        assertEquals(0, Zoom.active(s, 0.3f))
    }

    @Test fun `표기`() {
        assertEquals("1", Zoom.label(1.04f))
        assertEquals("1.1", Zoom.label(1.06f))
        assertEquals("2.5", Zoom.label(2.5f))
        assertEquals("12", Zoom.label(12.3f))
        assertEquals("1", Zoom.label(0.96f))
    }
}
