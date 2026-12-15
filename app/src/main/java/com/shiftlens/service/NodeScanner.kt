package com.shiftlens.service

import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.LruCache
import android.view.accessibility.AccessibilityNodeInfo
import com.shiftlens.core.Box
import com.shiftlens.core.DateAnchor
import com.shiftlens.core.DateDetector
import com.shiftlens.core.DetectedDate
import java.time.LocalDate
import kotlin.math.abs

/**
 * Walks the accessibility tree of the active window and turns visible dates into screen anchors.
 *
 * Positions come from per-character bounds whenever the app exposes them (TextView, Chrome/WebView...).
 * A node's own bounds are used only when the node contains little more than the date itself.
 * If neither works the date is skipped: a badge is never placed at a guessed position.
 */
class NodeScanner(private val density: Float) {

    /** A node holding a date, kept so that badge positions can be refreshed cheaply while scrolling. */
    class Tracked(
        val node: AccessibilityNodeInfo,
        val text: String,
        val start: Int,
        val end: Int,
        val whole: Boolean,
        val key: String,
        val first: LocalDate,
        val last: LocalDate,
        val clipNode: AccessibilityNodeInfo?,
    )

    class Result(
        val packageName: String,
        val anchors: List<DateAnchor>,
        val tracked: List<Tracked>,
        val sensitive: Boolean,
        val nodesVisited: Int,
    )

    var detector: DateDetector = DateDetector()
        set(v) { field = v; cache.evictAll() }

    private val cache = LruCache<String, List<DetectedDate>>(400)
    private var cacheDay: LocalDate? = null
    private val tmpRect = Rect()

    private fun detect(text: String, today: LocalDate): List<DetectedDate> {
        if (cacheDay != today) { cache.evictAll(); cacheDay = today }
        cache.get(text)?.let { return it }
        val r = detector.detect(text, today)
        cache.put(text, r)
        return r
    }

    fun scan(root: AccessibilityNodeInfo, today: LocalDate): Result {
        val pkg = root.packageName?.toString() ?: ""
        val anchors = ArrayList<DateAnchor>()
        val tracked = ArrayList<Tracked>()
        val occurrences = HashMap<String, Int>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var visited = 0

        fun keyFor(base: String): String {
            val n = occurrences.getOrDefault(base, 0)
            occurrences[base] = n + 1
            return "$base#$n"
        }

        while (stack.isNotEmpty() && visited < MAX_NODES && tracked.size < MAX_BADGES) {
            val node = stack.removeLast()
            visited++
            if (node.isPassword) return Result(pkg, emptyList(), emptyList(), true, visited)
            if (node.isEditable) {
                if (SensitiveGuard.looksSensitiveField(node)) return Result(pkg, emptyList(), emptyList(), true, visited)
                continue // never read what the user is typing
            }

            val childCount = node.childCount
            val visible = node.isVisibleToUser
            val text = node.text?.toString()
                ?: if (childCount == 0) node.contentDescription?.toString() else null

            if (visible && text != null) {
                for (d in detect(text, today)) {
                    val key = keyFor("${d.first}|${d.last}|${text.hashCode()}|${d.start}")
                    val t = Tracked(node, text, d.start, d.end, isWhole(text, d), key, d.first, d.last, null)
                    val a = anchorFor(t) ?: continue
                    anchors += a
                    tracked += t
                }
            }

            if (childCount == 0) continue
            val children = ArrayList<AccessibilityNodeInfo>(childCount)
            for (i in 0 until childCount) node.getChild(i)?.let { children += it }
            if (visible && children.size >= 2) joinLeaves(node, children, today, anchors, tracked, ::keyFor)
            for (i in children.indices.reversed()) stack.addLast(children[i])
        }
        return Result(pkg, anchors, tracked, false, visited)
    }

