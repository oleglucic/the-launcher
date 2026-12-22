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

/** "Watch later" on every connected service at once. */
object Watchlist {
	/** Added since the launcher started: these can be taken back, also on Simkl. */
	private val added = mutableSetOf<String>()

	private fun simkl(context: Context) = Repos.simkl(context).let { it.progress.connected && !it.needsReconnect }
	private fun mdbList(context: Context) = LauncherConfig(context).raw("mdblist_key")

	/** Reads files: not on the main thread. */
	class State(val available: Boolean, val listed: Boolean)

	suspend fun state(context: Context, item: HeroItem): State = withContext(Dispatchers.IO) {
		val listed = item.id in added || SimklLists.watchlist(context).any { it.id == item.id }
		// Simkl keeps one status per title: adding something already started would undo "watching".
		val started = Playback.resumePoint(context, item.id) != null || item.id in SimklLists.seen(context)
		State(item.id.startsWith("tt") && (simkl(context) || mdbList(context) != null) && (listed || !started), listed)
	}

	/** Returns whether the title is on the list now. */
	suspend fun toggle(context: Context, item: HeroItem, listed: Boolean): Boolean {
		// On Simkl, removing also clears the title's history: only what was added just now is taken back.
		if (listed && item.id !in added) return true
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
		if (done.none { it }) { Diagnostics.count("watchlist_fail"); return listed }
		if (listed) added -= item.id else added += item.id
		return !listed
	}

	private suspend fun quietly(block: suspend () -> Boolean): Boolean = try {
		block()
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		false
	}
}
