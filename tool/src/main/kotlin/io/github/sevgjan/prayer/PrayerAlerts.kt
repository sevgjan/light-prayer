package io.github.sevgjan.prayer

import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightAlert
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.sdk.LightWork
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.ui.LightModalManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration

/** How far ahead alerts are scheduled. Every alert opens the tool, which tops the week up again. */
private const val PLAN_DAYS = 7L

/** An alert nobody closed is dropped after this long; by then it is old news. */
private val ALERT_LIFE: Duration = Duration.ofMinutes(30)

/** Sound and vibration are only for an alert that has just arrived, not one found later. */
private val NEW_FOR: Duration = Duration.ofMinutes(1)

private val RING_TIME = 10.seconds

/**
 * One alert per prayer and day, whatever its time, so a changed method or place moves the alert
 * instead of adding another.
 */
internal object AlertId {
    fun of(date: LocalDate, prayer: Prayer): String = "$date/${prayer.name}"

    fun of(upcoming: Upcoming): String = of(upcoming.at.toLocalDate(), upcoming.prayer)

    /** Alerts that may have been delivered and left uncleared: the last two days', up to [now]. */
    fun past(place: Place, settings: CalculationSettings, now: LocalDateTime): Set<String> {
        val today = now.toLocalDate()
        val begun = Schedule.today(place, settings, now).filterValues { it != null && it <= now }.keys
        return buildSet {
            for (day in 1L..2L) Prayer.entries.forEach { add(of(today.minusDays(day), it)) }
            begun.forEach { add(of(today, it)) }
        }
    }
}

/** The alert on screen. */
class ActiveAlert(private val alert: LightAlert) {
    private val arrived: Instant = Instant.now()

    val id: String get() = alert.id
    val title: String get() = alert.title
    /** The time, then the sentence, as [PrayerAlerts.sync] wrote them. */
    val time: String get() = alert.text.substringBefore('\n', "")
    val text: String get() = alert.text.substringAfter('\n')

    fun isNew(): Boolean = age() < NEW_FOR
    fun isOld(): Boolean = age() >= ALERT_LIFE
    fun dismiss() = alert.dismiss()

    private fun age() = Duration.between(arrived, Instant.now())
}

/**
 * Full-screen alerts at prayer times, through the SDK's scheduled alerts: LightOS wakes the phone,
 * opens the tool over the lock screen, and [AlertModal] covers whichever screen is open. LightOS marks
 * the tool with an asterisk, and reopens it whenever the screen turns off, until the alert is dismissed.
 */
object PrayerAlerts {
    private val syncing = Mutex()
    private val _active = MutableStateFlow<ActiveAlert?>(null)

    /** The alert waiting for the user, if any. */
    val active: StateFlow<ActiveAlert?> = _active.asStateFlow()

    /** An alert arrived. Runs on the main thread, possibly before the tool's screen exists. */
    internal fun receive(alert: LightAlert) {
        _active.value?.dismiss() // only the latest prayer matters
        val now = ActiveAlert(alert)
        _active.value = now
        LightModalManager.show(AlertModal(now) { close(now) }, ALERT_LIFE.toKotlinDuration())
    }

    private fun close(alert: ActiveAlert) {
        alert.dismiss()
        _active.compareAndSet(alert, null)
    }

    /**
     * Schedules the coming week and clears alerts that were missed. Call whenever the tool is shown
     * and after any change to the alert setting, place or method.
     */
    suspend fun sync(context: SealedLightContext) {
        _active.value?.takeIf { it.isOld() }?.let { old ->
            close(old)
            LightModalManager.dismiss()
        }
        withContext(Dispatchers.IO) { syncing.withLock { plan(context) } }
    }

    private suspend fun plan(context: SealedLightContext) {
        val notifications = context.notifications
        val store = PrayerStore(context.dataStore)
        val prefs = store.preferences.first()
        val place = store.place.first()
        val enabled = prefs.notify && notifications.canPostNotifications() && notifications.canScheduleExactAlerts()
        stopOldJobs(context)

        val now = place?.let { LocalDateTime.now(it.zone) }
        val planned = if (place != null && now != null && enabled) {
            Schedule.upcoming(place, prefs.settings, now, PLAN_DAYS).associateBy(AlertId::of)
        } else {
            emptyMap()
        }
        val past = if (place != null && now != null) AlertId.past(place, prefs.settings, now) else emptySet()
        // cancel() also dismisses, so leave the alert on screen alone.
        val showing = _active.value?.id
        (notifications.scheduledAlertIds.value + past - planned.keys).filter { it != showing }.forEach(notifications::cancel)
        if (_active.value == null) notifications.cancel() // a ring cut short

        val pattern = DateTimeFormatter.ofPattern(if (prefs.clock24) "HH:mm" else "h:mm a", Locale.US)
        planned.forEach { (id, prayer) ->
            notifications.schedule(
                id = id,
                triggerAtMillis = prayer.at.atZone(place!!.zone).toInstant().toEpochMilli(),
                title = prayer.prayer.label,
                text = "${prayer.at.format(pattern)}\nTime for ${prayer.prayer.label} in ${place.name}",
            )
        }
    }

    /** Plays the notification sound: the SDK's alerts are silent, its plain notifications aren't. */
    @Suppress("MissingPermission") // an alert can't arrive without the permission
    internal suspend fun ring(context: SealedLightContext, alert: ActiveAlert) {
        try {
            context.notifications.post(alert.title, alert.text)
            // Until it has played, or the alert is closed.
            var left = RING_TIME
            while (left.isPositive() && _active.value === alert) {
                delay(1.seconds)
                left -= 1.seconds
            }
        } finally {
            withContext(NonCancellable) { context.notifications.cancel() }
        }
    }

    /** Builds before 0.2.0 checked the time in background jobs. */
    private fun stopOldJobs(context: SealedLightContext) {
        LightWork.cancel(context, "prayer-alert-periodic")
        LightWork.cancel(context, "prayer-alert-soon")
    }
}

@EntryPoint
object PrayerEntryPoint : LightEntryPoint {
    /** True drops the delivered alert from the schedule, so a reboot doesn't deliver it again. */
    override suspend fun onAlert(alert: LightAlert): Boolean {
        PrayerAlerts.receive(alert)
        return true
    }
}
