package app.thelauncher.player

import android.content.Context
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.progress.Watching

/**
 * Tells this TV's history and every connected service what is being watched. Fed once a second by
 * the player screen; services only hear about real events (started, paused, stopped).
 */
class WatchReporter(
	context: Context,
	private val item: HeroItem,
	private val season: Int?,
	private val episode: Int?,
	tmdb: String?,
	private val next: Pair<Int, Int>?,
	/** Seen before, and it should count once more. */
	again: Boolean = false,
) {
	private val history = Repos.history(context)
	private val outbox = Repos.outbox(context)
	private val watching = Watching(item.id, tmdb, item.title, item.year?.take(4)?.toIntOrNull(), season, episode, again)
	private var position = 0L
	private var duration = 0L
	/** Seconds really played: a quick look at the wrong film is not reported at all. */
	private var played = 0
	private var active = false
	private var going = false
	private var finished = false

	private val percent: Double get() = if (duration > 0) (position * 100.0 / duration).coerceIn(0.0, 100.0) else 0.0

	/** [playing]: meant to play, also while it buffers for a moment. */
	fun second(playing: Boolean, position: Long, duration: Long) {
		if (duration <= 0) return
		this.position = position
		this.duration = duration
		if (playing) played++
		if (playing && !active && played >= COUNTS_AFTER) active = true
		if (!active) return
		if (playing != going) {
			going = playing
			save()
			if (playing) outbox.started(watching, percent) else outbox.paused(watching, percent)
		} else if (playing) {
			if (played % 10 == 0) save()
			if (played % 30 == 0) outbox.live(watching, percent)
		}
	}

	/** The film stopped by itself: its place is kept now, not at the next round ten seconds. */
	fun keep() {
		if (active) save()
	}

	/** The screen is about to say that the place is kept: then it is, also after a short look. */
	fun promise() {
		if (duration > 0 && position > 0) save()
	}

	/** Leaving the player, or going on to the next episode. */
	fun stopped() {
		if (!active) return
		save()
		Diagnostics.count(if (percent >= WatchHistory.DONE_PERCENT) "watch_finished" else "watch_left")
		// A pause was already reported; only "watched to the end" says more.
		if (going || percent >= WatchHistory.DONE_PERCENT) outbox.stopped(watching, percent)
		active = false
		going = false
	}

	fun ended() {
		if (duration > 0) position = duration
		stopped()
	}

	private fun save() {
		if (percent >= WatchHistory.DONE_PERCENT) {
			if (!finished) history.finish(item, season, episode, next)
			finished = true
		} else {
			finished = false
			history.save(item, season, episode, position, duration)
		}
	}

	private companion object { const val COUNTS_AFTER = 30 }
}
