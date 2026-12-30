package app.thelauncher.player

import app.thelauncher.profile.Profiles
import android.content.Context
import androidx.compose.runtime.Immutable
import app.thelauncher.hero.HeroItem
import app.thelauncher.net.Http
import app.thelauncher.progress.marked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** Where a film or series was left. For a series: the episode to play next and its position. */
@Immutable
@Serializable
data class Watched(
	val item: HeroItem,
	val season: Int? = null,
	val episode: Int? = null,
	val positionMs: Long = 0,
	val durationMs: Long = 0,
	val at: Long = 0,
	/** Finished episodes, "season:episode". */
	val done: Set<String> = emptySet(),
	/** Nothing left to continue. */
	val finished: Boolean = false,
) {
	val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/** Everything played in our player, on this TV only (never in Android's cloud backup). */
class WatchHistory(context: Context) {
	private val file = Profiles.file(context, "watch_history.json")
	private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
	private val format = ListSerializer(Watched.serializer())
	private val _items = MutableStateFlow(runCatching { Http.json.decodeFromString(format, file.readText()) }.getOrDefault(emptyList()))
	/** Newest first. */
	val items: StateFlow<List<Watched>> = _items.asStateFlow()

	fun of(imdb: String): Watched? = _items.value.firstOrNull { it.item.id == imdb }

	fun save(item: HeroItem, season: Int?, episode: Int?, positionMs: Long, durationMs: Long) = change(item) { old ->
		Watched(slim(item), season, episode, positionMs, durationMs, System.currentTimeMillis(), old?.done.orEmpty())
	}

	/** Watched to the end; [next] is the episode that follows, if there is one. */
	fun finish(item: HeroItem, season: Int?, episode: Int?, next: Pair<Int, Int>?) = change(item) { old ->
		val done = old?.done.orEmpty() + (if (season != null) setOf("$season:$episode") else emptySet())
		Watched(slim(item), next?.first ?: season, next?.second ?: episode, 0, 0, System.currentTimeMillis(), done, finished = next == null)
	}

	fun markFilm(item: HeroItem) = change(item) { Watched(slim(item), at = System.currentTimeMillis(), finished = true) }

	/** [elsewhere]: episodes another service knows as watched. */
	fun markEpisodes(item: HeroItem, episodes: Set<String>, watched: Boolean, order: List<String>, elsewhere: Set<String>) {
		_items.update { list ->
			val new = marked(list.firstOrNull { it.item.id == item.id }, slim(item), episodes, watched, order, elsewhere, System.currentTimeMillis())
			(listOfNotNull(new) + list.filter { it.item.id != item.id }).take(MAX)
		}
		write()
	}

	/** Forgets how far a film or episode got; a series goes on from the same episode, if any was watched. */
	fun reset(imdb: String, season: Int?, episode: Int?) {
		_items.update { list ->
			list.mapNotNull { w ->
				if (w.item.id != imdb || w.season != season || w.episode != episode) w
				else w.copy(positionMs = 0, durationMs = 0, at = System.currentTimeMillis()).takeIf { it.done.isNotEmpty() }
			}
		}
		write()
	}

	fun remove(imdb: String) { _items.update { list -> list.filter { it.item.id != imdb } }; write() }

	fun clear() { _items.value = emptyList(); write() }

	private fun change(item: HeroItem, make: (Watched?) -> Watched) {
		_items.update { list -> (listOf(make(list.firstOrNull { it.item.id == item.id })) + list.filter { it.item.id != item.id }).take(MAX) }
		write()
	}

	/** Until everything so far is on the storage. */
	internal suspend fun settle() = io.launch { }.join()

	private fun write() {
		io.launch {
			runCatching {
				// Swapped in whole: pulling the plug mid-write must not lose the history.
				val temp = File(file.path + ".new")
				temp.writeText(Http.json.encodeToString(format, _items.value))
				temp.renameTo(file)
			}
		}
	}

	private fun slim(item: HeroItem) = item.copy(description = null, catalog = null, watchOn = null)

	companion object {
		private const val MAX = 300
		/** Counts as watched from here (credits); also sent to Simkl and MDBList so all agree. */
		const val DONE_PERCENT = 90
	}
}
