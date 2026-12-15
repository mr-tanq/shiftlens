package com.shiftlens.core

import java.text.Normalizer
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A date (or short date range) found in a piece of text. Indices refer to the original text. */
data class DetectedDate(
    val start: Int,
    /** Exclusive. */
    val end: Int,
    val first: LocalDate,
    val last: LocalDate,
    val hasExplicitYear: Boolean,
) {
    val isRange: Boolean get() = last != first
    val dayCount: Int get() = (ChronoUnit.DAYS.between(first, last) + 1).toInt()
}

/**
 * Finds calendar dates in free text written in English, Dutch, Greek, Spanish, German or French.
 *
 * The detector deliberately prefers precision over recall: anything ambiguous, invalid,
 * in the past, too far ahead, or looking like a price, phone number, version or time is dropped.
 */
class DateDetector(val options: Options = Options()) {

    data class Options(
        /** Accept dates written without a year (resolved to the next plausible occurrence). */
        val allowYearless: Boolean = true,
        /** `25/06` style numeric dates: day first (European) when ambiguous. */
        val dayFirst: Boolean = true,
        /** Longest range that is still treated as one event. */
        val maxRangeDays: Int = 14,
        /**
         * A year-less date that fell within this many days in the past is treated as a reference to
         * that recent past (news, reviews...) and ignored instead of being pushed to next year.
         */
        val recentPastDays: Int = 60,
        /** How far ahead dates are accepted. */
        val horizonYears: Long = 2,
    )

    private class Part(
        val day: Int,
        val month: Int,
        val year: Int?,
        val weekday: DayOfWeek?,
        val weekdayToken: String?,
    )

    private class Candidate(
        val start: Int,
        val end: Int,
        val from: Part,
        val to: Part?,
        /** Numeric day/month without year: only accepted when a weekday confirms it. */
        val needsWeekday: Boolean = false,
        val weekdayAtStart: Boolean = false,
    )

    fun detect(text: CharSequence, today: LocalDate): List<DetectedDate> {
        if (text.length < 4 || text.none { it in '0'..'9' }) return emptyList()
        val src = if (text.length > MAX_TEXT) text.subSequence(0, MAX_TEXT) else text
        val norm = normalize(src)

        val raw = ArrayList<Candidate>()
        collectTextual(norm, raw)
        collectNumeric(norm, raw)
        val singles = removeOverlaps(raw)
        val merged = mergeRanges(norm, singles)

        val out = ArrayList<DetectedDate>()
        for (c in merged) {
            val d = resolve(c, today) ?: continue
            out += d
        }
        return out
    }

    // ---------------------------------------------------------------- collection

    private fun collectTextual(n: String, out: MutableList<Candidate>) {
        // 25 June 2027 · 25. Juni · 25 de junio de 2027 · 25–27 June · Fri 25 Jun
        for (m in DMY.findAll(n)) {
            val g = m.groups
            val month = monthOf(g[4]!!.value) ?: continue
            val wdTok = g[1]?.value
            val wd = wdTok?.let { weekdayOf(it) }
            val year = g[5]?.value?.toInt()
            val d1 = g[2]!!.value.toInt()
            val d2 = g[3]?.value?.toInt()
            val start = m.range.first
            val end = m.range.last + 1
            if (!boundaryOk(n, start, end)) continue
            val from = Part(d1, month, year, wd, wdTok)
            val to = d2?.let { Part(it, month, year, null, null) }
            out += Candidate(start, end, from, to, weekdayAtStart = wdTok != null)
        }
        // June 25, 2027 · Jun 25–27, 2027 · Fri, Jun 25
        for (m in MDY.findAll(n)) {
            val g = m.groups
            val month = monthOf(g[2]!!.value) ?: continue
            val wdTok = g[1]?.value
            val wd = wdTok?.let { weekdayOf(it) }
            val year = g[5]?.value?.toInt()
            val d1 = g[3]!!.value.toInt()
            val d2 = g[4]?.value?.toInt()
            val start = m.range.first
            val end = m.range.last + 1
            if (!boundaryOk(n, start, end)) continue
            val from = Part(d1, month, year, wd, wdTok)
            val to = d2?.let { Part(it, month, year, null, null) }
            out += Candidate(start, end, from, to, weekdayAtStart = wdTok != null)
        }
    }

