package app.thelauncher.progress

import app.thelauncher.profile.Profiles
import android.content.Context
import androidx.core.content.edit
import app.thelauncher.player.Playback

/**
 * Continue watching control (hold OK on a card):
 * - "Remove from row" hides every card of that title until it's watched again (see also [Marks.remove]).
 * - "Hide this show" hides every card with that title for good; Launcher settings →
 *   Hidden shows brings it back.
 */
object HiddenProgress {
	private const val PREFS = "hidden_progress"
	private const val KEY_SHOWS = "shows"
	private const val PREFIX_REMOVED = "removed:"
	private const val PREFIX_TITLE = "title:"

	fun filter(context: Context, items: List<ProgressItem>): List<ProgressItem> {
		val prefs = Profiles.prefs(context, PREFS)
		val shows = prefs.getStringSet(KEY_SHOWS, emptySet()).orEmpty()
		return items.filter { item ->
			item.title.lowercase() !in shows &&
				item.lastEngagement > prefs.getLong(PREFIX_REMOVED + item.key, Long.MIN_VALUE) &&
				// A begun episode gone, the same show would come back as "next up".
				item.lastEngagement > (Playback.card(item)?.let { prefs.getLong(PREFIX_TITLE + it.id, Long.MIN_VALUE) } ?: Long.MIN_VALUE)
		}
	}

	fun remove(context: Context, item: ProgressItem) {
		Profiles.prefs(context, PREFS).edit { putLong(PREFIX_REMOVED + item.key, item.lastEngagement) }
		Playback.card(item)?.let { removeTitle(context, it.id) }
	}

	/** [id]: IMDb or "tmdb:…". */
	fun removeTitle(context: Context, id: String) = Profiles.prefs(context, PREFS).edit { putLong(PREFIX_TITLE + id, System.currentTimeMillis()) }

	/** Being watched again, whatever was removed before. [simkl]: its numbers there. */
	fun back(context: Context, id: String, simkl: List<String>) = Profiles.prefs(context, PREFS).edit {
		remove(PREFIX_TITLE + id)
		(listOf("tv:$id") + simkl.flatMap { listOf(SimklRepository.PAUSED + it, SimklRepository.NEXT + it) }).forEach { remove(PREFIX_REMOVED + it) }
	}

	fun hideShow(context: Context, item: ProgressItem) = editShows(context) { it + item.title.lowercase() }

	fun hideTitle(context: Context, title: String) = editShows(context) { it + title.lowercase() }

	fun showAgain(context: Context, title: String) = editShows(context) { it - title.lowercase() }

	/** Hidden show titles (lowercase, as stored). */
	fun hiddenShows(context: Context): List<String> =
		Profiles.prefs(context, PREFS).getStringSet(KEY_SHOWS, emptySet()).orEmpty().sorted()

	private fun editShows(context: Context, change: (Set<String>) -> Set<String>) {
		val prefs = Profiles.prefs(context, PREFS)
		prefs.edit { putStringSet(KEY_SHOWS, change(prefs.getStringSet(KEY_SHOWS, emptySet()).orEmpty()).toSet()) }
	}
}
