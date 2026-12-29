package io.github.sevgjan.prayer

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan

enum class Prayer(val label: String) {
    Fajr("Fajr"), Sunrise("Sunrise"), Dhuhr("Dhuhr"), Asr("Asr"), Maghrib("Maghrib"), Isha("Isha"),
}

sealed interface IshaRule {
    data class Angle(val degrees: Double) : IshaRule
    data class MinutesAfterMaghrib(val minutes: Int, val inRamadan: Int = minutes) : IshaRule
}

enum class Method(
    val label: String,
    val fajrAngle: Double,
    val isha: IshaRule,
    val maghribAngle: Double? = null,
    /** Minutes added after calculation (temkin). */
    val offsets: Map<Prayer, Int> = emptyMap(),
) {
    MWL("Muslim World League", 18.0, IshaRule.Angle(17.0)),
    ISNA("ISNA, North America", 15.0, IshaRule.Angle(15.0)),
    EGYPT("Egyptian Authority", 19.5, IshaRule.Angle(17.5)),
    MAKKAH("Umm al-Qura, Makkah", 18.5, IshaRule.MinutesAfterMaghrib(90, inRamadan = 120)),
    KARACHI("Karachi", 18.0, IshaRule.Angle(18.0)),
    TEHRAN("Tehran", 17.7, IshaRule.Angle(14.0), maghribAngle = 4.5),
    TURKEY(
        "Diyanet, Turkey", 18.0, IshaRule.Angle(17.0),
        offsets = mapOf(Prayer.Sunrise to -7, Prayer.Dhuhr to 5, Prayer.Asr to 4, Prayer.Maghrib to 7),
    ),
    GULF("Gulf Region", 19.5, IshaRule.MinutesAfterMaghrib(90)),
    KUWAIT("Kuwait", 18.0, IshaRule.Angle(17.5)),
    QATAR("Qatar", 18.0, IshaRule.MinutesAfterMaghrib(90)),
    SINGAPORE("Singapore", 20.0, IshaRule.Angle(18.0)),
    FRANCE("UOIF, France", 12.0, IshaRule.Angle(12.0)),
    RUSSIA("Russia", 16.0, IshaRule.Angle(15.0)),

    /** Offsets bring it to within a few minutes (at most 8) of the Islamic Community of Kosovo's Takvim. */
    KOSOVO(
        "Kosovo", 19.0, IshaRule.Angle(17.0),
        offsets = mapOf(
            Prayer.Fajr to 21, Prayer.Sunrise to -8, Prayer.Dhuhr to 4,
            Prayer.Asr to 5, Prayer.Maghrib to 7, Prayer.Isha to 10,
        ),
    ),
}

enum class AsrMadhab(val label: String, val shadowFactor: Int) {
    STANDARD("Standard", 1),
    HANAFI("Hanafi", 2),
}

/** How Fajr and Isha are bounded when twilight lasts all night (far north or south). */
enum class HighLatitudeRule(val label: String) {
    ANGLE_BASED("Angle based"),
    MIDDLE_OF_NIGHT("Middle of the night"),
    ONE_SEVENTH("One seventh of the night"),
    NONE("None"),
}

data class CalculationSettings(
    val method: Method = Method.MWL,
    val asr: AsrMadhab = AsrMadhab.STANDARD,
    val highLatitude: HighLatitudeRule = HighLatitudeRule.ANGLE_BASED,
)

/**
 * Sun-position prayer times, after the formulas described by PrayTimes.org
 * (Hamid Zarrabi-Zadeh). Times are rounded to the nearest minute.
 */
object PrayerCalculator {
    private const val SUNRISE_ANGLE = 0.833

    fun times(
        date: LocalDate,
        latitude: Double,
        longitude: Double,
        zone: ZoneId,
        settings: CalculationSettings = CalculationSettings(),
    ): Map<Prayer, LocalDateTime?> {
        // A table holds Kosovo's times only: anywhere else, calculate, even if the method is still set to it.
        if (settings.method == Method.KOSOVO && Kosovo.covers(latitude, longitude)) {
            KosovoTable.times(date, zone)?.let { return it }
        }
        return calculate(date, latitude, longitude, zone, settings)
    }

