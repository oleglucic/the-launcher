package app.thelauncher.progress

import app.thelauncher.profile.Profiles
import app.thelauncher.designsystem.L10n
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
import nl.ndat.tvlauncher.R
import timber.log.Timber
import java.io.File
import java.time.OffsetDateTime

/**
 * What Simkl knows beyond Continue watching, saved to files so the hero can read them without
 * depending on [SimklRepository] (filled by [Library]):
 * - the watchlist ("Plan to watch") → hero slides "From your watchlist";
 * - what's been watched (completed movies and shows) → left out of the hero;
 * - Simkl's public episode calendar (no sign-in) → "New episode" on Continue watching.
 * Fetched only when Simkl reports a change (/sync/activities); the calendar at most every 6 h.
 */
object SimklLists {
	private const val CALENDAR = "https://data.simkl.in/calendar/tv.json"
	private const val CALENDAR_TTL_MS = 6 * 60 * 60 * 1000L
	private const val NEW_FOR_MS = 7L * 24 * 60 * 60 * 1000

	private fun watchlistFile(c: Context) = Profiles.file(c, "simkl_watchlist.json")
	private fun seenFile(c: Context) = Profiles.file(c, "simkl_seen.json")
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

	/** What the hero needs of the library, after every change of it. */
	internal fun save(context: Context, entries: List<LibraryEntry>) = runCatching {
		val label = L10n.tr(R.string.hero_from_watchlist)
		val plan = entries.filter { it.status == Library.PLANNED }
		watchlistFile(context).writeText(Http.json.encodeToString(ListSerializer(HeroItem.serializer()), plan.take(200).map { e ->
			// TMDB art replaces this when a key is set; else Cinemeta's background by IMDb id.
			HeroItem(id = e.id, type = e.type, title = e.title, year = e.year, catalog = label, backdropUrl = e.id.takeIf { it.startsWith("tt") }?.let { "https://images.metahub.space/background/medium/$it/img" })
		}))
		val seen = entries.filter { it.status == Library.COMPLETED }
		seenFile(context).writeText(Http.json.encodeToString(SetSerializer(String.serializer()), seen.flatMap { listOfNotNull(it.id, it.tmdb?.let { t -> "tmdb:$t" }) }.toSet()))
		Diagnostics.gauge("simkl_watchlist", plan.size.toLong())
		Diagnostics.gauge("simkl_seen", seen.size.toLong())
	}.onFailure { Timber.w(it, "Simkl lists not saved") }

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
