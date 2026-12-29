package io.github.sevgjan.prayer

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightVibrationUsage
import com.thelightphone.sdk.LightVibrationWaveform
import com.thelightphone.sdk.LightVibrator
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.vibrationAmplitudesOf
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIconConfiguration
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val ADHAN_PATTERN = LightVibrationWaveform(
    durations = listOf(400, 200, 400, 200, 800).map { it.milliseconds },
    amplitudes = vibrationAmplitudesOf(255, 0, 255, 0, 255),
)

data class DayView(
    val place: Place,
    /** The day being shown; [times] belong to it. */
    val date: LocalDate,
    val times: Map<Prayer, LocalDateTime?>,
    val todayTimes: Map<Prayer, LocalDateTime?>,
    val next: Upcoming?,
    val now: LocalDateTime,
    val clock24: Boolean,
) {
    val isToday: Boolean get() = date == now.toLocalDate()
}

class PrayerViewModel(
    private val store: PrayerStore,
    private val vibrator: LightVibrator,
    private val context: SealedLightContext,
) : LightViewModel<Unit>() {
    private val tick = MutableStateFlow(0)
    private val dayOffset = MutableStateFlow(0L)
    private var ticker: Job? = null
    private var shownAt: Instant = Instant.now()
    private var announced: String? = null

    val day: StateFlow<DayView?> = combine(store.place, store.preferences, tick, dayOffset) { place, prefs, _, offset ->
        place ?: return@combine null
        val now = LocalDateTime.now(place.zone)
        val today = Schedule.today(place, prefs.settings, now)
        val date = now.toLocalDate().plusDays(offset)
        DayView(
            place = place,
            date = date,
            times = if (offset == 0L) today else {
                PrayerCalculator.times(date, place.latitude, place.longitude, place.zone, prefs.settings)
            },
            todayTimes = today,
            next = Schedule.next(place, prefs.settings, now),
            now = now,
            clock24 = prefs.clock24,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        // Plan the alerts again after any change of place, method or alert setting.
        viewModelScope.launch {
            combine(store.place, store.preferences) { place, prefs -> place to prefs }
                .distinctUntilChanged()
                .collect { PrayerAlerts.sync(context) }
        }
        // This lives as long as the tool's screen, so it announces an alert whichever screen is open.
        viewModelScope.launch {
            PrayerAlerts.active.collect { alert -> if (alert != null && alert.isNew()) announce(alert) }
        }
    }

    /** LightOS opens the tool for an alert without sound or vibration, so make both here. */
    private fun announce(alert: ActiveAlert) {
        announced = alert.id
        vibrator.vibrate(ADHAN_PATTERN, LightVibrationUsage.Alarm)
        viewModelScope.launch { PrayerAlerts.ring(context, alert) }
    }

    fun shiftDay(days: Long) {
        dayOffset.value += days
    }

    fun showToday() {
        dayOffset.value = 0
    }

    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        shownAt = Instant.now()
        // Opening the tool clears alerts that were missed, and with them LightOS's asterisk.
        viewModelScope.launch { PrayerAlerts.sync(context) }
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (isActive) {
                tick.value++
                delay(15.seconds)
                alertIfDue()
            }
        }
    }

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) {
        ticker?.cancel()
    }

    override fun onAppPause() {
        ticker?.cancel()
        showToday() // reopening the tool starts on today
    }

    /** Vibrate once when a prayer time passes while the tool is open, unless its alert already did. */
    private fun alertIfDue() {
        val view = day.value ?: return
        val due = view.todayTimes.entries.firstOrNull { (prayer, at) ->
            prayer != Prayer.Sunrise && at != null && !at.isAfter(view.now) && at.isAfter(view.now.minusMinutes(1)) &&
                at.atZone(view.place.zone).toInstant().isAfter(shownAt)
        } ?: return
        val id = AlertId.of(due.value!!.toLocalDate(), due.key)
        if (id != announced) {
            announced = id
            vibrator.vibrate(ADHAN_PATTERN, LightVibrationUsage.Alarm)
        }
    }
}