    internal fun calculate(
        date: LocalDate,
        latitude: Double,
        longitude: Double,
        zone: ZoneId,
        settings: CalculationSettings,
    ): Map<Prayer, LocalDateTime?> {
        val jDate = julian(date) - longitude / (15 * 24)
        val sun = SunMath(jDate, latitude)
        val method = settings.method

        var fajr = sun.angleTime(method.fajrAngle, 5.0, beforeNoon = true)
        val sunrise = sun.angleTime(SUNRISE_ANGLE, 6.0, beforeNoon = true)
        val dhuhr = sun.midDay(12.0)
        val asr = sun.asrTime(settings.asr.shadowFactor, 13.0)
        val sunset = sun.angleTime(SUNRISE_ANGLE, 18.0, beforeNoon = false)
        val maghrib = method.maghribAngle?.let { sun.angleTime(it, 18.0, beforeNoon = false) } ?: sunset
        var isha = when (val rule = method.isha) {
            is IshaRule.Angle -> sun.angleTime(rule.degrees, 18.0, beforeNoon = false)
            is IshaRule.MinutesAfterMaghrib -> maghrib + (if (Hijri.isRamadan(date)) rule.inRamadan else rule.minutes) / 60.0
        }

        if (settings.highLatitude != HighLatitudeRule.NONE) {
            val night = fixHour(sunrise - sunset)
            fajr = bound(fajr, sunrise, method.fajrAngle, night, settings.highLatitude, beforeBase = true)
            (method.isha as? IshaRule.Angle)?.let {
                isha = bound(isha, sunset, it.degrees, night, settings.highLatitude, beforeBase = false)
            }
        }

        val offset = zone.rules.getOffset(date.atTime(12, 0)).totalSeconds / 3600.0
        val shift = offset - longitude / 15
        fun at(prayer: Prayer, hours: Double): LocalDateTime? =
            if (hours.isNaN()) null
            else date.atStartOfDay().plusSeconds(((hours + shift) * 60).roundToLong() * 60)
                .plusMinutes((method.offsets[prayer] ?: 0).toLong())

        return mapOf(
            Prayer.Fajr to at(Prayer.Fajr, fajr),
            Prayer.Sunrise to at(Prayer.Sunrise, sunrise),
            Prayer.Dhuhr to at(Prayer.Dhuhr, dhuhr),
            Prayer.Asr to at(Prayer.Asr, asr),
            Prayer.Maghrib to at(Prayer.Maghrib, maghrib),
            Prayer.Isha to at(Prayer.Isha, isha),
        )
    }

    private fun bound(
        time: Double,
        base: Double,
        angle: Double,
        night: Double,
        rule: HighLatitudeRule,
        beforeBase: Boolean,
    ): Double {
        val portion = night * when (rule) {
            HighLatitudeRule.ANGLE_BASED -> angle / 60
            HighLatitudeRule.MIDDLE_OF_NIGHT -> 0.5
            HighLatitudeRule.ONE_SEVENTH -> 1.0 / 7
            HighLatitudeRule.NONE -> return time
        }
        val diff = if (beforeBase) fixHour(base - time) else fixHour(time - base)
        return if (time.isNaN() || diff > portion) base + if (beforeBase) -portion else portion else time
    }

    private fun julian(date: LocalDate): Double {
        var year = date.year
        var month = date.monthValue
        if (month <= 2) {
            year -= 1
            month += 12
        }
        val a = floor(year / 100.0)
        val b = 2 - a + floor(a / 4)
        return floor(365.25 * (year + 4716)) + floor(30.6001 * (month + 1)) + date.dayOfMonth + b - 1524.5
    }

    private class SunMath(private val jDate: Double, private val latitude: Double) {
        private fun position(hours: Double): Pair<Double, Double> {
            val d = jDate + hours / 24 - 2451545.0
            val g = fixAngle(357.529 + 0.98560028 * d)
            val q = fixAngle(280.459 + 0.98564736 * d)
            val l = fixAngle(q + 1.915 * dsin(g) + 0.020 * dsin(2 * g))
            val e = 23.439 - 0.00000036 * d
            val ra = darctan2(dcos(e) * dsin(l), dcos(l)) / 15
            val equationOfTime = q / 15 - fixHour(ra)
            val declination = darcsin(dsin(e) * dsin(l))
            return declination to equationOfTime
        }

