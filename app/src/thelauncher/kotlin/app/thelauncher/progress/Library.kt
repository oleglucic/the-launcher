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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime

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
	/** The episode to watch next, once it has aired, "season:episode", and when it aired. */
	val next: String? = null,
	val nextAt: Long = 0,
	val anime: Boolean = false,
	/** Anime only, since Simkl keeps every season of it as a title of its own: the seasons watched to the end. */
	val seasons: List<Int> = emptyList(),
	/** When setl saw it change its list; 0: it was always there. */
	val moved: Long = 0,
) {
	/** Put aside: on hold or given up. */
	val aside: Boolean get() = status == Library.HOLD || status == Library.DROPPED

	/** Put aside after it was played [at] that time. */
	fun asideSince(at: Long): Boolean = aside && at <= maxOf(moved, this.at) + 60_000

	/** [key] ("season:episode") has been watched. Specials only when they were really watched. */
	fun has(key: String): Boolean = key in watched || !key.startsWith("0:") &&
		if (seasons.isEmpty()) status == Library.COMPLETED else key.substringBefore(':').toIntOrNull() in seasons

	/** Everything watched, also what Simkl doesn't name: [order] is every episode there is. */
	fun seen(order: List<String>): Set<String> = watched + order.filter(::has)
}

/**
 * The user's Simkl library, kept on the TV: everything once, afterwards only what changed (Simkl's
 * rule, see "Syncing"). Together with this TV's own history it knows what has been watched.
 */
class Library(context: Context) {
	private val appContext = context.applicationContext
	private val file = Profiles.file(appContext, "simkl_library.json")
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val mutex = Mutex()

	/** [since], [lists], [removed] and [rated]: Simkl's own times of the state we have. [v]: what is read of each title. */
	@Serializable
	private data class Saved(
		val since: String? = null, val removed: String? = null, val rated: String? = null, val entries: List<LibraryEntry> = emptyList(),
		val lists: String? = null, val v: Int = 0,
	)

	private var saved = Saved()
	private var failedAt = 0L
	private val _entries = MutableStateFlow<List<LibraryEntry>>(emptyList())
	val entries: StateFlow<List<LibraryEntry>> = _entries.asStateFlow()

	private val loading = scope.launch {
		mutex.withLock {
			saved = runCatching { Http.json.decodeFromString(Saved.serializer(), file.readText()) }.getOrDefault(Saved())
				// Saved by an older version: shown until everything has been read once more.
				.let { if (it.v == VERSION) it else it.copy(since = null) }
			_entries.value = whole(saved.entries)
		}
	}

	/** Everything has been read once, with what this version needs of it. */
	val ready: Boolean get() = saved.since != null

	/** Ids of films and whole series watched, for the small tick on posters. */
	val watched: StateFlow<Set<String>> = combine(_entries, Repos.history(appContext).items) { entries, history ->
		buildSet {
			entries.forEach { if (it.status == COMPLETED) { add(it.id); it.tmdb?.let { t -> add("tmdb:$t") } } }
			history.forEach { if (it.finished && it.item.type == "movie") add(it.item.id) }
		}
	}.stateIn(scope, SharingStarted.Lazily, emptySet())

	/**
	 * [activities]: Simkl's answer to "what changed when". [fetch] asks it for more. Only what moved is asked for: a pause
	 * somewhere moves none of the lists. True when something on "plan to watch" or among what was watched is another.
	 */
	suspend fun sync(activities: JsonObject, fetch: suspend (String) -> JsonElement): Boolean {
		loading.join()
		mutex.withLock {
			val all = activities.str("all")
			val lists = LISTS.joinToString("/") { moments(activities, it) }
			// After a failure it rests for a while: a library that can't be read must not be asked for every minute.
			if (System.currentTimeMillis() - failedAt < RETRY_AFTER_MS) return false
			val removed = moments(activities, "removed_from_list")
			val rated = moments(activities, "rated_at")
			if (saved.since != null && saved.lists == lists && saved.removed == removed && saved.rated == rated) return false
			try {
				suspend fun ask(path: String) = fetch("sync/$path") as? JsonObject
				val ratings = mutableMapOf<String, Int?>()
				val before = saved
				val now: List<LibraryEntry>
				if (before.since == null) {
					now = KINDS.flatMap { kind ->
						val answer = try {
							ask("all-items/$kind/all" + when (kind) { "movies" -> ""; "anime" -> "?$ANIME"; else -> "?$EPISODES" })
						} catch (e: CancellationException) {
							throw e
						} catch (e: Exception) {
							// Too many episodes for one answer: the lists without them.
							ask("all-items/$kind/all" + if (kind == "movies") "" else "?next_watch_info=yes")
						}
						read(answer, ratings)
					}
				} else {
					val from = "date_from=${java.net.URLEncoder.encode(before.since, "UTF-8")}"
					// The ratings have an answer of their own.
					val changed = if (lists != before.lists) read(ask("all-items?$ANIME&$from"), ratings) else emptyList()
					if (rated != before.rated) read(ask("ratings?$from"), ratings)
					val still = if (removed != before.removed) ids(ask("all-items?extended=simkl_ids_only")) else null
					now = together(changed, before.entries, still)
				}
				Ratings.learn(appContext, ratings)
				val entries = moved(now.distinctBy { it.simkl }, before.entries, System.currentTimeMillis()).sortedByDescending { it.at }
				save(Saved(all, removed, rated, entries, lists, VERSION))
				failedAt = 0
				Diagnostics.gauge("simkl_library", now.size.toLong())
				fun shelves(list: List<LibraryEntry>) = list.filter { it.status == PLANNED || it.status == COMPLETED }.map { it.status + it.simkl }.toSet()
				return shelves(entries) != shelves(before.entries)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				failedAt = System.currentTimeMillis()
				Diagnostics.count("simkl_library_fail")
				Timber.w("Simkl library failed: %s", e.javaClass.simpleName)
				return false
			}
		}
	}

