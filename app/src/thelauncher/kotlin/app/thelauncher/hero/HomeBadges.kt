package app.thelauncher.hero

import app.thelauncher.profile.Profiles
import kotlinx.coroutines.delay
import app.thelauncher.images.Images
import android.content.Context
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.component.InkBadge
import app.thelauncher.designsystem.component.InkPictures
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.Repos
import app.thelauncher.player.Playback
import app.thelauncher.stream.Badges
import app.thelauncher.stream.Title

/**
 * The badges after a title's rating on Home: what Play would really start there. Asked for one title at
 * a time, while Home is out of sight, and remembered; also what the title's own page found out. A title
 * nothing is known about has none that time. Costs nothing when switched off or without our player.
 */
object HomeBadges {
	private val PICTURE = listOf("Dolby Vision", "HDR", "4K")
	private const val SOUND = "Atmos"
	private const val KEEP_MS = 3 * 86_400_000L
	private const val MAX = 400
	private const val PATIENCE_MS = 25_000L

	/** Two at most: the picture first, then the sound. */
	internal fun pick(all: List<String>): List<String> = listOfNotNull(PICTURE.firstOrNull { it in all }, SOUND.takeIf { it in all })

	private fun on(context: Context) = LauncherConfig(context).homeBadges && Playback.ready(context)
	private fun prefs(context: Context) = Profiles.prefs(context, "home_badges")

	/** Known now. Oldest answers count too: they say more than nothing. */
	fun of(context: Context, id: String): List<InkBadge> {
		if (!on(context)) return emptyList()
		val known = prefs(context).getString(id, null)?.substringAfter('|')
		// Which it was when a title stood on Home: badges, known to have none, or not looked up yet.
		Diagnostics.count(if (known == null) "home_badges_seen:unknown" else if (known.isEmpty()) "home_badges_seen:none" else "home_badges_seen:some")
		return known?.split(',').orEmpty().filter { it.isNotEmpty() }.map { InkBadge(it, InkPictures.of(it)) }
	}

	fun keep(context: Context, id: String, all: List<String>) {
		if (!LauncherConfig(context).homeBadges) return
		val prefs = prefs(context)
		val names = pick(all).joinToString(",")
		if (prefs.getString(id, null)?.substringAfter('|') == names && fresh(context, id)) return
		prefs.edit { if (prefs.all.size > MAX) clear(); putString(id, "${System.currentTimeMillis()}|$names") }
	}

	private fun fresh(context: Context, id: String): Boolean =
		System.currentTimeMillis() - (prefs(context).getString(id, null)?.substringBefore('|')?.toLongOrNull() ?: 0) < KEEP_MS

	/** The user's own pictures for them. */
	suspend fun pictures(context: Context) { if (on(context)) runCatching { InkPictures.prepare(context, PICTURE + SOUND) } }

	/**
	 * While Home stands still: the title in sight, then the ones Left and Right lead to, nearest first and
	 * one at a time. What it finds is there the next time a title comes. Small TVs look up a few per visit.
	 */
	suspend fun prepareAround(context: Context, items: List<HeroItem>, index: Int) {
		if (!on(context) || items.isEmpty()) return
		var left = if (Images.highRes(context)) items.size else 4
		val order = (0 until items.size).flatMap { listOf(index + it, index - it) }.map { Math.floorMod(it, items.size) }.distinct()
		for (i in order) {
			if (left == 0) return
			if (!needed(context, items[i])) continue
			left--
			prepare(context, items[i])
			delay(2_000)
		}
	}

	/** When a title was last asked about: one that brought no answer isn't asked again for an hour. */
	private val asked = java.util.concurrent.ConcurrentHashMap<String, Long>()

	private fun needed(context: Context, item: HeroItem) = item.id.startsWith("tt") && !fresh(context, item.id) &&
		System.currentTimeMillis() - (asked[item.id] ?: 0) > 3_600_000L

	/** Before [item] stands on Home. */
	suspend fun prepare(context: Context, item: HeroItem) {
		if (!on(context) || !needed(context, item)) return
		asked[item.id] = System.currentTimeMillis()
		val started = System.nanoTime()
		val at = Playback.resumePoint(context, item.id)
		val series = item.type != "movie"
		val title = Title(item.id, if (series) at?.season ?: 1 else null, if (series) at?.episode ?: 1 else null, app.thelauncher.designsystem.Durations.parse(item.runtime))
		val found = try {
			Repos.streamFinder(context).peek(title, PATIENCE_MS) ?: return
		} catch (e: kotlinx.coroutines.CancellationException) {
			// Someone moved on or left Home in the middle: that was no answer, so it may be asked again.
			asked.remove(item.id)
			Diagnostics.count("home_badges_cut")
			throw e
		}
		val best = found.ready.firstOrNull()
		val all = best?.let { Badges.of(it.release, found.tv) }.orEmpty()
		if (best != null) keep(context, item.id, all)
		// "plain": it plays, but in neither 4K, HDR nor Atmos, so nothing stands there.
		Diagnostics.count(if (best == null) "home_badges_nothing" else if (pick(all).isEmpty()) "home_badges_plain" else "home_badges_known")
		Diagnostics.timing("home_badges_ms", (System.nanoTime() - started) / 1_000_000)
	}
}