        fun midDay(hours: Double): Double = fixHour(12 - position(hours).second)

        fun angleTime(angle: Double, hours: Double, beforeNoon: Boolean): Double {
            val declination = position(hours).first
            val t = darccos(
                (-dsin(angle) - dsin(declination) * dsin(latitude)) / (dcos(declination) * dcos(latitude)),
            ) / 15
            return midDay(hours) + if (beforeNoon) -t else t
        }

        fun asrTime(factor: Int, hours: Double): Double {
            val declination = position(hours).first
            val angle = -darccot(factor + dtan(abs(latitude - declination)))
            return angleTime(angle, hours, beforeNoon = false)
        }
    }
}

object Hijri {
    private val MONTHS = listOf(
        "Muharram", "Safar", "Rabi al-Awwal", "Rabi al-Thani", "Jumada al-Ula", "Jumada al-Akhirah",
        "Rajab", "Shaban", "Ramadan", "Shawwal", "Dhu al-Qadah", "Dhu al-Hijjah",
    )

    /** Umm al-Qura calendar, as shipped with java.time. Local moon sighting can differ by a day. */
    fun format(date: LocalDate): String {
        val hijri = HijrahDate.from(date)
        val month = hijri.get(ChronoField.MONTH_OF_YEAR)
        return "${hijri.get(ChronoField.DAY_OF_MONTH)} ${MONTHS[month - 1]} ${hijri.get(ChronoField.YEAR)}"
    }

    fun isRamadan(date: LocalDate): Boolean = HijrahDate.from(date).get(ChronoField.MONTH_OF_YEAR) == 9
}

private fun dsin(d: Double) = sin(Math.toRadians(d))
private fun dcos(d: Double) = cos(Math.toRadians(d))
private fun dtan(d: Double) = tan(Math.toRadians(d))
private fun darcsin(x: Double) = Math.toDegrees(asin(x))
private fun darccos(x: Double) = Math.toDegrees(acos(x))
private fun darctan2(y: Double, x: Double) = Math.toDegrees(atan2(y, x))
private fun darccot(x: Double) = Math.toDegrees(atan(1 / x))
private fun fixAngle(a: Double) = ((a % 360) + 360) % 360
private fun fixHour(h: Double) = ((h % 24) + 24) % 24

data class Upcoming(val prayer: Prayer, val at: LocalDateTime)

object Schedule {
    fun today(place: Place, settings: CalculationSettings, now: LocalDateTime): Map<Prayer, LocalDateTime?> =
        PrayerCalculator.times(now.toLocalDate(), place.latitude, place.longitude, place.zone, settings)

    /** Next prayer after [now] (sunrise excluded), rolling over to tomorrow's Fajr. */
    fun next(place: Place, settings: CalculationSettings, now: LocalDateTime): Upcoming? {
        today(place, settings, now).entries
            .firstOrNull { (prayer, at) -> prayer != Prayer.Sunrise && at != null && at > now }
            ?.let { return Upcoming(it.key, it.value!!) }
        val tomorrow = PrayerCalculator.times(now.toLocalDate().plusDays(1), place.latitude, place.longitude, place.zone, settings)
        return tomorrow[Prayer.Fajr]?.let { Upcoming(Prayer.Fajr, it) }
    }

    /** Every prayer (not sunrise) after [now] in the next [days] days, in order. */
    fun upcoming(place: Place, settings: CalculationSettings, now: LocalDateTime, days: Long): List<Upcoming> =
        (0..days).flatMap { offset ->
            val date = now.toLocalDate().plusDays(offset)
            PrayerCalculator.times(date, place.latitude, place.longitude, place.zone, settings).entries
                .filter { (prayer, at) -> prayer != Prayer.Sunrise && at != null && at > now && at <= now.plusDays(days) }
                .map { Upcoming(it.key, it.value!!) }
        }

    fun countdown(now: LocalDateTime, at: LocalDateTime): String {
        val minutes = java.time.Duration.between(now, at).toMinutes().coerceAtLeast(0)
        return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
    }
}
