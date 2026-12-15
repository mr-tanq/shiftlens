package com.shiftlens.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OverlayModelTest {
    private val screen = Box(0, 0, 1080, 2400)
    private val measurer = BadgeMeasurer { shifts -> Pair(60 * shifts.size, 30) }
    private val schedule = ShiftSchedule()
    private fun model(pos: BadgePosition = BadgePosition.BESIDE) = OverlayModel(measurer, { schedule }, screen, pos, gapPx = 6)
    private val june25 = LocalDate.of(2027, 6, 25)

    private fun anchor(key: String, l: Int, t: Int, r: Int, b: Int, first: LocalDate = june25, last: LocalDate = first, clip: Box = screen) =
        DateAnchor(key, Box(l, t, r, b), clip, first, last)

    @Test fun `badge is placed right after the date, vertically centred`() {
        val m = model()
        assertTrue(m.onScan(m.generation, "com.android.chrome", listOf(anchor("a", 100, 500, 300, 540))))
        val b = m.badges.single()
        assertEquals(306, b.box.left)
        assertEquals(520, b.box.centerY)
        assertEquals(schedule.shiftOn(june25), b.shifts.single())
    }

    @Test fun `falls back above when there is no room on the right`() {
        val m = model()
        m.onScan(m.generation, "p", listOf(anchor("a", 900, 500, 1060, 540)))
        val b = m.badges.single()
        assertTrue(b.box.right <= 1080)
        assertTrue(b.box.bottom <= 500)
        assertEquals(1060, b.box.right)
    }

    @Test fun `above position is respected`() {
        val m = model(BadgePosition.ABOVE)
        m.onScan(m.generation, "p", listOf(anchor("a", 100, 500, 300, 540)))
        assertTrue(m.badges.single().box.bottom <= 500)
    }

    @Test fun `range badge holds one segment per day`() {
        val m = model()
        m.onScan(m.generation, "p", listOf(anchor("a", 100, 500, 300, 540, june25, june25.plusDays(2))))
        assertEquals(3, m.badges.single().shifts.size)
        assertEquals(180, m.badges.single().box.width)
    }

    @Test fun `duplicates are removed`() {
        val anchors = listOf(
            anchor("same", 100, 500, 300, 540),
            anchor("same", 100, 500, 300, 540),           // identical key
            anchor("parent", 98, 498, 302, 542),          // same date found again through the parent
            anchor("other-date", 100, 600, 300, 640, june25.plusDays(1)),
        )
        assertEquals(2, OverlayModel.dedupeAnchors(anchors).size)
        val m = model()
        m.onScan(m.generation, "p", anchors)
        assertEquals(2, m.badges.size)
        assertEquals(setOf("same", "other-date"), m.badges.map { it.key }.toSet())
    }

    @Test fun `same date in two different places keeps both badges`() {
        val m = model()
        m.onScan(m.generation, "p", listOf(anchor("a", 100, 500, 300, 540), anchor("b", 100, 1500, 300, 1540)))
        assertEquals(2, m.badges.size)
    }

    @Test fun `badges never overlap each other`() {
        val m = model()
        m.onScan(m.generation, "p", listOf(anchor("a", 100, 500, 300, 540), anchor("b", 100, 505, 300, 545, june25.plusDays(3))))
        val boxes = m.badges.map { it.box }
        for (i in boxes.indices) for (j in i + 1 until boxes.size) assertFalse(boxes[i].intersects(boxes[j]))
    }

    @Test fun `dates outside their visible area or the screen get no badge`() {
        val m = model()
        val clip = Box(0, 300, 1080, 1000)
        m.onScan(m.generation, "p", listOf(
            anchor("hidden", 100, 1200, 300, 1240, clip = clip),
            anchor("offscreen", 100, 2500, 300, 2540),
            anchor("visible", 100, 500, 300, 540, clip = clip),
        ))
        assertEquals(listOf("visible"), m.badges.map { it.key })
    }

    @Test fun `windows on top hide the badges they would cover`() {
        val m = model()
        val keyboard = Box(0, 1500, 1080, 2400)
        m.onScan(m.generation, "p", listOf(anchor("under-keyboard", 100, 1600, 300, 1640), anchor("ok", 100, 500, 300, 540)), listOf(keyboard))
        assertEquals(listOf("ok"), m.badges.map { it.key })
    }

    @Test fun `scrolling moves badges and removes those leaving the container`() {
        val m = model()
        val list = Box(0, 200, 1080, 2000)
        m.onScan(m.generation, "p", listOf(anchor("a", 100, 500, 300, 540, clip = list), anchor("b", 100, 260, 300, 300, june25.plusDays(1), clip = list)))
        assertEquals(2, m.badges.size)
        assertTrue(m.onScroll(list, 0, 120))
        val a = m.badges.single { it.key == "a" }
        assertEquals(400, a.box.centerY)
        assertTrue(m.badges.none { it.key == "b" }) // scrolled above the list's top edge
        // Content outside the scrolled container does not move.
        val m2 = model()
        m2.onScan(m2.generation, "p", listOf(anchor("toolbar", 100, 50, 300, 90)))
        assertFalse(m2.onScroll(list, 0, 120))
        assertEquals(70, m2.badges.single().box.centerY)
    }

    @Test fun `switching app clears immediately and stale scans are dropped`() {
        val m = model()
        m.onScan(m.generation, "com.android.chrome", listOf(anchor("a", 100, 500, 300, 540)))
        val oldGen = m.generation
        assertTrue(m.onPackageChanged("com.instagram.android"))
        assertTrue(m.badges.isEmpty())
        // A scan that started before the switch arrives late: ignored.
        assertFalse(m.onScan(oldGen, "com.android.chrome", listOf(anchor("a", 100, 500, 300, 540))))
        assertTrue(m.badges.isEmpty())
        // A fresh scan of the new app is shown.
        assertTrue(m.onScan(m.generation, "com.instagram.android", listOf(anchor("b", 100, 700, 300, 740))))
        assertEquals("b", m.badges.single().key)
        // Same package again: nothing to clear.
        assertFalse(m.onPackageChanged("com.instagram.android"))
    }

    @Test fun `a scan from another app than expected resets the overlay`() {
        val m = model()
        m.onScan(m.generation, "a.app", listOf(anchor("a", 100, 500, 300, 540)))
        val gen = m.generation
        assertTrue(m.onScan(gen, "b.app", listOf(anchor("b", 100, 500, 300, 540))))
        assertTrue(m.badges.isEmpty())
        assertEquals("b.app", m.packageName)
        assertTrue(m.generation != gen)
    }

    @Test fun `clear empties everything and repeated identical scans do not redraw`() {
        val m = model()
        val list = listOf(anchor("a", 100, 500, 300, 540))
        assertTrue(m.onScan(m.generation, "p", list))
        assertFalse(m.onScan(m.generation, "p", list)) // unchanged → no redraw, no flicker
        assertTrue(m.clear())
        assertTrue(m.badges.isEmpty())
        assertFalse(m.clear())
        assertFalse(m.onScroll(screen, 0, 50))
    }

    @Test fun `relayout follows settings changes`() {
        val m = model()
        m.onScan(m.generation, "p", listOf(anchor("a", 100, 500, 300, 540)))
        val before = m.badges.single().box
        m.position = BadgePosition.ABOVE
        assertTrue(m.relayout())
        assertTrue(m.badges.single().box != before)
    }

    @Test fun `box helpers`() {
        val b = Box(0, 0, 10, 10)
        assertTrue(b.intersects(Box(5, 5, 15, 15)))
        assertFalse(b.intersects(Box(10, 0, 20, 10)))
        assertEquals(Box(5, 5, 10, 10), b.intersection(Box(5, 5, 15, 15)))
        assertTrue(Box(5, 5, 5, 9).isEmpty)
    }
}
