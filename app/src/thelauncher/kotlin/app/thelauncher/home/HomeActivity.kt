package app.thelauncher.home

import app.thelauncher.profile.WhoActivity
import app.thelauncher.profile.Turn
import app.thelauncher.profile.Screens
import app.thelauncher.profile.Profiles
import app.thelauncher.profile.ChangeActivity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.getSystemService
import androidx.lifecycle.lifecycleScope
import app.thelauncher.apps.Banners
import app.thelauncher.apps.LauncherItem
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.hero.HeroItem
import app.thelauncher.hero.NuvioLinks
import app.thelauncher.icons.IconDatabase
import app.thelauncher.images.Images
import app.thelauncher.media.MediaSessions
import app.thelauncher.media.NowPlaying
import app.thelauncher.progress.ProgressItem
import app.thelauncher.safety.CrashGuard
import app.thelauncher.safety.SafeHome
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/** The Launcher's Home (replaces upstream's LauncherActivity, see our AndroidManifest). */
class HomeActivity : ComponentActivity() {
	private val model by lazy { LauncherModel(applicationContext, lifecycleScope) }
	private val homeFocusNonce = mutableIntStateOf(0)
	/** Android 11: the update card's version, or null when there's nothing to offer. */
	private val updateOffer = mutableStateOf<String?>(null)
	private val updater by lazy { app.thelauncher.update.Updater(applicationContext) }
	private var simklSignIn: Job? = null
	/** Set when Home keeps crashing: shows [app.thelauncher.safety.SafeHome] and touches nothing else. */
	private var safeMode = false
	private var jankStats: androidx.metrics.performance.JankStats? = null
	private val fullScreenHero = mutableStateOf(true)
	private val playerOn = mutableStateOf(false)
	private val searchOn = mutableStateOf(false)
	/** Counts the times the name arrives: when Home starts cold, and after a night's standby. */
	private val arrive = mutableIntStateOf(0)
	private var offAt = 0L
	private var firstAsked = false
	/** The person has just changed: their name stands here until Home is ready. */
	private val welcome = mutableStateOf<String?>(null)
	private var changedAt: Long? = null
	private val rise = Rise()
	private var sleptLong = false
	private val screen = object : android.content.BroadcastReceiver() {
		override fun onReceive(context: android.content.Context, intent: Intent) {
			if (intent.action == Intent.ACTION_SCREEN_OFF) {
				offAt = android.os.SystemClock.elapsedRealtime()
				app.thelauncher.profile.Profiles.slept(context)
			} else wake()
		}
	}

	private fun wake() {
		if (offAt > 0 && android.os.SystemClock.elapsedRealtime() - offAt >= 4 * 3_600_000L) sleptLong = true
		offAt = 0
	}

