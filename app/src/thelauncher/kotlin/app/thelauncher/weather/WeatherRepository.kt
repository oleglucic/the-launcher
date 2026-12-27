package app.thelauncher.weather

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import app.thelauncher.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import timber.log.Timber
import kotlin.math.roundToInt

@Immutable
@Serializable
data class HourForecast(val time: Long, val temperature: String, val condition: String, val code: Int = -1)

@Immutable
@Serializable
data class DayForecast(val date: Long, val condition: String, val high: String, val low: String, val code: Int = -1)

@Immutable
@Serializable
data class Weather(
	val condition: String,
	val temperature: String,
	val fetchedAt: Long,
	/** Where it's for (town name), and how that was found: "wifi", "ip" or "manual". */
	val place: String = "",
	val placeSource: String = "",
	val lat: Double = 0.0,
	val lon: Double = 0.0,
	val feelsLike: String? = null,
	/** Today's sunrise / sunset (epoch ms); also drive the screensaver's day/night matching. */
	val sunrise: Long? = null,
	val sunset: Long? = null,
	val hours: List<HourForecast> = emptyList(),
	val days: List<DayForecast> = emptyList(),
	/** WMO weather code; -1 in a forecast saved before we kept it. */
	val code: Int = -1,
)

/**
 * Weather for the TV's location ([LocationRepository]) from Open-Meteo (free, no key, no account):
 * now, the next hours and five days, in one request.
 *
 * No background job: the cached value shows instantly, and [refreshIfStale] (called when Home
 * resumes) fetches only if the cache is older than an hour or the place changed. Nothing polls.
 * A value older than 6 h is hidden rather than shown stale.
 */
class WeatherRepository(context: Context) {
	private val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
	val location = LocationRepository(context)
	private val mutex = Mutex()

	private val _weather = MutableStateFlow(readCache())
	val weather: StateFlow<Weather?> = _weather.asStateFlow()

	suspend fun refreshIfStale(now: Long = System.currentTimeMillis(), force: Boolean = false) =
		kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { refreshImpl(now, force) }

	private suspend fun refreshImpl(now: Long, force: Boolean) = mutex.withLock {
		val place = location.refreshIfStale() ?: return@withLock
		val cached = _weather.value
		val samePlace = cached != null && cached.lat == place.lat && cached.lon == place.lon
		if (!force && samePlace && cached != null && cached.code >= 0 && now - cached.fetchedAt < REFRESH_AFTER_MS) return@withLock
		val fresh = runCatching { fetch(place, now) }
			.onFailure { Timber.w(it, "Weather refresh failed") }
			.getOrNull()
		if (fresh != null) {
			prefs.edit {
				putString(KEY_JSON, Http.json.encodeToString(Weather.serializer(), fresh))
				fresh.sunrise?.let { putLong(KEY_SUNRISE, it) }
				fresh.sunset?.let { putLong(KEY_SUNSET, it) }
			}
			_weather.value = fresh
		} else if (cached != null && now - cached.fetchedAt > HIDE_AFTER_MS) {
			_weather.value = null
		}
	}

	private fun readCache(): Weather? {
		val w = prefs.getString(KEY_JSON, null)?.let { runCatching { Http.json.decodeFromString(Weather.serializer(), it) }.getOrNull() } ?: return null
		return w.takeIf { System.currentTimeMillis() - it.fetchedAt <= HIDE_AFTER_MS }
	}

	private suspend fun fetch(place: Place, now: Long): Weather {
		val url = "https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}" +
			"&current=temperature_2m,apparent_temperature,weather_code" +
			"&hourly=temperature_2m,weather_code&forecast_hours=12" +
			"&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset&forecast_days=6" +
			"&timeformat=unixtime&timezone=auto"
		val r = Http.json.decodeFromString(Response.serializer(), Http.get(url, timeoutMs = 8_000))
		val hours = r.hourly?.let { h ->
			h.time.indices.map { i -> HourForecast(h.time[i] * 1000, deg(h.temperature.getOrNull(i)), conditionFor(h.code.getOrNull(i) ?: 3), h.code.getOrNull(i) ?: 3) }
				.filter { it.time > now - 30 * 60_000L }
				.take(12)
		}.orEmpty()
		val days = r.daily?.let { d ->
			d.time.indices.map { i ->
				DayForecast(d.time[i] * 1000, conditionFor(d.code.getOrNull(i) ?: 3), deg(d.max.getOrNull(i)), deg(d.min.getOrNull(i)), d.code.getOrNull(i) ?: 3)
			}
		}.orEmpty()
		return Weather(
			condition = conditionFor(r.current.weatherCode),
			temperature = deg(r.current.temperature),
			fetchedAt = now,
			place = place.name.substringBefore(","),
			placeSource = place.source,
			lat = place.lat,
			lon = place.lon,
			feelsLike = r.current.apparent?.let(::deg),
			sunrise = r.daily?.sunrise?.firstOrNull()?.times(1000),
			sunset = r.daily?.sunset?.firstOrNull()?.times(1000),
			hours = hours,
			days = days,
			code = r.current.weatherCode,
		)
	}

	private fun deg(value: Double?) = value?.let { "${it.roundToInt()}°" } ?: "–"

	@Serializable
	private data class Response(val current: Current, val hourly: Hourly? = null, val daily: Daily? = null)

	@Serializable
	private data class Current(
		@SerialName("temperature_2m") val temperature: Double,
		@SerialName("apparent_temperature") val apparent: Double? = null,
		@SerialName("weather_code") val weatherCode: Int,
	)