    private fun collectNumeric(n: String, out: MutableList<Candidate>) {
        for (m in ISO.findAll(n)) {
            val g = m.groups
            val start = m.range.first
            val end = m.range.last + 1
            if (!boundaryOk(n, start, end, allowIsoTime = true)) continue
            val wdTok = g[1]?.value
            out += Candidate(
                start, end,
                Part(g[4]!!.value.toInt(), g[3]!!.value.toInt(), g[2]!!.value.toInt(), wdTok?.let { weekdayOf(it) }, wdTok),
                null, weekdayAtStart = wdTok != null,
            )
        }
        for (m in DMY_NUM.findAll(n)) {
            val g = m.groups
            val start = m.range.first
            val end = m.range.last + 1
            if (!boundaryOk(n, start, end)) continue
            val sep = g[3]!!.value
            val yearText = g[5]!!.value
            if (yearText.length == 2 && sep != "/") continue
            val a = g[2]!!.value.toInt()
            val b = g[4]!!.value.toInt()
            val (day, month) = orderDayMonth(a, b) ?: continue
            val year = if (yearText.length == 2) 2000 + yearText.toInt() else yearText.toInt()
            val wdTok = g[1]?.value
            out += Candidate(start, end, Part(day, month, year, wdTok?.let { weekdayOf(it) }, wdTok), null, weekdayAtStart = wdTok != null)
        }
        // Weekday + day/month, no year: "Fri 25/06", "Sa., 25.06."
        for (m in WD_DM_NUM.findAll(n)) {
            val g = m.groups
            val start = m.range.first
            val end = m.range.last + 1
            if (!boundaryOk(n, start, end)) continue
            val a = g[2]!!.value.toInt()
            val b = g[3]!!.value.toInt()
            val (day, month) = orderDayMonth(a, b) ?: continue
            val wdTok = g[1]!!.value
            out += Candidate(
                start, end, Part(day, month, null, weekdayOf(wdTok), wdTok), null,
                needsWeekday = true, weekdayAtStart = true,
            )
        }
    }

    private fun orderDayMonth(a: Int, b: Int): Pair<Int, Int>? = when {
        a in 1..31 && b in 1..12 && (a > 12 || options.dayFirst || b > 12) -> a to b
        a in 1..12 && b in 13..31 -> b to a
        a in 1..12 && b in 1..12 -> b to a // month-first preference
        else -> null
    }

    /** Keeps the longest candidate where several overlap. */
    private fun removeOverlaps(list: List<Candidate>): List<Candidate> {
        val sorted = list.sortedWith(compareBy<Candidate>({ it.start }, { -(it.end - it.start) }))
        val out = ArrayList<Candidate>()
        for (c in sorted) {
            val last = out.lastOrNull()
            if (last != null && c.start < last.end) {
                if (c.end - c.start > last.end - last.start) out[out.size - 1] = c
                continue
            }
            out += c
        }
        return out
    }

    /** "25 June – 2 July 2027", "June 30 - July 2", "25/06/2027 - 27/06/2027". */
    private fun mergeRanges(n: String, list: List<Candidate>): List<Candidate> {
        if (list.size < 2) return list
        val out = ArrayList<Candidate>()
        var i = 0
        while (i < list.size) {
            val a = list[i]
            val b = list.getOrNull(i + 1)
            if (b != null && a.to == null && b.to == null && !a.needsWeekday && !b.needsWeekday &&
                RANGE_GAP.matches(n.substring(a.end, b.start))
            ) {
                out += Candidate(a.start, b.end, a.from, b.from, weekdayAtStart = a.weekdayAtStart)
                i += 2
                continue
            }
            out += a
            i++
        }
        return out
    }

