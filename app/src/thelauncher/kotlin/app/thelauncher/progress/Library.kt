package app.thelauncher.progress

import app.thelauncher.profile.Profiles
import android.content.Context
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import app.thelauncher.player.Watched
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber
import java.io.File
import java.time.Instant

/** One title on the user's Simkl lists. */
@Serializable
data class LibraryEntry(
	val simkl: String,
	/** IMDb "tt…", else "tmdb:…". */
	val id: String,
	val type: String,
	val title: String,
	val year: String? = null,
	val poster: String? = null,
	/** Simkl's own words: watching, plantowatch, hold, dropped, completed. */
	val status: String,
	/** Watched episodes, "season:episode". May be empty for a series marked as watched in one go. */
	val watched: Set<String> = emptySet(),
	val at: Long = 0,
	val tmdb: String? = null,
)

/**
 * The user's Simkl library, kept on the TV: everything once, afterwards only what changed (Simkl's
 * rule, see "Syncing"). Together with this TV's own history it knows what has been watched.
 */
class Library(context: Context) {
	private val appContext = context.applicationContext
	private val file = Profiles.file(appContext, "simkl_library.json")
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val mutex = Mutex()

	/** [since], [removed] and [rated]: Simkl's own times of the state we have. */
	@Serializable
	private data class Saved(val since: String? = null, val removed: String? = null, val rated: String? = null, val entries: List<LibraryEntry> = emptyList())

	private var saved = Saved()
	private var failedAt = 0L
	private val _entries = MutableStateFlow<List<LibraryEntry>>(emptyList())
	val entries: StateFlow<List<LibraryEntry>> = _entries.asStateFlow()

	private val loading = scope.launch {
		mutex.withLock {
			saved = runCatching { Http.json.decodeFromString(Saved.serializer(), file.readText()) }.getOrDefault(Saved())
			_entries.value = saved.entries
		}
	}

	/** Ids of films and whole series watched, for the small tick on posters. */
	val watched: StateFlow<Set<String>> = combine(_entries, Repos.history(appContext).items) { entries, history ->
		buildSet {
			entries.forEach { if (it.status == COMPLETED) { add(it.id); it.tmdb?.let { t -> add("tmdb:$t") } } }
			history.forEach { if (it.finished && it.item.type == "movie") add(it.item.id) }
		}
	}.stateIn(scope, SharingStarted.Lazily, emptySet())

	/** Nothing to fetch. After a failure too, for a while: a library that can't be read must not be asked for every minute. */
	suspend fun upTo(all: String?): Boolean {
		loading.join()
		return all != null && saved.since == all || System.currentTimeMillis() - failedAt < RETRY_AFTER_MS
	}

	/** [activities]: Simkl's answer to "what changed when". */
	suspend fun sync(activities: JsonObject, query: String, headers: Map<String, String>) {
		loading.join()
		mutex.withLock {
			val all = activities.str("all")
			if (all != null && saved.since == all) return
			val removed = moments(activities, "removed_from_list")
			val rated = moments(activities, "rated_at")
			try {
				suspend fun ask(path: String) = Http.json.parseToJsonElement(Http.get("$API/sync/$path${if ('?' in path) '&' else '?'}$query", headers = headers, timeoutMs = 20_000)) as? JsonObject
				val ratings = mutableMapOf<String, Int?>()
				val before = saved
				val now: List<LibraryEntry>
				if (before.since == null) {
					now = KINDS.flatMap { kind ->
						val answer = try {
							ask("all-items/$kind/all" + if (kind == "movies") "" else "?$EPISODES")
						} catch (e: CancellationException) {
							throw e
						} catch (e: Exception) {
							// Too many episodes for one answer: the lists without them.
							ask("all-items/$kind/all")
						}
						read(answer, ratings)
					}
				} else {
					val from = "date_from=${java.net.URLEncoder.encode(before.since, "UTF-8")}"
					val changed = read(ask("all-items?$EPISODES&$from"), ratings)
					if (rated != before.rated) read(ask("ratings?$from"), ratings)
					val still = if (removed != before.removed) ids(ask("all-items?extended=simkl_ids_only")) else null
					now = together(changed, before.entries, still)
				}
				Ratings.learn(appContext, ratings)
				save(Saved(all, removed, rated, now.distinctBy { it.simkl }.sortedByDescending { it.at }))
				failedAt = 0
				Diagnostics.gauge("simkl_library", now.size.toLong())
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				failedAt = System.currentTimeMillis()
				Diagnostics.count("simkl_library_fail")
				Timber.w("Simkl library failed: %s", e.javaClass.simpleName)
			}
		}
	}