	@Serializable
	private data class Hourly(
		val time: List<Long> = emptyList(),
		@SerialName("temperature_2m") val temperature: List<Double?> = emptyList(),
		@SerialName("weather_code") val code: List<Int?> = emptyList(),
	)

	@Serializable
	private data class Daily(
		val time: List<Long> = emptyList(),
		@SerialName("weather_code") val code: List<Int?> = emptyList(),
		@SerialName("temperature_2m_max") val max: List<Double?> = emptyList(),
		@SerialName("temperature_2m_min") val min: List<Double?> = emptyList(),
		val sunrise: List<Long> = emptyList(),
		val sunset: List<Long> = emptyList(),
	)

	companion object {
		private const val REFRESH_AFTER_MS = 60 * 60 * 1000L
		private const val HIDE_AFTER_MS = 6 * 60 * 60 * 1000L
		private const val KEY_JSON = "weather_json"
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

		/** The word for a [code] in the language on now; what was saved for a forecast without one. */
		fun word(code: Int, saved: String): String = if (code >= 0) conditionFor(code) else saved

		fun sign(code: Int, night: Boolean): androidx.compose.ui.graphics.vector.ImageVector = with(app.thelauncher.designsystem.component.LauncherIcons) {
			when (code) {
				0 -> if (night) ClearNight else ClearDay
				1 -> if (night) MostlyClearNight else MostlyClearDay
				2 -> if (night) PartlyCloudyNight else PartlyCloudyDay
				45, 48 -> Fog
				51, 53, 55 -> Drizzle
				56, 57, 66, 67 -> Sleet
				61, 63, 80, 81 -> Rain
				65, 82 -> HeavyRain
				71, 73, 75, 77, 85, 86 -> Snow
				95, 96, 99 -> Thunderstorm
				else -> Cloudy
			}
		}

		/** What the top bar says: one useful sentence about rain or snow when there is one, else the condition. */
		fun line(w: Weather, now: Long, clock: (Long) -> String): String {
			val hour = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).hour
			val o = outlook(w.code, w.hours, now, hour) ?: return word(w.code, w.condition)
			val at = o.at?.let(clock)
			return when {
				o.wet && at != null -> app.thelauncher.designsystem.L10n.tr(if (o.snow) nl.ndat.tvlauncher.R.string.weather_snow_until else nl.ndat.tvlauncher.R.string.weather_rain_until, at)
				o.wet -> app.thelauncher.designsystem.L10n.tr(if (o.snow) nl.ndat.tvlauncher.R.string.weather_snow_evening else nl.ndat.tvlauncher.R.string.weather_rain_evening)
				else -> app.thelauncher.designsystem.L10n.tr(if (o.snow) nl.ndat.tvlauncher.R.string.weather_snow_from else nl.ndat.tvlauncher.R.string.weather_rain_from, at)
			}
		}

		/** [wet]: it's coming down now, until [at] (null: all evening). Otherwise it starts at [at]. */
		internal data class Outlook(val wet: Boolean, val snow: Boolean, val at: Long?)

		private fun snows(code: Int) = code in 71..77 || code == 85 || code == 86
		private fun falls(code: Int) = code in 51..67 || snows(code) || code in 80..82 || code >= 95

		/** null: nothing to say beyond the condition. A thunderstorm keeps its own word. */
		internal fun outlook(code: Int, hours: List<HourForecast>, now: Long, hourOfDay: Int): Outlook? {
			if (code < 0 || code >= 95) return null
			val ahead = hours.filter { it.time > now && it.code >= 0 }
			if (falls(code)) {
				if (ahead.isEmpty()) return null
				val stops = ahead.firstOrNull { !falls(it.code) }?.time
				return if (stops == null && hourOfDay < 17) null else Outlook(true, snows(code), stops)
			}
			val starts = ahead.firstOrNull { falls(it.code) }?.takeIf { it.time - now <= 6 * 3_600_000L } ?: return null
			return Outlook(false, snows(starts.code), starts.time)
		}

		/** How far the evening has come: 0 by day, 1 at night, half an hour from one to the other. 0 when the sun's times aren't known. */
		fun dusk(context: Context, at: Long): Float {
			val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
			val rise = prefs.getLong(KEY_SUNRISE, 0L)
			val set = prefs.getLong(KEY_SUNSET, 0L)
			if (rise == 0L || set == 0L) return 0f
			fun minutes(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime().let { it.hour * 60 + it.minute }
			return dusk(minutes(rise), minutes(set), minutes(at))
		}

		/** Minutes of the day: up from 10 before sunset to 20 after, down from 20 before sunrise to 10 after. */
		internal fun dusk(rise: Int, set: Int, now: Int): Float = when {
			now < rise - 20 -> 1f
			now < rise + 10 -> 1f - (now - (rise - 20)) / 30f
			now < set - 10 -> 0f
			now < set + 20 -> (now - (set - 10)) / 30f
			else -> 1f
		}

		/** WMO weather interpretation codes → one calm word. */
		fun conditionFor(code: Int): String = when (code) {
			0 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_clear)
			1 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_mostly_clear)
			2 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_partly_cloudy)
			3 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_cloudy)
			45, 48 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_fog)
			56, 57, 66, 67 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_sleet)
			65, 82 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_heavy_rain)
			51, 53, 55 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_drizzle)
			61, 63 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_rain)
			71, 73, 75, 77 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_snow)
			80, 81 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_showers)
			85, 86 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_snow_showers)
			95, 96, 99 -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_thunderstorm)
			else -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_cloudy)
		}
	}
}