    // ---------------------------------------------------------------- resolution

    private fun resolve(c: Candidate, today: LocalDate): DetectedDate? {
        val horizon = today.plusYears(options.horizonYears)
        val from = c.from
        val to = c.to

        val first: LocalDate
        val explicit: Boolean
        val fromYear = from.year ?: to?.year?.let { y -> if (to.month < from.month) y - 1 else y }

        if (fromYear != null) {
            if (fromYear !in 1900..2200) return null
            first = dateOrNull(fromYear, from.month, from.day) ?: return null
            if (!weekdayOk(from, first)) return null
            explicit = true
        } else {
            first = resolveYearless(from, today, horizon, c.needsWeekday) ?: return null
            explicit = false
        }

        val last: LocalDate = if (to == null) first else {
            val y = to.year ?: if (to.month < from.month || (to.month == from.month && to.day < from.day)) first.year + 1 else first.year
            val l = dateOrNull(y, to.month, to.day) ?: return null
            if (!weekdayOk(to, l)) return null
            l
        }

        if (last.isBefore(first)) return null
        if (ChronoUnit.DAYS.between(first, last) + 1 > options.maxRangeDays) return null
        if (first.isBefore(today)) return null
        if (last.isAfter(horizon)) return null
        return DetectedDate(c.start, c.end, first, last, explicit)
    }

    private fun resolveYearless(p: Part, today: LocalDate, horizon: LocalDate, needsWeekday: Boolean): LocalDate? {
        if (p.weekday != null) {
            var y = today.year
            while (y <= horizon.year) {
                val d = dateOrNull(y, p.month, p.day)
                if (d != null && !d.isBefore(today) && !d.isAfter(horizon) && d.dayOfWeek == p.weekday) return d
                y++
            }
            // A full weekday name that never matches means the text is not what we think it is.
            if (!isShortWeekday(p.weekdayToken)) return null
        }
        if (needsWeekday || !options.allowYearless) return null

        var y = today.year
        while (y <= horizon.year) {
            val d = dateOrNull(y, p.month, p.day)
            if (d != null) {
                if (!d.isBefore(today)) return d.takeIf { !it.isAfter(horizon) }
                // Recently past this year: most likely talks about that past date.
                if (y == today.year && ChronoUnit.DAYS.between(d, today) <= options.recentPastDays) return null
            }
            y++
        }
        return null
    }

    private fun weekdayOk(p: Part, d: LocalDate): Boolean {
        val wd = p.weekday ?: return true
        if (wd == d.dayOfWeek) return true
        // Two-letter tokens ("do", "so", "ma") are often ordinary words: ignore them on mismatch.
        return isShortWeekday(p.weekdayToken)
    }

    private fun isShortWeekday(token: String?): Boolean = token != null && token.length <= 2

    private fun dateOrNull(y: Int, m: Int, d: Int): LocalDate? =
        try { LocalDate.of(y, m, d) } catch (_: DateTimeException) { null }

    // ---------------------------------------------------------------- boundaries

    private fun boundaryOk(n: String, start: Int, end: Int, allowIsoTime: Boolean = false): Boolean {
        if (start > 0) {
            val p = n[start - 1]
            if (p.isLetterOrDigit() || p in LEFT_FORBIDDEN) return false
            if (p in JOINERS && start >= 2 && n[start - 2].isDigit()) return false
        }
        if (end < n.length) {
            val q = n[end]
            if (allowIsoTime && q == 't' && end + 1 < n.length && n[end + 1].isDigit()) return true
            if (q.isLetterOrDigit() || q in RIGHT_FORBIDDEN) return false
            if (q in JOINERS && end + 1 < n.length && n[end + 1].isDigit()) {
                // "25 June 2027, 20:00" style commas are fine; a dot/slash/dash/colon continuing a number is not.
                if (q != ',') return false
            }
            // Currency written after the number: "25.06.2027 €" is weird, "25.06 €" is a price.
            var k = end
            while (k < n.length && n[k] == ' ') k++
            if (k < n.length && n[k] in CURRENCY && k - end <= 1) return false
        }
        return true
    }

