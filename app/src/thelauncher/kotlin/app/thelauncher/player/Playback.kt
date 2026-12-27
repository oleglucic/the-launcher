package app.thelauncher.player

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Immutable
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.L10n
import app.thelauncher.hero.HeroItem
import app.thelauncher.hero.NuvioLinks
import app.thelauncher.home.Repos
import app.thelauncher.progress.ProgressItem
import app.thelauncher.title.TitleDetails
import nl.ndat.tvlauncher.R

/** Where Play continues. Either the exact position (this TV) or a share of the length (Simkl). */
@Immutable
data class ResumePoint(val season: Int?, val episode: Int?, val positionMs: Long, val fraction: Float, val at: Long) {
	/** False for "next up": the episode is known, but it hasn't been started. */
	val started: Boolean get() = positionMs > 0 || fraction > 0f
}

/** The one place that decides whether our player is used, and where it starts. */
object Playback {
	/** TorBox connected and at least one stream addon: Play and Info are ours everywhere. */
	fun ready(context: Context): Boolean = Repos.torBox(context).signedIn && LauncherConfig(context).streamAddons.isNotEmpty()

	/** Only the title is known yet: asks the sources already. A series: where it was left, else its first episode. */
	fun headStart(context: Context, item: HeroItem) {
		if (!ready(context) || !item.id.startsWith("tt")) return
		val resume = resumePoint(context, item.id)
		// Watched elsewhere: which episode is next is only known with the list of episodes.
		if (item.type != "movie" && resume?.season == null && marks(context, item.id).any) return
		val next = episodeToPlay(TitleDetails(item), resume)
		Repos.streamFinder(context).headStart(app.thelauncher.stream.Title(item.id, next?.first, next?.second))
	}

	fun marks(context: Context, id: String) = app.thelauncher.progress.Marks.state(id, Repos.history(context).items.value, Repos.library(context).entries.value)

	/** Looks up what Play would start for [details], so its answer is waiting. */
	fun lookAhead(context: Context, details: TitleDetails, season: Int? = null, episode: Int? = null) {
		if (!ready(context) || !details.item.id.startsWith("tt")) return
		val next = if (season != null && episode != null) season to episode else episodeToPlay(details, resumePoint(context, details.item.id), marks(context, details.item.id)::episode)
		Repos.streamFinder(context).lookAhead(app.thelauncher.stream.Title(details.item.id, next?.first, next?.second, details.minutes, details.original))
	}

	/** What a Continue watching card stands for, read from its link to Nuvio. */
	class Card(val id: String, val type: String, val season: Int?, val episode: Int?)

	/** Reading a link costs a little and this is asked on every hero slide. */
	private val cards = android.util.LruCache<String, Card>(100)

	fun card(item: ProgressItem): Card? {
		val uri = item.intentUri ?: return null
		return cards.get(uri) ?: read(uri)?.also { cards.put(uri, it) }
	}

	private fun read(uri: String): Card? {
		val intent = runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return null
		val id = intent.getStringExtra("contentId") ?: return null
		fun number(key: String) = intent.getIntExtra(key, -1).takeIf { it >= 0 }
		val type = if (intent.getStringExtra("contentType") == "movie") "movie" else "series"
		return Card(id, type, number("season").takeIf { type == "series" }, number("episode").takeIf { type == "series" })
	}

	/** Address of a picture from the very episode a card is about; null for films and titles without an IMDb id. */
	fun still(item: ProgressItem): String? = card(item)?.let { still(it.id, it.season, it.episode) }

	internal fun still(id: String, season: Int?, episode: Int?): String? =
		if (id.startsWith("tt") && season != null && episode != null) "https://episodes.metahub.space/$id/$season/$episode/w500.jpg" else null

	/** Continue watching: this TV's own history and [others], one card per title, the newest wins. */
	fun merge(history: List<Watched>, others: List<ProgressItem>): List<ProgressItem> {
		if (history.isEmpty()) return others
		val ids = others.associateWith { card(it)?.id }
		// A minute's grace: what we sent to Simkl ourselves comes back slightly newer.
		val mine = history.filter { w -> others.none { ids[it] == w.item.id && it.lastEngagement > w.at + 60_000 } }
		val covered = mine.map { it.item.id }.toSet()
		return (mine.filter { !it.finished }.map(::row) + others.filter { ids[it] !in covered }).sortedByDescending { it.lastEngagement }
	}