@InitialScreen
class HomeScreen(private val sealedActivity: SealedLightActivity) :
    LightScreen<Unit, PrayerViewModel>(sealedActivity) {
    private val store = PrayerStore(lightContext.dataStore)

    override val viewModelClass: Class<PrayerViewModel>
        get() = PrayerViewModel::class.java

    override fun createViewModel() = PrayerViewModel(store, sealedActivity.vibrator, lightContext)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val day by viewModel.day.collectAsState()

        LightTheme(colors = themeColors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    center = LightTopBarCenter.Text("Pray"),
                    rightButton = LightBarButton.LightIcon(
                        icon = LightIcons.SETTINGS,
                        onClick = { navigateTo(screenFactory = { SettingsScreen(it, store) }) },
                    ),
                )
                val view = day
                if (view == null) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        LightText(
                            text = "Set your location to see today's prayer times.",
                            variant = LightTextVariant.Copy,
                            align = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 2f.gridUnitsAsDp()),
                        )
                    }
                } else {
                    DayContent(
                        view = view,
                        onPrevious = { viewModel.shiftDay(-1) },
                        onNext = { viewModel.shiftDay(1) },
                        onToday = viewModel::showToday,
                        modifier = Modifier.weight(1f),
                    )
                }
                LightBottomBar(
                    listOfNotNull(
                        LightBarButton.Text(text = "TODAY", onClick = viewModel::showToday).takeIf { view?.isToday == false },
                        LightBarButton.Text(text = if (view == null) "SET LOCATION" else "LOCATION", onClick = ::openLocation),
                    ),
                )
            }
        }
    }

    private fun openLocation() {
        navigateTo(screenFactory = { LocationScreen(it, store) })
    }
}

@Composable
private fun DayContent(
    view: DayView,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pattern = DateTimeFormatter.ofPattern(if (view.clock24) "HH:mm" else "h:mm a", Locale.US)
    val dateText = view.date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault()))

    val previous by rememberUpdatedState(onPrevious)
    val next by rememberUpdatedState(onNext)
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Swipe left for the next day, right for the previous one.
            .pointerInput(Unit) {
                var dragged = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragged = 0f },
                    onDragEnd = {
                        when {
                            dragged < -SWIPE_DISTANCE.toPx() -> next()
                            dragged > SWIPE_DISTANCE.toPx() -> previous()
                        }
                    },
                ) { _, amount -> dragged += amount }
            }
            .padding(horizontal = 1f.gridUnitsAsDp()),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 0.5f.gridUnitsAsDp()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DayArrow(LightIcons.BACK, "previous day", onPrevious)
            Column(
                modifier = Modifier.weight(1f).lightClickable(enabled = !view.isToday, onClick = onToday),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LightText(text = dateText, variant = LightTextVariant.Copy, maxLines = 1)
                LightText(
                    text = relativeDay(view.now.toLocalDate(), view.date),
                    variant = LightTextVariant.Fine,
                    lighten = true,
                    maxLines = 1,
                )
            }
            DayArrow(LightIcons.ARROW_RIGHT, "next day", onNext)
        }
        Prayer.entries.forEach { prayer ->
            val at = view.times[prayer]
            val isNext = view.isToday && view.next?.prayer == prayer && view.next.at.toLocalDate() == view.date
            val passed = view.isToday && at != null && at <= view.now
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 0.2f.gridUnitsAsDp())) {
                LightText(
                    text = prayer.label,
                    variant = if (isNext) LightTextVariant.Heading else LightTextVariant.Copy,
                    lighten = passed && !isNext,
                    modifier = Modifier.weight(1f),
                )
                LightText(
                    text = at?.format(pattern) ?: "--",
                    variant = if (isNext) LightTextVariant.Heading else LightTextVariant.Copy,
                    lighten = passed && !isNext,
                )
            }
        }
        view.next?.takeIf { view.isToday }?.let {
            LightText(
                text = "${it.prayer.label} in ${Schedule.countdown(view.now, it.at)}",
                variant = LightTextVariant.Copy,
                modifier = Modifier.padding(top = 0.75f.gridUnitsAsDp()),
            )
        }
        LightText(
            text = view.place.name,
            variant = LightTextVariant.Fine,
            maxLines = 1,
            lighten = true,
            modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp()),
        )
        LightText(
            text = "Check these times with your local mosque.",
            variant = LightTextVariant.Superfine,
            lighten = true,
            modifier = Modifier.padding(top = 0.4f.gridUnitsAsDp()),
        )
    }
}

private val SWIPE_DISTANCE = 48.dp

/** "Today", "Tomorrow", "Yesterday", or how many days away [date] is. */
internal fun relativeDay(today: LocalDate, date: LocalDate): String =
    when (val days = ChronoUnit.DAYS.between(today, date)) {
        0L -> "Today"
        1L -> "Tomorrow"
        -1L -> "Yesterday"
        else -> if (days > 0) "In $days days" else "${-days} days ago"
    }

@Composable
private fun DayArrow(icon: LightIconConfiguration, description: String, onClick: () -> Unit) {
    LightIcon(
        icon = icon,
        size = 2f,
        contentDescription = description,
        modifier = Modifier.lightClickable(onClick = onClick).padding(0.5f.gridUnitsAsDp()),
    )
}
