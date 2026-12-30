package app.thelauncher.weather

import app.thelauncher.profile.Profiles
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import androidx.core.content.edit
import app.thelauncher.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.util.Locale
import kotlin.coroutines.resume

/** Where the weather is for. [source]: "wifi", "ip" or "manual". */
@Serializable
data class Place(val lat: Double, val lon: Double, val name: String, val source: String, val at: Long = System.currentTimeMillis())

/**
 * The TV's location for weather, as accurate as the TV allows, and always correctable:
 * 1. Wi-Fi location (Google's network location: nearby Wi-Fi, ~50 m) when the launcher holds
 *    ACCESS_COARSE_LOCATION (granted once over adb, so no prompt on the TV);
 * 2. else the internet address (city level, can be off);
 * 3. a place picked on the phone page always wins.
 * Detected at most once a day. Coordinates never leave the TV except to the weather and
 * place-name services.
 */
class LocationRepository(private val context: Context) {
	private val prefs = Profiles.prefs(context, "location")

	fun current(): Place? = manual() ?: auto()
	fun manual(): Place? = read(KEY_MANUAL)
	fun auto(): Place? = read(KEY_AUTO)

	fun setManual(place: Place) = prefs.edit { putString(KEY_MANUAL, Http.json.encodeToString(Place.serializer(), place.copy(source = "manual"))) }
	fun clearManual() = prefs.edit { remove(KEY_MANUAL) }

	/** Re-detects when the automatic place is missing or older than a day. Returns the place to use. */
	suspend fun refreshIfStale(): Place? {
		manual()?.let { return it }
		val auto = auto()
		if (auto != null && System.currentTimeMillis() - auto.at < DETECT_EVERY_MS) return auto
		val fresh = runCatching { detect() }.onFailure { Timber.w(it, "Location detection failed") }.getOrNull()
		if (fresh != null) prefs.edit { putString(KEY_AUTO, Http.json.encodeToString(Place.serializer(), fresh)) }
		return fresh ?: auto
	}

	suspend fun detectNow(): Place? {
		prefs.edit { remove(KEY_AUTO) }
		return refreshIfStale()
	}

	private suspend fun detect(): Place? = wifi() ?: ip()

	private suspend fun wifi(): Place? {
		if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
		val lm = context.getSystemService(LocationManager::class.java) ?: return null
		if (!lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) return null
		val recent = runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
			?.takeIf { System.currentTimeMillis() - it.time < 6 * 60 * 60 * 1000L }
		val location = recent ?: withTimeoutOrNull(20_000) {
			suspendCancellableCoroutine<Location?> { cont ->
				val signal = android.os.CancellationSignal()
				cont.invokeOnCancellation { signal.cancel() }
				runCatching {
					lm.getCurrentLocation(LocationManager.NETWORK_PROVIDER, signal, context.mainExecutor) { cont.resume(it) }
				}.onFailure { cont.resume(null) }
			}
		} ?: return null
		Timber.i("Wi-Fi location found (±%.0f m)", location.accuracy)
		val name = placeName(location.latitude, location.longitude) ?: return null
		return Place(location.latitude, location.longitude, name, "wifi")
	}

	private suspend fun ip(): Place? {
		val o = Http.json.parseToJsonElement(Http.get("https://ipapi.co/json/")).jsonObject
		val lat = o["latitude"]?.jsonPrimitive?.doubleOrNull ?: return null
		val lon = o["longitude"]?.jsonPrimitive?.doubleOrNull ?: return null
		val name = o["city"]?.jsonPrimitive?.contentOrNull ?: placeName(lat, lon) ?: return null
		return Place(lat, lon, name, "ip")
	}

	/** Town name: Android's geocoder first, then a free reverse-geocoding service. */
	private suspend fun placeName(lat: Double, lon: Double): String? = androidName(lat, lon) ?: runCatching {
		val o = Http.json.parseToJsonElement(
			Http.get("https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=$lat&longitude=$lon&localityLanguage=en"),
		).jsonObject
		listOf("city", "locality").firstNotNullOfOrNull { o[it]?.jsonPrimitive?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
	}.getOrNull()

	private suspend fun androidName(lat: Double, lon: Double): String? {
		if (!Geocoder.isPresent()) return null
		if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
			// Android 11/12: the older blocking call, off the main thread.
			return withTimeoutOrNull(8_000) {
				withContext(Dispatchers.IO) {
					@Suppress("DEPRECATION")
					runCatching { Geocoder(context, Locale.ENGLISH).getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
						?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
				}
			}
		}
		return withTimeoutOrNull(8_000) {
			suspendCancellableCoroutine { cont ->
				runCatching {
					Geocoder(context, Locale.ENGLISH).getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
						override fun onGeocode(addresses: MutableList<android.location.Address>) {
							val a = addresses.firstOrNull()
							cont.resume(a?.locality ?: a?.subAdminArea ?: a?.adminArea)
						}
						override fun onError(errorMessage: String?) = cont.resume(null)
					})
				}.onFailure { cont.resume(null) }
			}
		}
	}

	private fun read(key: String): Place? =
		prefs.getString(key, null)?.let { runCatching { Http.json.decodeFromString(Place.serializer(), it) }.getOrNull() }

	companion object {
		private const val KEY_AUTO = "auto"
		private const val KEY_MANUAL = "manual"
		private const val DETECT_EVERY_MS = 24 * 60 * 60 * 1000L

		/** Phone page search: Open-Meteo's place search (free, no key). */
		suspend fun search(query: String): List<Place> = withContext(Dispatchers.IO) {
			val q = java.net.URLEncoder.encode(query.trim(), "UTF-8")
			val o = Http.json.parseToJsonElement(Http.get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=6&language=en&format=json")).jsonObject
			(o["results"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { e ->
				val r = e.jsonObject
				val name = r["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
				val region = listOfNotNull(r["admin1"]?.jsonPrimitive?.contentOrNull, r["country"]?.jsonPrimitive?.contentOrNull).joinToString(", ")
				Place(
					lat = r["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null,
					lon = r["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null,
					name = if (region.isEmpty()) name else "$name, $region",
					source = "manual",
				)
			}
		}
	}
}
