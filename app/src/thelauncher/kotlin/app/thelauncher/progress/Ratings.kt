package app.thelauncher.progress

import android.content.Context
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File

/** The user's own ratings on Simkl, 1 to 10. Kept in a file by IMDb id, so the stars are there at once. */
object Ratings {
	private val format = MapSerializer(String.serializer(), Int.serializer())
	private fun file(context: Context) = File(context.filesDir, "simkl_ratings.json")

	fun known(context: Context): Boolean = file(context).exists()

	private fun all(context: Context): Map<String, Int> = runCatching { Http.json.decodeFromString(format, file(context).readText()) }.getOrDefault(emptyMap())

	/** 0: not rated. null: can't be rated here (not signed in to Simkl). */
	suspend fun of(context: Context, item: HeroItem): Int? = withContext(Dispatchers.IO) {
		val simkl = Repos.simkl(context)
		if (!item.id.startsWith("tt") || !simkl.progress.connected || simkl.needsReconnect) null else all(context)[item.id] ?: 0
	}

	/** What Simkl says about titles on the user's lists; null: no rating (any more). */
	@Synchronized
	fun learn(context: Context, found: Map<String, Int?>) {
		val now = all(context).toMutableMap()
		found.forEach { (id, rating) -> if (rating != null && rating in 1..10) now[id] = rating else now.remove(id) }
		runCatching { file(context).writeText(Http.json.encodeToString(format, now)) }
	}

	fun clear(context: Context) { file(context).delete() }

	/** [rating] 0 takes it back. False when Simkl didn't save it. */
	suspend fun rate(context: Context, item: HeroItem, rating: Int): Boolean {
		val saved = try {
			Repos.simkl(context).rate(item.id, item.type, rating)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			false
		}
		Diagnostics.count(if (!saved) "title_rating_fail" else if (rating == 0) "title_rating_removed" else "title_rated")
		if (saved) withContext(Dispatchers.IO) { learn(context, mapOf(item.id to rating.takeIf { it > 0 })) }
		return saved
	}
}
