package app.thelauncher.hero

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.HomeActivity
import app.thelauncher.home.Repos
import app.thelauncher.images.BlackLogos
import app.thelauncher.images.Images
import app.thelauncher.player.PlayerActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Which title Home shows. It never changes by itself in front of anyone: after a film, another app,
 * the screensaver or standby another one stands there, chosen and loaded while Home was out of sight. After one of our own pages it's still the same. Main thread.
 */
object HomeTitle {
	var shown by mutableStateOf<String?>(null)
		private set
	/** The last change happened out of sight: the new title is there at once, without a fade. */
	var unseen by mutableStateOf(true)
		private set
	/** Logos that are in memory: the words beside a title stand where they belong from the start. */
	private val logos = HashSet<String>()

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

	/** Its picture is in memory, or it has none: Home can be shown whole. */
	fun standing(item: HeroItem): Boolean = item.backdropUrl.let { it == null || width > 0 && (picture(it, width, height) ?: BackdropComposer.cached(it, width, height)) != null }

	fun logoReady(item: HeroItem): Boolean = item.logoUrl == null || item.logoUrl in logos

	/** Loads the logo, a black one already in white, so its width and colour are known before it's shown. */
	suspend fun logo(context: Context, item: HeroItem) {
		val url = item.logoUrl ?: return
		if (url in logos) return
		val logo = BlackLogos.of(context, url)
		runCatching { Images.loader(context).execute(logoRequest(context, logo)) }
		if (logos.size > 60) logos.clear()
		logos += url
	}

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
			// The film first.
			if (film) delay(20_000)
			val next = Repos.hero(context).upNext() ?: return@launch
			coming = next
			load(context, next)
			runCatching { HomeBadges.pictures(context); HomeBadges.prepare(context, next) }
		}
	}

	private fun arrive(context: Context) {
		if (shown == null) { due = false; return }
		if (!due) return
		due = false
		film = false
		work?.cancel()
		val next = coming ?: return
		if (next.id != shown && next.id !in pictures) { Diagnostics.count("home_title_late"); return }
		if (next.id != shown) unseen = true
		Diagnostics.count("home_title_new")
		shown = next.id
		coming = null
		pictures.keys.retainAll { it == next.id }
	}

	private suspend fun load(context: Context, item: HeroItem?) {
		val url = item?.backdropUrl ?: return
		if (width <= 0 || pictures[item.id]?.let { it.url == url && it.w == width && it.h == height } == true) return
		val (w, h) = width to height
		val image = runCatching { BackdropComposer.compose(context, url, w, h) }.getOrNull() ?: return
		logo(context, item)
		pictures[item.id] = Picture(url, w, h, image)
	}
}
