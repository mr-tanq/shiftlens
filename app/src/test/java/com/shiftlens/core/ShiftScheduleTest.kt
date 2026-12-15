package com.shiftlens.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ShiftScheduleTest {
    private val s = ShiftSchedule()
    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)

    @Test fun `expected results from the specification`() {
        val expected = listOf(
            d(2026, 12, 15) to "OFF 4",
            d(2026, 12, 16) to "07–15",
            d(2026, 12, 17) to "07–15",
            d(2026, 12, 18) to "15–23",
            d(2026, 12, 19) to "15–23",
            d(2026, 12, 20) to "23–07",
            d(2026, 12, 21) to "23–07",
            d(2026, 12, 22) to "OFF · END 07:00",
            d(2026, 12, 23) to "OFF",
            d(2026, 12, 26) to "07–15",
        )
        for ((date, text) in expected) {
            val info = s.shiftOn(date)
            val actual = if (text == "OFF") info.badgeLabel else info.description
            assertEquals("for $date", text, actual)
        }
        assertEquals(4, s.shiftOn(d(2026, 12, 15)).offOrdinal)
        assertEquals(ShiftType.OFF, s.shiftOn(d(2026, 12, 15)).type)
        assertEquals(10, s.shiftOn(d(2026, 12, 15)).cycleDay)
        assertTrue(s.shiftOn(d(2026, 12, 22)).endsNightShift)
        assertFalse(s.shiftOn(d(2026, 12, 23)).endsNightShift)
        assertEquals(2, s.shiftOn(d(2026, 12, 23)).offOrdinal)
    }

    @Test fun `cycle repeats every ten days forwards and backwards`() {
        val ref = d(2026, 12, 16)
        for (k in -300..300) {
            val date = ref.plusDays(k.toLong())
            assertEquals(s.shiftOn(date).type, s.shiftOn(date.plusDays(10)).type)
            assertEquals(Math.floorMod(k, 10) + 1, s.shiftOn(date).cycleDay)
        }
        // Far past and far future still work (no overflow, no millisecond drift).
        assertEquals(ShiftType.DAY, s.shiftOn(d(2026, 12, 16).plusDays(10L * 50_000)).type)
        assertEquals(ShiftType.DAY, s.shiftOn(d(2026, 12, 16).minusDays(10L * 50_000)).type)
    }

    @Test fun `leap years keep consecutive cycle days`() {
        val days = listOf(d(2028, 2, 28), d(2028, 2, 29), d(2028, 3, 1))
        val idx = days.map { s.cycleIndex(it) }
        assertEquals((idx[0] + 1) % 10, idx[1])
        assertEquals((idx[1] + 1) % 10, idx[2])
        // 2027 is not a leap year: 28 Feb → 1 Mar is one step.
        assertEquals((s.cycleIndex(d(2027, 2, 28)) + 1) % 10, s.cycleIndex(d(2027, 3, 1)))
        // 2028-02-29 is 440 days after the reference (365 + 31 + 31 + 13): 440 % 10 = 0 → day 1.
        assertEquals(440L, java.time.temporal.ChronoUnit.DAYS.between(d(2026, 12, 16), d(2028, 2, 29)))
        assertEquals(ShiftType.DAY, s.shiftOn(d(2028, 2, 29)).type)
        assertEquals(ShiftType.EVENING, s.shiftOn(d(2028, 3, 2)).type)
    }

    @Test fun `daylight saving changes do not shift the cycle`() {
        for (zone in listOf("Europe/Amsterdam", "Europe/Athens", "America/New_York")) {
            val z = ZoneId.of(zone)
            // Walk hour by hour across the spring and autumn transitions of 2027.
            for (start in listOf(ZonedDateTime.of(2027, 3, 26, 0, 30, 0, 0, z), ZonedDateTime.of(2027, 10, 29, 0, 30, 0, 0, z),
                ZonedDateTime.of(2027, 3, 12, 0, 30, 0, 0, z), ZonedDateTime.of(2027, 11, 5, 0, 30, 0, 0, z))) {
                var t: Instant = start.toInstant()
                repeat(24 * 5) {
                    val local = t.atZone(z)
                    val date = local.toLocalDate()
                    // Same calendar date → same shift, no matter how many hours that day had.
                    assertEquals(s.shiftOn(date), s.shiftOn(LocalDate.of(date.year, date.month, date.dayOfMonth)))
                    val expectedIndex = Math.floorMod(java.time.temporal.ChronoUnit.DAYS.between(d(2026, 12, 16), date), 10L).toInt()
                    assertEquals("$zone $local", expectedIndex, s.cycleIndex(date))
                    t = t.plusSeconds(3600)
                }
            }
        }
        // The 23-hour and 25-hour days are still exactly one cycle step each.
        assertEquals((s.cycleIndex(d(2027, 3, 27)) + 1) % 10, s.cycleIndex(d(2027, 3, 28)))
        assertEquals((s.cycleIndex(d(2027, 10, 30)) + 1) % 10, s.cycleIndex(d(2027, 10, 31)))
    }

    @Test fun `reference date and cycle day can be corrected`() {
        val fixed = s.withDayOn(d(2026, 12, 15), 1)
        assertEquals(ShiftType.DAY, fixed.shiftOn(d(2026, 12, 15)).type)
        assertEquals(ShiftType.EVENING, fixed.shiftOn(d(2026, 12, 17)).type)
        val shifted = ShiftSchedule(referenceDate = d(2026, 12, 16), referenceDay = 3)
        assertEquals(ShiftType.EVENING, shifted.shiftOn(d(2026, 12, 16)).type)
        assertEquals(ShiftType.NIGHT, shifted.shiftOn(d(2026, 12, 18)).type)
    }

    @Test fun `custom cycles work`() {
        val p = ShiftSchedule.patternFromString("DDNNOO")!!
        val c = ShiftSchedule(pattern = p, referenceDate = d(2027, 1, 1))
        assertEquals(ShiftType.NIGHT, c.shiftOn(d(2027, 1, 3)).type)
        assertTrue(c.shiftOn(d(2027, 1, 5)).endsNightShift)
        assertEquals(ShiftType.DAY, c.shiftOn(d(2027, 1, 7)).type)
        assertEquals("DDNNOO", ShiftSchedule.patternToString(p))
        assertEquals(null, ShiftSchedule.patternFromString("DDXX"))
        assertEquals(null, ShiftSchedule.patternFromString("DDL")) // leave is not a cycle type
    }

    @Test fun `overrides replace single days and keep the rest of the cycle`() {
        val o = s.copy(
            overrides = mapOf(
                d(2026, 12, 18) to ShiftOverride(ShiftType.LEAVE, "Vacation"),
                d(2026, 12, 24) to ShiftOverride(ShiftType.NIGHT),
            ),
        )
        val leave = o.shiftOn(d(2026, 12, 18))
        assertEquals(ShiftType.LEAVE, leave.type)
        assertTrue(leave.isOverride)
        assertEquals("Vacation", leave.note)
        assertEquals("LEAVE", leave.badgeLabel)
        assertEquals(ShiftType.EVENING, o.shiftOn(d(2026, 12, 19)).type)
        // An extra night shift on the 24th makes the 25th an "END 07:00" rest day.
        assertEquals(ShiftType.NIGHT, o.shiftOn(d(2026, 12, 24)).type)
        assertEquals("OFF · END 07:00", o.shiftOn(d(2026, 12, 25)).badgeLabel)
        // Swapping away the last night removes the END marker.
        val noNight = s.copy(overrides = mapOf(d(2026, 12, 21) to ShiftOverride(ShiftType.OFF)))
        assertEquals("OFF", noNight.shiftOn(d(2026, 12, 22)).badgeLabel)
        assertEquals(ShiftType.OFF, noNight.shiftOn(d(2026, 12, 21)).type)
    }

    @Test fun `overrides serialise and expire`() {
        val map = mapOf(
            d(2026, 12, 18) to ShiftOverride(ShiftType.LEAVE, "Trip: Berlin"),
            d(2027, 1, 2) to ShiftOverride(ShiftType.DAY),
        )
        val back = ShiftSchedule.overridesFromString(ShiftSchedule.overridesToString(map))
        assertEquals(map, back)
        assertEquals(emptyMap<LocalDate, ShiftOverride>(), ShiftSchedule.overridesFromString("garbage\n2027-13-01:D:"))
        val pruned = s.copy(overrides = map).pruned(d(2026, 12, 30))
        assertEquals(setOf(d(2027, 1, 2)), pruned.overrides.keys)
    }

    @Test fun `ranges list every day`() {
        val list = s.shiftsBetween(d(2026, 12, 19), d(2026, 12, 23))
        assertEquals(listOf("15–23", "23–07", "23–07", "OFF · END 07:00", "OFF"), list.map { it.badgeLabel })
    }
}
