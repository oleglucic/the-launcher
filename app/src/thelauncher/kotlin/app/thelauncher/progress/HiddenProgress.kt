package app.thelauncher.progress

import android.content.Context
import androidx.core.content.edit

/**
 * Continue watching control (hold OK on a card):
 * - "Remove from row" hides that card until it's watched again (its last-watched time changes).
 * - "Hide this show" hides every card with that title for good; Launcher settings →
 *   Hidden shows brings it back.
 */
object HiddenProgress {
	private const val PREFS = "hidden_progress"
	private const val KEY_SHOWS = "shows"
	private const val PREFIX_REMOVED = "removed:"

	fun filter(context: Context, items: List<ProgressItem>): List<ProgressItem> {
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val shows = prefs.getStringSet(KEY_SHOWS, emptySet()).orEmpty()
		return items.filter { item ->
			item.title.lowercase() !in shows &&
				item.lastEngagement > prefs.getLong(PREFIX_REMOVED + item.key, Long.MIN_VALUE)
		}
	}

	fun remove(context: Context, item: ProgressItem) =
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putLong(PREFIX_REMOVED + item.key, item.lastEngagement) }

	fun hideShow(context: Context, item: ProgressItem) = editShows(context) { it + item.title.lowercase() }

	fun hideTitle(context: Context, title: String) = editShows(context) { it + title.lowercase() }

	fun showAgain(context: Context, title: String) = editShows(context) { it - title.lowercase() }

	/** Hidden show titles (lowercase, as stored). */
	fun hiddenShows(context: Context): List<String> =
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_SHOWS, emptySet()).orEmpty().sorted()

	private fun editShows(context: Context, change: (Set<String>) -> Set<String>) {
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		prefs.edit { putStringSet(KEY_SHOWS, change(prefs.getStringSet(KEY_SHOWS, emptySet()).orEmpty()).toSet()) }
	}
}
