package app.thelauncher.hero

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.HomeActivity
import app.thelauncher.home.Repos
import app.thelauncher.images.Images
import app.thelauncher.player.Playback
import app.thelauncher.player.PlayerActivity
import app.thelauncher.player.WatchHistory
import app.thelauncher.player.Watched
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Which title Home shows. It never changes by itself in front of anyone: after a film, another app,
 * the screensaver or standby another one stands there (or what was stopped halfway), chosen and
 * loaded while Home was out of sight. After one of our own pages it's still the same. Main thread.
 */
object HomeTitle {
	var shown by mutableStateOf<String?>(null)
		private set
	/** What was stopped halfway, when Home stands on it or could be stepped back to it. */
	var leftOff by mutableStateOf<Watched?>(null)
		private set
	/** The last change happened out of sight: the new title is there at once, without a fade. */
	var unseen by mutableStateOf(true)
		private set
	/** Straight from a film: until then its place is told ("kept at 41:12"). */
	var keptUntil by mutableLongStateOf(0L)
		private set

	/** Size Home's picture is composed at. */
	private var width = 0
	private var height = 0

	private class Picture(val url: String, val w: Int, val h: Int, val image: ImageBitmap)

	/** At most three small pictures, also while a film plays: without them Home would change in sight. */
	private val pictures = LinkedHashMap<String, Picture>()
	private var coming: HeroItem? = null
	private var due = false
	private var film = false
	private var work: Job? = null
	private val scope = MainScope()
	private var app: Application? = null
	private val pages = HashSet<Activity>()
	private var home = false

	fun watch(application: Application) {
		if (app != null) return
		app = application
		application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
			override fun onActivityStarted(activity: Activity) {
				if (activity is HomeActivity) { home = true; arrive(application); return }
				pages += activity
				if (activity is PlayerActivity) { film = true; leave(application) }
			}
			override fun onActivityStopped(activity: Activity) {
				if (activity is HomeActivity) home = false else pages -= activity
				if (!home && pages.isEmpty() && !activity.isChangingConfigurations && !due) leave(application)
			}
			override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
			override fun onActivityResumed(activity: Activity) = Unit
			override fun onActivityPaused(activity: Activity) = Unit
			override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
			override fun onActivityDestroyed(activity: Activity) = Unit
		})
	}

	fun sized(w: Int, h: Int) { width = w; height = h }

	fun picture(url: String, w: Int, h: Int): ImageBitmap? = pictures.values.firstOrNull { it.url == url && it.w == w && it.h == h }?.image

	/** What Left and Right go through: what was left off first, then the picks. */
	fun titles(picks: List<HeroItem>): List<HeroItem> = leftOff?.let { l -> listOf(l.item) + picks.filter { it.id != l.item.id } } ?: picks

	/** Stands on Home now. */
	fun seen(id: String) {
		if (shown != id) shown = id
		app?.let { Repos.hero(it).markShown(id) }
	}

	/** Chosen with Left or Right. */
	fun step(id: String) { unseen = false; shown = id }

	/** From here on a change is a change in sight. */
	fun settled() { unseen = false }

	private fun leave(context: Context) {
		due = true
		work?.cancel()
		work = scope.launch {
			if (!film) { load(context, leftNow(context)?.item ?: Repos.hero(context).upNext()?.also { coming = it }); return@launch }
			// The film first; its own place in the history comes half a minute in.
			Repos.history(context).items.map { it.firstOrNull()?.item?.id }.distinctUntilChanged().collectLatest {
				delay(20_000)
				load(context, leftNow(context)?.item)
				if (coming == null) coming = Repos.hero(context).upNext()
				load(context, coming)
			}
		}
	}

	private fun arrive(context: Context) {
		if (shown == null) { leftNow(context)?.let { leftOff = it; shown = it.item.id }; due = false; return }
		if (!due) return
		val fromFilm = film
		due = false
		film = false
		work?.cancel()
		val left = leftNow(context)
		val next = left?.item ?: coming ?: return
		if (next.id != shown && next.id !in pictures) { Diagnostics.count("home_title_late"); return }
		if (next.id != shown) unseen = true
		Diagnostics.count(if (left != null) "home_left_off" else "home_title_new")
		leftOff = left
		shown = next.id
		coming = null
		pictures.keys.retainAll { it == next.id }
		if (fromFilm && left != null) keptUntil = SystemClock.elapsedRealtime() + 5_000
	}

	private suspend fun load(context: Context, item: HeroItem?) {
		val url = item?.backdropUrl ?: return
		if (width <= 0 || pictures[item.id]?.let { it.url == url && it.w == width && it.h == height } == true) return
		val (w, h) = width to height
		val image = runCatching { BackdropComposer.compose(context, url, w, h) }.getOrNull() ?: return
		if (item.logoUrl != null) runCatching { Images.loader(context).execute(logoRequest(context, item.logoUrl)) }
		pictures[item.id] = Picture(url, w, h, image)
	}

	/** Only the very last thing played counts: whatever was played since puts it aside. */
	private fun leftNow(context: Context): Watched? {
		if (!LauncherConfig(context).leftOff || !Playback.ready(context)) return null
		val last = Repos.history(context).items.value.firstOrNull()?.takeIf { halfway(it, System.currentTimeMillis()) } ?: return null
		return last.takeIf { Playback.stillOpen(listOf(it), Repos.library(context).entries.value).isNotEmpty() && Playback.onRow(context, it) }
	}

	internal fun halfway(w: Watched, now: Long): Boolean =
		!w.finished && w.positionMs > 0 && w.fraction * 100 < WatchHistory.DONE_PERCENT && now - w.at < 7 * 24 * 3_600_000L
}
