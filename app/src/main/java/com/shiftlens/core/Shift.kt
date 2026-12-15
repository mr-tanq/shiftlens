package com.shiftlens.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The kinds of day that can appear in the schedule. */
enum class ShiftType(val code: Char, val label: String, val shortLabel: String, val displayName: String, val symbol: String) {
    DAY('D', "07–15", "07", "Morning", "☀"),
    EVENING('E', "15–23", "15", "Afternoon", "◒"),
    NIGHT('N', "23–07", "23", "Night", "☾"),
    OFF('O', "FREE", "F", "Free", ""),
    LEAVE('L', "LEAVE", "LV", "Leave", "");

    val isWork: Boolean get() = this == DAY || this == EVENING || this == NIGHT

    companion object {
        fun fromCode(c: Char): ShiftType? = entries.firstOrNull { it.code == c.uppercaseChar() }
        /** Types that can be part of the repeating cycle. */
        val cycleTypes = listOf(DAY, EVENING, NIGHT, OFF)
    }
}

/** A manual, temporary change for one date (leave, swapped shift, extra day off...). */
data class ShiftOverride(val type: ShiftType, val note: String = "")

/** The resolved shift for one calendar date. */
data class ShiftInfo(
    val date: LocalDate,
    val type: ShiftType,
    /** 1-based day of the cycle, regardless of overrides. */
    val cycleDay: Int,
    /** Position in the current run of the same kind of day: 1st/2nd morning, free day 1–4... (1-based). */
    val ordinal: Int,
    /** True on a rest/leave day whose previous day was a night shift (you finish at 07:00). */
    val endsNightShift: Boolean,
    val isOverride: Boolean,
    val note: String = "",
) {
    /** "1st", "2nd", "3rd"... */
    val ordinalText: String get() = ordinalOf(ordinal)

    /**
     * Badge text drawn after the shift icon: "1st", "2nd", "FREE 2". No times: the icon and colour say
     * which shift it is. The free day right after the nights gets a moon icon (the night ends that morning).
     */
    val badgeLabel: String
        get() = when (type) {
            ShiftType.DAY, ShiftType.EVENING, ShiftType.NIGHT -> ordinalText
            ShiftType.OFF -> "FREE $ordinal"
            ShiftType.LEAVE -> "LEAVE"
        }

    /** Compact text after the icon when several days share one badge: "1", "2", "F3". */
    val compactLabel: String
        get() = when (type) {
            ShiftType.DAY, ShiftType.EVENING, ShiftType.NIGHT -> "$ordinal"
            ShiftType.OFF -> "F$ordinal"
            ShiftType.LEAVE -> "LV"
        }

    /** Plain-text description with a unicode symbol, for places that cannot draw icons (tile, lists). */
    val description: String
        get() = when (type) {
            ShiftType.DAY, ShiftType.EVENING, ShiftType.NIGHT -> "${type.symbol} $ordinalText ${type.displayName.lowercase()}"
            ShiftType.OFF -> "Free day $ordinal" + if (endsNightShift) " · after nights" else ""
            ShiftType.LEAVE -> "Leave" + if (endsNightShift) " · after nights" else ""
        }

    /** Whether the badge starts with an icon (work shifts, and the free day right after nights). */
    val hasIcon: Boolean get() = type.isWork || endsNightShift

    companion object {
        fun ordinalOf(n: Int): String = n.toString() + when {
            n % 100 in 11..13 -> "th"
            n % 10 == 1 -> "st"
            n % 10 == 2 -> "nd"
            n % 10 == 3 -> "rd"
            else -> "th"
        }
    }
}

/**
 * A repeating shift cycle anchored to a reference date.
 *
 * All arithmetic uses [LocalDate] calendar days (epoch-day differences), never milliseconds,
 * so daylight-saving changes, leap years and time zones cannot shift the result.
 */
