package com.shiftlens.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DateDetectorTest {
    private val today = LocalDate.of(2026, 12, 15)
    private val det = DateDetector()

    private fun one(text: String, detector: DateDetector = det, now: LocalDate = today): DetectedDate {
        val r = detector.detect(text, now)
        assertEquals("expected exactly one date in \"$text\" but got $r", 1, r.size)
        return r[0]
    }

    private fun none(text: String, detector: DateDetector = det, now: LocalDate = today) {
        val r = detector.detect(text, now)
        assertTrue("expected no date in \"$text\" but got $r", r.isEmpty())
    }

    private fun date(text: String, y: Int, m: Int, d: Int) {
        val r = one(text)
        assertEquals(text, LocalDate.of(y, m, d), r.first)
        assertEquals(text, r.first, r.last)
    }

    @Test fun `numeric formats`() {
        date("25/06/2027", 2027, 6, 25)
        date("25-06-2027", 2027, 6, 25)
        date("25.06.2027", 2027, 6, 25)
        date("2027-06-25", 2027, 6, 25)
        date("2027/06/25", 2027, 6, 25)
        date("Starts 2027-06-25T20:00:00", 2027, 6, 25)
        date("5/6/2027", 2027, 6, 5)
        date("25/06/27", 2027, 6, 25)
        // Unambiguous US order is understood too.
        date("06/25/2027", 2027, 6, 25)
    }

    @Test fun `month first preference`() {
        val us = DateDetector(DateDetector.Options(dayFirst = false))
        assertEquals(LocalDate.of(2027, 5, 6), one("05/06/2027", us).first)
        assertEquals(LocalDate.of(2027, 6, 5), one("05/06/2027").first)
    }

    @Test fun `english textual formats`() {
        date("25 June 2027", 2027, 6, 25)
        date("June 25, 2027", 2027, 6, 25)
        date("June 25th 2027", 2027, 6, 25)
        date("Jun 25, 2027 • 8:00 PM", 2027, 6, 25)
        date("Friday, June 25, 2027", 2027, 6, 25)
        date("1st January 2027", 2027, 1, 1)
        date("SAT 05 JUN 2027", 2027, 6, 5)
    }

    @Test fun `multilingual dates`() {
        date("25 juni 2027", 2027, 6, 25)                  // Dutch
        date("vrijdag 25 juni 2027", 2027, 6, 25)
        date("za 5 jun 2027", 2027, 6, 5)
        date("12 mrt 2027", 2027, 3, 12)
        date("25 Ιουνίου 2027", 2027, 6, 25)               // Greek, genitive
        date("Παρασκευή 25 Ιουνίου 2027", 2027, 6, 25)
        date("5 ΙΟΥΝΙΟΥ 2027", 2027, 6, 5)                // upper case with no accents
        date("3 Μαΐου 2027", 2027, 5, 3)
        date("Ιούνιος 25, 2027", 2027, 6, 25)
        date("25 de junio de 2027", 2027, 6, 25)           // Spanish
        date("viernes, 25 de junio de 2027", 2027, 6, 25)
        date("1 de mayo de 2027", 2027, 5, 1)
        date("25. Juni 2027", 2027, 6, 25)                 // German
        date("Freitag, 25. Juni 2027", 2027, 6, 25)
        date("3. März 2027", 2027, 3, 3)
        date("25 juin 2027", 2027, 6, 25)                  // French
        date("vendredi 25 juin 2027", 2027, 6, 25)
        date("1er août 2027", 2027, 8, 1)
        date("12 févr. 2027", 2027, 2, 12)
        date("14 décembre 2027", 2027, 12, 14)
    }

    @Test fun `weekday without year picks the matching year`() {
        date("Fri 25 Jun", 2027, 6, 25)
        date("Sat, Jun 5", 2027, 6, 5)
        date("Fri 25 Dec", 2026, 12, 25)
        date("Fr., 25.06.", 2027, 6, 25)
        date("vr 25/06", 2027, 6, 25)
        // Full weekday that matches no upcoming year → doubtful → ignored.
        none("Monday 25 June")
        none("Thursday 25/06")
    }

    @Test fun `dates without year use the next future occurrence`() {
        date("25 June", 2027, 6, 25)
        date("Concert on 20 December", 2026, 12, 20)
        date("15 December", 2026, 12, 15)       // today counts
        date("March 3", 2027, 3, 3)
        // Something from the last weeks is most likely about the past, not next year.
        none("Posted 30 November")
        none("Nov 28")
        // Numeric day/month needs a weekday to be trusted.
        none("25/06")
        none("Score 3/4")
        val strict = DateDetector(DateDetector.Options(allowYearless = false))
        none("25 June", strict)
        assertEquals(LocalDate.of(2027, 6, 25), one("Fri 25 Jun", strict).first) // weekday still proves it
    }

    @Test fun `date ranges`() {
        val a = one("25–27 June 2027")
        assertEquals(LocalDate.of(2027, 6, 25), a.first)
        assertEquals(LocalDate.of(2027, 6, 27), a.last)
        assertEquals(3, a.dayCount)
        assertEquals(LocalDate.of(2027, 6, 27), one("25-27 juni 2027").last)
        assertEquals(LocalDate.of(2027, 6, 27), one("June 25–27, 2027").last)
        assertEquals(LocalDate.of(2027, 6, 27), one("25 al 27 de junio de 2027").last)
        assertEquals(LocalDate.of(2027, 6, 27), one("25.–27. Juni 2027").last)
        val cross = one("30 June – 2 July 2027")
        assertEquals(LocalDate.of(2027, 6, 30), cross.first)
        assertEquals(LocalDate.of(2027, 7, 2), cross.last)
        val crossUs = one("June 30 - July 2, 2027")
        assertEquals(LocalDate.of(2027, 7, 2), crossUs.last)
        val numeric = one("25/06/2027 - 27/06/2027")
        assertEquals(LocalDate.of(2027, 6, 25), numeric.first)
        assertEquals(LocalDate.of(2027, 6, 27), numeric.last)
        val newYear = one("30 Dec 2026 – 2 Jan 2027")
        assertEquals(LocalDate.of(2027, 1, 2), newYear.last)
        val yearless = one("25–27 June")
        assertEquals(LocalDate.of(2027, 6, 25), yearless.first)
        // Too long to be one event, or backwards.
        none("1 June – 31 August 2027")
        none("27–25 June 2027")
    }

    @Test fun `range text indices cover the whole range`() {
        val text = "Into the Grave Festival 25–27 June 2027 Leeuwarden"
        val r = one(text)
        assertEquals("25–27 June 2027", text.substring(r.start, r.end))
    }

    @Test fun `leap years`() {
        date("29 February 2028", 2028, 2, 29)
        date("29/02/2028", 2028, 2, 29)
        none("29 February 2027")
        none("29/02/2027")
        none("31 June 2027")
        none("31/04/2027")
        // Year-less 29 Feb resolves to the next leap year within the horizon.
        date("29 February", 2028, 2, 29)
    }

    @Test fun `past and far future dates are ignored`() {
        none("25 June 2026")
        none("14/12/2026")
        none("2019-05-01")
        date("15/12/2028", 2028, 12, 15)   // exactly two years ahead
        none("16/12/2028")                  // one day beyond the limit
        none("1 January 2030")
        none("12 March 2099")
    }

    @Test fun `false positives are rejected`() {
        none("Price: €25.06")
        none("Price 25.06 €")
        none("$12/25")
        none("Call +30 210 25 06 2027")
        none("Version 2.25.6")
        none("v1.12.2027")
        none("Doors 15:00 – 23:00")
        none("Open 07.00-15.00")
        none("Order #25062027")
        none("ID 2027062512")
        none("1080/1920")
        none("Score 2-1")
        none("12.5%")
        none("Room 12/27")
        none("Chapter 3 marathon")
        none("Up 25% in June")
        none("1.234,56 EUR")
        none("ISBN 978-3-16-148410-0")
        none("Build 2027.06.25.1")
    }

    @Test fun `multiple dates in one text`() {
        val r = det.detect("Final: 5 June 2027. Semi-final: 28 May 2027. Old: 2 May 2025.", today)
        assertEquals(listOf(LocalDate.of(2027, 6, 5), LocalDate.of(2027, 5, 28)), r.map { it.first })
    }

    @Test fun `long texts and texts without digits are cheap`() {
        none("No dates here at all, just words about June and Friday.")
        val long = "lorem ipsum ".repeat(400) + " 25 June 2027"
        assertEquals(1, det.detect(long, today).size)
    }

    @Test fun `normalisation keeps indices aligned`() {
        val s = "Παρασκευή 25 Ιουνίου"
        assertEquals(s.length, DateDetector.normalize(s).length)
        assertEquals("παρασκευη 25 ιουνιου", DateDetector.normalize(s))
    }
}
