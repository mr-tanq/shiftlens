package com.shiftlens.core

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Plain integer rectangle so the overlay logic can be unit tested without Android. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isEmpty: Boolean get() = right <= left || bottom <= top

    fun intersects(o: Box): Boolean = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
    fun offset(dx: Int, dy: Int) = Box(left + dx, top + dy, right + dx, bottom + dy)
    fun inset(d: Int) = Box(left - d, top - d, right + d, bottom + d)
    fun intersection(o: Box) = Box(max(left, o.left), max(top, o.top), min(right, o.right), min(bottom, o.bottom))
    fun area(): Long = if (isEmpty) 0 else width.toLong() * height
}

/**
 * Where a detected date sits on screen.
 *
 * [text] is the screen rectangle of the date's characters (or of a node that holds nothing but the date);
 * the badge is placed relative to its end. [clip] is the visible area of the node that holds the text.
 */
data class DateAnchor(
    val key: String,
    val text: Box,
    val clip: Box,
    val first: LocalDate,
    val last: LocalDate,
)

enum class BadgePosition { BESIDE, ABOVE }

data class PlacedBadge(
    val key: String,
    val box: Box,
    val anchor: DateAnchor,
    val shifts: List<ShiftInfo>,
)

/** Measures a badge for the given shifts: returns width and height in pixels. */
fun interface BadgeMeasurer {
    fun measure(shifts: List<ShiftInfo>): Pair<Int, Int>
}

/**
 * Keeps the set of badges for the current screen.
 *
 * It is a small state machine fed by the accessibility service:
 *  * [onScan] replaces the anchors found by a full scan (deduplicated, placed, collision free),
 *  * [onScroll] moves anchors immediately while a container scrolls,
 *  * [clear] wipes everything (app switch, screen off, disabled, sensitive screen).
 * Every method returns true when the visible result changed, so the view only redraws then.
 */
class OverlayModel(
    private val measurer: BadgeMeasurer,
    private val scheduleProvider: () -> ShiftSchedule,
    var screen: Box,
    var position: BadgePosition = BadgePosition.BESIDE,
    private val gapPx: Int = 6,
) {
    var packageName: String? = null
        private set
    var badges: List<PlacedBadge> = emptyList()
        private set
    /** Incremented on every clear; scans started under an older generation are discarded. */
    var generation: Int = 0
        private set

    private var anchors: List<DateAnchor> = emptyList()
    private var occluders: List<Box> = emptyList()

    fun clear(): Boolean {
        generation++
        anchors = emptyList()
        occluders = emptyList()
        packageName = null
        return setBadges(emptyList())
    }

    /** Called when the foreground app changes: badges never survive an app switch. */
    fun onPackageChanged(pkg: String?): Boolean {
        if (pkg == packageName) return false
        val changed = clear()
        packageName = pkg
        return changed
    }

    fun onScan(gen: Int, pkg: String, found: List<DateAnchor>, occluding: List<Box> = emptyList()): Boolean {
        if (gen != generation) return false
        if (packageName != null && pkg != packageName) {
            // Result belongs to another app than the one we believe is in front: start over.
            onPackageChanged(pkg)
            return true
        }
        packageName = pkg
        anchors = dedupeAnchors(found)
        occluders = occluding
        return relayout()
    }

    /**
     * Shifts anchors inside [container] by the scrolled amount (content moving up = negative dy on screen)
     * and drops those that left the container.
     */
    fun onScroll(container: Box, dx: Int, dy: Int): Boolean {
        if (anchors.isEmpty() || (dx == 0 && dy == 0)) return false
        anchors = anchors.mapNotNull { a ->
            if (!container.contains(a.text.centerX, a.text.centerY)) return@mapNotNull a
            val moved = a.copy(text = a.text.offset(-dx, -dy), clip = a.clip.offset(-dx, -dy).intersection(container))
            moved.takeIf { container.contains(it.text.centerX, it.text.centerY) }
        }
        return relayout()
    }

    /** Re-places badges after a settings change (size, position, schedule...). */
    fun relayout(): Boolean = setBadges(place(anchors))

    private fun setBadges(list: List<PlacedBadge>): Boolean {
        if (list == badges) return false
        badges = list
        return true
    }

    private fun place(list: List<DateAnchor>): List<PlacedBadge> {
        if (list.isEmpty()) return emptyList()
        val schedule = scheduleProvider()
        val placed = ArrayList<PlacedBadge>()
        for (a in list.sortedWith(compareBy({ it.text.top }, { it.text.left }))) {
            // The date itself must be visible.
            if (!a.clip.contains(a.text.right - 1, a.text.centerY) && !a.clip.contains(a.text.centerX, a.text.centerY)) continue
            if (!screen.contains(a.text.centerX, a.text.centerY)) continue
            val shifts = schedule.shiftsBetween(a.first, a.last)
            val (w, h) = measurer.measure(shifts)
            val box = candidates(a.text, w, h).firstOrNull { b ->
                b.left >= screen.left && b.right <= screen.right && b.top >= screen.top && b.bottom <= screen.bottom &&
                    occluders.none { it.intersects(b) } && placed.none { it.box.intersects(b) }
            } ?: continue
            placed += PlacedBadge(a.key, box, a, shifts)
        }
        return placed
    }

    private fun candidates(t: Box, w: Int, h: Int): List<Box> {
        val cy = t.centerY
        val beside = Box(t.right + gapPx, cy - h / 2, t.right + gapPx + w, cy - h / 2 + h)
        val aboveRight = Box(t.right - w, t.top - h - 1, t.right, t.top - 1)
        val aboveLeft = Box(t.left, t.top - h - 1, t.left + w, t.top - 1)
        val below = Box(t.right - w, t.bottom + 1, t.right, t.bottom + 1 + h)
        return when (position) {
            BadgePosition.BESIDE -> listOf(beside, aboveRight, aboveLeft, below)
            BadgePosition.ABOVE -> listOf(aboveRight, aboveLeft, beside, below)
        }
    }

    companion object {
        /**
         * Removes duplicate anchors: the same key, or the same date range found twice at (almost)
         * the same place, e.g. once in a text node and once in its parent's joined text.
         */
        fun dedupeAnchors(list: List<DateAnchor>): List<DateAnchor> {
            val out = ArrayList<DateAnchor>()
            val keys = HashSet<String>()
            for (a in list) {
                if (!keys.add(a.key)) continue
                val tol = max(8, a.text.height)
                val dup = out.any { o ->
                    o.first == a.first && o.last == a.last &&
                        (o.text.intersects(a.text) ||
                            (abs(o.text.right - a.text.right) <= tol && abs(o.text.centerY - a.text.centerY) <= tol))
                }
                if (!dup) out += a
            }
            return out
        }
    }
}