	/** Shown at once; Simkl hears about it through [ProgressOutbox]. */
	suspend fun mark(item: HeroItem, episodes: Set<String>?, watched: Boolean, order: List<String>) {
		if (!Repos.simkl(appContext).progress.connected) return
		loading.join()
		mutex.withLock {
			val old = saved.entries.firstOrNull { it.id == item.id }
			val new = marked(old, item, episodes, watched, order, System.currentTimeMillis())
			save(saved.copy(entries = listOfNotNull(new) + saved.entries.filter { it.id != item.id }))
		}
	}

	/** What is known about a title, by IMDb or "tmdb:" id. */
	suspend fun entry(id: String): LibraryEntry? {
		loading.join()
		return saved.entries.firstOrNull { it.id == id || it.tmdb != null && id == "tmdb:" + it.tmdb }
	}

	/** On or off My list, shown at once. The services were told by [Watchlist]. */
	fun plan(item: HeroItem, on: Boolean) {
		scope.launch {
			loading.join()
			mutex.withLock { save(saved.copy(entries = planned(saved.entries, item, on, System.currentTimeMillis()))) }
		}
	}

	suspend fun clear() {
		loading.join()
		mutex.withLock { saved = Saved(); failedAt = 0; _entries.value = emptyList(); file.delete() }
	}

	private fun save(new: Saved) {
		saved = new
		_entries.value = new.entries
		val temp = File(file.path + ".new")
		temp.writeText(Http.json.encodeToString(Saved.serializer(), new))
		temp.renameTo(file)
		SimklLists.save(appContext, new.entries)
	}