	/** On another of Simkl's lists, shown at once. */
	suspend fun move(item: HeroItem, status: String) {
		loading.join()
		mutex.withLock {
			val now = System.currentTimeMillis()
			val known = saved.entries.any { it.id == item.id }
			val new = if (known) emptyList() else listOf(LibraryEntry("new:" + item.id, item.id, item.type, item.title, item.year, status = status, at = now, moved = now))
			save(saved.copy(entries = new + saved.entries.map { if (it.id == item.id) it.copy(status = status, moved = now) else it }))
		}
	}

	/** Shown at once; Simkl hears about it through [ProgressOutbox]. */
	suspend fun mark(item: HeroItem, episodes: Set<String>?, watched: Boolean, order: List<String>) {
		if (!Repos.simkl(appContext).progress.connected) return
		loading.join()
		mutex.withLock {
			val mine = saved.entries.filter { it.id == item.id }
			if (mine.size > 1 && episodes != null) {
				// Anime, one entry for every season: none of them may be lost.
				val lead = mine.maxBy { it.at }
				return@withLock save(saved.copy(entries = saved.entries.map { e ->
					when {
						e.id != item.id -> e
						watched -> if (e === lead) e.copy(watched = e.watched + episodes, next = null) else e
						episodes.none(e::has) -> e
						else -> e.copy(watched = e.seen(order) - episodes, seasons = emptyList(), status = WATCHING, next = null)
					}
				}))
			}
			val old = mine.firstOrNull()
			val new = marked(old, item, episodes, watched, order, System.currentTimeMillis())
			save(saved.copy(entries = listOfNotNull(new) + saved.entries.filter { it.id != item.id }))
		}
	}

	/** What is known about a title, by IMDb or "tmdb:" id. */
	suspend fun entry(id: String): LibraryEntry? {
		loading.join()
		return _entries.value.firstOrNull { it.id == id || it.tmdb != null && id == "tmdb:" + it.tmdb }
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
		_entries.value = whole(new.entries)
		val temp = File(file.path + ".new")
		temp.writeText(Http.json.encodeToString(Saved.serializer(), new))
		temp.renameTo(file)
		SimklLists.save(appContext, new.entries)
	}

	companion object {
		private const val EPISODES = "extended=full&include_all_episodes=original&next_watch_info=yes"
		/** With the usual seasons beside Simkl's own; the rest as in [EPISODES]. */
		private const val ANIME = "extended=full_anime_seasons&include_all_episodes=original&next_watch_info=yes"
		/** 1: with the next episode, and anime by its usual seasons. */
		private const val VERSION = 1
		private val LISTS = listOf("plantowatch", "watching", "completed", "hold", "dropped")
		private const val RETRY_AFTER_MS = 1_800_000L
		private val KINDS = listOf("movies", "shows", "anime")
		const val COMPLETED = "completed"
		const val WATCHING = "watching"
		const val PLANNED = "plantowatch"
		const val HOLD = "hold"
		const val DROPPED = "dropped"

		internal fun moments(activities: JsonObject, what: String) =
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
				val anime = kind == "anime"
				val status = entry.str("status") ?: return@mapNotNull null
				/** Simkl's own number, and the usual season and number. */
				val seen = if (film) emptyList() else entry.list("seasons").flatMap { s ->
					s.list("episodes").mapNotNull { e ->
						val season = s.str("number")?.toIntOrNull() ?: return@mapNotNull null
						val number = e.str("number")?.toIntOrNull() ?: return@mapNotNull null
						val usual = e["tvdb"] as? JsonObject
						Seen(season, number, usual?.str("season")?.toIntOrNull() ?: season, usual?.str("episode")?.toIntOrNull() ?: number)
					}
				}
				val usual = if (!anime) emptyList() else (entry["mapped_tvdb_seasons"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }
				val next = if (film) null else entry.str("next_to_watch")?.let { MARKER.find(it) }?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
				LibraryEntry(
					simkl = ids.str("simkl") ?: return@mapNotNull null,
					id = imdb ?: ids.str("tmdb")?.let { "tmdb:$it" } ?: return@mapNotNull null,
					type = if (film) "movie" else "series",
					title = o.str("title") ?: return@mapNotNull null,
					year = o.str("year"),
					poster = o.str("poster"),
					status = status,
					watched = seen.map { "${it.usualSeason}:${it.usualNumber}" }.toSet(),
					at = (entry.str("last_watched_at") ?: entry.str("added_to_watchlist_at"))?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L,
					tmdb = ids.str("tmdb"),
					next = next?.let { (season, number) -> if (anime) usual(number, seen, usual) else "$season:$number" },
					nextAt = (entry["next_to_watch_info"] as? JsonObject)?.str("date")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: 0L,
					anime = anime,
					seasons = if (status == COMPLETED) usual else emptyList(),
				)
			}
		}

