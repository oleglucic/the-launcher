package app.thelauncher.progress

import android.content.Context
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.player.Playback
import app.thelauncher.player.WatchHistory
import app.thelauncher.player.Watched
import app.thelauncher.title.TitleDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Watched" and "not watched", set by hand. It counts on this TV at once and reaches every connected
 * service through [ProgressOutbox], also when the internet is away right now.
 */
object Marks {
	/** What has been watched of a title, from this TV and from Simkl. */
	class State(private val mine: Watched?, private val entry: LibraryEntry?) {
		val film: Boolean get() = mine?.finished == true || entry?.status == Library.COMPLETED
		val any: Boolean get() = !mine?.done.isNullOrEmpty() || !entry?.watched.isNullOrEmpty() || entry?.status == Library.COMPLETED

		/** "season:episode". Specials only when they were really watched. */
		fun episode(key: String): Boolean = mine?.done?.contains(key) == true || entry?.has(key) == true
	}

	fun state(id: String, history: List<Watched>, entries: List<LibraryEntry>) =
		State(history.firstOrNull { it.item.id == id }, entries.firstOrNull { it.id == id })

	suspend fun film(context: Context, item: HeroItem, watched: Boolean) = withContext(Dispatchers.IO) {
		if (!item.id.startsWith("tt")) return@withContext
		Diagnostics.count(if (watched) "mark_film" else "mark_film_undone")
		if (watched) Repos.history(context).markFilm(item) else Repos.history(context).remove(item.id)
		Repos.library(context).mark(item, null, watched, emptyList())
		Repos.simkl(context).forget(item.id)
		Repos.outbox(context).marked(watching(item), emptyList(), if (watched) ProgressOutbox.WATCHED else ProgressOutbox.UNWATCHED)
	}

	/** [episodes]: "season:episode". */
	suspend fun episodes(context: Context, details: TitleDetails, episodes: Set<String>, watched: Boolean) = withContext(Dispatchers.IO) {
		val item = details.item
		if (!item.id.startsWith("tt") || episodes.isEmpty()) return@withContext
		Diagnostics.count(if (watched) "mark_episodes" else "mark_episodes_undone")
		val order = details.order
		val entry = Repos.library(context).entries.value.firstOrNull { it.id == item.id }
		val elsewhere = entry?.seen(order).orEmpty()
		Repos.history(context).markEpisodes(item, episodes, watched, order, elsewhere)
		Repos.library(context).mark(item, episodes, watched, order)
		Repos.simkl(context).forget(item.id)
		Repos.outbox(context).marked(watching(item), episodes.toList(), if (watched) ProgressOutbox.WATCHED else ProgressOutbox.UNWATCHED)
	}

	/** A film, or every episode of a series: from the menu of a poster, where only the title is known. */
	suspend fun title(context: Context, given: HeroItem, watched: Boolean) {
		val details = Repos.titles(context).details(given) ?: TitleDetails(given)
		if (details.item.type == "movie") film(context, details.item, watched) else episodes(context, details, details.order.toSet(), watched)
	}

	/** Started but not finished: back to the beginning, as if it had never been opened. */
	private suspend fun reset(context: Context, item: HeroItem, season: Int?, episode: Int?) = withContext(Dispatchers.IO) {
		Diagnostics.count("mark_reset")
		Repos.history(context).reset(item.id, season, episode)
		Repos.simkl(context).forget(item.id)
		Repos.outbox(context).marked(watching(item).copy(season = season, episode = episode), emptyList(), ProgressOutbox.RESET)
	}

	/** From the menu of a Continue watching card: the film or episode it shows (see [undoes]). */
	suspend fun card(context: Context, progress: ProgressItem, watched: Boolean) {
		val card = Playback.card(progress) ?: return
		val given = HeroItem(id = card.id, type = card.type, title = progress.title)
		val details = Repos.titles(context).details(given) ?: TitleDetails(given)
		val item = details.item
		if (!item.id.startsWith("tt")) return
		val s = card.season
		val e = card.episode
		when {
			!watched && progress.progress != null -> reset(context, item, s, e)
			s == null || e == null -> if (item.type == "movie") film(context, item, watched)
			watched -> episodes(context, details, setOf("$s:$e"), true)
			else -> undoes(progress, card)?.let { (season, episode) -> episodes(context, details, setOf("$season:$episode"), false) }
		}
	}

	/** What "not watched" means on a card: the started episode, or for "Next up" the one before it. */
	fun undoes(progress: ProgressItem, card: Playback.Card): Pair<Int, Int>? {
		val s = card.season ?: return null
		val e = card.episode ?: return null
		return if (progress.progress != null) s to e else (s to e - 1).takeIf { e > 1 }
	}

	/** Simkl is connected and takes changes: only it has lists for a show that is put aside. */
	fun canMove(context: Context): Boolean = Repos.simkl(context).let { it.progress.connected && !it.needsReconnect }

	/** A whole show on hold, given up, or being watched again ([Library]'s words). Only ever by hand. */
	suspend fun move(context: Context, item: HeroItem, to: String) = withContext(Dispatchers.IO) {
		if (!item.id.startsWith("tt")) return@withContext
		Diagnostics.count("show_moved:$to")
		if (to == Library.WATCHING) HiddenProgress.back(context, item.id, Repos.library(context).entries.value.filter { it.id == item.id }.map { it.simkl })
		else {
			takeOff(context, item)
			HiddenProgress.removeTitle(context, item.id)
		}
		Repos.library(context).move(item, to)
		Repos.outbox(context).marked(watching(item), emptyList(), to)
	}

	/** Continue watching without it, on Simkl too. Its place stays on this TV. */
	suspend fun remove(context: Context, progress: ProgressItem) = withContext(Dispatchers.IO) {
		val card = Playback.card(progress)?.takeIf { it.id.startsWith("tt") } ?: return@withContext
		if (progress.progress != null) takeOff(context, HeroItem(id = card.id, type = card.type, title = progress.title))
	}

	/** What Simkl keeps of a film or episode that was begun. */
	private fun takeOff(context: Context, item: HeroItem) {
		val begun = Playback.resumePoint(context, item.id)?.takeIf { it.started }
		Repos.simkl(context).forget(item.id)
		if (begun != null) Repos.outbox(context).marked(watching(item).copy(season = begun.season, episode = begun.episode), emptyList(), ProgressOutbox.RESET)
	}

	private fun watching(item: HeroItem) = Watching(item.id, name = item.title, year = item.year?.take(4)?.toIntOrNull())
}

/** The next episode after the last one watched, in the order they aired. null: everything is watched. */
internal fun nextAfter(order: List<String>, seen: Set<String>): String? = order.getOrNull(order.indexOfLast { it in seen } + 1)

internal fun WatchHistory.Companion.marked(old: Watched?, item: HeroItem, episodes: Set<String>, watched: Boolean, order: List<String>, elsewhere: Set<String>, now: Long): Watched? {
	val done = if (watched) old?.done.orEmpty() + episodes else old?.done.orEmpty() - episodes
	val seen = done + if (watched) elsewhere else elsewhere - episodes
	if (seen.isEmpty()) return null
	// In the middle of another episode: that stays where it is.
	if (old != null && old.positionMs > 0 && "${old.season}:${old.episode}" !in episodes) return old.copy(done = done)
	// Only specials: they don't move the story along.
	if (seen.none { it in order }) return old?.copy(done = done) ?: Watched(item, at = now, done = done, finished = true)
	val next = nextAfter(order, seen)
	val (s, e) = (next ?: order.last()).split(':').map { it.toInt() }
	return Watched(item, s, e, at = now, done = done, finished = next == null)
}