	/** New/removed/updated apps show up without polling. */
	private val packageCallback = object : LauncherApps.Callback() {
		override fun onPackageRemoved(packageName: String, user: UserHandle) = model.onPackageRemoved(packageName)
		override fun onPackageAdded(packageName: String, user: UserHandle) { model.refresh() }
		override fun onPackageChanged(packageName: String, user: UserHandle) {
			Banners.forget(packageName)
			model.refresh()
		}
		override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) { model.refresh() }
		override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) { model.refresh() }
	}

	private companion object {
		/** True until Home's first onCreate in this process (start time is measured once). */
		var coldStart = true
	}

	private val actions = object : HomeActions {
		override fun open(item: LauncherItem) {
			app.thelauncher.diag.Diagnostics.count("open:" + item.key.substringBefore(':'))
			start(item.launchIntent)
		}
		override fun openNuvio() {
			model.items.value.firstOrNull { it.key == IconDatabase.NUVIO }?.let { start(it.launchIntent) }
		}
		override fun appInfo(item: LauncherItem) {
			val pkg = item.packageName ?: return
			start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
		}
		override fun uninstall(item: LauncherItem) {
			val pkg = item.packageName ?: return
			// The system shows its own confirmation.
			start(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", pkg, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
		}
		override fun addToDock(key: String, replacing: String?) = model.addToDock(key, replacing)
		override fun removeFromDock(key: String) = model.removeFromDock(key)
		override fun hide(key: String) = model.hide(key)
		override fun removeProgress(item: app.thelauncher.progress.ProgressItem) = model.removeProgress(item)
		override fun hideShow(item: app.thelauncher.progress.ProgressItem) = model.hideShow(item)
		override fun progressDetails(item: ProgressItem) {
			val card = app.thelauncher.player.Playback.card(item) ?: return
			app.thelauncher.diag.Diagnostics.count("continue_watching_details")
			if (!playerOn.value && app.thelauncher.hero.Trailers.nuvioInstalled(this@HomeActivity)) return start(NuvioLinks.details(card.type, card.id))
			start(app.thelauncher.title.TitleActivity.intent(this@HomeActivity, HeroItem(id = card.id, type = card.type, title = item.title, backdropUrl = item.artUri)))
		}
		override fun markProgress(item: ProgressItem, watched: Boolean) = model.markProgress(item, watched)
		override fun progressRest(item: ProgressItem) { if (playerOn.value) model.lookAhead(item) }
		override fun arrived() {
			if (firstAsked || app.thelauncher.profile.Profiles.list(this@HomeActivity).isGuest) return
			firstAsked = true
			val config = app.thelauncher.config.LauncherConfig(applicationContext)
			if (config.raw(app.thelauncher.config.LauncherConfig.KEY_FIRST_EVENING) != null) return
			// Only for someone new: whoever updates has long settled in.
			val new = runCatching { packageManager.getPackageInfo(packageName, 0).let { it.firstInstallTime == it.lastUpdateTime } }.getOrDefault(false)
			if (new) start(Intent(this@HomeActivity, app.thelauncher.settings.SettingsActivity::class.java).putExtra(app.thelauncher.settings.SettingsActivity.EXTRA_FIRST, true))
			else config.set(app.thelauncher.config.LauncherConfig.KEY_FIRST_EVENING, "done")
		}
		override fun setDockOrder(keys: List<String>) = model.setDockOrder(keys)
		override fun playHero(item: HeroItem) {
			app.thelauncher.diag.Diagnostics.count("hero_play")
			app.thelauncher.hero.HeroTaste.record(this@HomeActivity, item)
			if (playerOn.value) return start(app.thelauncher.player.Playback.intent(this@HomeActivity, item))
			start(NuvioLinks.play(item.type, item.id, item.title, backdrop = item.backdropUrl, logo = item.logoUrl))
		}
		override fun infoHero(item: HeroItem) {
			app.thelauncher.diag.Diagnostics.count("hero_info")
			if (playerOn.value) return start(app.thelauncher.title.TitleActivity.intent(this@HomeActivity, item))
			start(NuvioLinks.details(item.type, item.id))
		}
		override fun openProgress(item: ProgressItem) {
			app.thelauncher.diag.Diagnostics.count("continue_watching_open")
			val card = if (playerOn.value) app.thelauncher.player.Playback.card(item) else null
			if (card != null && card.id.startsWith("tt")) {
				val title = HeroItem(id = card.id, type = card.type, title = item.title)
				return start(app.thelauncher.player.Playback.intent(this@HomeActivity, title, card.season, card.episode, fraction = item.progress ?: 0f))
			}
			model.continueWatching.launchIntent(item)?.let(::start)
		}
		override fun openSearch() {
			// Slides down from above while Home slides away below: the mirror of All apps.
			val slide = android.app.ActivityOptions.makeCustomAnimation(this@HomeActivity, nl.ndat.tvlauncher.R.anim.search_in, nl.ndat.tvlauncher.R.anim.home_down)
			startActivity(Intent(this@HomeActivity, app.thelauncher.search.SearchActivity::class.java), slide.toBundle())
		}
		override fun openSpotify() {
			packageManager.getLeanbackLaunchIntentForPackage(MediaSessions.SPOTIFY)?.let { start(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
		}
		override fun resumeVideo(video: NowPlaying.VideoPaused) {
			video.controls.play()
			bringToFront(video.controls.packageName)
		}
		override fun startOverVideo(video: NowPlaying.VideoPaused) {
			video.controls.seekTo(0)
			video.controls.play()
			bringToFront(video.controls.packageName)
		}
		override fun connectSimkl() {
			if (simklSignIn?.isActive == true) return
			simklSignIn = lifecycleScope.launch { runCatching { model.simkl.signIn() }.onFailure { Timber.w(it, "Simkl sign-in failed") } }
		}
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		app.thelauncher.designsystem.L10n.init(this) // before anything reads the UI language
		CrashGuard.install(applicationContext)
		app.thelauncher.diag.Diagnostics.init(applicationContext)
		super.onCreate(savedInstanceState)
		app.thelauncher.update.QuietInstall.init(this, updater)
		// Start time. Cold: the process started for Home (it may also have been started hours
		// earlier by the screensaver or the remote-button service; that's not a cold start).
		// Open: from Home being created to its first frame, every time.
		val createdAt = android.os.SystemClock.uptimeMillis()
		val processAge = createdAt - android.os.Process.getStartUptimeMillis()
		val cold = coldStart && processAge < 5_000
		coldStart = false
		window.decorView.post {
			val now = android.os.SystemClock.uptimeMillis()
			if (cold) app.thelauncher.diag.Diagnostics.timing("start_cold_ms", now - android.os.Process.getStartUptimeMillis())
			app.thelauncher.diag.Diagnostics.timing("home_open_ms", now - createdAt)
		}
		// Smoothness: Google's JankStats marks each frame that missed its deadline (cheap, local).
		jankStats = runCatching { androidx.metrics.performance.JankStats.createAndTrack(window) { app.thelauncher.diag.Diagnostics.frame(it) } }.getOrNull()

		// Back on Home does nothing (All apps and move mode handle their own Back first).
		onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
			override fun handleOnBackPressed() = Unit
		})

		safeMode = CrashGuard.inSafeMode(this)
		if (safeMode) app.thelauncher.diag.Diagnostics.count("safe_mode")
		if (safeMode) {
			Timber.w("Home is in safe mode after repeated crashes")
			SafeHome.show(this) {
				CrashGuard.reset(this)
				recreate()
			}
			return
		}
		getSystemService<LauncherApps>()?.registerCallback(packageCallback, Handler(Looper.getMainLooper()))

		app.thelauncher.hero.HomeTitle.watch(application)
		Screens.watch(application)
		changedAt = Profiles.changedAt(this)
		if (changedAt != null) welcome.value = Profiles.label(this) else if (!Turn.begun) Profiles.started(this)
		Turn.begun = true
		androidx.core.content.ContextCompat.registerReceiver(
			this, screen, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
		)
		if (cold && welcome.value == null) { arrive.intValue++; app.thelauncher.diag.Diagnostics.count("arrive_cold") }

		// Home can stay on screen for days: once an hour, refresh whatever is stale (weather > 1 h,
		// catalogs > 6 h, so new picks at least daily). Only while Home is in front.
		lifecycleScope.launch {
			repeatOnLifecycle(Lifecycle.State.RESUMED) {
				// Memory: once Home has settled after coming back (it rarely stays up a full hour).
				delay(30_000L)
				app.thelauncher.diag.Diagnostics.sample(applicationContext)
				while (true) {
					delay(60 * 60 * 1000L)
					app.thelauncher.diag.Diagnostics.sample(applicationContext)
					model.weather.refreshIfStale()
					model.hero.refreshIfStale()
					model.simkl.refresh()
				}
			}
		}

		setContent {
			val items by model.items.collectAsState()
			val dock by model.dock.collectAsState()
			val weather by model.weather.weather.collectAsState()
			val playStationOn by remember { model.playStation.isOn() }.collectAsState(initial = false)
			// PlayStation woke up (off → on while Home is up): offer to switch, for 20 s.
			var psCard by remember { mutableStateOf(false) }
			var psBefore by remember { mutableStateOf<Boolean?>(null) }
			LaunchedEffect(playStationOn) {
				val before = psBefore
				psBefore = playStationOn
				if (!playStationOn) { psCard = false; return@LaunchedEffect }
				if (before == false && app.thelauncher.config.LauncherConfig(this@HomeActivity).playStationNudge) {
					psCard = true
					app.thelauncher.diag.Diagnostics.count("ps_nudge")
					kotlinx.coroutines.delay(20_000)
					psCard = false
				}
			}
			val heroItems by model.hero.items.collectAsState()
			val progress by model.progress.collectAsState()
			val simklState by model.simkl.state.collectAsState()
			val session by remember { model.media.state() }.collectAsState(initial = NowPlaying.None)
			// Spotify's session has no queue: fetch "Up next" from the Web API on each track change.
			val spotifyConnected by model.spotify.connected.collectAsState()
			var webQueue by remember { mutableStateOf(emptyList<app.thelauncher.media.QueueTrack>()) }
			val trackKey = (session as? NowPlaying.Music)?.let { it.title + "|" + it.artist }
			LaunchedEffect(trackKey, spotifyConnected) {
				webQueue = emptyList()
				if (trackKey != null && spotifyConnected) {
					kotlinx.coroutines.delay(1_500) // the Web API lags the session by a moment
					webQueue = model.spotify.upNext()
				}
			}
			val nowPlaying = session.let { s -> if (s is NowPlaying.Music && s.upNext.isEmpty() && webQueue.isNotEmpty()) s.copy(upNext = webQueue) else s }
			val media = remember(heroItems, progress, simklState, nowPlaying, playerOn.value, searchOn.value) { HomeMedia(heroItems, progress, simklState, nowPlaying, playerOn.value, searchOn.value) }
			LauncherTheme {
				androidx.compose.foundation.layout.Box {
				androidx.compose.foundation.layout.Box(if (welcome.value == null) androidx.compose.ui.Modifier else androidx.compose.ui.Modifier.graphicsLayer { translationY = (1f - rise.value.value) * 22.dp.toPx() }) {
				HomeRoot(
					items = items,
					dock = dock,
					playStationOn = playStationOn,
					weather = weather,
					media = media,
					homeFocusNonce = homeFocusNonce.intValue,
					actions = actions,
					fullScreenHero = fullScreenHero.value,
					arrive = arrive.intValue,
				)
				}
				if (psCard && updateOffer.value == null) {
					NudgeCard(
						title = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.ps_nudge_title),
						body = null,
						primary = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.ps_nudge_switch),
						onPrimary = {
							psCard = false
							app.thelauncher.diag.Diagnostics.count("ps_nudge_switch")
							model.playStation.find()?.let { runCatching { startActivity(model.playStation.switchIntent(it)) }.onFailure { e -> timber.log.Timber.w(e, "PlayStation switch failed") } }
								?: app.thelauncher.diag.Diagnostics.count("ps_nudge_no_input")
						},
						secondary = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.update_card_later),
						onDismiss = { psCard = false; homeFocusNonce.intValue++; app.thelauncher.diag.Diagnostics.count("ps_nudge_later") },
					)
				}
				// What TorBox was getting ready can be played now. Never starts by itself.
				val preparing by remember { Repos.preparer(this@HomeActivity).items }.collectAsState()
				preparing.firstOrNull { it.ready && !it.told }?.takeIf { updateOffer.value == null && !psCard }?.let { ready ->
					NudgeCard(
						title = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.ready_title),
						body = listOfNotNull(ready.item.title, ready.season?.let { "S$it E${ready.episode}" }).joinToString(" · "),
						primary = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.title_play),
						onPrimary = {
							Repos.preparer(this@HomeActivity).told(ready.id)
							start(app.thelauncher.player.Playback.intent(this@HomeActivity, ready.item, ready.season, ready.episode))
						},
						secondary = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.update_card_later),
						onDismiss = { Repos.preparer(this@HomeActivity).told(ready.id); homeFocusNonce.intValue++ },
					)
				}
				updateOffer.value?.let { version ->
					app.thelauncher.update.UpdateCard(
						version = version,
						onInstall = { updateOffer.value = null; updater.installNow() },
						onLater = { updateOffer.value = null; updater.later(); homeFocusNonce.intValue++ },
					)
				}
				// Nothing of the last person's before someone has said who is there.
				if (Turn.asking) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black))
				val leaving = Turn.shown
				if (leaving != null) Welcome(leaving, null, remember { Rise() }, { false }, {}, {})
				else welcome.value?.let { name ->
					Welcome(
						name, changedAt, rise,
						ready = { model.items.value.isNotEmpty() && model.hero.items.value.firstOrNull { it.id == app.thelauncher.hero.HomeTitle.shown }?.let(app.thelauncher.hero.HomeTitle::standing) == true },
						onDrawn = { ChangeActivity.homeIsThere(this@HomeActivity); Profiles.arrived(applicationContext) },
						onDone = { welcome.value = null },
					)
				}
				}
			}
		}
	}

	override fun onStart() {
		super.onStart()
		if (safeMode) return
		wake()
		if (sleptLong) { sleptLong = false; arrive.intValue++; app.thelauncher.diag.Diagnostics.count("arrive_wake") }
	}

	override fun onResume() {
		super.onResume()
		app.thelauncher.designsystem.L10n.init(this)
		jankStats?.isTrackingEnabled = true
		if (safeMode) {
			// Keep the self-updater going: a fixed release is the way out of safe mode.
			runCatching {
				updater.showPendingConfirmation()
				lifecycleScope.launch { runCatching { updater.checkIfDue() } }
			}
			return
		}
		// This process is about to end, and the next person is already written down.
		if (Turn.leaving != null) return
		if (Turn.asking) WhoActivity.open(this, "home")
		app.thelauncher.config.LauncherConfig(applicationContext).let {
			fullScreenHero.value = it.fullScreenHero
			searchOn.value = it.search
			playerOn.value = app.thelauncher.player.Playback.ready(this)
			// TizenTube as YouTube: the YouTube button remap follows the setting (when allowed).
			val tizenTube = runCatching { packageManager.getPackageInfo(app.thelauncher.icons.IconDatabase.TIZENTUBE, 0) }.isSuccess
			if (tizenTube) app.thelauncher.keys.KeyRemap.ensure(applicationContext, it.tizenTubeAsYouTube)
		}
		// Cheap, local: re-read apps and inputs. Weather only refetches when stale.
		model.refresh()
		model.refreshProgress() // a show may have been brought back in Launcher settings
		lifecycleScope.launch { model.weather.refreshIfStale() }
		lifecycleScope.launch { model.hero.refreshIfStale() }
		lifecycleScope.launch { model.simkl.refresh() }
		// Progress a service hasn't confirmed yet, and titles still being prepared.
		Repos.outbox(this).flush()
		lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) { Repos.flushOthers(applicationContext) }
		Repos.preparer(this).resume()
		app.thelauncher.account.AccountHere.look(this)
		// Self-update: show a pending one-time confirmation, announce a finished update,
		// and (once a day) look for a new release in the background.
		// Not for a guest to decide.
		if (!Profiles.list(this).isGuest) {
			updater.showPendingConfirmation()
			updater.announceIfUpdated()
			updateOffer.value = updater.offer()
		}
		lifecycleScope.launch { updater.checkIfDue() }
		// Opt-in reports only (off by default): a pending crash, and yesterday's summary once a day.
		lifecycleScope.launch { app.thelauncher.diag.Reports.sendPending(applicationContext) }
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		if (safeMode) return
		// Home pressed while already home: close All apps, back to the hero's main button. A question stays.
		if (nudgeCards == 0) homeFocusNonce.intValue++
	}

	/** The remote's search button, on TVs that pass it on. */
	override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
		if (Turn.leaving != null) return true
		// Nobody waits for the name: the key ends it and does its own job.
		if (welcome.value != null && event.action == android.view.KeyEvent.ACTION_DOWN) { welcome.value = null; app.thelauncher.diag.Diagnostics.count("welcome_cut_short") }
		if (event.keyCode == android.view.KeyEvent.KEYCODE_PROFILE_SWITCH && !safeMode) {
			if (event.action == android.view.KeyEvent.ACTION_UP) WhoActivity.open(this, "button")
			return true
		}
		if (event.keyCode == android.view.KeyEvent.KEYCODE_SEARCH && searchOn.value && !safeMode) {
			if (event.action == android.view.KeyEvent.ACTION_UP) actions.openSearch()
			return true
		}
		return super.dispatchKeyEvent(event)
	}

	override fun onStop() {
		jankStats?.isTrackingEnabled = false
		app.thelauncher.diag.Diagnostics.flush(force = false)
		simklSignIn?.cancel() // the PIN code is only polled while Home is on screen
		// A downloaded update installs later, unnoticed: see QuietInstall.
		super.onStop()
	}

	override fun onTrimMemory(level: Int) {
		super.onTrimMemory(level)
		if (safeMode) return
		@Suppress("DEPRECATION")
		if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
			Banners.clear()
			Images.trim()
			app.thelauncher.hero.BackdropComposer.clear()
		}
	}

	override fun onDestroy() {
		if (!safeMode) getSystemService<LauncherApps>()?.unregisterCallback(packageCallback)
		if (!safeMode) runCatching { unregisterReceiver(screen) }
		super.onDestroy()
	}

	/** Brings the app's existing task (e.g. Nuvio's player) back to the front. */
	private fun bringToFront(packageName: String) {
		(packageManager.getLeanbackLaunchIntentForPackage(packageName) ?: packageManager.getLaunchIntentForPackage(packageName))
			?.let { start(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
	}

	private fun start(intent: Intent) {
		try {
			startActivity(intent)
		} catch (e: Exception) {
			Timber.w(e, "Can't start %s", intent)
		}
	}
}
