package app.thelauncher.progress

import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import app.thelauncher.player.WatchHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** What is being watched, with every id we know (services match on whichever they have). */
@Serializable
data class Watching(
	val imdb: String,
	val tmdb: String? = null,
	val name: String = "",
	val year: Int? = null,
	val season: Int? = null,
	val episode: Int? = null,
	/** Seen before, and the person asked for it to count again. */
	val again: Boolean = false,
) {
	val key: String get() = "$imdb:$season:$episode"
}

/** A service that keeps track of what was watched. */
interface ProgressService {
	val id: String
	val connected: Boolean
	/** [action]: start, pause or stop. */
	suspend fun send(action: String, watching: Watching, percent: Double): Reply

	/** Set by hand. [action]: [ProgressOutbox.WATCHED], UNWATCHED, RESET, or for a whole show HOLD, DROPPED, WATCHING. [episodes] ("season:episode"): empty for a film. */
	suspend fun mark(action: String, watching: Watching, episodes: List<String>, at: Long): Reply

	enum class Reply {
		Done,
		/** Network or service trouble: again later. */
		Later,
		/** The service doesn't know the title: never again. */
		Refused,
		/** Needs a new sign-in: kept until then. */
		SignIn,
	}
}

/**
 * Gets progress to every connected service, for certain: each pause and stop is written to the TV
 * first and stays there until every service confirmed it. A film cut off by the plug is reported
 * from its last known position when the launcher next starts.
 *
 * As the services ask: one call per user action, never on a timer. "Start" only lights up "Watching
 * now", so it's sent once and never kept.
 */
class ProgressOutbox(private val file: File, private val services: List<ProgressService>, private val onMarked: (service: String) -> Unit = {}) {
	@Serializable
	private data class Entry(
		val watching: Watching,
		val percent: Double,
		val at: Long,
		/** Services that still need it. */
		val waiting: Set<String>,
		/** Still playing: not to be sent yet. */
		val live: Boolean = false,
		val action: String = "stop",
		/** For marks: "season:episode". */
		val episodes: List<String> = emptyList(),
	) {
		val isMark: Boolean get() = action in MARKS
	}

	private val format = ListSerializer(Entry.serializer())
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
	private val lock = Any()
	private val sending = Mutex()
	private var retry: Job? = null

	// A "live" entry found at process start means the last film ended without a goodbye.
	private var entries: List<Entry> = runCatching { Http.json.decodeFromString(format, file.readText()) }.getOrDefault(emptyList())
		.map { it.copy(live = false) }
		.filter { System.currentTimeMillis() - it.at < MAX_AGE_MS }

	val waiting: Int get() = synchronized(lock) { entries.count { !it.live } }

	fun started(watching: Watching, percent: Double) {
		live(watching, percent)
		scope.launch {
			sending.withLock {
				services.filter { it.connected }.forEach { s -> runCatching { s.send("start", watching, percent) } }
			}
		}
	}

	/** Position while playing: only written down, in case the end is never reported. */
	fun live(watching: Watching, percent: Double) {
		val entry = Entry(watching, percent, System.currentTimeMillis(), targets(), live = true)
		writer.launch { put(entry) }
	}

	fun paused(watching: Watching, percent: Double) { put(Entry(watching, percent, System.currentTimeMillis(), targets(), action = "pause")); flush() }

	fun stopped(watching: Watching, percent: Double) { put(Entry(watching, percent, System.currentTimeMillis(), targets())); flush() }

	/** Set by hand: takes the place of everything still waiting about the same film or episodes. */
	fun marked(watching: Watching, episodes: List<String>, action: String) {
		val entry = Entry(watching, if (action == WATCHED) 100.0 else 0.0, System.currentTimeMillis(), targets(), action = action, episodes = episodes)
		synchronized(lock) {
			entries = entries.filterNot { e ->
				e.watching.imdb == watching.imdb && when {
					episodes.isEmpty() -> e.watching.key == watching.key && e.episodes.isEmpty()
					e.isMark && e.episodes.isNotEmpty() -> episodes.containsAll(e.episodes)
					else -> "${e.watching.season}:${e.watching.episode}" in episodes
				}
			}
			if (entry.waiting.isNotEmpty()) entries = (entries + entry).takeLast(MAX)
			write()
		}
		flush()
	}

