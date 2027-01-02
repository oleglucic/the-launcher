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
import nl.ndat.tvlauncher.R
import timber.log.Timber
import java.io.File

/**
 * What Simkl knows beyond Continue watching, saved to files so the hero can read them without
 * depending on [SimklRepository] (filled by [Library]):
 * - the watchlist ("Plan to watch") → hero slides "From your watchlist";
 * - what's been watched (completed movies and shows) → left out of the hero.
 */
object SimklLists {
	private fun watchlistFile(c: Context) = Profiles.file(c, "simkl_watchlist.json")
	private fun seenFile(c: Context) = Profiles.file(c, "simkl_seen.json")

	/** Older versions kept Simkl's calendar of everything for "new episode". The library says it now. */
	fun dropCalendar(c: Context) { File(c.filesDir, "simkl_calendar.json").delete() }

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
}
