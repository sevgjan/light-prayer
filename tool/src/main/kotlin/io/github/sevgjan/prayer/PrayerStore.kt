package io.github.sevgjan.prayer

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.ZoneId

@Serializable
data class Place(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val timezone: String? = null,
) {
    val zone: ZoneId get() = timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
}

/** Method used until the user picks one: the local authority's where we have it, else MWL. */
fun defaultMethod(place: Place?): Method =
    if (place != null && Kosovo.covers(place.latitude, place.longitude)) Method.KOSOVO else Method.MWL

data class PrayerPrefs(val settings: CalculationSettings, val clock24: Boolean, val notify: Boolean = true)

class PrayerStore(private val dataStore: DataStore<Preferences>) {
    val place: Flow<Place?> = dataStore.data.map(::decodePlace)

    val preferences: Flow<PrayerPrefs> = dataStore.data.map { prefs ->
        PrayerPrefs(
            settings = CalculationSettings(
                method = prefs[METHOD]?.let { name -> Method.entries.firstOrNull { it.name == name } }
                    ?: defaultMethod(decodePlace(prefs)),
                asr = prefs[ASR]?.let { name -> AsrMadhab.entries.firstOrNull { it.name == name } } ?: AsrMadhab.STANDARD,
                highLatitude = prefs[HIGH_LAT]?.let { name -> HighLatitudeRule.entries.firstOrNull { it.name == name } }
                    ?: HighLatitudeRule.ANGLE_BASED,
            ),
            clock24 = prefs[CLOCK_24] ?: true,
            notify = prefs[NOTIFY] ?: true, // takes effect once LightOS allows notifications
        )
    }

    suspend fun setPlace(place: Place) = dataStore.edit { it[PLACE] = Json.encodeToString(Place.serializer(), place) }
    suspend fun setMethod(method: Method) = dataStore.edit { it[METHOD] = method.name }
    suspend fun setAsr(asr: AsrMadhab) = dataStore.edit { it[ASR] = asr.name }
    suspend fun setHighLatitude(rule: HighLatitudeRule) = dataStore.edit { it[HIGH_LAT] = rule.name }
    suspend fun setClock24(enabled: Boolean) = dataStore.edit { it[CLOCK_24] = enabled }
    suspend fun setNotify(enabled: Boolean) = dataStore.edit { it[NOTIFY] = enabled }

    private fun decodePlace(prefs: Preferences): Place? =
        prefs[PLACE]?.let { runCatching { Json.decodeFromString(Place.serializer(), it) }.getOrNull() }

    private companion object {
        val PLACE = stringPreferencesKey("place")
        val METHOD = stringPreferencesKey("method")
        val ASR = stringPreferencesKey("asr")
        val HIGH_LAT = stringPreferencesKey("high_latitude")
        val CLOCK_24 = booleanPreferencesKey("clock_24")
        val NOTIFY = booleanPreferencesKey("notify")
    }
}

/** City search via Open-Meteo geocoding (no key). Only used when the user searches. */
object CitySearch {
    @Serializable
    private data class Response(val results: List<Result> = emptyList())

    @Serializable
    private data class Result(
        val name: String,
        val latitude: Double,
        val longitude: Double,
        val country: String? = null,
        val admin1: String? = null,
        val timezone: String? = null,
    )

    suspend fun search(query: String): List<Place> = HttpClient(OkHttp) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }.use { client ->
        client.get("https://geocoding-api.open-meteo.com/v1/search") {
            parameter("name", query)
            parameter("count", 8)
        }.body<Response>().results.map {
            val region = listOfNotNull(it.admin1?.takeIf { a -> a != it.name }, it.country).joinToString(", ")
            Place(if (region.isEmpty()) it.name else "${it.name}, $region", it.latitude, it.longitude, it.timezone)
        }
    }
}
