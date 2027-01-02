package app.thelauncher.progress

import android.content.Context
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import app.thelauncher.player.Playback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** My list: "watch later" on every connected service at once. */
object Watchlist {
	private fun simkl(context: Context) = Repos.simkl(context).let { it.progress.connected && !it.needsReconnect }
	private fun mdbList(context: Context) = LauncherConfig(context).raw("mdblist_key")

	/** There is a service that keeps the list. Reads files: not on the main thread. */
	suspend fun on(context: Context): Boolean = withContext(Dispatchers.IO) { simkl(context) || mdbList(context) != null }

	/** [removable]: taking it off loses nothing. */
	class State(val available: Boolean, val listed: Boolean, val removable: Boolean)

	suspend fun state(context: Context, item: HeroItem): State = withContext(Dispatchers.IO) {
		val entry = Repos.library(context).entry(item.id)
		val listed = entry?.status == Library.PLANNED
		// Simkl keeps one status per title: adding something already started would undo "watching".
		val started = Playback.resumePoint(context, item.id) != null || entry?.status == Library.COMPLETED || entry?.status == Library.WATCHING || entry?.status == Library.HOLD
		State(
			available = item.id.startsWith("tt") && on(context) && (listed || !started),
			listed = listed,
			// On Simkl, removing also clears the title's history and rating.
			removable = listed && entry?.watched.isNullOrEmpty() && (Ratings.of(context, item) ?: 0) == 0,
		)
	}

	/** On the list or off it, whichever it isn't in [state]. */
	suspend fun toggle(context: Context, item: HeroItem, state: State) {
		val listed = state.listed
		if (!state.available || listed && !state.removable) return
		val done = mutableListOf<Boolean>()
		if (simkl(context)) done += quietly { Repos.simkl(context).watchlist(item.id, item.type, undo = listed) }
		mdbList(context)?.let { key ->
			val body = buildJsonObject {
				put(if (item.type == "movie") "movies" else "shows", buildJsonArray { add(buildJsonObject { put("ids", buildJsonObject { put("imdb", item.id) }) }) })
			}
			done += quietly {
				Http.request(
					"POST", "https://api.mdblist.com/watchlist/items/${if (listed) "remove" else "add"}?apikey=" + java.net.URLEncoder.encode(key, "UTF-8"),
					body = body.toString().toByteArray(), contentType = "application/json",
				).first in 200..299
			}
		}
		if (done.none { it }) { Diagnostics.count("watchlist_fail"); return }
		Diagnostics.count(if (listed) "my_list_removed" else "my_list_added")
		Repos.library(context).plan(item, !listed)
	}

	private suspend fun quietly(block: suspend () -> Boolean): Boolean = try {
		block()
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		false
	}
}