    companion object {
        private const val MAX_TEXT = 6000

        private val CURRENCY = setOf('€', '$', '£', '¥', '₺', '₽', '%')
        private val LEFT_FORBIDDEN = setOf('€', '$', '£', '¥', '#', '+', '@', '_', '\\', '=', '&', '%')
        private val RIGHT_FORBIDDEN = setOf('%', '€', '$', '£', '_', '@', '\\', '=')
        private val JOINERS = setOf('.', ',', '/', ':', '-')

        internal val MONTHS: Map<String, Int> = buildMap {
            fun put(m: Int, vararg names: String) = names.forEach { put(it, m) }
            // English, Dutch, German, French, Spanish, Greek (accents removed, final sigma → σ).
            put(1, "january", "jan", "januari", "januar", "janner", "jaenner", "janvier", "janv", "enero", "ene",
                "ιανουαριοσ", "ιανουαριου", "ιαν")
            put(2, "february", "feb", "febr", "februari", "februar", "fevrier", "fevr", "fev", "febrero",
                "φεβρουαριοσ", "φεβρουαριου", "φεβ", "φεβρ")
            put(3, "march", "mar", "maart", "mrt", "marz", "maerz", "mrz", "mars", "marzo",
                "μαρτιοσ", "μαρτιου", "μαρ")
            put(4, "april", "apr", "avril", "avr", "abril", "abr", "απριλιοσ", "απριλιου", "απρ")
            put(5, "may", "mei", "mai", "mayo", "μαιοσ", "μαιου", "μαι")
            put(6, "june", "jun", "juni", "juin", "junio", "ιουνιοσ", "ιουνιου", "ιουν")
            put(7, "july", "jul", "juli", "juillet", "juil", "julio", "ιουλιοσ", "ιουλιου", "ιουλ")
            put(8, "august", "aug", "augustus", "aout", "agosto", "ago", "αυγουστοσ", "αυγουστου", "αυγ")
            put(9, "september", "sep", "sept", "septembre", "septiembre", "setiembre",
                "σεπτεμβριοσ", "σεπτεμβριου", "σεπ", "σεπτ")
            put(10, "october", "oct", "oktober", "okt", "octobre", "octubre", "οκτωβριοσ", "οκτωβριου", "οκτ")
            put(11, "november", "nov", "novembre", "noviembre", "νοεμβριοσ", "νοεμβριου", "νοε", "νοεμ")
            put(12, "december", "dec", "dezember", "dez", "decembre", "diciembre", "dic",
                "δεκεμβριοσ", "δεκεμβριου", "δεκ")
        }

        internal val WEEKDAYS: Map<String, DayOfWeek> = buildMap {
            fun put(d: DayOfWeek, vararg names: String) = names.forEach { put(it, d) }
            put(DayOfWeek.MONDAY, "monday", "mon", "maandag", "ma", "montag", "mo", "lundi", "lun", "lunes",
                "δευτερα", "δευ")
            put(DayOfWeek.TUESDAY, "tuesday", "tue", "tues", "dinsdag", "di", "dienstag", "mardi", "mar", "martes",
                "τριτη", "τρι")
            put(DayOfWeek.WEDNESDAY, "wednesday", "wed", "woensdag", "wo", "mittwoch", "mi", "mercredi", "mer",
                "miercoles", "mie", "τεταρτη", "τετ")
            put(DayOfWeek.THURSDAY, "thursday", "thu", "thur", "thurs", "donderdag", "do", "donnerstag", "jeudi",
                "jeu", "jueves", "jue", "πεμπτη", "πεμ")
            put(DayOfWeek.FRIDAY, "friday", "fri", "vrijdag", "vr", "freitag", "fr", "vendredi", "ven", "viernes",
                "vie", "παρασκευη", "παρ")
            put(DayOfWeek.SATURDAY, "saturday", "sat", "zaterdag", "za", "samstag", "sonnabend", "sa", "samedi",
                "sam", "sabado", "sab", "σαββατο", "σαβ")
            put(DayOfWeek.SUNDAY, "sunday", "sun", "zondag", "zo", "sonntag", "so", "dimanche", "dim", "domingo",
                "dom", "κυριακη", "κυρ")
        }

        private fun alternation(keys: Collection<String>) =
            keys.sortedByDescending { it.length }.joinToString("|")

        private val MONTH_ALT = alternation(MONTHS.keys)
        private val WD_ALT = alternation(WEEKDAYS.keys)

        private const val L = "(?<![\\p{L}\\p{N}])"
        private val WD = "(?:($WD_ALT)\\.?,?\\s*)?"
        private val WD_REQ = "($WD_ALT)\\.?,?\\s*"
        private const val ORD = "(?:\\.|er|st|nd|rd|th|ης|η|º|°)?"
        private const val DASH = "\\s*(?:[-–—‐‑−]|to|tot|t/m|bis|au|al|a|εωσ|ωσ)\\s*"
        private val MONTH = "($MONTH_ALT)(?![\\p{L}])\\.?"
        private const val YEAR_TAIL = "(?:,?\\s*(?:de\\s+|del\\s+)?(\\d{4})(?!\\d))?"

        private val DMY = Regex(
            "$L$WD(\\d{1,2})$ORD(?:$DASH(\\d{1,2})$ORD)?\\s*(?:de\\s+)?$MONTH$YEAR_TAIL"
        )
        private val MDY = Regex(
            "$L$WD$MONTH\\s*(\\d{1,2})(?!\\d)(?:st|nd|rd|th)?(?:$DASH(\\d{1,2})(?!\\d)(?:st|nd|rd|th)?)?$YEAR_TAIL"
        )
        private val ISO = Regex("$L$WD((?:19|20|21)\\d{2})[-/.](\\d{1,2})[-/.](\\d{1,2})(?!\\d)")
        private val DMY_NUM = Regex("$L$WD(\\d{1,2})([./-])(\\d{1,2})\\3(\\d{4}|\\d{2})(?!\\d)")
        private val WD_DM_NUM = Regex("$L$WD_REQ(\\d{1,2})[./](\\d{1,2})\\.?(?![\\d./])")
        private val RANGE_GAP = Regex("\\s*(?:[-–—‐‑−]|to|tot|t/m|bis|au|al|hasta|until|till|εωσ|ωσ)\\s*")

        private val charCache = HashMap<Char, Char>()

        /**
         * Lower-cases and strips diacritics character by character so that indices in the
         * normalised text map 1:1 to the original text.
         */
        fun normalize(s: CharSequence): String {
            val sb = StringBuilder(s.length)
            for (c in s) sb.append(normalizeChar(c))
            return sb.toString()
        }

        private fun normalizeChar(c: Char): Char {
            if (c.code < 128) return c.lowercaseChar()
            return when (c) {
                '\u00A0', '\u202F', '\u2007', '\u2009', '\u200A', '\u2002', '\u2003' -> ' '
                'ς' -> 'σ'
                'ß' -> 'ß'
                else -> synchronized(charCache) {
                    charCache.getOrPut(c) {
                        if (Character.isSurrogate(c)) c else {
                            val d = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
                            val base = d.firstOrNull() ?: c
                            val low = base.lowercaseChar()
                            if (low == 'ς') 'σ' else low
                        }
                    }
                }
            }
        }

        fun monthOf(token: String): Int? = MONTHS[token.trimEnd('.')]
        fun weekdayOf(token: String): DayOfWeek? = WEEKDAYS[token.trimEnd('.', ',')]
    }
}
