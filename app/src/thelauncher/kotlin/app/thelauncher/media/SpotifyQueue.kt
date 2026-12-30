package app.thelauncher.media

import app.thelauncher.profile.Profiles
import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import app.thelauncher.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import nl.ndat.tvlauncher.BuildConfig
import timber.log.Timber
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Spotify "Up next" via the Web API (Spotify doesn't share its queue in the media session).
 *
 * Sign-in: Authorization Code + PKCE (no client secret). Spotify requires an HTTPS redirect, so
 * it lands on docs/spotify/callback.html (GitHub Pages), which forwards the one-time code to the
 * TV's setup server on the home network; the TV exchanges it. Read-only scopes. Tokens stay on
 * the TV. The queue is fetched when the track changes (no polling).
 */
class SpotifyQueue(context: Context) {
	private val prefs = Profiles.prefs(context, "spotify")
	private val mutex = Mutex()

	/** Waits for what is being asked and lets nothing new begin: Spotify's sign-in works once, so a new one must be saved before the app closes. */
	internal suspend fun close() = mutex.lock()
	private val clientId: String? = BuildConfig.SPOTIFY_CLIENT_ID.takeIf { it.isNotBlank() }

	val available: Boolean get() = clientId != null
	private val _connected = MutableStateFlow(prefs.getString(KEY_REFRESH, null) != null)
	val connected: StateFlow<Boolean> = _connected.asStateFlow()

	// --- sign-in

	/** Spotify login URL for the phone; [state] = "<tv-ip>:<port>|<setup key>". */
	fun authorizeUrl(state: String): String? {
		val id = clientId ?: return null
		val verifier = ByteArray(48).also { SecureRandom().nextBytes(it) }.b64()
		prefs.edit { putString(KEY_VERIFIER, verifier) }
		val challenge = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()).b64()
		return "https://accounts.spotify.com/authorize?client_id=$id&response_type=code" +
			"&redirect_uri=${enc(REDIRECT)}&code_challenge_method=S256&code_challenge=$challenge" +
			"&scope=${enc(SCOPES)}&state=${enc(state)}"
	}

	suspend fun exchange(code: String): Boolean {
		val id = clientId ?: return false
		val verifier = prefs.getString(KEY_VERIFIER, null) ?: return false
		val (status, body) = Http.postForm(
			TOKEN_URL,
			mapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to REDIRECT, "client_id" to id, "code_verifier" to verifier),
		)
		if (status != 200) {
			Timber.w("Spotify token exchange failed: HTTP %d", status)
			return false
		}
		save(Http.json.parseToJsonElement(body).jsonObject)
		prefs.edit { remove(KEY_VERIFIER) }
		_connected.value = true
		return true
	}

	fun signOut() {
		prefs.edit { clear() }
		_connected.value = false
	}

	private fun save(json: JsonObject) {
		val access = json.str("access_token") ?: return
		prefs.edit {
			putString(KEY_ACCESS, access)
			json.str("refresh_token")?.let { putString(KEY_REFRESH, it) } // PKCE refresh tokens rotate
			putLong(KEY_EXPIRES, System.currentTimeMillis() + (json.str("expires_in")?.toLongOrNull() ?: 3600L) * 1000)
		}
	}

	private suspend fun accessToken(): String? {
		val id = clientId ?: return null
		val access = prefs.getString(KEY_ACCESS, null)
		if (access != null && System.currentTimeMillis() < prefs.getLong(KEY_EXPIRES, 0L) - 60_000) return access
		val refresh = prefs.getString(KEY_REFRESH, null) ?: return null
		val (status, body) = Http.postForm(TOKEN_URL, mapOf("grant_type" to "refresh_token", "refresh_token" to refresh, "client_id" to id))
		if (status == 400 && body.contains("invalid_grant")) {
			signOut()
			return null
		}
		if (status != 200) return access
		save(Http.json.parseToJsonElement(body).jsonObject)
		return prefs.getString(KEY_ACCESS, null)
	}

	// --- queue

	/** The next 3 tracks, or empty (not connected, nothing playing, or error). */
	suspend fun upNext(): List<QueueTrack> = mutex.withLock {
		if (!_connected.value) return@withLock emptyList()
		runCatching {
			val token = accessToken() ?: return@runCatching emptyList()
			val json = Http.json.parseToJsonElement(Http.get(QUEUE_URL, headers = mapOf("Authorization" to "Bearer $token"))).jsonObject
			(json["queue"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.take(3).mapIndexed { index, t ->
				val artists = (t["artists"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") }
				val show = (t["show"] as? JsonObject)?.str("name") // podcast episodes
				val images = ((t["album"] as? JsonObject)?.get("images") as? JsonArray ?: t["images"] as? JsonArray).orEmpty()
					.mapNotNull { it as? JsonObject }
				QueueTrack(
					id = index.toLong(), // position in the queue: jump = skip (index + 1) times
					title = t.str("name").orEmpty(),
					subtitle = artists.joinToString(", ").ifBlank { show },
					art = null,
					artUrl = images.minByOrNull { (it.str("width")?.toIntOrNull() ?: 9999).let { w -> if (w < 64) 9999 else w } }?.str("url"),
				)
			}
		}.onFailure { Timber.w(it, "Spotify queue failed") }.getOrDefault(emptyList())
	}

	/** Album image of the track playing now, if its name matches [title] (connected TVs only). */
	suspend fun currentArtUrl(title: String): String? = mutex.withLock {
		if (!_connected.value) return@withLock null
		runCatching {
			val token = accessToken() ?: return@runCatching null
			val json = Http.json.parseToJsonElement(Http.get(QUEUE_URL, headers = mapOf("Authorization" to "Bearer $token"))).jsonObject
			val now = json["currently_playing"] as? JsonObject ?: return@runCatching null
			if (!now.str("name").orEmpty().equals(title, ignoreCase = true)) return@runCatching null
			val images = ((now["album"] as? JsonObject)?.get("images") as? JsonArray ?: now["images"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
			// About 300–640 px: sharp enough for the art box and the glows, still small.
			images.filter { (it.str("width")?.toIntOrNull() ?: 0) >= 250 }.minByOrNull { it.str("width")?.toIntOrNull() ?: 9999 }?.str("url")
				?: images.firstOrNull()?.str("url")
		}.onFailure { Timber.w(it, "Spotify current art failed") }.getOrNull()
	}

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
	private fun ByteArray.b64() = Base64.encodeToString(this, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
	private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

	companion object {
		const val REDIRECT = "https://oleglucic.github.io/the-launcher/spotify/callback.html"
		private const val SCOPES = "user-read-playback-state user-read-currently-playing"
		private const val TOKEN_URL = "https://accounts.spotify.com/api/token"
		private const val QUEUE_URL = "https://api.spotify.com/v1/me/player/queue"
		private const val KEY_ACCESS = "access"
		private const val KEY_REFRESH = "refresh"
		private const val KEY_EXPIRES = "expires"
		private const val KEY_VERIFIER = "verifier"
	}
}