data class ShiftSchedule(
    val pattern: List<ShiftType> = DEFAULT_PATTERN,
    val referenceDate: LocalDate = DEFAULT_REFERENCE_DATE,
    /** 1-based cycle day that [referenceDate] falls on. */
    val referenceDay: Int = 1,
    val overrides: Map<LocalDate, ShiftOverride> = emptyMap(),
) {
    init {
        require(pattern.isNotEmpty()) { "Cycle must contain at least one day" }
        require(referenceDay in 1..pattern.size) { "Reference day out of range" }
    }

    val cycleLength: Int get() = pattern.size

    /** 0-based index into [pattern] for [date]. */
    fun cycleIndex(date: LocalDate): Int {
        val days = ChronoUnit.DAYS.between(referenceDate, date)
        return Math.floorMod(days + (referenceDay - 1), cycleLength.toLong()).toInt()
    }

    private fun cycleType(date: LocalDate): ShiftType = pattern[cycleIndex(date)]

    /** Effective type including overrides. */
    fun typeOn(date: LocalDate): ShiftType = overrides[date]?.type ?: cycleType(date)

    fun shiftOn(date: LocalDate): ShiftInfo {
        val index = cycleIndex(date)
        val override = overrides[date]
        val type = override?.type ?: pattern[index]
        val prev = typeOn(date.minusDays(1))
        val endsNight = (type == ShiftType.OFF || type == ShiftType.LEAVE) && prev == ShiftType.NIGHT
        var ordinal = 1
        var back = date.minusDays(1)
        while (ordinal < MAX_RUN && typeOn(back) == type) { ordinal++; back = back.minusDays(1) }
        return ShiftInfo(
            date = date,
            type = type,
            cycleDay = index + 1,
            ordinal = ordinal,
            endsNightShift = endsNight,
            isOverride = override != null,
            note = override?.note ?: "",
        )
    }

    fun shiftsBetween(first: LocalDate, last: LocalDate): List<ShiftInfo> {
        val out = ArrayList<ShiftInfo>()
        var d = first
        while (!d.isAfter(last)) {
            out += shiftOn(d)
            d = d.plusDays(1)
        }
        return out
    }

    /** Re-anchors the cycle so that [date] is cycle day [day] while keeping everything else. */
    fun withDayOn(date: LocalDate, day: Int): ShiftSchedule = copy(referenceDate = date, referenceDay = day)

    /** Drops overrides that are entirely in the past (exceptions are temporary). */
    fun pruned(today: LocalDate): ShiftSchedule =
        copy(overrides = overrides.filterKeys { !it.isBefore(today.minusDays(1)) })

    companion object {
        private const val MAX_RUN = 400

        val DEFAULT_PATTERN: List<ShiftType> = listOf(
            ShiftType.DAY, ShiftType.DAY,
            ShiftType.EVENING, ShiftType.EVENING,
            ShiftType.NIGHT, ShiftType.NIGHT,
            ShiftType.OFF, ShiftType.OFF, ShiftType.OFF, ShiftType.OFF,
        )
        val DEFAULT_REFERENCE_DATE: LocalDate = LocalDate.of(2026, 12, 16)

        fun patternToString(p: List<ShiftType>): String = p.joinToString("") { it.code.toString() }

        fun patternFromString(s: String?): List<ShiftType>? {
            if (s.isNullOrBlank()) return null
            val list = s.mapNotNull { ShiftType.fromCode(it) }.filter { it in ShiftType.cycleTypes }
            return list.takeIf { it.size == s.length && it.isNotEmpty() }
        }

        /** Serialises overrides as `yyyy-mm-dd:T:note` entries separated by newlines. */
        fun overridesToString(map: Map<LocalDate, ShiftOverride>): String =
            map.entries.sortedBy { it.key }.joinToString("\n") { (d, o) ->
                "$d:${o.type.code}:${o.note.replace('\n', ' ')}"
            }

        fun overridesFromString(s: String?): Map<LocalDate, ShiftOverride> {
            if (s.isNullOrBlank()) return emptyMap()
            val out = LinkedHashMap<LocalDate, ShiftOverride>()
            for (line in s.lines()) {
                val parts = line.split(':', limit = 3)
                if (parts.size < 2) continue
                val date = runCatching { LocalDate.parse(parts[0]) }.getOrNull() ?: continue
                val type = parts[1].firstOrNull()?.let { ShiftType.fromCode(it) } ?: continue
                out[date] = ShiftOverride(type, parts.getOrElse(2) { "" })
            }
            return out
        }
    }
}
