package app.thelauncher.weather

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

@Immutable
data class Weather(
	val condition: String,
	val temperature: String,
	val fetchedAt: Long,
	/** Today's sunrise / sunset (epoch ms), used by the screensaver's day/night matching. */
	val sunrise: Long? = null,
	val sunset: Long? = null,
)

/**
 * Current weather for Čačak from Open-Meteo (free, no key, no account).
 *
 * No background job: the cached value shows instantly, and [refreshIfStale] (called when Home
 * resumes) fetches only if the cache is older than an hour. Nothing polls. A value older than
 * 6 h is hidden rather than shown stale.
 */
class WeatherRepository(context: Context) {
	private val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
	private val json = Json { ignoreUnknownKeys = true }
	private val mutex = Mutex()

	private val _weather = MutableStateFlow(readCache())
	val weather: StateFlow<Weather?> = _weather.asStateFlow()

	suspend fun refreshIfStale(now: Long = System.currentTimeMillis()) = mutex.withLock {
		val cached = _weather.value
		if (cached != null && now - cached.fetchedAt < REFRESH_AFTER_MS) return@withLock
		val fresh = runCatching { fetch(now) }
			.onFailure { Timber.w(it, "Weather refresh failed") }
			.getOrNull()
		if (fresh != null) {
			prefs.edit {
				putString(KEY_CONDITION, fresh.condition)
				putString(KEY_TEMP, fresh.temperature)
				putLong(KEY_AT, fresh.fetchedAt)
				fresh.sunrise?.let { putLong(KEY_SUNRISE, it) }
				fresh.sunset?.let { putLong(KEY_SUNSET, it) }
			}
			_weather.value = fresh
		} else if (cached != null && now - cached.fetchedAt > HIDE_AFTER_MS) {
			_weather.value = null
		}
	}

	private fun readCache(): Weather? {
		val at = prefs.getLong(KEY_AT, 0L)
		if (at == 0L || System.currentTimeMillis() - at > HIDE_AFTER_MS) return null
		return Weather(
			condition = prefs.getString(KEY_CONDITION, null) ?: return null,
			temperature = prefs.getString(KEY_TEMP, null) ?: return null,
			fetchedAt = at,
		)
	}

	private suspend fun fetch(now: Long): Weather = withContext(Dispatchers.IO) {
		val connection = URL(URL_CACAK).openConnection() as HttpURLConnection
		try {
			connection.connectTimeout = 8_000
			connection.readTimeout = 8_000
			connection.setRequestProperty("Accept", "application/json")
			check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
			val body = connection.inputStream.bufferedReader().use { it.readText() }
			val response = json.decodeFromString<Response>(body)
			val current = response.current
			Weather(
				condition = conditionFor(current.weatherCode),
				temperature = "${current.temperature.roundToInt()}°",
				fetchedAt = now,
				sunrise = response.daily?.sunrise?.firstOrNull()?.times(1000),
				sunset = response.daily?.sunset?.firstOrNull()?.times(1000),
			)
		} finally {
			connection.disconnect()
		}
	}

	@Serializable
	private data class Response(val current: Current, val daily: Daily? = null)

	@Serializable
	private data class Daily(val sunrise: List<Long> = emptyList(), val sunset: List<Long> = emptyList())

	@Serializable
	private data class Current(
		@kotlinx.serialization.SerialName("temperature_2m") val temperature: Double,
		@kotlinx.serialization.SerialName("weather_code") val weatherCode: Int,
	)

	companion object {
		// Čačak, Serbia. The city name is never shown, only the condition and temperature.
		private const val URL_CACAK = "https://api.open-meteo.com/v1/forecast" +
			"?latitude=43.8914&longitude=20.3497&current=temperature_2m,weather_code&daily=sunrise,sunset&forecast_days=1&timeformat=unixtime&timezone=auto"

		private const val REFRESH_AFTER_MS = 60 * 60 * 1000L
		private const val KEY_SUNRISE = "sunrise"
		private const val KEY_SUNSET = "sunset"

		/**
		 * Is it dark outside now? From the last known sunrise/sunset (their time of day carries over
		 * to later days, it changes only minutes per day); 21:00–06:00 when never fetched.
		 */
		fun isDark(context: Context, now: java.time.ZonedDateTime = java.time.ZonedDateTime.now()): Boolean {
			val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
			val rise = prefs.getLong(KEY_SUNRISE, 0L)
			val set = prefs.getLong(KEY_SUNSET, 0L)
			if (rise == 0L || set == 0L) return now.hour >= 21 || now.hour < 6
			fun timeOfDay(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(now.zone).toLocalTime()
			val t = now.toLocalTime()
			return t.isBefore(timeOfDay(rise)) || t.isAfter(timeOfDay(set))
		}
		private const val HIDE_AFTER_MS = 6 * 60 * 60 * 1000L
		private const val KEY_CONDITION = "condition"
		private const val KEY_TEMP = "temp"
		private const val KEY_AT = "at"

		/** WMO weather interpretation codes → one calm word. */
		fun conditionFor(code: Int): String = when (code) {
			0 -> "Clear"
			1 -> "Mostly clear"
			2 -> "Partly cloudy"
			3 -> "Cloudy"
			45, 48 -> "Fog"
			51, 53, 55, 56, 57 -> "Drizzle"
			61, 63, 65, 66, 67 -> "Rain"
			71, 73, 75, 77 -> "Snow"
			80, 81, 82 -> "Showers"
			85, 86 -> "Snow showers"
			95, 96, 99 -> "Thunderstorm"
			else -> "Cloudy"
		}
	}
}
