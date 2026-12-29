package io.github.sevgjan.prayer

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.callRemoteServiceMethod
import com.thelightphone.sdk.checkPermission
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.shared.LightServiceMethod
import com.thelightphone.sdk.shared.asKotlinResult
import com.thelightphone.sdk.shared.getOrNull
import com.thelightphone.sdk.ui.LightBarButton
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

// LightOS hands live fixes only to tools holding fine location; coarse alone gets NoPermission.
private const val PERMISSION = Manifest.permission.ACCESS_FINE_LOCATION

class LocationViewModel(private val store: PrayerStore) : LightViewModel<Unit>() {
    val status = MutableStateFlow<String?>(null)
    val results = MutableStateFlow<List<Place>>(emptyList())

    suspend fun hasPermission(): Boolean = checkPermission(PERMISSION).asKotlinResult
        .map { it.permissionResult == LightServiceMethod.GetPermission.Result.Granted }
        .getOrDefault(false)

    /** Phone location first, then the location set on the Light dashboard. */
    fun useDeviceLocation(onDone: () -> Unit) {
        viewModelScope.launch {
            status.value = "Finding your location…"
            val place = currentLocation() ?: defaultLocation()
            if (place == null) {
                status.value = "No location available. Try searching for your city."
                return@launch
            }
            store.setPlace(place)
            status.value = null
            onDone()
        }
    }

    private suspend fun currentLocation(): Place? {
        try {
            repeat(10) {
                callRemoteServiceMethod(LightServiceMethod.RequestLocationUpdates, Unit)
                val fix = callRemoteServiceMethod(LightServiceMethod.GetCurrentLocation, Unit).getOrNull()
                val lat = fix?.latitude
                val lon = fix?.longitude
                if (lat != null && lon != null) return place("Current location", lat, lon)
                delay(1.5.seconds)
            }
            return null
        } finally {
            withContext(NonCancellable) { callRemoteServiceMethod(LightServiceMethod.ReleaseLocationUpdates, Unit) }
        }
    }

    private suspend fun defaultLocation(): Place? {
        val saved = callRemoteServiceMethod(LightServiceMethod.GetDefaultLocation, Unit).getOrNull() ?: return null
        val lat = saved.latitude ?: return null
        val lon = saved.longitude ?: return null
        return place("Dashboard location", lat, lon)
    }

    private fun place(label: String, lat: Double, lon: Double): Place {
        fun round(v: Double) = (v * 100).roundToInt() / 100.0
        return Place("$label (${round(lat)}, ${round(lon)})", lat, lon)
    }

    fun search(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            status.value = "Searching…"
            runCatching { CitySearch.search(query.trim()) }
                .onSuccess {
                    results.value = it
                    status.value = if (it.isEmpty()) "No places found for \"$query\"." else null
                }
                .onFailure { status.value = "Search needs an internet connection." }
        }
    }

    fun choose(place: Place, onDone: () -> Unit) {
        viewModelScope.launch {
            store.setPlace(place)
            onDone()
        }
    }
}

class LocationScreen(sealedActivity: SealedLightActivity, private val store: PrayerStore) :
    LightScreen<Unit, LocationViewModel>(sealedActivity) {

    override val viewModelClass: Class<LocationViewModel>
        get() = LocationViewModel::class.java

    override fun createViewModel() = LocationViewModel(store)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val status by viewModel.status.collectAsState()
        val results by viewModel.results.collectAsState()
        val permissionLauncher = rememberPermissionRequestLauncher(PERMISSION)

        fun useLocation() {
            viewModel.viewModelScope.launch {
                if (viewModel.hasPermission()) viewModel.useDeviceLocation { goBack() } else permissionLauncher?.launch()
            }
        }

        LightTheme(colors = themeColors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack() }),
                    center = LightTopBarCenter.Text("Location"),
                    modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
                )
                LightScrollView(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp()),
                ) {
                    Option("Use my location", ::useLocation)
                    Option("Search for a city") {
                        navigateTo(screenFactory = { TextEditorScreen(it, title = "City", submitLabel = "SEARCH") }) {
                            viewModel.search(it)
                        }
                    }
                    status?.let {
                        LightText(
                            text = it,
                            variant = LightTextVariant.Detail,
                            lighten = true,
                            modifier = Modifier.padding(vertical = 0.5f.gridUnitsAsDp()),
                        )
                    }
                    results.forEach { place ->
                        LightText(
                            text = place.name,
                            variant = LightTextVariant.Copy,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .lightClickable { viewModel.choose(place) { goBack() } }
                                .padding(vertical = 0.4f.gridUnitsAsDp()),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun Option(text: String, onClick: () -> Unit) {
        LightText(
            text = text,
            variant = LightTextVariant.Copy,
            modifier = Modifier.fillMaxWidth().lightClickable(onClick = onClick).padding(vertical = 0.6f.gridUnitsAsDp()),
        )
    }
}
