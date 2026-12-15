package com.shiftlens.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The kinds of day that can appear in the schedule. */
enum class ShiftType(val code: Char, val label: String, val shortLabel: String) {
    DAY('D', "07–15", "07"),
    EVENING('E', "15–23", "15"),
    NIGHT('N', "23–07", "23"),
    OFF('O', "OFF", "OFF"),
    LEAVE('L', "LEAVE", "LV");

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
    /** For rest days coming from the cycle: which rest day in a row this is (1-based). */
    val offOrdinal: Int?,
    /** True on a rest/leave day whose previous day was a night shift (you finish at 07:00). */
    val endsNightShift: Boolean,
    val isOverride: Boolean,
    val note: String = "",
) {
    /** Text shown on the overlay badge. */
    val badgeLabel: String
        get() = if (endsNightShift) "${type.label} · END 07:00" else type.label

    /** Compact text used when several days share one badge. */
    val compactLabel: String
        get() = type.shortLabel

    /** Longer description for the app UI. */
    val description: String
        get() = buildString {
            append(badgeLabel)
            if (type == ShiftType.OFF && offOrdinal != null && !isOverride && !endsNightShift) append(" $offOrdinal")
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
        val ordinal = if (override == null && type == ShiftType.OFF) offOrdinalAt(index) else null
        return ShiftInfo(
            date = date,
            type = type,
            cycleDay = index + 1,
            offOrdinal = ordinal,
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

    private fun offOrdinalAt(index: Int): Int {
        if (pattern.all { it == ShiftType.OFF }) return index + 1
        var n = 0
        var i = index
        while (pattern[i] == ShiftType.OFF) {
            n++
            i = Math.floorMod(i - 1, cycleLength)
        }
        return n
    }

    /** Re-anchors the cycle so that [date] is cycle day [day] while keeping everything else. */
    fun withDayOn(date: LocalDate, day: Int): ShiftSchedule = copy(referenceDate = date, referenceDay = day)

    /** Drops overrides that are entirely in the past (exceptions are temporary). */
    fun pruned(today: LocalDate): ShiftSchedule =
        copy(overrides = overrides.filterKeys { !it.isBefore(today.minusDays(1)) })

    companion object {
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