	/** Until everything so far is on the storage. */
	internal suspend fun settle() = writer.launch { }.join()

	fun clear() = synchronized(lock) { entries = emptyList(); write() }

	/** Sends what's waiting; what fails is tried again after a while, and whenever Home comes back. */
	fun flush() {
		synchronized(lock) {
			if (entries.none { !it.live }) return
			retry?.cancel()
			retry = scope.launch {
				for (wait in RETRY_MS) {
					delay(wait)
					if (sendAll()) return@launch
				}
			}
		}
	}

	private fun targets() = services.filter { it.connected }.map { it.id }.toSet()

	private fun put(entry: Entry) = synchronized(lock) {
		if (entry.waiting.isEmpty()) return@synchronized
		// Written down late: a pause or stop has already said more.
		if (entry.live && entries.any { it.watching.key == entry.watching.key && it.at > entry.at }) return@synchronized
		// Only the newest position of a title matters, but a finished watch is never overwritten.
		entries = entries.filter { it.watching.key != entry.watching.key || it.isMark || !it.live && it.percent >= WatchHistory.DONE_PERCENT && entry.percent < it.percent } + entry
		if (entries.size > MAX) entries = entries.takeLast(MAX)
		write()
	}

	/** True when nothing is left that a retry could help. */
	private suspend fun sendAll(): Boolean = sending.withLock {
		var again = false
		/** "service imdb": what comes later about a title must not overtake what is stuck. */
		val stuck = mutableSetOf<String>()
		for (entry in synchronized(lock) { entries.filter { !it.live } }) {
			for (id in entry.waiting) {
				if (synchronized(lock) { entries.none { it.watching.key == entry.watching.key && it.at == entry.at } }) break // replaced meanwhile
				val title = "$id ${entry.watching.imdb}"
				if (title in stuck) continue
				val service = services.firstOrNull { it.id == id }
				val reply = when {
					service == null -> ProgressService.Reply.Refused
					!service.connected -> ProgressService.Reply.SignIn
					else -> try {
						if (entry.isMark) service.mark(entry.action, entry.watching, entry.episodes, entry.at)
						else service.send(entry.action, entry.watching, entry.percent)
					} catch (e: kotlinx.coroutines.CancellationException) {
						throw e
					} catch (e: Exception) {
						ProgressService.Reply.Later
					}
				}
				Diagnostics.count((if (entry.isMark) "mark_sent:" else "progress_sent:") + "$id:$reply")
				if (entry.isMark && reply == ProgressService.Reply.Done) onMarked(id)
				when (reply) {
					ProgressService.Reply.Done, ProgressService.Reply.Refused -> settle(entry, id)
					ProgressService.Reply.Later -> { again = true; stuck += title }
					ProgressService.Reply.SignIn -> Unit
				}
			}
		}
		!again
	}

	private fun settle(entry: Entry, service: String) = synchronized(lock) {
		entries = entries.mapNotNull { e ->
			if (e.watching.key != entry.watching.key || e.at != entry.at) e
			else e.copy(waiting = e.waiting - service).takeIf { it.waiting.isNotEmpty() }
		}
		write()
	}

	private fun write() {
		runCatching {
			val temp = File(file.path + ".new")
			temp.writeText(Http.json.encodeToString(format, entries))
			temp.renameTo(file)
		}
	}

	companion object {
		const val FILE = "progress_outbox.json"
		/** Something may be waiting in [file]; an empty list is two signs. */
		fun waitingIn(file: File): Boolean = file.length() > 2
		const val WATCHED = "watched"
		const val UNWATCHED = "unwatched"
		const val RESET = "reset"
		/** Simkl's lists, in its own words. */
		const val HOLD = "hold"
		const val DROPPED = "dropped"
		const val WATCHING = "watching"
		private val MARKS = setOf(WATCHED, UNWATCHED, RESET, HOLD, DROPPED, WATCHING)
		private const val MAX = 200
		private const val MAX_AGE_MS = 60L * 24 * 60 * 60 * 1000
		private val RETRY_MS = listOf(0L, 25_000L, 60_000L, 300_000L, 900_000L, 1_800_000L)
	}
}

