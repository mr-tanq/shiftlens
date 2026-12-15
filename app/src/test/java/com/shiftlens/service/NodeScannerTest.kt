package com.shiftlens.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.shiftlens.core.Box
import com.shiftlens.core.OverlayModel
import com.shiftlens.core.BadgeMeasurer
import com.shiftlens.core.ShiftSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate

/** Runs the real scanner on real AccessibilityNodeInfo trees (Robolectric). */
@RunWith(RobolectricTestRunner::class)
class NodeScannerTest {
    private val today = LocalDate.of(2026, 12, 15)
    private val scanner = NodeScanner(density = 3f)

    private fun node(
        text: String? = null,
        bounds: Rect = Rect(0, 0, 1080, 2400),
        visible: Boolean = true,
        desc: String? = null,
        children: List<AccessibilityNodeInfo> = emptyList(),
        configure: AccessibilityNodeInfo.() -> Unit = {},
    ): AccessibilityNodeInfo {
        val n = AccessibilityNodeInfo.obtain()
        n.packageName = "com.example.events"
        n.text = text
        n.contentDescription = desc
        n.setBoundsInScreen(bounds)
        n.isVisibleToUser = visible
        n.configure()
        children.forEach { shadowOf(n).addChild(it) }
        return n
    }

    @Test fun `short date node is anchored on its own bounds`() {
        val date = node("25 June 2027", Rect(40, 600, 400, 660))
        val r = scanner.scan(node(children = listOf(node("Into the Grave Festival", Rect(40, 500, 900, 580)), date)), today)
        assertFalse(r.sensitive)
        val a = r.anchors.single()
        assertEquals(LocalDate.of(2027, 6, 25), a.first)
        assertEquals(Box(40, 600, 400, 660), a.text)
    }

    @Test fun `date inside a long paragraph without character positions gets no badge`() {
        val p = node(
            "The festival returns to Leeuwarden on 25 June 2027 with three stages, camping and more than sixty bands.",
            Rect(40, 600, 1040, 900),
        )
        val r = scanner.scan(node(children = listOf(p)), today)
        assertTrue(r.anchors.isEmpty())
    }

    @Test fun `password field makes the whole screen sensitive`() {
        val r = scanner.scan(node(children = listOf(node("25 June 2027", Rect(0, 0, 300, 60)), node(configure = { isPassword = true }))), today)
        assertTrue(r.sensitive)
        assertTrue(r.anchors.isEmpty())
    }

    @Test fun `payment form makes the screen sensitive`() {
        val card = node(bounds = Rect(0, 100, 1000, 200)) { isEditable = true; hintText = "Card number" }
        val r = scanner.scan(node(children = listOf(node("Pay before 25 June 2027", Rect(0, 0, 500, 60)), card)), today)
        assertTrue(r.sensitive)
    }

    @Test fun `text typed by the user is never read`() {
        val field = node("25 June 2027", Rect(0, 100, 500, 200)) { isEditable = true }
        val r = scanner.scan(node(children = listOf(field)), today)
        assertFalse(r.sensitive)
        assertTrue(r.anchors.isEmpty())
    }

    @Test fun `invisible and empty-bounds nodes are skipped`() {
        val hidden = node("25 June 2027", Rect(0, 100, 500, 160), visible = false)
        val gone = node("26 June 2027", Rect(0, 0, 0, 0))
        assertTrue(scanner.scan(node(children = listOf(hidden, gone)), today).anchors.isEmpty())
    }

    @Test fun `date split over sibling labels is joined`() {
        val card = node(
            bounds = Rect(40, 400, 300, 640),
            children = listOf(
                node("FRI", Rect(60, 410, 140, 450)),
                node("25", Rect(60, 450, 160, 540)),
                node("JUN", Rect(60, 540, 150, 590)),
            ),
        )
        val r = scanner.scan(node(children = listOf(card)), today)
        val a = r.anchors.single()
        assertEquals(LocalDate.of(2027, 6, 25), a.first)
        assertEquals(Box(60, 540, 150, 590), a.text) // anchored on the last label
    }

    @Test fun `content description of an image is used only when it is just the date`() {
        val img = node(desc = "Sat 5 Jun 2027", bounds = Rect(0, 0, 400, 80))
        val poster = node(desc = "Poster of the Champions League final in Munich on 5 June 2027, kick-off 21:00", bounds = Rect(0, 100, 1000, 900))
        val r = scanner.scan(node(children = listOf(img, poster)), today)
        assertEquals(1, r.anchors.size)
        assertEquals(LocalDate.of(2027, 6, 5), r.anchors[0].first)
    }

    @Test fun `past dates and lookalikes produce nothing`() {
        val r = scanner.scan(
            node(children = listOf(node("12 March 2025", Rect(0, 0, 300, 60)), node("€25.06", Rect(0, 100, 300, 160)), node("v2.25.6", Rect(0, 200, 300, 260)))),
            today,
        )
        assertTrue(r.anchors.isEmpty())
    }

    @Test fun `identical dates in a list keep separate keys and the model shows both`() {
        val r = scanner.scan(
            node(children = listOf(node("25 June 2027", Rect(0, 100, 300, 160)), node("25 June 2027", Rect(0, 900, 300, 960)))),
            today,
        )
        assertEquals(2, r.anchors.map { it.key }.toSet().size)
        val model = OverlayModel(BadgeMeasurer { Pair(100, 40) }, { ShiftSchedule() }, Box(0, 0, 1080, 2400))
        model.onScan(model.generation, r.packageName, r.anchors)
        assertEquals(2, model.badges.size)
    }

    @Test fun `tracked nodes refresh their position`() {
        val n = node("25 June 2027", Rect(40, 600, 400, 660))
        val r = scanner.scan(node(children = listOf(n)), today)
        val t = r.tracked.single()
        // Robolectric hands out copies of child nodes and its refresh() does not re-fetch, so we change the
        // tracked copy directly: that is what refresh() returns on a device after the list scrolled.
        t.node.setBoundsInScreen(Rect(40, 300, 400, 360)) // scrolled up
        assertEquals(Box(40, 300, 400, 360), scanner.refresh(t)!!.text)
        t.node.setBoundsInScreen(Rect(40, -100, 400, -40)) // scrolled off screen: bounds become empty/clipped
        t.node.setBoundsInScreen(Rect(0, 0, 0, 0))
        assertEquals(null, scanner.refresh(t))
        t.node.setBoundsInScreen(Rect(40, 300, 400, 360))
        t.node.text = "Sold out" // content replaced → badge must go
        assertEquals(null, scanner.refresh(t))
    }

    @Test fun `sensitive apps are blocked`() {
        val guard = SensitiveGuard(ApplicationProvider.getApplicationContext())
        for (p in listOf("com.ing.mobile", "nl.rabomobiel", "com.revolut.revolut", "com.x8bit.bitwarden", "gr.winbank.mobile",
                "com.google.android.apps.walletnfcrel", "com.android.systemui", "com.samsung.android.honeyboard", "com.example.mybank")) {
            assertTrue(p, guard.isBlockedPackage(p, emptySet()))
        }
        for (p in listOf("com.android.chrome", "com.instagram.android", "com.facebook.katana", "com.reddit.frontpage", "com.ticketswap.ticketswap")) {
            assertFalse(p, guard.isBlockedPackage(p, emptySet()))
        }
        assertTrue(guard.isBlockedPackage("com.reddit.frontpage", setOf("com.reddit.frontpage")))
    }
}
