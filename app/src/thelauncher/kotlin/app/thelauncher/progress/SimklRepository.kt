package app.thelauncher.progress

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.hero.HeroRepository
import app.thelauncher.net.Http
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import java.io.File
import java.net.URLEncoder
import java.time.Instant

/** Simkl sign-in state for the Continue watching row. */
@Immutable
sealed interface SimklState {
	/** No client id configured: Simkl isn't used. */
	data object Off : SimklState
	data object SignedOut : SimklState
	data class Pin(val code: String, val url: String) : SimklState
	data object SignedIn : SimklState
}

/**
 * Continue watching from Simkl (Nuvio syncs to it): paused movies/episodes with their progress,
 * plus the next episode of shows being watched. Used because Android doesn't let a normal
 * launcher read Nuvio's own Watch Next rows.
 *
 * - Sign-in: Simkl's TV PIN flow (enter a code at simkl.com/pin); polls only while the code is
 *   on screen, and only until it expires. The token is stored only on the TV.
 * - Refresh: on resume, at most once a minute (so it's fresh after leaving Nuvio); cached on disk.
 */
class SimklRepository(context: Context, private val hero: HeroRepository) {
	private val config = LauncherConfig(context)
	private val prefs = context.getSharedPreferences("simkl", Context.MODE_PRIVATE)
	private val cacheFile = File(context.filesDir, "simkl_progress.json")
	private val mutex = Mutex()

	private val _items = MutableStateFlow(readCache())
	val items: StateFlow<List<ProgressItem>> = _items.asStateFlow()

	private val _state = MutableStateFlow(currentState())
	val state: StateFlow<SimklState> = _state.asStateFlow()

	private fun currentState(): SimklState = when {
		config.simklClientId == null -> SimklState.Off
		token == null -> SimklState.SignedOut
		else -> SimklState.SignedIn
	}

	private val token: String? get() = prefs.getString(KEY_TOKEN, null)

	/** Runs the PIN flow; returns when signed in, expired or cancelled (caller's scope). */
	suspend fun signIn() {
		val clientId = config.simklClientId ?: return
		val pin = Http.json.parseToJsonElement(
			Http.get("$API/oauth/pin?client_id=$clientId&$APP"),
		).jsonObject
		val code = pin.str("user_code") ?: error("No user code")
		val url = pin.str("verification_uri") ?: pin.str("verification_url") ?: "https://simkl.com/pin"
		val interval = (pin.str("interval")?.toLongOrNull() ?: 5L).coerceAtLeast(3L)
		val expiresAt = System.currentTimeMillis() + (pin.str("expires_in")?.toLongOrNull() ?: 900L) * 1000
		_state.value = SimklState.Pin(code, url)
		try {
			while (System.currentTimeMillis() < expiresAt) {
				delay(interval * 1000)
				val result = runCatching {
					Http.json.parseToJsonElement(Http.get("$API/oauth/pin/$code?client_id=$clientId&$APP")).jsonObject
				}.getOrNull() ?: continue
				val accessToken = result.str("access_token")
				if (result.str("result") == "OK" && accessToken != null) {
					prefs.edit { putString(KEY_TOKEN, accessToken) }
					_state.value = SimklState.SignedIn
					refresh(force = true)
					return
				}
				// A fresh init response (new user_code) means this code is no longer valid: stop.
				if (result.str("user_code") != null) return
			}
		} finally {
			if (_state.value is SimklState.Pin) _state.value = currentState()
		}
	}

	suspend fun refresh(force: Boolean = false, now: Long = System.currentTimeMillis()) = mutex.withLock {
		_state.value.let { if (it !is SimklState.Pin) _state.value = currentState() }
		val clientId = config.simklClientId ?: return@withLock
		val token = token ?: return@withLock
		if (!force && now - prefs.getLong(KEY_AT, 0L) < MIN_INTERVAL_MS) return@withLock
		val headers = mapOf("simkl-api-key" to clientId, "Authorization" to "Bearer $token")
		runCatching {
			// Simkl's rule: check /sync/activities first, fetch lists only when something changed.
			val activities = Http.json.parseToJsonElement(Http.get("$API/sync/activities?client_id=$clientId&$APP", headers = headers)).jsonObject
			val all = activities.str("all")
			if (!force && all != null && all == prefs.getString(KEY_ACTIVITY, null) && _items.value.isNotEmpty()) {
				prefs.edit { putLong(KEY_AT, now) }
				return@runCatching
			}
			val paused = (Http.json.parseToJsonElement(Http.get("$API/sync/playback?client_id=$clientId&$APP", headers = headers)) as? JsonArray).orEmpty()
				.mapNotNull { it as? JsonObject }
				.mapNotNull { paused(it) }
			val watching = (Http.json.parseToJsonElement(Http.get("$API/sync/all-items/shows/watching?client_id=$clientId&$APP", headers = headers)) as? JsonObject)
				?.get("shows").let { it as? JsonArray }.orEmpty()
				.mapNotNull { it as? JsonObject }
				.mapNotNull { nextUp(it) }
			// A paused episode beats "next up" for the same show.
			val pausedShows = paused.map { it.first }.toSet()
			val merged = (paused + watching.filter { it.first !in pausedShows })
				.map { it.second }
				.sortedByDescending { it.lastEngagement }
				.take(MAX_ITEMS)
			val withArt = merged.map { item -> withArt(item) }
			cacheFile.writeText(Http.json.encodeToString(ListSerializer(Cached.serializer()), withArt.map(Cached::from)))
			prefs.edit {
				putLong(KEY_AT, now)
				all?.let { putString(KEY_ACTIVITY, it) }
			}
			_items.value = withArt
		}.onFailure { e ->
			Timber.w(e, "Simkl refresh failed")
			if (e.message?.contains("HTTP 401") == true) {
				prefs.edit { remove(KEY_TOKEN) } // token revoked: show "Connect Simkl" again
				_state.value = currentState()
			}
		}
	}