	companion object {
		private const val API = "https://api.simkl.com"
		private const val EPISODES = "extended=full&include_all_episodes=original"
		private const val RETRY_AFTER_MS = 1_800_000L
		private val KINDS = listOf("movies", "shows", "anime")
		const val COMPLETED = "completed"
		const val WATCHING = "watching"
		const val PLANNED = "plantowatch"

		private fun moments(activities: JsonObject, what: String) =
			listOf("movies", "tv_shows", "anime").joinToString("|") { (activities[it] as? JsonObject)?.str(what).orEmpty() }

		private fun ids(answer: JsonObject?): Set<String> = KINDS.flatMap { kind ->
			answer.list(kind).mapNotNull { ((it["movie"] ?: it["show"]) as? JsonObject)?.let { o -> (o["ids"] as? JsonObject)?.str("simkl") } }
		}.toSet()

		internal fun read(answer: JsonObject?, ratings: MutableMap<String, Int?>): List<LibraryEntry> = KINDS.flatMap { kind ->
			answer.list(kind).mapNotNull { entry ->
				val film = kind == "movies" || entry.str("anime_type") == "movie"
				val o = (entry["movie"] ?: entry["show"]) as? JsonObject ?: return@mapNotNull null
				val ids = o["ids"] as? JsonObject ?: return@mapNotNull null
				val imdb = ids.str("imdb")
				if (imdb != null && "user_rating" in entry) ratings[imdb] = entry.str("user_rating")?.toIntOrNull()
				LibraryEntry(
					simkl = ids.str("simkl") ?: return@mapNotNull null,
					id = imdb ?: ids.str("tmdb")?.let { "tmdb:$it" } ?: return@mapNotNull null,
					type = if (film) "movie" else "series",
					title = o.str("title") ?: return@mapNotNull null,
					year = o.str("year"),
					poster = o.str("poster"),
					status = entry.str("status") ?: return@mapNotNull null,
					watched = if (film) emptySet() else entry.list("seasons").flatMap { s ->
						s.list("episodes").mapNotNull { e -> (s.str("number") ?: return@mapNotNull null) + ":" + (e.str("number") ?: return@mapNotNull null) }
					}.toSet(),
					at = (entry.str("last_watched_at") ?: entry.str("added_to_watchlist_at"))?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L,
					tmdb = ids.str("tmdb"),
				)
			}
		}

		/** [changed] replaces what we had, also what was only noted here so far. [still]: Simkl ids left on its lists, null when nothing was removed. */
		internal fun together(changed: List<LibraryEntry>, before: List<LibraryEntry>, still: Set<String>?): List<LibraryEntry> {
			val fresh = changed.flatMap { listOf(it.simkl, it.id) }.toSet()
			return changed + before.filter { it.simkl !in fresh && it.id !in fresh && (still == null || it.simkl in still) }
		}

		internal fun planned(entries: List<LibraryEntry>, item: HeroItem, on: Boolean, now: Long): List<LibraryEntry> {
			val others = entries.filter { it.id != item.id }
			if (!on) return others
			val old = entries.firstOrNull { it.id == item.id } ?: LibraryEntry("new:" + item.id, item.id, item.type, item.title, item.year, status = PLANNED)
			return listOf(old.copy(status = PLANNED, at = now)) + others
		}

		/** [episodes] null: a film. null when nothing of the title has been watched any more. */
		internal fun marked(old: LibraryEntry?, item: HeroItem, episodes: Set<String>?, watched: Boolean, order: List<String>, now: Long): LibraryEntry? {
			val base = old ?: LibraryEntry("new:" + item.id, item.id, item.type, item.title, item.year, status = WATCHING)
			if (episodes == null) return if (watched) base.copy(status = COMPLETED, at = now) else null
			// Watched in one go: every episode counts, even when Simkl doesn't list them.
			val had = if (old?.status == COMPLETED) old.watched + order else old?.watched.orEmpty()
			val has = if (watched) had + episodes else had - episodes
			return when {
				has.isEmpty() -> null
				order.isNotEmpty() && has.containsAll(order) -> base.copy(status = COMPLETED, watched = has, at = now)
				else -> base.copy(status = WATCHING, watched = has, at = now)
			}
		}

		/** The three shelves of the library, newest first: Simkl's lists and what was played on this TV. */
		fun shelf(status: String, entries: List<LibraryEntry>, history: List<Watched>): List<HeroItem> {
			val here = when (status) {
				PLANNED -> emptyList()
				COMPLETED -> history.filter { it.finished }
				else -> history.filter { !it.finished }
			}.map { it.at to it.item }
			// What this TV knows is newer than Simkl's list.
			val local = history.filter { it.finished == (status != COMPLETED) }.map { it.item.id }.toSet().takeIf { status != PLANNED }.orEmpty()
			val there = entries.filter { it.status == status && it.id !in local }.map { it.at to it.toItem() }
			return (here + there).sortedByDescending { it.first }.map { it.second }.distinctBy { it.type + it.id }
		}

		private fun LibraryEntry.toItem() = HeroItem(
			id = id, type = type, title = title, year = year,
			posterUrl = poster?.let { "https://simkl.in/posters/${it}_m.webp" } ?: "https://images.metahub.space/poster/small/$id/img".takeIf { id.startsWith("tt") },
			backdropUrl = "https://images.metahub.space/background/medium/$id/img".takeIf { id.startsWith("tt") },
		)

		private fun JsonObject?.list(key: String): List<JsonObject> = (this?.get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
		private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
	}
}
