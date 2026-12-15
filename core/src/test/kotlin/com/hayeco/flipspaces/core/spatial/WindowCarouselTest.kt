package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.tan

/** Fork: every window in one carousel round the user ([WindowCarousel]). */
class WindowCarouselTest {
    private fun window(id: Int, yaw: Float = 0f) = SpacePanel(id, "App $id", "com.app$id", "Main", yawDeg = yaw, pitchDeg = 0f)

    private fun layoutOf(vararg ids: Int) = SpaceLayout(ids.map { window(it) })

    private fun settle(c: WindowCarousel) { repeat(200) { c.advance(16f) } }

    @Test
    fun `slots go centre, right, left, the extra one left`() {
        assertEquals(listOf(0, 1, -1), (0 until 3).map { WindowCarousel.slotOf(it, 0, 3) })
        assertEquals(listOf(0, -1), (0 until 2).map { WindowCarousel.slotOf(it, 0, 2) })
        assertEquals(listOf(0, 1, -2, -1), (0 until 4).map { WindowCarousel.slotOf(it, 0, 4) })
        assertEquals(listOf(-1, 0, 1, -2), (0 until 4).map { WindowCarousel.slotOf(it, 1, 4) })
    }

    @Test
    fun `a window is 16 by 9 and 60 percent of the view's height on the flat canvas`() {
        val viewH = 26f
        val h = WindowCarousel.heightDeg(viewH)
        assertEquals(0.6f, tan(h / 2f * DEG) / tan(viewH / 2f * DEG), 1e-4f)
        val p = WindowCarousel().let { c ->
            val l = layoutOf(1)
            c.sync(l.panels, 0f)
            c.arrange(l, 0f, 0f, viewH).panels.single()
        }
        assertEquals(16f / 9f, p.widthM / p.heightM, 1e-3f)
        assertEquals(0f, p.yawDeg, 1e-4f)
    }

    @Test
    fun `a new window goes right of the centre and takes it, sliding the old one left`() {
        val c = WindowCarousel()
        c.sync(layoutOf(1).panels, 0f)
        c.sync(layoutOf(1, 2).panels, 0f)
        assertEquals(2, c.centreId)
        assertEquals(-1, c.slot(1))
        c.sync(layoutOf(1, 2, 3).panels, 0f)
        assertEquals(listOf(1, 2, 3), c.ids)
        assertEquals(3, c.centreId)
        assertEquals(-1, c.slot(2))
        assertEquals(1, c.slot(1))
    }

    @Test
    fun `a flick right centres the window on the right, left the one on the left`() {
        val c = WindowCarousel()
        c.sync(layoutOf(1, 2, 3).panels, 0f)
        c.centre(2)
        assertEquals(3, c.step(+1))
        assertEquals(2, c.step(-1))
        assertEquals(1, c.step(-1))
        // Round the ring.
        assertEquals(3, c.step(-1))
    }

    @Test
    fun `the windows slide to their places, then stand still`() {
        val c = WindowCarousel()
        val l = layoutOf(1, 2, 3)
        c.sync(l.panels, 0f)
        c.centre(2)
        settle(c)
        c.step(+1)
        assertTrue(c.advance(16f))
        val mid = c.arrange(l, 0f, 0f, 26f).panel(3)!!.yawDeg
        settle(c)
        assertFalse(c.advance(16f))
        val end = c.arrange(l, 0f, 0f, 26f)
        assertEquals(0f, end.panel(3)!!.yawDeg, 1e-3f)
        assertTrue(mid > 0f)
        // Window 2 now stands on the left.
        assertTrue(end.panel(2)!!.yawDeg < 0f)
    }

    @Test
    fun `closing the centred window centres the one on its right`() {
        val c = WindowCarousel()
        c.sync(layoutOf(1, 2, 3).panels, 0f)
        c.centre(2)
        c.sync(layoutOf(1, 3).panels, 0f)
        assertEquals(3, c.centreId)
        c.sync(layoutOf(1).panels, 0f)
        assertEquals(1, c.centreId)
        c.sync(SpaceLayout().panels, 0f)
        assertNull(c.centreId)
    }

    @Test
    fun `a Space opened again keeps the order its windows stand in, the front one centred`() {
        val c = WindowCarousel()
        c.sync(listOf(window(5, 30f), window(7, -30f), window(9, 2f)), 0f)
        assertEquals(listOf(7, 9, 5), c.ids)
        assertEquals(9, c.centreId)
    }

    @Test
    fun `every window stands flat in one plane, the same size, unwrapped and not overlapping`() {
        val c = WindowCarousel()
        val l = SpaceLayout(listOf(window(1).copy(distanceM = 3f, curve = 1f, widthDeg = 70f), window(2), window(3)), SpaceWrap(2f, emptyMap(), 1f))
        c.sync(l.panels, 0f)
        val out = c.arrange(l, 10f, 0f, 26f)
        assertNull(out.wrap)
        assertTrue(out.panels.all { it.curve == 0f })
        val ahead = Vec3.direction(10f, 0f)
        // One plane, facing straight back along the anchor, at the default distance.
        for (p in out.panels) {
            assertEquals(1f, p.faceDir dot ahead, 1e-5f)
            assertEquals(PanelLimits.DEFAULT_DISTANCE, p.centre dot ahead, 1e-4f)
        }
        val centred = out.panel(c.centreId!!)!!
        assertEquals(10f, centred.yawDeg, 1e-3f)
        assertEquals(PanelLimits.DEFAULT_DISTANCE, centred.distanceM, 1e-4f)
        // Same size in metres and the same pixels everywhere.
        assertTrue(out.panels.all { abs(it.widthM - centred.widthM) < 1e-4f && abs(it.heightM - centred.heightM) < 1e-4f })
        assertEquals(1, out.panels.map { PanelDisplaySize.panelPx(it) }.distinct().size)
        // Side by side with a gap: no window reaches into the next.
        val side = (ahead cross Vec3.UP).normalized()
        val spans = out.panels.map { (it.centre dot side) - it.widthM / 2f to (it.centre dot side) + it.widthM / 2f }.sortedBy { it.first }
        for (i in 1 until spans.size) assertTrue(spans[i].first > spans[i - 1].second)
    }