    /**
     * Dates split over sibling text nodes ("25" + "JUN" + "2027" in an event card) are detected on the
     * joined text of the leaves, and anchored on the last leaf involved.
     */
    private fun joinLeaves(
        parent: AccessibilityNodeInfo,
        children: List<AccessibilityNodeInfo>,
        today: LocalDate,
        anchors: MutableList<DateAnchor>,
        tracked: MutableList<Tracked>,
        keyFor: (String) -> String,
    ) {
        val leaves = ArrayList<AccessibilityNodeInfo>()
        val texts = ArrayList<String>()
        for (c in children) {
            if (c.childCount != 0 || c.isEditable || !c.isVisibleToUser) continue
            val t = (c.text ?: c.contentDescription)?.toString()?.trim() ?: continue
            if (t.isEmpty() || t.length > 40) continue
            leaves += c
            texts += t
        }
        if (leaves.size < 2 || leaves.size > 12) return
        val starts = IntArray(texts.size)
        val sb = StringBuilder()
        texts.forEachIndexed { i, t ->
            if (i > 0) sb.append(' ')
            starts[i] = sb.length
            sb.append(t)
        }
        val joined = sb.toString()
        if (joined.none { it.isDigit() }) return
        for (d in detect(joined, today)) {
            val firstLeaf = starts.indexOfLast { it <= d.start }
            val lastLeaf = starts.indexOfLast { it < d.end }
            if (firstLeaf < 0 || lastLeaf <= firstLeaf) continue // inside a single leaf: handled already
            val leaf = leaves[lastLeaf]
            val leafText = texts[lastLeaf]
            val endInLeaf = d.end - starts[lastLeaf]
            val trailing = leafText.length - endInLeaf
            val key = keyFor("${d.first}|${d.last}|${joined.hashCode()}|${d.start}|j")
            val t = if (trailing <= 3) {
                Tracked(leaf, leafText, 0, leafText.length, true, key, d.first, d.last, parent)
            } else {
                val raw = (leaf.text ?: leaf.contentDescription)?.toString() ?: continue
                val offset = raw.indexOf(leafText).coerceAtLeast(0)
                Tracked(leaf, raw, offset, offset + endInLeaf, false, key, d.first, d.last, parent)
            }
            val a = anchorFor(t) ?: continue
            anchors += a
            tracked += t
        }
    }

    private fun isWhole(text: String, d: DetectedDate): Boolean {
        val rest = text.length - (d.end - d.start)
        return text.trim().length <= (d.end - d.start) + 4 || rest <= 4
    }

    /** Recomputes the anchor of a tracked node (after a scroll). Null when it is gone or off screen. */
    fun refresh(t: Tracked): DateAnchor? {
        if (!t.node.refresh()) return null
        val now = (t.node.text ?: t.node.contentDescription)?.toString() ?: return null
        if (now != t.text) return null
        t.clipNode?.refresh()
        return anchorFor(t)
    }

    private fun anchorFor(t: Tracked): DateAnchor? {
        val node = t.node
        node.getBoundsInScreen(tmpRect)
        if (tmpRect.isEmpty) return null
        var clip = Box(tmpRect.left, tmpRect.top, tmpRect.right, tmpRect.bottom)
        if (t.clipNode != null) {
            t.clipNode.getBoundsInScreen(tmpRect)
            clip = Box(tmpRect.left, tmpRect.top, tmpRect.right, tmpRect.bottom)
        }

        val chars = characterBox(node, t.start, t.end, t.text)
        val textBox: Box = when {
            chars != null -> chars
            t.whole && clip.height <= MAX_WHOLE_NODE_HEIGHT_DP * density -> {
                node.getBoundsInScreen(tmpRect)
                Box(tmpRect.left, tmpRect.top, tmpRect.right, tmpRect.bottom)
            }
            else -> return null
        }
        // The end of the date must be inside the visible part of its node.
        val tol = (2 * density).toInt()
        if (!clip.inset(tol).contains(textBox.right - 1, textBox.centerY)) return null
        return DateAnchor(t.key, textBox, clip.inset(tol), t.first, t.last)
    }

    /** Screen box of the last line of the date's characters, from the app's character-location data. */
    private fun characterBox(node: AccessibilityNodeInfo, start: Int, end: Int, text: String): Box? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val key = AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY
        if (!node.availableExtraData.contains(key)) return null
        var e = end
        while (e > start && text.getOrNull(e - 1)?.isWhitespace() == true) e--
        val len = (e - start).coerceAtMost(MAX_CHARS)
        if (len <= 0) return null
        val s = e - len
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, s)
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, len)
        }
        if (!node.refreshWithExtraData(key, args)) return null
        val rects: Array<out RectF?> = if (Build.VERSION.SDK_INT >= 33) {
            node.extras.getParcelableArray(key, RectF::class.java) ?: return null
        } else {
            @Suppress("DEPRECATION")
            node.extras.getParcelableArray(key)?.map { it as? RectF }?.toTypedArray() ?: return null
        }
        val last = rects.lastOrNull { it != null && it.width() > 0 && it.height() > 0 } ?: return null
        val lineH = last.height()
        var left = last.left
        for (r in rects) {
            if (r == null || r.width() <= 0) continue
            if (abs(r.centerY() - last.centerY()) < lineH / 2 && r.left < left) left = r.left
        }
        return Box(left.toInt(), last.top.toInt(), kotlin.math.ceil(last.right).toInt(), kotlin.math.ceil(last.bottom).toInt())
    }

    companion object {
        const val MAX_NODES = 3000
        const val MAX_BADGES = 40
        const val MAX_CHARS = 64
        const val MAX_WHOLE_NODE_HEIGHT_DP = 96
    }
}
