package app.thelauncher.progress

import app.thelauncher.profile.Profiles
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
 * - Refresh: on resume, at most once a minute (so it's fresh after leaving Nuvio); cached on disk. Asks what
 *   changed and reads only that; what comes next is in the [Library].
 */
class SimklRepository(context: Context, private val hero: HeroRepository) {
	private val appContext = context.applicationContext
	private val config = LauncherConfig(context)
	private val prefs = Profiles.prefs(context, "simkl")
	private val account = SimklAccount(prefs, config, onLost = ::lost)
	private val cacheFile = Profiles.file(context, "simkl_progress.json")
	private val extras = SimklExtras(appContext, account::read)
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
	val needsReconnect: Boolean get() = token != null && !account.canWrite
	private val token: String? get() = account.token

	/** Sends pauses and stops from our player to Simkl (through [ProgressOutbox]). */
	val progress: ProgressService get() = account.progress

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
					account.signedIn(Http.json.parseToJsonElement(text).jsonObject)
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

	/** The sign-in for another TV of the user's (see SetupBackup). */
	fun handOver(): JsonObject? = account.handOver()

	/** Signs in with what [handOver] gave on another TV. */
	fun takeOver(json: JsonObject): Boolean {
		val access = account.readable(json) ?: return false
		if (access == token) return true
		// The sign-in we have, renewed on another TV: everything stays, only the newer token counts.
		if (account.same(json)) {
			if (account.newer(json)) account.takeOver(json)
			return true
		}
		if (token != null) leave()
		account.takeOver(json)
		_state.value = currentState()
		background.launch { runCatching { refresh(force = true) } }
		return true
	}

	fun signOut() {
		app.thelauncher.account.SignedOut.byHand(appContext, "simkl")
		val revoke = account.revoking()
		leave()
		if (revoke != null) background.launch { runCatching { revoke() }.onFailure { app.thelauncher.diag.Diagnostics.count("simkl_revoke_fail") } }
	}

	/** Simkl ended it, not the person. */
	private fun lost() {
		app.thelauncher.account.SignedOut.byService(appContext, "simkl")
		leave()
	}

	private fun leave() {
		account.forget()
		prefs.edit { remove(KEY_PLAYBACK); remove("activity_all") }
		SimklChoices.forget(prefs)
		extras.clear()
		_items.value = emptyList()
		cacheFile.delete()
		SimklLists.clear(appContext)
		background.launch { Repos.library(appContext).clear() }
		_state.value = currentState()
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
		return account.write(if (undo) "sync/history/remove" else "sync/add-to-list", "", body)?.first in 200..299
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
		val (code, text) = account.write(if (rating > 0) "sync/ratings" else "sync/ratings/remove", "", body) ?: return false
		if (code !in 200..299) return false
		// "Not found" is also answered with success.
		val done = Http.json.parseToJsonElement(text).jsonObject.let { it["added"] ?: it["deleted"] } as? JsonObject
		return listOf("movies", "shows").any { (done?.str(it)?.toIntOrNull() ?: 0) > 0 }
	}

	private fun oauthError(body: String): String? = SimklAccount.oauthError(body)

	suspend fun refresh(force: Boolean = false, now: Long = System.currentTimeMillis()) =
		kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { refreshImpl(force, now) }

	private suspend fun refreshImpl(force: Boolean, now: Long): Unit = mutex.withLock {
		_state.value.let { if (it !is SimklState.Pin) _state.value = currentState() }
		if (config.simklClientId == null || token == null) return@withLock
		if (!force && now - prefs.getLong(KEY_AT, 0L) < MIN_INTERVAL_MS) return@withLock
		runCatching {
			SimklLists.dropCalendar(appContext)
			// Simkl's rule: check /sync/activities first, fetch lists only when something changed.
			val activities = account.read("sync/activities").jsonObject
			SimklChoices.follow(config, prefs, activities, account::read)
			val library = Repos.library(appContext)
			// Watchlist and watched titles for the hero.
			if (library.sync(activities, account::read)) hero.simklChanged()
			val before = _items.value
			val moved = listOf("playback", Library.HOLD, Library.DROPPED).joinToString("/") { Library.moments(activities, it) }
			// Cards saved by an older version (old link format) are refetched once.
			val outdated = before.any { it.key.startsWith(PAUSED) && it.intentUri?.contains("launchMode") == false }
			val fetch = force || outdated || moved != prefs.getString(KEY_PLAYBACK, null)
			val paused = if (fetch) {
				app.thelauncher.diag.Diagnostics.count("simkl_playback_read")
				(account.read("sync/playback") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::paused) }
			} else before.filter { it.key.startsWith(PAUSED) }
			val cards = row(paused, library, before, now)
			val kept = before.associateBy { it.key }
			val withArt = cards.map { item ->
				val old = kept[item.key]?.takeIf { it.intentUri == item.intentUri && it.artUri?.contains("image.tmdb.org") == true }
				when {
					// Only the picture is missing from "next up", and we have it.
					old != null && item.progress == null -> item.copy(artUri = old.artUri)
					old === item && (!untimed(item) || item.key in askedTime) -> item
					else -> completed(item)
				}
			}
			if (withArt != before) {
				keep(withArt)
				_items.value = withArt
			}
			app.thelauncher.diag.Diagnostics.gauge("progress_new_episodes", withArt.count { it.newEpisode }.toLong())
			prefs.edit { putLong(KEY_AT, now); putString(KEY_PLAYBACK, moved) }
		}.onFailure { e ->
			if (e is kotlinx.coroutines.CancellationException) throw e
			// Only the kind: a text could quote an address.
			Timber.w("Simkl refresh failed: %s", e.javaClass.simpleName)
			app.thelauncher.diag.Diagnostics.count("simkl_refresh_fail")
		}
	}

	/** What was begun, what comes next of everything being watched, and what just came out. */
	private suspend fun row(paused: List<ProgressItem>, library: Library, before: List<ProgressItem>, now: Long): List<ProgressItem> {
		fun id(item: ProgressItem) = app.thelauncher.player.Playback.card(item)?.id ?: item.key
		val entries = library.entries.value
		val aside = entries.filter { it.aside }.associateBy { it.id }
		// A begun episode beats "next up" for the same show, and the newest of several the others.
		val begun = paused.filter { aside[id(it)]?.asideSince(it.lastEngagement) != true }.sortedByDescending { it.lastEngagement }.distinctBy(::id)
		val shown = begun.map(::id).toSet()
		extras.again()
		val next = if (library.ready) {
			entries.filter { it.status == Library.WATCHING && it.type == "series" && it.next != null && it.id !in shown }
				.map { maxOf(it.at, it.moved, it.nextAt.takeIf { at -> isNew(at, now) } ?: 0L) to it }
				.sortedByDescending { it.first }.take(MAX_ITEMS)
				.map { (rank, entry) -> rank to nextUp(entry, now) }
		} else before.filter { it.key.startsWith(NEXT) && id(it) !in shown }.map { it.lastEngagement to it }
		val out = extras.premieres(entries, SimklChoices.of(prefs).premiereDays, now).filter { (entry, _) -> Repos.history(appContext).of(entry.id) == null && entry.id !in shown }.map { (entry, at) -> out(entry, at) }
		return ((begun.map { it.lastEngagement to it } + next).sortedByDescending { it.first }.take(MAX_ITEMS).map { it.second } + out).sortedByDescending { it.lastEngagement }
	}

	// --- mapping

	/** "1 h 20 min left" when it's known how long it is; never guessed. */
	private fun timeLeft(minutes: Int?, progress: Float): String? = minutes?.takeIf { it > 0 && progress > 0f }?.let { app.thelauncher.player.Playback.timeLeft((it * 60_000L * (1f - progress)).toLong()) }

	private fun paused(o: JsonObject): ProgressItem? {
		val isMovie = o.str("type") == "movie"
		// Anime has a name of its own there, and its usual season beside Simkl's.
		val anime = o["anime"] as? JsonObject
		val title = (if (isMovie) o["movie"] else o["show"]) as? JsonObject ?: anime ?: return null
		val ids = title["ids"] as? JsonObject
		val name = title.str("title") ?: return null
		val episode = o["episode"] as? JsonObject
		val season = (episode?.str("tvdb_season") ?: episode?.str("season"))?.toIntOrNull()
		val number = (episode?.str("tvdb_number") ?: episode?.str("number") ?: episode?.str("episode"))?.toIntOrNull()
		val ep = if (season != null && number != null) "S$season E$number" else null
		val progress = (o.str("progress")?.toFloatOrNull() ?: 0f) / 100f
		return ProgressItem(
			key = PAUSED + (ids?.str("simkl") ?: name),
			title = name,
			subtitle = listOfNotNull(ep, timeLeft(title.str("runtime")?.toIntOrNull(), progress)).joinToString(", ").ifEmpty { null },
			progress = progress.takeIf { it > 0f },
			artUri = poster(title.str("poster")),
			intentUri = playIntent(if (isMovie) "movie" else "series", ids?.str("imdb") ?: ids?.str("tmdb")?.let { "tmdb:$it" }, name, season, number),
			lastEngagement = o.str("paused_at").toMillis(),
		)
	}

	private suspend fun nextUp(entry: LibraryEntry, now: Long): ProgressItem {
		val (season, number) = entry.next!!.split(':').map { it.toInt() }
		val label = when (extras.finale(entry, now)) {
			SimklExtras.MID_SEASON -> nl.ndat.tvlauncher.R.string.progress_finale_mid
			SimklExtras.SEASON -> nl.ndat.tvlauncher.R.string.progress_finale_season
			SimklExtras.SERIES -> nl.ndat.tvlauncher.R.string.progress_finale_series
			else -> nl.ndat.tvlauncher.R.string.progress_next_up
		}
		return ProgressItem(
			key = NEXT + entry.simkl,
			title = entry.title,
			subtitle = app.thelauncher.designsystem.L10n.tr(label, "S$season E$number"),
			progress = null,
			artUri = poster(entry.poster),
			intentUri = playIntent("series", entry.id, entry.title, season, number),
			lastEngagement = entry.at,
			newEpisode = isNew(entry.nextAt, now),
			airedAt = entry.nextAt,
		)
	}

	/** From "plan to watch", and it has just come [at] that time: a first episode, or a film one can see at home. */
	private fun out(entry: LibraryEntry, at: Long): ProgressItem {
		val film = entry.type == "movie"
		return ProgressItem(
			key = OUT + entry.simkl,
			title = entry.title,
			subtitle = app.thelauncher.designsystem.L10n.tr(if (film) nl.ndat.tvlauncher.R.string.progress_out_film else nl.ndat.tvlauncher.R.string.progress_out_series),
			progress = null,
			artUri = poster(entry.poster),
			intentUri = playIntent(entry.type, entry.id, entry.title, 1.takeIf { !film }, 1.takeIf { !film }),
			lastEngagement = at,
			airedAt = at,
		)
	}

	private fun poster(path: String?): String? = path?.let { "https://simkl.in/posters/${it}_m.webp" }

	/** Plays (resumes) the movie or that exact episode in Nuvio, like Nuvio's own Watch Next. [id]: IMDb or "tmdb:…". */
	private fun playIntent(type: String, id: String?, title: String, season: Int?, episode: Int?): String? =
		id?.let { NuvioLinks.play(type, it, title, season, episode).toUri(Intent.URI_INTENT_SCHEME) }

	/** Asked for how long it is since the launcher started; not everything has an answer. */
	private val askedTime = mutableSetOf<String>()

	private fun keep(items: List<ProgressItem>) = cacheFile.writeText(Http.json.encodeToString(ListSerializer(Cached.serializer()), items.map(Cached::from)))

	/**
	 * What Simkl leaves out: a textless 16:9 TMDB backdrop instead of its portrait poster, and how much is left,
	 * since it only sends the share that was watched.
	 */
	private suspend fun completed(item: ProgressItem): ProgressItem {
		val id = item.intentUri?.let { Regex("S\\.contentId=([^;]+)").find(it)?.groupValues?.get(1) }
			?.let { Uri.decode(it) } ?: return item
		val type = if (item.intentUri?.contains("S.contentType=movie") == true) "movie" else "series"
		val facts = hero.factsFor(id, type)
		val pictured = facts?.first?.let { item.copy(artUri = it) } ?: item
		if (!untimed(item)) return pictured
		askedTime += item.key
		val length = runCatching { minutes(app.thelauncher.hero.HeroItem(id = id, type = type, title = item.title), item, facts?.second) }.getOrNull()
		val left = timeLeft(length, item.progress ?: 0f)
		app.thelauncher.diag.Diagnostics.count(if (left != null) "progress_time_found" else "progress_time_unknown")
		return if (left == null) pictured else pictured.copy(subtitle = listOfNotNull(item.subtitle?.ifEmpty { null }, left).joinToString(", "))
	}

	/** An episode's own length: a show's usual one would be a guess. */
	private suspend fun minutes(title: app.thelauncher.hero.HeroItem, item: ProgressItem, film: Int?): Int? {
		val titles = Repos.titles(appContext)
		if (title.type == "movie") return film ?: titles.details(title)?.minutes
		val (season, number) = EPISODE.matchEntire(item.subtitle.orEmpty())?.destructured ?: return null
		val details = titles.details(title) ?: return null
		return titles.season(details, season.toInt()).firstOrNull { it.number == number.toInt() }?.minutes
	}

	// --- cache

	@kotlinx.serialization.Serializable
	private data class Cached(
		val key: String, val title: String, val subtitle: String?, val progress: Float?,
		val artUri: String?, val intentUri: String?, val lastEngagement: Long, val airedAt: Long = 0,
	) {
		fun toItem() = ProgressItem(key, title, subtitle, progress, artUri, intentUri, lastEngagement, newEpisode = key.startsWith(NEXT) && isNew(airedAt, System.currentTimeMillis()), airedAt = airedAt)
		companion object {
			fun from(i: ProgressItem) = Cached(i.key, i.title, i.subtitle, i.progress, i.artUri, i.intentUri, i.lastEngagement, i.airedAt)
		}
	}

	private fun readCache(): List<ProgressItem> = runCatching {
		if (!cacheFile.exists()) emptyList()
		else Http.json.decodeFromString(ListSerializer(Cached.serializer()), cacheFile.readText()).map { it.toItem() }
	}.getOrDefault(emptyList())

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
	private fun String?.toMillis(): Long = this?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

	companion object {
		private const val API = SimklAccount.API
		private val APP = SimklAccount.APP
		/** How the cards' keys begin: begun, next up, and just out from "plan to watch". */
		const val PAUSED = "simkl:p:"
		const val NEXT = "simkl:n:"
		const val OUT = "simkl:w:"
		private const val KEY_PLAYBACK = "activity_playback"
		private const val NEW_FOR_MS = 7L * 24 * 60 * 60 * 1000

		internal fun isNew(airedAt: Long, now: Long): Boolean = airedAt > 0 && now - airedAt in 0..NEW_FOR_MS
		private const val KEY_AT = "fetched_at"
		private const val MIN_INTERVAL_MS = 60_000L
		private const val MAX_ITEMS = 10
		private val EPISODE = Regex("S(\\d+) E(\\d+)")

		/** It has been started, but the card can't say how much is left. */
		internal fun untimed(item: ProgressItem): Boolean = item.progress != null && (item.subtitle.isNullOrEmpty() || EPISODE.matches(item.subtitle))
	}
}