    @Test
    fun `the centred window goes full screen alone on a double tap, and back on another`() {
        val c = WindowCarousel()
        val l = layoutOf(1, 2, 3)
        c.sync(l.panels, 0f)
        c.centre(2)
        assertFalse(c.toggleFull(9))
        assertTrue(c.toggleFull(2))
        settle(c)
        val viewH = 26f
        val viewW = 80f
        val out = c.arrange(l, 0f, 0f, viewH, viewW)
        val full = out.panel(2)!!
        // The largest 16:9 the wide view holds: its whole height, just inside the edges.
        assertEquals(WindowCarousel.FULL_SHARE, tan(full.heightDeg / 2f * DEG) / tan(viewH / 2f * DEG), 1e-3f)
        assertEquals(16f / 9f, full.widthM / full.heightM, 1e-3f)
        assertTrue(full.widthDeg < viewW)
        // The others are pushed out past its edges, and hidden.
        val side = Vec3.direction(0f, 0f) cross Vec3.UP
        for (id in listOf(1, 3)) {
            val p = out.panel(id)!!
            assertTrue(abs(p.centre dot side) - p.widthM / 2f > full.widthM / 2f)
            assertTrue(c.hidden(id))
        }
        assertFalse(c.hidden(2))
        // Again: back in the carousel.
        assertTrue(c.toggleFull(2))
        assertNull(c.fullId)
        assertFalse(c.hidden(1))
        // Turning the carousel ends it too.
        c.toggleFull(2)
        c.step(+1)
        assertNull(c.fullId)
    }

    @Test
    fun `a window swaps places with its neighbour, and the one in the middle place is centred`() {
        val c = WindowCarousel()
        c.sync(layoutOf(1, 2, 3, 4).panels, 0f)
        c.centre(2)
        // Move left on the centred window: it goes left, the one that was on its left comes to the middle.
        assertTrue(c.move(2, -1))
        assertEquals(listOf(2, 1, 3, 4), c.ids)
        assertEquals(1, c.centreId)
        assertEquals(-1, c.slot(2))
        // Move right on a side window: it swaps with the centred one and is centred.
        assertTrue(c.move(2, +1))
        assertEquals(listOf(1, 2, 3, 4), c.ids)
        assertEquals(2, c.centreId)
        // Away from the middle, the centred window stays.
        assertTrue(c.move(4, -1))
        assertEquals(listOf(1, 2, 4, 3), c.ids)
        assertEquals(2, c.centreId)
        assertFalse(c.move(9, +1))
    }

    @Test
    fun `the carousel's window buttons are Full screen, Move left, Move right and Close`() {
        WindowCarousel.enabled = true
        try {
            val controls = WindowControls.layout(window(1)).places.sortedBy { it.u0 }.map { it.control }
            assertEquals(listOf(WindowControls.Control.CAROUSEL_FULL, WindowControls.Control.CAROUSEL_LEFT, WindowControls.Control.CAROUSEL_RIGHT, WindowControls.Control.CLOSE), controls)
        } finally {
            WindowCarousel.enabled = false
        }
    }

    @Test
    fun `a side window goes full screen in the middle and back to its own place, the centre unchanged`() {
        val c = WindowCarousel()
        val l = layoutOf(1, 2, 3)
        c.sync(l.panels, 0f)
        c.centre(2)
        settle(c)
        val side = c.arrange(l, 0f, 0f, 26f, 80f).panel(3)!!.yawDeg
        assertTrue(side > 0f)
        assertTrue(c.toggleFull(3))
        settle(c)
        val full = c.arrange(l, 0f, 0f, 26f, 80f)
        assertEquals(0f, full.panel(3)!!.yawDeg, 1e-3f)
        assertEquals(2, c.centreId)
        assertEquals(listOf(1, 2, 3), c.ids)
        assertTrue(c.hidden(2))
        c.endFull()
        settle(c)
        assertEquals(side, c.arrange(l, 0f, 0f, 26f, 80f).panel(3)!!.yawDeg, 1e-3f)
        assertNull(c.fullId)
    }

    @Test
    fun `the carousel's full screen window has only its Full screen button, beside its top right corner`() {
        WindowCarousel.enabled = true
        try {
            val p = window(1)
            WindowControls.insideId = null
            assertTrue(WindowControls.layout(p).places.all { it.v1 < 0f })
            WindowControls.insideId = 1
            val inside = WindowControls.layout(p).places
            assertEquals(listOf(WindowControls.Control.CAROUSEL_FULL), inside.map { it.control })
            // Beside the picture, never over it: right of its right edge, level with its top.
            assertTrue(inside.all { it.u0 > 1f && it.v0 >= 0f })
        } finally {
            WindowControls.insideId = null
            WindowCarousel.enabled = false
        }
    }
}
