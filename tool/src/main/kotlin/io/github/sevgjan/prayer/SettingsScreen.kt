package io.github.sevgjan.prayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import android.Manifest
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val store: PrayerStore, private val context: SealedLightContext) : LightViewModel<Unit>() {
    val prefs = store.preferences.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setMethod(method: Method) = viewModelScope.launch { store.setMethod(method) }
    fun setAsr(asr: AsrMadhab) = viewModelScope.launch { store.setAsr(asr) }
    fun setHighLatitude(rule: HighLatitudeRule) = viewModelScope.launch { store.setHighLatitude(rule) }
    fun setClock24(enabled: Boolean) = viewModelScope.launch { store.setClock24(enabled) }

    /** Whether this tool may post notifications, which alerts need. */
    val allowed = MutableStateFlow(context.notifications.canPostNotifications())

    /** Also runs on return from the permission prompt. */
    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        allowed.value = context.notifications.canPostNotifications()
        viewModelScope.launch { PrayerAlerts.sync(context) }
    }

    fun setNotify(enabled: Boolean) = viewModelScope.launch {
        store.setNotify(enabled)
        PrayerAlerts.sync(context)
    }
}

private const val NOTIFICATION_PERMISSION = Manifest.permission.POST_NOTIFICATIONS

class SettingsScreen(sealedActivity: SealedLightActivity, private val store: PrayerStore) :
    LightScreen<Unit, SettingsViewModel>(sealedActivity) {

    override val viewModelClass: Class<SettingsViewModel>
        get() = SettingsViewModel::class.java

    override fun createViewModel() = SettingsViewModel(store, lightContext)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val prefs by viewModel.prefs.collectAsState()
        val permissionLauncher = rememberPermissionRequestLauncher(NOTIFICATION_PERMISSION)
        val allowed by viewModel.allowed.collectAsState()

        LightTheme(colors = themeColors) {
            Column(modifier = Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack() }),
                    center = LightTopBarCenter.Text("Settings"),
                    modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
                )
                val current = prefs ?: return@Column
                LightScrollView(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())) {
                    Setting("Calculation method", current.settings.method.label) {
                        navigateTo(
                            screenFactory = { ChoiceScreen(it, "Method", Method.entries, Method::label, current.settings.method) },
                            resultCallback = { viewModel.setMethod(it) },
                        )
                    }
                    Setting("Asr", current.settings.asr.label) {
                        viewModel.setAsr(next(AsrMadhab.entries, current.settings.asr))
                    }
                    Setting("High latitudes", current.settings.highLatitude.label) {
                        viewModel.setHighLatitude(next(HighLatitudeRule.entries, current.settings.highLatitude))
                    }
                    Setting("Clock", if (current.clock24) "24-hour" else "12-hour") {
                        viewModel.setClock24(!current.clock24)
                    }
                    val alertsOn = current.notify && allowed
                    Setting("Alert at prayer time", if (alertsOn) "On" else "Off") {
                        viewModel.setNotify(!alertsOn)
                        if (!allowed) permissionLauncher?.launch()
                    }
                    LightText(
                        text = "Times are calculated on the phone. Check them against your local mosque, " +
                            "and adjust the method if they differ.",
                        variant = LightTextVariant.Fine,
                        lighten = true,
                        modifier = Modifier.padding(top = 1f.gridUnitsAsDp()),
                    )
                }
            }
        }
    }

    @Composable
    private fun Setting(label: String, value: String, onClick: () -> Unit) {
        Column(modifier = Modifier.fillMaxWidth().lightClickable(onClick = onClick).padding(vertical = 0.4f.gridUnitsAsDp())) {
            LightText(text = label, variant = LightTextVariant.Fine, lighten = true)
            LightText(text = value, variant = LightTextVariant.Copy)
        }
    }

    private fun <T> next(values: List<T>, current: T): T = values[(values.indexOf(current) + 1) % values.size]
}

/** Pick one of [options]. Returns the chosen option. */
class ChoiceScreen<T>(
    sealedActivity: SealedLightActivity,
    private val title: String,
    private val options: List<T>,
    private val label: (T) -> String,
    private val selected: T,
) : SimpleLightScreen<T>(sealedActivity) {

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        LightTheme(colors = themeColors) {
            Column(modifier = Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack() }),
                    center = LightTopBarCenter.Text(title),
                    modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
                )
                LightScrollView(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())) {
                    options.forEach { option ->
                        Row(
                            modifier = Modifier.fillMaxWidth().lightClickable { goBack(option) }.padding(vertical = 0.4f.gridUnitsAsDp()),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LightIcon(icon = if (option == selected) LightIcons.SELECT_ON else LightIcons.SELECT_OFF, size = 1.2f)
                            LightText(
                                text = label(option),
                                variant = LightTextVariant.Copy,
                                modifier = Modifier.padding(start = 0.6f.gridUnitsAsDp()),
                            )
                        }
                    }
                }
            }
        }
    }
}