/** The body Simkl, MDBList and Trakt-style services share. */
internal fun Watching.body(percent: Double?, nested: Boolean): JsonObject = buildJsonObject {
	percent?.let { put("progress", Math.round(it * 100) / 100.0) }
	val ids = buildJsonObject {
		put("imdb", imdb)
		tmdb?.toIntOrNull()?.let { put("tmdb", it) }
	}
	put(if (season == null) "movie" else "show", buildJsonObject {
		if (name.isNotBlank()) put("title", name)
		year?.let { put("year", it) }
		put("ids", ids)
		if (nested && season != null) {
			put("season", season)
			put("episode", episode)
		}
	})
	if (!nested && season != null) put("episode", buildJsonObject { put("season", season); put("number", episode) })
}

/** Puts a whole show on another of Simkl's lists. */
internal fun Watching.listBody(to: String): JsonObject = buildJsonObject {
	put("shows", buildJsonArray {
		add(buildJsonObject {
			put("to", to)
			if (name.isNotBlank()) put("title", name)
			year?.let { put("year", it) }
			put("ids", buildJsonObject { put("imdb", imdb) })
		})
	})
}

/**
 * The body of "watched" and "not watched", the same for Simkl and MDBList. Episodes are always named one by one.
 * [simkl]: it counts anime in its own way, unless told that these are the usual seasons.
 */
internal fun Watching.markBody(episodes: List<String>, at: Long?, simkl: Boolean = false): JsonObject = buildJsonObject {
	val time = at?.let { java.time.Instant.ofEpochMilli(it).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString() }
	put(if (episodes.isEmpty()) "movies" else "shows", buildJsonArray {
		add(buildJsonObject {
			if (simkl && name.isNotBlank()) put("title", name)
			if (simkl) year?.let { put("year", it) }
			put("ids", buildJsonObject { put("imdb", imdb) })
			if (simkl && episodes.isNotEmpty()) put("use_tvdb_anime_seasons", true)
			if (episodes.isEmpty()) time?.let { put("watched_at", it) }
			else put("seasons", buildJsonArray {
				episodes.map { it.substringBefore(':').toInt() to it.substringAfter(':').toInt() }.sortedWith(compareBy({ it.first }, { it.second })).groupBy { it.first }.forEach { (season, list) ->
					add(buildJsonObject {
						put("number", season)
						put("episodes", buildJsonArray { list.forEach { (_, number) -> add(buildJsonObject { put("number", number); time?.let { put("watched_at", it) } }) } })
					})
				}
			})
		})
	})
}

/** MDBList, with the user's own API key (phone page). */
class MdbListProgress(private val config: LauncherConfig) : ProgressService {
	override val id = "mdblist"
	override val connected: Boolean get() = config.raw("mdblist_key") != null

	override suspend fun send(action: String, watching: Watching, percent: Double): ProgressService.Reply {
		val key = java.net.URLEncoder.encode(config.raw("mdblist_key").orEmpty(), "UTF-8")
		val (code, _) = Http.request(
			"POST", "https://api.mdblist.com/scrobble/$action?apikey=$key&min_progress=${WatchHistory.DONE_PERCENT}",
			body = watching.body(percent, nested = true).toString().toByteArray(), contentType = "application/json",
		)
		return reply(code)
	}

	override suspend fun mark(action: String, watching: Watching, episodes: List<String>, at: Long): ProgressService.Reply {
		// It has no such lists.
		if (action == ProgressOutbox.HOLD || action == ProgressOutbox.DROPPED || action == ProgressOutbox.WATCHING) return ProgressService.Reply.Done
		val key = java.net.URLEncoder.encode(config.raw("mdblist_key").orEmpty(), "UTF-8")
		val (path, body) = when (action) {
			ProgressOutbox.WATCHED -> "sync/watched" to watching.markBody(episodes, at)
			ProgressOutbox.UNWATCHED -> "sync/watched/remove" to watching.markBody(episodes, null)
			else -> "scrobble/clear" to watching.body(0.0, nested = true)
		}
		return reply(Http.request("POST", "https://api.mdblist.com/$path?apikey=$key", body = body.toString().toByteArray(), contentType = "application/json").first)
	}

	private fun reply(code: Int): ProgressService.Reply {
		return when (code) {
			in 200..299, 409 -> ProgressService.Reply.Done
			401, 403 -> ProgressService.Reply.SignIn
			400, 404, 422 -> ProgressService.Reply.Refused
			else -> ProgressService.Reply.Later
		}
	}
}
