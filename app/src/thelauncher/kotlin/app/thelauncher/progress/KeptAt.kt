package app.thelauncher.progress

import app.thelauncher.profile.Profiles
import android.content.Context
import androidx.compose.runtime.mutableLongStateOf
import androidx.core.content.edit
import app.thelauncher.designsystem.L10n
import app.thelauncher.home.Repos
import app.thelauncher.player.WatchHistory
import app.thelauncher.player.Watched
import nl.ndat.tvlauncher.R

/**
 * "kept at 41:12" on the card of what was stopped last. It waits until the row has been open once since,
 * because Continue watching isn't in sight when Home opens. Main thread.
 */
object KeptAt {
	/** When the stop was that has been told already; -1: not read yet. */
	private val told = mutableLongStateOf(-1L)
	private fun prefs(context: Context) = Profiles.prefs(context, "kept_at")

	fun told(context: Context): Long {
		if (told.longValue < 0) told.longValue = prefs(context).getLong("told", 0)
		return told.longValue
	}

	/** What to tell on the first card of [items], if anything. */
	fun of(context: Context, items: List<ProgressItem>): Watched? {
		val first = items.firstOrNull() ?: return null
		val last = Repos.history(context).items.value.firstOrNull() ?: return null
		return last.takeIf { first.key == "tv:" + it.item.id && it.at > told(context) && halfway(it, System.currentTimeMillis()) }
	}

	fun tell(context: Context, w: Watched) {
		if (w.at <= told(context)) return
		told.longValue = w.at
		prefs(context).edit { putLong("told", w.at) }
	}

	fun text(w: Watched): String =
		listOfNotNull(w.season?.let { "S$it E${w.episode}" }, L10n.tr(R.string.progress_kept_at, app.thelauncher.media.time(w.positionMs))).joinToString(", ")

	internal fun halfway(w: Watched, now: Long): Boolean =
		!w.finished && w.positionMs > 0 && w.fraction * 100 < WatchHistory.DONE_PERCENT && now - w.at < 7 * 24 * 3_600_000L
}
