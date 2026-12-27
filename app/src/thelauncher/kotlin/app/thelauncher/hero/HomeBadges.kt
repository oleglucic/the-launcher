package app.thelauncher.hero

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
	private fun prefs(context: Context) = context.getSharedPreferences("home_badges", Context.MODE_PRIVATE)

	/** Known now. Oldest answers count too: they say more than nothing. */
	fun of(context: Context, id: String): List<InkBadge> {
		if (!on(context)) return emptyList()
		return prefs(context).getString(id, null)?.substringAfter('|')?.split(',').orEmpty().filter { it.isNotEmpty() }.map { InkBadge(it, InkPictures.of(it)) }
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

	/** Before [item] stands on Home. */
	suspend fun prepare(context: Context, item: HeroItem) {
		if (!on(context) || !item.id.startsWith("tt") || fresh(context, item.id)) return
		val started = System.nanoTime()
		val at = Playback.resumePoint(context, item.id)
		val series = item.type != "movie"
		val title = Title(item.id, if (series) at?.season ?: 1 else null, if (series) at?.episode ?: 1 else null, app.thelauncher.designsystem.Durations.parse(item.runtime))
		val found = Repos.streamFinder(context).peek(title, PATIENCE_MS) ?: return
		val best = found.ready.firstOrNull()
		keep(context, item.id, best?.let { Badges.of(it.release, found.tv) }.orEmpty())
		Diagnostics.count(if (best == null) "home_badges_nothing" else "home_badges_known")
		Diagnostics.timing("home_badges_ms", (System.nanoTime() - started) / 1_000_000)
	}
}
