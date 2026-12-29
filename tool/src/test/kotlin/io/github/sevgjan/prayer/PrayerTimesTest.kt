package io.github.sevgjan.prayer

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Expected values from api.aladhan.com for 26 Oct 2026 with the same method parameters,
 * except Oslo Asr, where AlAdhan differs by 4 min and the PrayTimes.js reference gives 14:03.
 */
class PrayerTimesTest {
    private val date = LocalDate.of(2026, 10, 26)

    private fun assertTimes(
        expected: List<String>,
        lat: Double,
        lon: Double,
        zone: String,
        settings: CalculationSettings,
    ) {
        val actual = PrayerCalculator.times(date, lat, lon, ZoneId.of(zone), settings)
        Prayer.entries.zip(expected).forEach { (prayer, time) ->
            val got = actual.getValue(prayer)!!.toLocalTime()
            val diff = Duration.between(LocalTime.parse(time), got).toMinutes()
            assertTrue(kotlin.math.abs(diff) <= 1, "$prayer in $zone: expected $time, got $got")
        }
    }

    @Test
    fun tiranaMwl() = assertTimes(
        listOf("04:32", "06:05", "11:25", "14:20", "16:44", "18:11"),
        41.3275, 19.8187, "Europe/Tirane", CalculationSettings(Method.MWL),
    )

    @Test
    fun newYorkIsnaHanafi() = assertTimes(
        listOf("06:03", "07:19", "12:40", "16:19", "18:00", "19:16"),
        40.7128, -74.006, "America/New_York", CalculationSettings(Method.ISNA, AsrMadhab.HANAFI),
    )

    @Test
    fun makkahUmmAlQura() = assertTimes(
        listOf("05:04", "06:21", "12:05", "15:23", "17:48", "19:18"),
        21.4225, 39.8262, "Asia/Riyadh", CalculationSettings(Method.MAKKAH),
    )

    /** Diyanet's margins, as AlAdhan applies them: sunrise earlier, Dhuhr, Asr and Maghrib later. */
    @Test
    fun istanbulDiyanet() {
        val times = PrayerCalculator.times(
            LocalDate.of(2026, 12, 29), 41.0138, 28.9497, ZoneId.of("Europe/Istanbul"), CalculationSettings(Method.TURKEY),
        )
        listOf("06:49", "08:22", "13:11", "15:30", "17:51", "19:17").zip(Prayer.entries).forEach { (time, prayer) ->
            val diff = Duration.between(LocalTime.parse(time), times.getValue(prayer)!!.toLocalTime()).toMinutes()
            assertTrue(kotlin.math.abs(diff) <= 1, "$prayer: expected $time, got ${times[prayer]}")
        }
    }

    @Test
    fun ummAlQuraIshaIsLaterInRamadan() {
        fun gap(day: LocalDate): Long {
            val t = PrayerCalculator.times(day, 21.4225, 39.8262, ZoneId.of("Asia/Riyadh"), CalculationSettings(Method.MAKKAH))
            return Duration.between(t.getValue(Prayer.Maghrib), t.getValue(Prayer.Isha)).toMinutes()
        }
        assertEquals(90, gap(LocalDate.of(2027, 2, 7)))
        assertEquals(120, gap(LocalDate.of(2027, 2, 8))) // 1 Ramadan 1448
        assertEquals(120, gap(LocalDate.of(2027, 3, 8)))
        assertEquals(90, gap(LocalDate.of(2027, 3, 9)))
    }

    @Test
    fun osloHighLatitude() = assertTimes(
        listOf("05:03", "07:23", "12:01", "14:03", "16:37", "18:50"),
        59.9139, 10.7522, "Europe/Oslo", CalculationSettings(Method.MWL),
    )

    /** Someone who picked the Kosovo method and travels must not get Kosovo's times. */
    @Test
    fun kosovoTakvimIsNotUsedAbroad() {
        val zone = ZoneId.of("Europe/Istanbul")
        val day = LocalDate.of(2026, 12, 29)
        val kosovo = PrayerCalculator.times(day, 41.0138, 28.9497, zone, CalculationSettings(Method.KOSOVO))
        val mwl = PrayerCalculator.times(day, 41.0138, 28.9497, zone, CalculationSettings(Method.MWL))
        Prayer.entries.forEach {
            val apart = Duration.between(mwl.getValue(it), kosovo.getValue(it)).abs().toMinutes()
            assertTrue(apart <= 20, "$it: ${kosovo[it]} against ${mwl[it]}")
        }
    }