	/** [history] without started films and episodes that Simkl says were watched later, somewhere else. */
	fun stillOpen(history: List<Watched>, library: List<app.thelauncher.progress.LibraryEntry>): List<Watched> {
		val entries = library.associateBy { it.id }
		return history.filterNot { w ->
			val entry = entries[w.item.id] ?: return@filterNot false
			!w.finished && w.positionMs > 0 && entry.at > w.at + 60_000 &&
				(entry.status == app.thelauncher.progress.Library.COMPLETED || "${w.season}:${w.episode}" in entry.watched)
		}
	}

	/** "2 h 37 min left". */
	fun timeLeft(ms: Long): String = L10n.tr(R.string.media_left, app.thelauncher.designsystem.Durations.minutes((ms / 60_000).toInt().coerceAtLeast(1)))

	/** Not taken off Continue watching by hand. */
	fun onRow(context: Context, w: Watched): Boolean = app.thelauncher.progress.HiddenProgress.filter(context, listOf(row(w))).isNotEmpty()

	/** How long what Play starts now will take; null when its length isn't known. [minutes]: of the whole film or that episode. */
	fun leftMs(context: Context, id: String, minutes: Int?): Long? {
		val resume = resumePoint(context, id)
		val mine = Repos.history(context).of(id)
		if (resume != null && resume.positionMs > 0 && mine != null && mine.durationMs > 0) return mine.durationMs - mine.positionMs
		return minutes?.let { (it * 60_000L * (1f - (resume?.fraction ?: 0f))).toLong() }
	}

	private fun row(w: Watched): ProgressItem {
		val label = if (w.season != null) "S${w.season} E${w.episode}" else null
		val started = w.positionMs > 0
		return ProgressItem(
			key = "tv:${w.item.id}",
			title = w.item.title,
			subtitle = if (started) listOfNotNull(label, timeLeft(w.durationMs - w.positionMs)).joinToString(", ") else label?.let { L10n.tr(R.string.progress_next_up, it) },
			progress = w.fraction.takeIf { started },
			artUri = w.item.backdropUrl,
			intentUri = NuvioLinks.play(w.item.type, w.item.id, w.item.title, w.season, w.episode).toUri(Intent.URI_INTENT_SCHEME),
			lastEngagement = w.at,
		)
	}

	/** Newest of this TV's own history and Simkl; null: from the beginning. */
	fun resumePoint(context: Context, id: String): ResumePoint? {
		val mine = Repos.history(context).of(id)
		val fromSimkl = Repos.simkl(context).items.value.firstNotNullOfOrNull { item ->
			card(item)?.takeIf { it.id == id }?.let { ResumePoint(it.season, it.episode, 0, item.progress ?: 0f, item.lastEngagement) }
		}
		val local = mine?.let { ResumePoint(it.season, it.episode, it.positionMs, it.fraction, it.at) }
		return when {
			mine == null -> fromSimkl
			// What we sent to Simkl ourselves comes back a moment newer, but less exact.
			fromSimkl != null && fromSimkl.at > mine.at + 60_000 && !(fromSimkl.season == mine.season && fromSimkl.episode == mine.episode && kotlin.math.abs(fromSimkl.fraction - mine.fraction) < 0.02f) -> fromSimkl
			mine.finished -> null
			else -> local
		}
	}

	/** The episode Play starts for a series: where it was left, else the one after the last [seen] ("season:episode"), else the very first. */
	fun episodeToPlay(details: TitleDetails, resume: ResumePoint?, seen: (String) -> Boolean = { false }): Pair<Int, Int>? = when {
		details.item.type == "movie" -> null
		resume?.season != null && resume.episode != null -> resume.season to resume.episode
		else -> details.order.let { order -> order.indexOfLast(seen).takeIf { it >= 0 }?.let { order.getOrNull(it + 1) } }?.split(':')?.let { (s, e) -> s.toInt() to e.toInt() }
			?: details.episodes.filter { it.season > 0 }.minWithOrNull(compareBy({ it.season }, { it.number }))?.let { it.season to it.number } ?: (1 to 1)
	}

	/**
	 * Plays [item], continuing where it was left unless [fromStart]. Without an episode a series
	 * continues with the right one. [pick]: a version chosen by hand.
	 */
	fun intent(context: Context, item: HeroItem, season: Int? = null, episode: Int? = null, fromStart: Boolean = false, pick: String? = null, fraction: Float = 0f): Intent {
		val resume = if (item.id.startsWith("tt")) resumePoint(context, item.id) else null
		val s = if (item.type == "movie") null else season ?: resume?.season
		val e = if (item.type == "movie") null else episode ?: resume?.episode
		val here = resume?.takeIf { !fromStart && it.season == s && it.episode == e }
		return PlayerActivity.intent(context, item, s, e, here?.positionMs ?: 0L, here?.fraction ?: if (fromStart) 0f else fraction, pick)
	}
}