	// --- mapping (pair.first = show/movie key, to dedupe paused vs next up)

	private data class Meta(val key: String, val title: String, val type: String, val imdb: String?, val tmdb: String?, val poster: String?)

	private fun meta(obj: JsonObject?, type: String): Meta? {
		obj ?: return null
		val ids = obj["ids"] as? JsonObject
		val title = obj.str("title") ?: return null
		return Meta(
			key = ids?.str("simkl") ?: title,
			title = title,
			type = type,
			imdb = ids?.str("imdb"),
			tmdb = ids?.str("tmdb"),
			poster = obj.str("poster")?.let { "https://simkl.in/posters/${it}_m.webp" },
		)
	}

	private fun paused(o: JsonObject): Pair<String, ProgressItem>? {
		val isMovie = o.str("type") == "movie"
		val m = meta((if (isMovie) o["movie"] else o["show"]) as? JsonObject, if (isMovie) "movie" else "series") ?: return null
		val episode = o["episode"] as? JsonObject
		val ep = episode?.let { "S${it.str("season")} E${it.str("number") ?: it.str("episode")}" }
		val progress = (o.str("progress")?.toFloatOrNull() ?: 0f) / 100f
		return m.key to ProgressItem(
			key = "simkl:p:${m.key}",
			title = m.title,
			subtitle = listOfNotNull(ep, "${(progress * 100).toInt()}% watched").joinToString(", "),
			progress = progress.takeIf { it > 0f },
			artUri = m.poster,
			intentUri = nuvioIntent(m),
			lastEngagement = o.str("paused_at").toMillis(),
		)
	}

	private fun nextUp(o: JsonObject): Pair<String, ProgressItem>? {
		val next = o.str("next_to_watch") ?: return null // "S02E05"
		val m = meta(o["show"] as? JsonObject, "series") ?: return null
		val match = Regex("S(\\d+)E(\\d+)").find(next)
		val label = match?.let { "S${it.groupValues[1].toInt()} E${it.groupValues[2].toInt()}" } ?: next
		return m.key to ProgressItem(
			key = "simkl:n:${m.key}",
			title = m.title,
			subtitle = "Next up: $label",
			progress = null,
			artUri = m.poster,
			intentUri = nuvioIntent(m),
			lastEngagement = o.str("last_watched_at").toMillis(),
		)
	}

	/** Opens the title in Nuvio (its page has Resume / the next episode). */
	private fun nuvioIntent(m: Meta): String? {
		val id = m.imdb ?: m.tmdb?.let { "tmdb:$it" } ?: return null
		val uri = Uri.parse("nuvio://meta?type=${m.type}&id=${URLEncoder.encode(id, "UTF-8")}")
		return Intent(Intent.ACTION_VIEW, uri).setPackage("com.nuvio.tv").toUri(Intent.URI_INTENT_SCHEME)
	}

	/** Prefer a textless 16:9 TMDB backdrop over Simkl's portrait poster. */
	private suspend fun withArt(item: ProgressItem): ProgressItem {
		val id = item.intentUri?.let { Regex("id=([^&]+)").find(it)?.groupValues?.get(1) }
			?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: return item
		val type = if (item.intentUri?.contains("type=movie") == true) "movie" else "series"
		val backdrop = hero.backdropFor(id, type) ?: return item
		return item.copy(artUri = backdrop)
	}

	// --- cache

	@kotlinx.serialization.Serializable
	private data class Cached(
		val key: String, val title: String, val subtitle: String?, val progress: Float?,
		val artUri: String?, val intentUri: String?, val lastEngagement: Long,
	) {
		fun toItem() = ProgressItem(key, title, subtitle, progress, artUri, intentUri, lastEngagement)
		companion object {
			fun from(i: ProgressItem) = Cached(i.key, i.title, i.subtitle, i.progress, i.artUri, i.intentUri, i.lastEngagement)
		}
	}

	private fun readCache(): List<ProgressItem> = runCatching {
		if (!cacheFile.exists()) emptyList()
		else Http.json.decodeFromString(ListSerializer(Cached.serializer()), cacheFile.readText()).map { it.toItem() }
	}.getOrDefault(emptyList())

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
	private fun String?.toMillis(): Long = this?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

	companion object {
		private const val API = "https://api.simkl.com"
		private const val APP = "app-name=the-launcher&app-version=1.0"
		private const val KEY_ACTIVITY = "activity_all"
		private const val KEY_TOKEN = "token"
		private const val KEY_AT = "fetched_at"
		private const val MIN_INTERVAL_MS = 60_000L
		private const val MAX_ITEMS = 10
	}
}
