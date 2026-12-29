package io.github.sevgjan.prayer

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * A printed timetable for Kosovo, used instead of the calculation when there is one. The Islamic
 * Community of Kosovo's Takvim may not be republished without its permission, so none is bundled.
 */
internal object KosovoTable {
    @Suppress("UNUSED_PARAMETER")
    fun times(date: LocalDate, zone: ZoneId): Map<Prayer, LocalDateTime?>? = null
}
