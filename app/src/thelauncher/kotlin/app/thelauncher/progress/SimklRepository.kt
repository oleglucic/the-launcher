package app.thelauncher.progress

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.hero.HeroRepository
import app.thelauncher.hero.NuvioLinks
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.File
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
 * - Sign-in: Simkl AUTH V2 device flow (enter a code at simkl.com/pin); polls only while the
 *   code is on screen, until it expires. Tokens (7-day access, 180-day refresh) stay on the TV.
 * - Refresh: on resume, at most once a minute (so it's fresh after leaving Nuvio); cached on disk.
 */
class SimklRepository(context: Context, private val hero: HeroRepository) {
	private val appContext = context.applicationContext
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

	/**
	 * Signed in by a version that only asked to read: progress can't be sent until the user signs
	 * in again (Simkl gives wider access only with a new sign-in).
	 */
	val needsReconnect: Boolean get() = token != null && !canWrite
	private val canWrite: Boolean get() = prefs.getBoolean(KEY_WRITE, false)

	private val token: String? get() = prefs.getString(KEY_TOKEN, null)

	/**
	 * Simkl AUTH V2 device flow (OAuth 2.0 device grant), to read lists and send progress. Shows a code like
	 * BDWP-HQPK to enter at simkl.com/pin; polls the token endpoint at Simkl's interval until
	 * approved, expired (15 min) or cancelled (caller's scope). The device code is never shown
	 * or logged.
	 */
	suspend fun signIn() {
		val clientId = config.simklClientId ?: return
		val (status, body) = Http.postForm("$API/oauth2/device?$APP", mapOf("client_id" to clientId, "scope" to "media:read media:write"))
		check(status == 200) { "Simkl device request: HTTP $status ${oauthError(body)}" }
		val device = Http.json.parseToJsonElement(body).jsonObject
		val deviceCode = device.str("device_code") ?: error("No device code")
		val userCode = device.str("user_code") ?: error("No user code")
		val url = device.str("verification_uri") ?: "https://simkl.com/pin"
		var interval = (device.str("interval")?.toLongOrNull() ?: 5L).coerceAtLeast(5L)
		val expiresAt = System.currentTimeMillis() + (device.str("expires_in")?.toLongOrNull() ?: 900L) * 1000
		_state.value = SimklState.Pin(userCode, url)
		try {
			while (System.currentTimeMillis() < expiresAt) {
				delay(interval * 1000)
				val (code, text) = runCatching {
					Http.postForm(
						"$API/oauth2/token?$APP",
						mapOf("grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "device_code" to deviceCode, "client_id" to clientId),
					)
				}.getOrNull() ?: continue
				if (code == 200) {
					saveTokens(Http.json.parseToJsonElement(text).jsonObject)
					_state.value = SimklState.SignedIn
					refresh(force = true)
					return
				}
				when (oauthError(text)) {
					"authorization_pending" -> Unit
					"slow_down" -> interval += 5
					else -> return // expired_token, access_denied, invalid_client…: show "Connect" again
				}
			}
		} finally {
			if (_state.value is SimklState.Pin) _state.value = currentState()
		}
	}

	/** The sign-in for another TV of the user's (see SetupBackup); the refresh token doesn't rotate, so both keep working. */
	fun handOver(): JsonObject? = token?.let { access ->
		kotlinx.serialization.json.buildJsonObject {
			fun put(key: String, value: String) = put(key, kotlinx.serialization.json.JsonPrimitive(value))
			put(KEY_TOKEN, access)
			prefs.getString(KEY_REFRESH, null)?.let { put(KEY_REFRESH, it) }
			put(KEY_EXPIRES, prefs.getLong(KEY_EXPIRES, 0L).toString())
			put(KEY_WRITE, canWrite.toString())
		}
	}

	/** Signs in with what [handOver] gave on another TV. */
	fun takeOver(json: JsonObject): Boolean {
		val access = json.str(KEY_TOKEN)?.takeIf { it.isNotBlank() && it.length < 4096 } ?: return false
		if (access == token) return true
		if (token != null) signOut()
		prefs.edit {
			putString(KEY_TOKEN, access)
			json.str(KEY_REFRESH)?.takeIf { it.length < 4096 }?.let { putString(KEY_REFRESH, it) }
			putLong(KEY_EXPIRES, json.str(KEY_EXPIRES)?.toLongOrNull() ?: 0L)
			putBoolean(KEY_WRITE, json.str(KEY_WRITE) == "true")
		}
		_state.value = currentState()
		background.launch { runCatching { refresh(force = true) } }
		return true
	}

	private fun saveTokens(json: JsonObject) {
		val access = json.str("access_token") ?: error("No access token")
		val expiresIn = json.str("expires_in")?.toLongOrNull() ?: 604_800L
		prefs.edit {
			putString(KEY_TOKEN, access)
			json.str("refresh_token")?.let { putString(KEY_REFRESH, it) } // non-rotating; keep existing if absent
			putLong(KEY_EXPIRES, System.currentTimeMillis() + expiresIn * 1000)
			// Simkl drops a scope it doesn't like without an error, so only its answer counts.
			json.str("scope")?.let { putBoolean(KEY_WRITE, "media:write" in it) }
		}
	}

	/** Access tokens last 7 days; refresh a day early (refresh token: 180 days, sliding). */
	private suspend fun validToken(clientId: String): String? {
		val current = token ?: return null
		if (System.currentTimeMillis() < prefs.getLong(KEY_EXPIRES, Long.MAX_VALUE) - REFRESH_EARLY_MS) return current
		val refreshToken = prefs.getString(KEY_REFRESH, null) ?: return current
		val (code, text) = Http.postForm(
			"$API/oauth2/token?$APP",
			mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken, "client_id" to clientId),
		)
		return when {
			code == 200 -> { saveTokens(Http.json.parseToJsonElement(text).jsonObject); token }
			oauthError(text) == "invalid_grant" -> { signOut(); null } // revoked/expired: sign in again
			else -> current // network/server trouble: try the old one, retry next time
		}
	}

	fun signOut() {
		prefs.edit { remove(KEY_TOKEN); remove(KEY_REFRESH); remove(KEY_EXPIRES); remove(KEY_ACTIVITY); remove(KEY_WRITE) }
		SimklLists.clear(appContext)
		background.launch { Repos.library(appContext).clear() }
		_state.value = currentState()
	}

	/** Sends pauses and stops from our player to Simkl (through [ProgressOutbox]). */
	val progress = object : ProgressService {
		override val id = "simkl"
		override val connected: Boolean get() = token != null && config.simklClientId != null

		override suspend fun send(action: String, watching: Watching, percent: Double): ProgressService.Reply {
			return reply(write("scrobble/$action", "&min_progress=${app.thelauncher.player.WatchHistory.DONE_PERCENT}", watching.body(percent, nested = false)))
		}

		override suspend fun mark(action: String, watching: Watching, episodes: List<String>, at: Long): ProgressService.Reply = when (action) {
			ProgressOutbox.WATCHED -> reply(write("sync/history", "", watching.markBody(episodes, at)))
			// A film without its "watched" leaves Simkl's lists; of a series only these episodes are taken back.
			ProgressOutbox.UNWATCHED -> reply(write("sync/history/remove", "", watching.markBody(episodes, null)))
			else -> dropPaused(watching)
		}

		private fun reply(answer: Pair<Int, String>?): ProgressService.Reply {
			val (code, body) = answer ?: return ProgressService.Reply.SignIn
			return when {
				// 409: already marked as watched within the last hour.
				code in 200..299 || code == 409 -> ProgressService.Reply.Done
				code == 401 || code == 403 -> ProgressService.Reply.SignIn
				// One change per account every 20 s, reported as a plain 400.
				code == 400 && "RATE_LIMIT" in body -> ProgressService.Reply.Later
				code == 400 || code == 404 || code == 422 -> ProgressService.Reply.Refused
				else -> ProgressService.Reply.Later
			}
		}
	}

	/** Takes a half-watched film or episode off Simkl's "paused" list. */
	private suspend fun dropPaused(watching: Watching): ProgressService.Reply {
		val clientId = config.simklClientId ?: return ProgressService.Reply.SignIn
		if (!canWrite) return ProgressService.Reply.SignIn
		val token = validToken(clientId) ?: return ProgressService.Reply.SignIn
		val headers = mapOf("simkl-api-key" to clientId, "Authorization" to "Bearer $token")
		val (code, text) = Http.request("GET", "$API/sync/playback?client_id=$clientId&$APP", headers = headers)
		if (code == 401 || code == 403) return ProgressService.Reply.SignIn
		if (code !in 200..299) return ProgressService.Reply.Later
		val id = (Http.json.parseToJsonElement(text) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { o ->
			val ids = ((o["movie"] ?: o["show"]) as? JsonObject)?.get("ids") as? JsonObject
			val episode = o["episode"] as? JsonObject
			ids?.str("imdb") == watching.imdb && episode?.str("season")?.toIntOrNull() == watching.season &&
				(episode?.str("number") ?: episode?.str("episode"))?.toIntOrNull() == watching.episode
		}?.str("id") ?: return ProgressService.Reply.Done
		val (gone, _) = Http.request("DELETE", "$API/sync/playback/$id?client_id=$clientId&$APP", headers = headers)
		return if (gone in 200..299 || gone == 404) ProgressService.Reply.Done else ProgressService.Reply.Later
	}

	/** Its card says something the user has just changed. */
	fun forget(imdb: String) {
		_items.update { list -> list.filter { app.thelauncher.player.Playback.card(it)?.id != imdb } }
		runCatching { cacheFile.writeText(Http.json.encodeToString(ListSerializer(Cached.serializer()), _items.value.map(Cached::from))) }
	}

	private val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
	private var following: kotlinx.coroutines.Job? = null

	/** We changed something there: read the new state once, after the last of several changes. */
	@Synchronized
	fun changedByUs() {
		following?.cancel()
		following = background.launch { delay(4_000); refresh(force = true) }
	}

	/** Adds to "Plan to watch"; [undo] takes back what was added by mistake. */
	suspend fun watchlist(imdb: String, type: String, undo: Boolean): Boolean {
		val body = buildJsonObject {
			put(if (type == "movie") "movies" else "shows", buildJsonArray {
				add(buildJsonObject {
					if (!undo) put("to", "plantowatch")
					put("ids", buildJsonObject { put("imdb", imdb) })
				})
			})
		}
		return write(if (undo) "sync/history/remove" else "sync/add-to-list", "", body)?.first in 200..299
	}

	/** The user's own rating, 1 to 10; 0 takes it back. Simkl also puts a rated title on the watched list if it's on none. */
	suspend fun rate(imdb: String, type: String, rating: Int): Boolean {
		val body = buildJsonObject {
			put(if (type == "movie") "movies" else "shows", buildJsonArray {
				add(buildJsonObject {
					if (rating > 0) put("rating", rating)
					put("ids", buildJsonObject { put("imdb", imdb) })
				})
			})
		}
		val (code, text) = write(if (rating > 0) "sync/ratings" else "sync/ratings/remove", "", body) ?: return false
		if (code !in 200..299) return false
		// "Not found" is also answered with success.
		val done = Http.json.parseToJsonElement(text).jsonObject.let { it["added"] ?: it["deleted"] } as? JsonObject
		return listOf("movies", "shows").any { (done?.str(it)?.toIntOrNull() ?: 0) > 0 }
	}

	/** null: not signed in, or only allowed to read. */
	private suspend fun write(path: String, query: String, body: JsonObject): Pair<Int, String>? {
		val clientId = config.simklClientId ?: return null
		if (!canWrite) return null
		val token = validToken(clientId) ?: return null
		return Http.request(
			"POST", "$API/$path?client_id=$clientId&$APP$query",
			headers = mapOf("simkl-api-key" to clientId, "Authorization" to "Bearer $token"),
			body = body.toString().toByteArray(), contentType = "application/json",
		)
	}

	private fun oauthError(body: String): String? = runCatching { Http.json.parseToJsonElement(body).jsonObject.str("error") }.getOrNull()

	suspend fun refresh(force: Boolean = false, now: Long = System.currentTimeMillis()) =
		kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { refreshImpl(force, now) }

	private suspend fun refreshImpl(force: Boolean, now: Long) = mutex.withLock {
		_state.value.let { if (it !is SimklState.Pin) _state.value = currentState() }
		val clientId = config.simklClientId ?: return@withLock
		if (token == null) return@withLock
		if (!force && now - prefs.getLong(KEY_AT, 0L) < MIN_INTERVAL_MS) return@withLock
		val token = runCatching { validToken(clientId) }.getOrNull() ?: return@withLock
		val headers = mapOf("simkl-api-key" to clientId, "Authorization" to "Bearer $token")
		runCatching {
			// Simkl's rule: check /sync/activities first, fetch lists only when something changed.
			val activities = Http.json.parseToJsonElement(Http.get("$API/sync/activities?client_id=$clientId&$APP", headers = headers)).jsonObject
			val all = activities.str("all")
			// Cards saved by an older version (old link format) are refetched once.
			val upToDate = _items.value.all { it.intentUri == null || it.intentUri.contains("launchMode") } &&
				Repos.library(appContext).upTo(all) // else not fetched yet (new version)
			if (!force && upToDate && all != null && all == prefs.getString(KEY_ACTIVITY, null) && _items.value.isNotEmpty()) {
				prefs.edit { putLong(KEY_AT, now) }
				// Nothing new on Simkl, but fill in TMDB art for cached cards that lack it.
				if (_items.value.any { it.artUri?.contains("image.tmdb.org") != true }) {
					_items.value = _items.value.map { withArt(it) }
				}
				return@runCatching
			}
			// Watchlist and watched titles for the hero (only when Simkl reports a change).
			Repos.library(appContext).sync(activities, "client_id=$clientId&$APP", headers)
			hero.simklChanged()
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
			if (e.message?.contains("HTTP 401") == true) signOut() // revoked: show "Connect Simkl" again
		}
		// "New episode" from Simkl's public calendar (cached 6 h), also when nothing else changed.
		runCatching { SimklLists.markNew(appContext, _items.value) }.getOrNull()?.let { if (it != _items.value) _items.value = it }
	}

	// --- mapping (pair.first = show/movie key, to dedupe paused vs next up)

	private data class Meta(val key: String, val title: String, val type: String, val imdb: String?, val tmdb: String?, val poster: String?) {
		val contentId: String? get() = imdb ?: tmdb?.let { "tmdb:$it" }
	}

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

	/** "1 h 20 min left" when Simkl says how long it is; never guessed. */
	private fun timeLeft(minutes: Int?, progress: Float): String? = minutes?.takeIf { it > 0 && progress >= 0.01f }?.let { app.thelauncher.player.Playback.timeLeft((it * 60_000L * (1f - progress)).toLong()) }

	private fun paused(o: JsonObject): Pair<String, ProgressItem>? {
		val isMovie = o.str("type") == "movie"
		val m = meta((if (isMovie) o["movie"] else o["show"]) as? JsonObject, if (isMovie) "movie" else "series") ?: return null
		val episode = o["episode"] as? JsonObject
		val season = episode?.str("season")?.toIntOrNull()
		val number = (episode?.str("number") ?: episode?.str("episode"))?.toIntOrNull()
		val ep = if (season != null && number != null) "S$season E$number" else null
		val progress = (o.str("progress")?.toFloatOrNull() ?: 0f) / 100f
		return m.key to ProgressItem(
			key = "simkl:p:${m.key}",
			title = m.title,
			subtitle = listOfNotNull(ep, timeLeft(((if (isMovie) o["movie"] else o["show"]) as? JsonObject)?.str("runtime")?.toIntOrNull(), progress)).joinToString(", "),
			progress = progress.takeIf { it > 0f },
			artUri = m.poster,
			intentUri = playIntent(m, season, number),
			lastEngagement = o.str("paused_at").toMillis(),
		)
	}

	private fun nextUp(o: JsonObject): Pair<String, ProgressItem>? {
		val next = o.str("next_to_watch") ?: return null // "S02E05"
		val m = meta(o["show"] as? JsonObject, "series") ?: return null
		val match = Regex("S(\\d+)E(\\d+)").find(next)
		val season = match?.groupValues?.get(1)?.toIntOrNull()
		val number = match?.groupValues?.get(2)?.toIntOrNull()
		val label = if (season != null && number != null) "S$season E$number" else next
		return m.key to ProgressItem(
			key = "simkl:n:${m.key}",
			title = m.title,
			subtitle = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_next_up, label),
			progress = null,
			artUri = m.poster,
			intentUri = playIntent(m, season, number),
			lastEngagement = o.str("last_watched_at").toMillis(),
		)
	}

	/** Plays (resumes) the movie or that exact episode in Nuvio, like Nuvio's own Watch Next. */
	private fun playIntent(m: Meta, season: Int?, episode: Int?): String? {
		val id = m.contentId ?: return null
		return NuvioLinks.play(m.type, id, m.title, season, episode).toUri(Intent.URI_INTENT_SCHEME)
	}

	/** Prefer a textless 16:9 TMDB backdrop over Simkl's portrait poster. */
	private suspend fun withArt(item: ProgressItem): ProgressItem {
		val id = item.intentUri?.let { Regex("S\\.contentId=([^;]+)").find(it)?.groupValues?.get(1) }
			?.let { Uri.decode(it) } ?: return item
		val type = if (item.intentUri?.contains("S.contentType=movie") == true) "movie" else "series"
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
		private const val KEY_REFRESH = "refresh_token"
		private const val KEY_EXPIRES = "expires_at"
		private const val REFRESH_EARLY_MS = 24 * 60 * 60 * 1000L
		private const val KEY_AT = "fetched_at"
		private const val KEY_WRITE = "can_write"
		private const val MIN_INTERVAL_MS = 60_000L
		private const val MAX_ITEMS = 10
	}
}