		private class Seen(val season: Int, val number: Int, val usualSeason: Int, val usualNumber: Int)
		private val MARKER = Regex("S(\\d+)E(\\d+)")

		/** Simkl counts an anime from 1 in every title of its; which episode [next] is among the usual seasons follows from the one before it. */
		private fun usual(next: Int, seen: List<Seen>, seasons: List<Int>): String {
			val before = seen.filter { it.season != 0 && it.number < next }.maxByOrNull { it.number }
			return if (before != null) "${before.usualSeason}:${before.usualNumber + next - before.number}" else "${seasons.firstOrNull() ?: 1}:$next"
		}

		/** One entry for each title: an anime's seasons, each a title of its own on Simkl, put together. */
		internal fun whole(entries: List<LibraryEntry>): List<LibraryEntry> {
			val split = entries.filter { it.anime && it.type == "series" }.groupBy { it.id }.filterValues { it.size > 1 }
			if (split.isEmpty()) return entries
			val done = HashSet<String>()
			return entries.mapNotNull { e ->
				val all = split[e.id]?.takeIf { e.anime && e.type == "series" } ?: return@mapNotNull e
				if (!done.add(e.id)) return@mapNotNull null
				val lead = all.filter { it.status == WATCHING }.maxByOrNull { it.at } ?: all.maxBy { it.at }
				lead.copy(
					// One season seen to the end isn't the whole of it.
					status = if (lead.status == COMPLETED && all.any { it.status != COMPLETED }) WATCHING else lead.status,
					watched = all.flatMap { it.watched }.toSet(),
					seasons = all.flatMap { it.seasons }.distinct(),
					at = all.maxOf { it.at },
				)
			}
		}

		/** Notes when a title we knew changed its list. */
		internal fun moved(now: List<LibraryEntry>, before: List<LibraryEntry>, time: Long): List<LibraryEntry> {
			val old = before.associateBy { it.simkl }
			return now.map { e -> old[e.simkl]?.let { e.copy(moved = if (it.status == e.status) it.moved else time) } ?: e }
		}

		/** [changed] replaces what we had, also what was only noted here so far. [still]: Simkl ids left on its lists, null when nothing was removed. */
		internal fun together(changed: List<LibraryEntry>, before: List<LibraryEntry>, still: Set<String>?): List<LibraryEntry> {
			val fresh = changed.flatMap { listOf(it.simkl, it.id) }.toSet()
			// Another season of an anime has the same id and stays.
			return changed + before.filter { it.simkl !in fresh && (it.id !in fresh || it.anime) && (still == null || it.simkl in still) }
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
			val had = old?.seen(order).orEmpty()
			val has = if (watched) had + episodes else had - episodes
			val next = nextAfter(order, has)
			return when {
				has.isEmpty() -> null
				order.isNotEmpty() && has.containsAll(order) -> base.copy(status = COMPLETED, watched = has, at = now, next = null, seasons = emptyList())
				else -> base.copy(status = WATCHING, watched = has, at = now, next = next, nextAt = 0, seasons = emptyList())
			}
		}

		/** The shelves of the library, newest first: Simkl's lists and what was played on this TV. */
		fun shelf(status: String, entries: List<LibraryEntry>, history: List<Watched>): List<HeroItem> {
			val aside = entries.filter { it.aside }.associateBy { it.id }
			val open = history.filter { w -> !w.finished && aside[w.item.id]?.asideSince(w.at) != true }
			val here = when (status) {
				PLANNED, HOLD -> emptyList()
				COMPLETED -> history.filter { it.finished }
				else -> open
			}.map { it.at to it.item }
			// What this TV knows is newer than Simkl's list.
			val local = when (status) {
				PLANNED -> emptyList()
				COMPLETED, HOLD -> open
				else -> history.filter { it.finished }
			}.map { it.item.id }.toSet()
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