    @Test
    fun kosovoIsTheDefaultOnlyInsideKosovo() {
        val inside = mapOf(
            "Pristina" to (42.6727 to 21.1669), "Prizren" to (42.2139 to 20.7397), "Peja" to (42.6593 to 20.2887),
            "Mitrovica" to (42.8914 to 20.866), "Gjilan" to (42.4635 to 21.4694), "Ferizaj" to (42.3702 to 21.1553),
        )
        val outside = mapOf(
            "Tirana" to (41.3275 to 19.8187), "Skopje" to (41.9981 to 21.4254), "Nis" to (43.3209 to 21.8958),
            "Novi Pazar" to (43.1367 to 20.5122), "Kukes" to (42.0769 to 20.4219), "Podgorica" to (42.4304 to 19.2594),
        )
        inside.forEach { (city, p) -> assertEquals(Method.KOSOVO, defaultMethod(Place(city, p.first, p.second)), city) }
        outside.forEach { (city, p) -> assertEquals(Method.MWL, defaultMethod(Place(city, p.first, p.second)), city) }
        assertEquals(Method.MWL, defaultMethod(null))
    }

    @Test
    fun midsummerFarNorthStillHasFajrAndIsha() {
        val times = PrayerCalculator.times(LocalDate.of(2026, 6, 21), 64.1466, -21.9426, ZoneId.of("Atlantic/Reykjavik"))
        assertTrue(times[Prayer.Fajr] != null && times[Prayer.Isha] != null)
        assertTrue(times.getValue(Prayer.Fajr)!! < times.getValue(Prayer.Sunrise)!!)
    }

    @Test
    fun hijriDate() {
        assertEquals("1 Ramadan 1447", Hijri.format(LocalDate.of(2026, 2, 18)))
    }
}

class ScheduleTest {
    private val tirana = Place("Tirana", 41.3275, 19.8187, "Europe/Tirane")
    private val settings = CalculationSettings()

    @Test
    fun nextPrayerSkipsSunrise() {
        val next = Schedule.next(tirana, settings, java.time.LocalDateTime.of(2026, 10, 26, 5, 0))!!
        assertEquals(Prayer.Dhuhr, next.prayer)
    }

    @Test
    fun afterIshaRollsToTomorrowsFajr() {
        val next = Schedule.next(tirana, settings, java.time.LocalDateTime.of(2026, 10, 26, 22, 0))!!
        assertEquals(Prayer.Fajr, next.prayer)
        assertEquals(27, next.at.dayOfMonth)
    }

    @Test
    fun relativeDayLabels() {
        val today = java.time.LocalDate.of(2026, 11, 5)
        assertEquals("Today", relativeDay(today, today))
        assertEquals("Tomorrow", relativeDay(today, today.plusDays(1)))
        assertEquals("Yesterday", relativeDay(today, today.minusDays(1)))
        assertEquals("In 3 days", relativeDay(today, today.plusDays(3)))
        assertEquals("2 days ago", relativeDay(today, today.minusDays(2)))
    }

    @Test
    fun openingTheToolClearsOnlyPastAlerts() {
        val now = java.time.LocalDate.of(2026, 10, 26).atTime(12, 0) // Dhuhr is at 11:22 CET
        val past = AlertId.past(tirana, settings, now)
        assertTrue("2026-10-26/Fajr" in past)
        assertTrue("2026-10-26/Dhuhr" in past)
        assertTrue("2026-10-26/Asr" !in past)
        assertTrue("2026-10-25/Isha" in past)
        val planned = Schedule.upcoming(tirana, settings, now, days = 7).map(AlertId::of)
        assertEquals(planned.size, planned.toSet().size)
        assertTrue(planned.none { it in past })
    }

    @Test
    fun weekAheadHasFivePrayersADay() {
        val now = java.time.LocalDateTime.of(2026, 10, 26, 12, 0) // after Dhuhr
        val week = Schedule.upcoming(tirana, settings, now, days = 7)
        assertEquals(35, week.size) // Asr, Maghrib, Isha today + 6 full days + Fajr, Dhuhr on day 7
        assertTrue(week.none { it.prayer == Prayer.Sunrise })
        assertTrue(week.zipWithNext().all { (a, b) -> a.at < b.at })
        assertEquals(Prayer.Asr, week.first().prayer)
        assertTrue(week.last().at <= now.plusDays(7))
    }

    @Test
    fun countdownText() {
        val now = java.time.LocalDateTime.of(2026, 10, 26, 10, 0)
        assertEquals("1h 25m", Schedule.countdown(now, now.plusMinutes(85)))
        assertEquals("7m", Schedule.countdown(now, now.plusMinutes(7)))
    }
}
