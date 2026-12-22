package app.thelauncher.progress

import app.thelauncher.diag.Diagnostics
import android.content.Context
import app.thelauncher.hero.HeroItem
import app.thelauncher.net.Http
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber
import java.io.File
import java.time.OffsetDateTime

/**
 * What Simkl knows beyond Continue watching, saved to files so the hero can read them without
 * depending on [SimklRepository]:
 * - the watchlist ("Plan to watch") → hero slides "From your watchlist";
 * - what's been watched (completed movies and shows) → left out of the hero;
 * - Simkl's public episode calendar (no sign-in) → "New episode" on Continue watching.
 * Fetched only when Simkl reports a change (/sync/activities); the calendar at most every 6 h.
 */
object SimklLists {
	private const val API = "https://api.simkl.com"
	private const val CALENDAR = "https://data.simkl.in/calendar/tv.json"
	private const val CALENDAR_TTL_MS = 6 * 60 * 60 * 1000L
	private const val NEW_FOR_MS = 7L * 24 * 60 * 60 * 1000

	private fun watchlistFile(c: Context) = File(c.filesDir, "simkl_watchlist.json")
	private fun seenFile(c: Context) = File(c.filesDir, "simkl_seen.json")
	private fun calendarFile(c: Context) = File(c.filesDir, "simkl_calendar.json")

	fun watchlist(context: Context): List<HeroItem> = runCatching {
		Http.json.decodeFromString(ListSerializer(HeroItem.serializer()), watchlistFile(context).readText())
	}.getOrDefault(emptyList())

	/** IMDb ids (and "tmdb:…" ids) of everything marked watched on Simkl. */
	fun seen(context: Context): Set<String> = runCatching {
		Http.json.decodeFromString(SetSerializer(String.serializer()), seenFile(context).readText())
	}.getOrDefault(emptySet())

	fun clear(context: Context) {
		watchlistFile(context).delete()
		seenFile(context).delete()
		Ratings.clear(context)
	}

	/** Called by SimklRepository when /sync/activities changed. */
	suspend fun fetch(context: Context, clientId: String, app: String, headers: Map<String, String>, label: String) {
		runCatching {
			val plan = Http.json.parseToJsonElement(Http.get("$API/sync/all-items/plantowatch?client_id=$clientId&$app", headers = headers)) as? JsonObject
			val items = buildList {
				listOf("movies" to "movie", "shows" to "series", "anime" to "series").forEach { (list, type) ->
					(plan?.get(list) as? JsonArray).orEmpty().forEach { entry ->
						val obj = ((entry as? JsonObject)?.get(if (type == "movie") "movie" else "show") as? JsonObject) ?: return@forEach
						heroItem(obj, type, label)?.let { add(it) }
					}
				}
			}
			watchlistFile(context).writeText(Http.json.encodeToString(ListSerializer(HeroItem.serializer()), items.take(200)))
			Diagnostics.gauge("simkl_watchlist", items.size.toLong())
		}.onFailure { Diagnostics.count("simkl_watchlist_fail"); Timber.w(it, "Simkl watchlist failed") }
		runCatching {
			val seen = mutableSetOf<String>()
			val rated = mutableMapOf<String, Int?>()
			for (kind in listOf("movies", "shows", "anime")) {
				val root = Http.json.parseToJsonElement(Http.get("$API/sync/all-items/$kind/completed?client_id=$clientId&$app", headers = headers)) as? JsonObject
				(root?.get(kind) as? JsonArray).orEmpty().forEach { entry ->
					val word = if (kind == "movies") "movie" else "show"
					if (entry !is JsonObject) return@forEach
					val obj = (entry[word] as? JsonObject) ?: return@forEach
					rating(entry, word)?.let { rated += it }
					val ids = obj["ids"] as? JsonObject
					ids?.str("imdb")?.let(seen::add)
					ids?.str("tmdb")?.let { seen += "tmdb:$it" }
				}
			}
			seenFile(context).writeText(Http.json.encodeToString(SetSerializer(String.serializer()), seen))
			Ratings.learn(context, rated)
			Diagnostics.gauge("simkl_seen", seen.size.toLong())
		}.onFailure { Diagnostics.count("simkl_seen_fail"); Timber.w(it, "Simkl watched list failed") }
	}

	/** IMDb id and the user's own rating (null: none) of one entry of a Simkl list. */
	internal fun rating(entry: JsonObject, word: String): Pair<String, Int?>? =
		((entry[word] as? JsonObject)?.get("ids") as? JsonObject)?.str("imdb")?.let { it to entry.str("user_rating")?.toIntOrNull() }

	private fun heroItem(obj: JsonObject, type: String, label: String): HeroItem? {
		val ids = obj["ids"] as? JsonObject
		val imdb = ids?.str("imdb")
		val id = imdb ?: ids?.str("tmdb")?.let { "tmdb:$it" } ?: return null
		return HeroItem(
			id = id,
			type = type,
			title = obj.str("title") ?: return null,
			year = obj.str("year"),
			// TMDB art replaces this when a key is set; else Cinemeta's background by IMDb id.
			backdropUrl = imdb?.let { "https://images.metahub.space/background/medium/$it/img" },
			catalog = label,
		)
	}

	/**
	 * Marks "next up" cards whose episode aired in the last week ([ProgressItem.newEpisode]),
	 * from Simkl's public calendar (cached 6 h).
	 */
	suspend fun markNew(context: Context, items: List<ProgressItem>): List<ProgressItem> {
		if (items.none { it.key.startsWith("simkl:n:") }) return items
		val file = calendarFile(context)
		if (!file.exists() || System.currentTimeMillis() - file.lastModified() > CALENDAR_TTL_MS) {
			runCatching { file.writeText(Http.get(CALENDAR, timeoutMs = 15_000)) }.onFailure { Diagnostics.count("simkl_calendar_fail"); Timber.w(it, "Simkl calendar failed") }
		}
		val now = System.currentTimeMillis()
		// simkl show id → "S2 E5" for episodes that aired within the last week.
		val recent = runCatching {
			(Http.json.parseToJsonElement(file.readText()) as? JsonArray).orEmpty().mapNotNull { e ->
				val o = e as? JsonObject ?: return@mapNotNull null
				val at = o.str("date")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: return@mapNotNull null
				if (at > now || now - at > NEW_FOR_MS) return@mapNotNull null
				val id = (o["ids"] as? JsonObject)?.str("simkl_id") ?: return@mapNotNull null
				val ep = o["episode"] as? JsonObject ?: return@mapNotNull null
				id to "S${ep.str("season")} E${ep.str("episode")}"
			}.groupBy({ it.first }, { it.second })
		}.getOrDefault(emptyMap())
		return items.map { item ->
			val show = item.key.removePrefix("simkl:n:").takeIf { item.key.startsWith("simkl:n:") } ?: return@map item
			val isNew = recent[show].orEmpty().any { ep -> item.subtitle?.contains(ep) == true }
			if (isNew != item.newEpisode) item.copy(newEpisode = isNew) else item
		}.also { marked -> Diagnostics.gauge("progress_new_episodes", marked.count { it.newEpisode }.toLong()) }
	}

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}
