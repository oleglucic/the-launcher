package app.thelauncher.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import app.thelauncher.allapps.AllAppsActions
import app.thelauncher.allapps.AllAppsScreen
import app.thelauncher.apps.LauncherItem
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.dock.Dock
import app.thelauncher.dock.DockApp
import app.thelauncher.dock.DockFocusRequest
import app.thelauncher.hero.HeroBackdrop
import app.thelauncher.hero.HeroContent
import app.thelauncher.hero.HeroItem
import app.thelauncher.hero.Idle
import app.thelauncher.hero.HomeTitle
import app.thelauncher.media.AmbientGlow
import app.thelauncher.media.MusicHero
import app.thelauncher.media.NowPlaying
import app.thelauncher.media.VideoPausedHero
import app.thelauncher.progress.ContinueWatchingRow
import app.thelauncher.progress.ProgressItem
import app.thelauncher.progress.SimklState
import app.thelauncher.topbar.TopBar
import app.thelauncher.weather.Weather
import kotlinx.coroutines.delay

/** Callbacks into the activity (launching, settings screens) and the model (dock changes). */
interface HomeActions {
	fun open(item: LauncherItem)
	fun openNuvio()
	fun appInfo(item: LauncherItem)
	fun uninstall(item: LauncherItem)
	fun addToDock(key: String, replacing: String?)
	fun removeFromDock(key: String)
	fun hide(key: String)
	fun removeProgress(item: ProgressItem)
	fun hideShow(item: ProgressItem)
	fun progressDetails(item: ProgressItem)
	fun markProgress(item: ProgressItem, watched: Boolean)
	/** The selection stays on this card: get ready to play it. */
	fun progressRest(item: ProgressItem)
	fun setDockOrder(keys: List<String>)
	fun playHero(item: HeroItem)
	fun infoHero(item: HeroItem)
	fun openProgress(item: ProgressItem)
	fun openSearch()
	/** The name has arrived and Home is there. */
	fun arrived()
	fun connectSimkl()
	fun openSpotify()
	fun resumeVideo(video: NowPlaying.VideoPaused)
	fun startOverVideo(video: NowPlaying.VideoPaused)
}

/** What the hero and Continue watching show. */
@Immutable
data class HomeMedia(
	val hero: List<HeroItem> = emptyList(),
	val heroLabel: String = "",
	val continueWatching: List<ProgressItem> = emptyList(),
	val simkl: SimklState = SimklState.Off,
	/** Hero priority: Nuvio paused > Spotify playing > Top picks carousel. */
	val nowPlaying: NowPlaying = NowPlaying.None,
	/** Our own player is set up: Play and Info are ours. */
	val playerOn: Boolean = false,
	val search: Boolean = false,
) {
	/**
	 * Show the row only when there's something to continue (or a Simkl sign-in in progress). Without
	 * Simkl, and on TVs that don't share Android's Continue watching list, it stays hidden; Simkl
	 * can be connected from Launcher settings.
	 */
	val showsContinueRow: Boolean
		get() = continueWatching.isNotEmpty() || simkl is SimklState.Pin
}

/**
 * Home and All apps as one vertical sheet: Down past Home's last row slides Home up and
 * All apps in from below (~350 ms, translation only); Up from All apps' first row or Back
 * slides back and focus returns to Home.
 */
@Composable
fun HomeRoot(
	items: List<LauncherItem>,
	dock: List<DockApp>,
	playStationOn: Boolean,
	weather: Weather?,
	media: HomeMedia,
	homeFocusNonce: Int,
	actions: HomeActions,
	fullScreenHero: Boolean = true,
	dockBelowHero: Boolean = false,
	/** Counts up each time the name should arrive before Home does. */
	arrive: Int = 0,
) {
	var allAppsOpen by remember { mutableStateOf(false) }
	val idle = remember { Idle() }
	// Read only inside graphicsLayer lambdas (and through derivedStateOf), so the slide never
	// recomposes Home or All apps: it only moves two layers.
	val slide = animateFloatAsState(
		targetValue = if (allAppsOpen) 1f else 0f,
		animationSpec = tween(LauncherMotion.ScreenSlide, easing = LauncherMotion.EaseInOut),
		label = "allAppsSlide",
	)
	val sliding by remember { derivedStateOf { slide.value > 0f } }
	val heroFocus = remember { FocusRequester() }
	val allAppsFocus = remember { FocusRequester() }

	// Build the All apps grid quietly once Home has settled, so the first slide-up doesn't
	// have to compose it (that frame took ~400 ms). It stays hidden (alpha 0) until opened.
	var allAppsReady by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) {
		delay(1500)
		allAppsReady = true
	}

	// Dock move mode: the live order while moving; committed on OK, dropped on Back.
	var movingKey by remember { mutableStateOf<String?>(null) }
	var moveOrder by remember { mutableStateOf<List<DockApp>?>(null) }
	var dockFocus by remember { mutableStateOf<DockFocusRequest?>(null) }
	var focusNonce by remember { mutableIntStateOf(0) }
	fun startMove(key: String) {
		movingKey = key
		moveOrder = dock
	}

	LaunchedEffect(homeFocusNonce) {
		allAppsOpen = false
		movingKey = null
		moveOrder = null
		requestWithRetry(heroFocus)
	}
	// The hero's main button replaces the stand-in when the catalog first arrives: focus it.
	LaunchedEffect(media.hero.isNotEmpty() || HomeTitle.leftOff != null) {
		if (!allAppsOpen && movingKey == null) requestWithRetry(heroFocus)
	}
	LaunchedEffect(allAppsOpen) {
		if (allAppsOpen) requestWithRetry(allAppsFocus)
		else if (dockFocus == null) requestWithRetry(heroFocus)
	}
	BackHandler(enabled = allAppsOpen) { allAppsOpen = false }

	// Weather panel: select the weather in the top bar; Back or OK closes and focus returns there.
	var weatherOpen by remember { mutableStateOf(false) }
	// Which screen the frames belong to (per-screen smoothness in the daily summary).
	LaunchedEffect(allAppsOpen, weatherOpen) {
		app.thelauncher.diag.Diagnostics.homeScreen = when { allAppsOpen -> "allapps"; weatherOpen -> "weather"; else -> "home" }
	}
	val weatherFocus = remember { FocusRequester() }
	fun closeWeather() {
		weatherOpen = false
		runCatching { weatherFocus.requestFocus() }
	}
	BackHandler(enabled = weatherOpen) { closeWeather() }
	// Seamless screensaver entry (Apple TV feel): in the last seconds before the TV's screensaver is
	// due, Home slowly dims toward black, so the screensaver fades in from where Home left off.
	// Any key, or coming back from the screensaver (window refocused), brightens it again.
	val context = androidx.compose.ui.platform.LocalContext.current
	val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
	var preDream by remember { mutableStateOf(false) }
	var goodNight by remember { mutableStateOf(false) }
	LaunchedEffect(windowFocused) {
		preDream = false
		goodNight = false
		if (!windowFocused) return@LaunchedEffect
		idle.lastInputAt = System.currentTimeMillis()
		val timeout = runCatching {
			android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_OFF_TIMEOUT)
		}.getOrDefault(0).toLong()
		if (timeout < 30_000L) return@LaunchedEffect
		while (true) {
			delay(if (preDream) 250 else 1_000)
			val idleFor = System.currentTimeMillis() - idle.lastInputAt
			// Something kept the screensaver from starting (e.g. an app holds the screen on): undim.
			if (idleFor > timeout + 10_000L) idle.lastInputAt = System.currentTimeMillis()
			preDream = idleFor in (timeout - PreDreamMs)..(timeout + 10_000L)
			goodNight = idleFor in (timeout - GoodNightMs)..(timeout + 10_000L)
		}
	}
	val preDreamDim by animateFloatAsState(
		targetValue = if (preDream) 0.85f else 0f,
		animationSpec = tween(if (preDream) PreDreamMs.toInt() else 300, easing = LauncherMotion.EaseInOut),
		label = "preDream",
	)

	// Good night: the arrival backwards. The seat empties, the word sets, then the screensaver comes.
	val night = remember { androidx.compose.animation.core.Animatable(0f) }
	LaunchedEffect(goodNight) {
		if (!goodNight || animationsOff(context)) return@LaunchedEffect night.snapTo(0f)
		app.thelauncher.diag.Diagnostics.count("good_night")
		night.snapTo(REST)
		night.animateTo(0f, tween(1_900, easing = androidx.compose.animation.core.LinearEasing))
	}
	var arriving by remember(arrive) { mutableStateOf(arrive > 0 && !animationsOff(context)) }
	LaunchedEffect(arriving) { if (!arriving) actions.arrived() }
	// Asked for on the first evening.
	val appsAsked = app.thelauncher.settings.appsAsked.intValue
	val askedBefore = remember { appsAsked }
	LaunchedEffect(appsAsked) { if (appsAsked != askedBefore) { allAppsReady = true; allAppsOpen = true } }
	val longest = remember(arrive) { arriving && longestNight(context) }

	Box(
		Modifier
			.fillMaxSize()
			.drawWithContent {
				drawContent()
				if (preDreamDim > 0f) drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = preDreamDim))
				if (night.value > 0f) arrival(night.value, 150.dp, alpha = ((REST - night.value) / 90f).coerceIn(0f, 1f))
			}
			.background(LauncherColors.Black)
			// Any key = user is active: pauses the hero's auto-advance. No state write, no recomposition.
			.onPreviewKeyEvent {
				idle.lastInputAt = System.currentTimeMillis()
				if (preDream) { preDream = false; goodNight = false }
				// Nobody waits for the arrival: the key ends it and does its own job.
				if (arriving) { arriving = false; app.thelauncher.diag.Diagnostics.count("arrive_cut_short") }
				false
			},
	) {
		Box(Modifier.fillMaxSize().graphicsLayer { translationY = -slide.value * size.height }) {
			HomeContent(
				media = media,
				onPlayHero = actions::playHero,
				onInfoHero = actions::infoHero,
				onOpenProgress = actions::openProgress,
				onRemoveProgress = actions::removeProgress,
				onHideShow = actions::hideShow,
				onConnectSimkl = actions::connectSimkl,
				actions = actions,
				dock = moveOrder ?: dock,
				items = items,
				playStationOn = playStationOn,
				weather = weather,
				heroFocus = heroFocus,
				movingKey = movingKey,
				dockFocus = dockFocus,
				onDockLongPress = ::startMove,
				onDockMoveBy = { delta ->
					moveOrder = moveOrder?.let { list ->
						val from = list.indexOfFirst { it.key == movingKey }
						val to = (from + delta).coerceIn(0, list.lastIndex)
						if (from < 0 || from == to) list else list.toMutableList().apply { add(to, removeAt(from)) }
					}
				},
				onDockMoveEnd = { commit ->
					if (commit) moveOrder?.let { order -> actions.setDockOrder(order.map { it.key }) }
					movingKey = null
					moveOrder = null
				},
				onOpenAllApps = { dockFocus = null; allAppsOpen = true },
				onOpenNuvio = actions::openNuvio,
				fullScreenHero = fullScreenHero,
				weatherFocus = weatherFocus,
				onOpenWeather = { weatherOpen = true; app.thelauncher.diag.Diagnostics.count("weather_panel") },
				dockBelowHero = dockBelowHero,
			)
		}
		if (allAppsReady || allAppsOpen || sliding) {
			AllAppsScreen(
				items = items,
				dock = dock,
				firstFocus = allAppsFocus,
				modifier = Modifier.graphicsLayer {
					translationY = (1f - slide.value) * size.height
					alpha = if (slide.value == 0f) 0f else 1f // closed: skip drawing entirely
				},
				actions = object : AllAppsActions {
					override fun open(item: LauncherItem) = actions.open(item)
					override fun addToDock(key: String, replacing: String?) = actions.addToDock(key, replacing)
					override fun removeFromDock(key: String) = actions.removeFromDock(key)
					override fun appInfo(item: LauncherItem) = actions.appInfo(item)
					override fun uninstall(item: LauncherItem) = actions.uninstall(item)
					override fun hide(item: LauncherItem) = actions.hide(item.key)
					override fun close() { allAppsOpen = false }
					override fun setDockOrder(keys: List<String>) = actions.setDockOrder(keys)
				},
			)
		}
		app.thelauncher.designsystem.component.SlidingPanel(visible = weatherOpen && weather != null, width = 372.dp) {
			weather?.let { app.thelauncher.weather.WeatherPanel(it, onClose = ::closeWeather) }
		}
		if (arriving) Arrival(longest) { arriving = false }
	}
}

/** How long before the screensaver Home starts dimming. */
private const val PreDreamMs = 8_000L

/** The name says good night in the last two of them. */
private const val GoodNightMs = 2_100L

/** Focus targets may not be composed in the very first frame (e.g. lazy grid items). */
internal suspend fun requestWithRetry(requester: FocusRequester) {
	repeat(10) {
		// requestFocus() returns false (or throws, depending on Compose version) when not attached yet.
		val result: Any? = runCatching { requester.requestFocus() }.getOrNull()
		if (result != null && result != false) return
		delay(16)
	}
}

/**
 * Home: top bar + dock, the hero (Top picks carousel over a full-bleed backdrop) and Continue
 * watching. Whatever is Home's last row, Down from it opens All apps.
 */
@Composable
private fun HomeContent(
	media: HomeMedia,
	onPlayHero: (HeroItem) -> Unit,
	onInfoHero: (HeroItem) -> Unit,
	onOpenProgress: (ProgressItem) -> Unit,
	onRemoveProgress: (ProgressItem) -> Unit,
	onHideShow: (ProgressItem) -> Unit,
	onConnectSimkl: () -> Unit,
	actions: HomeActions,
	dock: List<DockApp>,
	items: List<LauncherItem>,
	playStationOn: Boolean,
	weather: Weather?,
	heroFocus: FocusRequester,
	movingKey: String?,
	dockFocus: DockFocusRequest?,
	onDockLongPress: (String) -> Unit,
	onDockMoveBy: (Int) -> Unit,
	onDockMoveEnd: (Boolean) -> Unit,
	onOpenAllApps: () -> Unit,
	onOpenNuvio: () -> Unit,
	fullScreenHero: Boolean,
	weatherFocus: FocusRequester,
	onOpenWeather: () -> Unit,
	dockBelowHero: Boolean,
) {
	// One title, which stays: see HomeTitle.
	val left = HomeTitle.leftOff
	val titles = remember(media.hero, left) { HomeTitle.titles(media.hero) }
	val heroIndex = titles.indexOfFirst { it.id == HomeTitle.shown }.coerceAtLeast(0)
	val current = titles.getOrNull(heroIndex)
	LaunchedEffect(current?.id) { current?.let { HomeTitle.seen(it.id) } }
	val minute by app.thelauncher.designsystem.rememberMinute()
	val heroUrl = if (media.nowPlaying == NowPlaying.None) current?.backdropUrl else null
	// Adaptive glass: brightness behind the controls for this slide (music/video heroes are dark).
	val toneContext = androidx.compose.ui.platform.LocalContext.current
	val dusk = remember(minute) { if (app.thelauncher.config.LauncherConfig(toneContext).eveningLight) app.thelauncher.weather.WeatherRepository.dusk(toneContext, minute) else 0f }
	var glassTarget by remember { mutableStateOf(0f) }
	LaunchedEffect(current?.backdropUrl, media.nowPlaying::class) {
		val url = current?.backdropUrl
		glassTarget = if (media.nowPlaying != NowPlaying.None || url == null) 0f
		else {
			runCatching { app.thelauncher.designsystem.Frost.forScreen(toneContext, url) }
			app.thelauncher.designsystem.Frost.tone(url)
				?: runCatching { app.thelauncher.hero.BackdropTone.lowerBrightness(toneContext, url) }.getOrDefault(0f)
		}
	}
	val glassTone by animateFloatAsState(glassTarget, tween(LauncherMotion.Crossfade), label = "glassTone")
	var frost by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
	var frostPrevious by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
	val frostMix = remember { androidx.compose.animation.core.Animatable(1f) }
	LaunchedEffect(heroUrl) {
		val next = heroUrl?.let { runCatching { app.thelauncher.designsystem.Frost.forScreen(toneContext, it) }.getOrNull() }
		frostPrevious = frost
		frost = next
		// Fade with the hero's crossfade instead of switching.
		frostMix.snapTo(0f)
		frostMix.animateTo(1f, tween(LauncherMotion.Crossfade, easing = LauncherMotion.EaseInOut))
		frostPrevious = null
	}
	val playing = media.nowPlaying
	// When the hero kind changes (music starts/stops, video paused), put focus on its main control.
	val heroKind = playing::class
	// Also when music stops: the focused Pause button disappears and focus would otherwise jump
	// to whatever is nearest (the weather), so OK would open the wrong thing.
	var lastHeroKind by remember { mutableStateOf<kotlin.reflect.KClass<*>?>(null) }
	LaunchedEffect(heroKind) {
		val wasMedia = lastHeroKind != null && lastHeroKind != NowPlaying.None::class
		lastHeroKind = heroKind
		if (playing != NowPlaying.None || wasMedia) requestWithRetry(heroFocus)
	}
	val downFromHero = { if (!media.showsContinueRow && !dockBelowHero) { onOpenAllApps(); true } else false }
	val dockEntry = remember { FocusRequester() }
	// Up from the music / paused-video hero: to the dock when it's on top, else to the top bar's weather.
	val upToDock = {
		val moved: Any? = runCatching { if (dockBelowHero) weatherFocus.requestFocus() else dockEntry.requestFocus() }.getOrNull()
		if ((moved == null || moved == false) && media.search) actions.openSearch()
	}
	// Full-screen hero (Netflix / Apple TV pattern): at rest the hero fills the screen and only the
	// top of Continue watching peeks in at the bottom; one Down slides the row up and dims the hero.
	// Translation only (graphicsLayer), so the slide never recomposes.
	val peek = fullScreenHero && playing == NowPlaying.None && (media.showsContinueRow || dockBelowHero)
	var rowFocused by remember { mutableStateOf(false) }
	var bigDockFocused by remember { mutableStateOf(false) }
	// Heights of what sits under the hero, measured, so each Down reveals exactly the next section.
	var dockBlockPx by remember { mutableIntStateOf(0) }
	var rowBlockPx by remember { mutableIntStateOf(0) }
	val density = androidx.compose.ui.platform.LocalDensity.current
	val shiftPx = if (!peek) 0f else with(density) {
		val peekPx = PeekVisible.toPx()
		when {
			rowFocused -> 0f
			// Apps up, Continue watching peeking below them.
			bigDockFocused -> (rowBlockPx - peekPx).coerceAtLeast(0f)
			// At rest: only the top of the first section below the hero shows.
			dockBelowHero -> (rowBlockPx + dockBlockPx - peekPx).coerceAtLeast(0f)
			else -> PeekShift.toPx()
		}
	}
	LaunchedEffect(media.showsContinueRow) { if (!media.showsContinueRow) rowBlockPx = 0 }
	val shift = animateFloatAsState(shiftPx, tween(LauncherMotion.ScreenSlide, easing = LauncherMotion.EaseInOut), label = "sectionsShift")
	val rowUp = animateFloatAsState(
		targetValue = if (rowFocused || bigDockFocused || !peek) 1f else 0f,
		animationSpec = tween(LauncherMotion.ScreenSlide, easing = LauncherMotion.EaseInOut),
		label = "rowUp",
	)
	androidx.compose.runtime.CompositionLocalProvider(
		app.thelauncher.designsystem.LocalGlassTone provides glassTone,
		app.thelauncher.designsystem.LocalFrost provides frost,
		app.thelauncher.designsystem.LocalFrostPrevious provides frostPrevious,
		app.thelauncher.designsystem.LocalFrostMix provides frostMix.asState(),
	) {
	Box(Modifier.fillMaxSize()) {
		when (playing) {
			is NowPlaying.Music -> AmbientGlow(app.thelauncher.media.rememberCover(playing), Modifier.fillMaxSize())
			is NowPlaying.VideoPaused -> AmbientGlow(playing.art, Modifier.fillMaxSize())
			NowPlaying.None -> if (current != null) HeroBackdrop(
				current,
				if (fullScreenHero) Modifier.fillMaxSize()
				else Modifier.fillMaxWidth().height(if (media.showsContinueRow) 430.dp else 540.dp),
				dusk = dusk,
			)
		}
		if (peek) {
			// Dims the hero while the row is up.
			Box(Modifier.fillMaxSize().graphicsLayer { alpha = rowUp.value * 0.45f }.background(LauncherColors.Black))
		}
		// Search lies above Home, as All apps lies below: Up from whatever is on top brings it in.
		// A held Up stops at the top row first.
		val focus = androidx.compose.ui.platform.LocalFocusManager.current
		Column(
			Modifier.fillMaxSize()
				.onKeyEvent { e ->
					if (!media.search || movingKey != null || e.type != KeyEventType.KeyDown || e.key != Key.DirectionUp) return@onKeyEvent false
					if (!focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Up) && e.nativeKeyEvent.repeatCount == 0) actions.openSearch()
					true
				}
				.padding(horizontal = LauncherSpacing.SafeHorizontal, vertical = LauncherSpacing.SafeVertical),
		) {
			val dockRow: @Composable () -> Unit = {
				Dock(
					modifier = Modifier.focusRequester(dockEntry),
					apps = dock,
					playStationOn = playStationOn,
					movingKey = movingKey,
					focusRequest = dockFocus,
					onLongPress = onDockLongPress,
					onMoveBy = onDockMoveBy,
					onMoveEnd = onDockMoveEnd,
				)
			}
			// Dock position (Launcher settings): in the top bar, or below the hero where it's easier to reach.
			TopBar(weather = weather, weatherFocus = weatherFocus, onWeatherClick = onOpenWeather) { if (!dockBelowHero) dockRow() }
			// The hero takes all the space the Continue watching row (pinned to the bottom) leaves.
			Spacer(Modifier.weight(1f))
			Column(Modifier.graphicsLayer { translationY = shift.value }) {
				if (playing is NowPlaying.Music) {
					MusicHero(playing, mainFocus = heroFocus, onOpenApp = actions::openSpotify, onDown = downFromHero, onUp = upToDock)
				} else if (playing is NowPlaying.VideoPaused) {
					VideoPausedHero(
						playing,
						mainFocus = heroFocus,
						onResume = { actions.resumeVideo(playing) },
						onStartOver = { actions.startOverVideo(playing) },
						onDown = downFromHero,
						onUp = upToDock,
					)
				} else if (titles.isNotEmpty()) {
					HeroContent(
						items = titles,
						index = heroIndex,
						onIndexChange = { HomeTitle.step(titles[it].id) },
						catalogLabel = media.heroLabel,
						minute = minute,
						leftOff = left?.takeIf { it.item.id == current?.id },
						mainButtonFocus = heroFocus,
						onPlay = onPlayHero,
						onInfo = onInfoHero,
						playerOn = media.playerOn,
						onDownFromButtons = { if (!media.showsContinueRow && !dockBelowHero) { onOpenAllApps(); true } else false },
					)
				} else {
					// No catalog configured yet (or never loaded): a quiet stand-in hero.
					PillButton(
						text = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.home_open_nuvio),
						onClick = onOpenNuvio,
						icon = LauncherIcons.Play,
						onImagery = false,
						modifier = Modifier
							.focusRequester(heroFocus)
							.onPreviewKeyEvent { e ->
								if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && !media.showsContinueRow) { onOpenAllApps(); true } else false
							},
					)
				}
				if (dockBelowHero) {
					// Below the hero the dock is the large, wordmark-tile version (shared/family TVs).
					Column(Modifier.onSizeChanged { dockBlockPx = it.height }) {
					Spacer(Modifier.height(18.dp))
					app.thelauncher.dock.BigDock(
						apps = dock,
						items = items,
						movingKey = movingKey,
						focusRequest = dockFocus,
						onLongPress = onDockLongPress,
						onMoveBy = onDockMoveBy,
						onMoveEnd = onDockMoveEnd,
						modifier = Modifier.focusRequester(dockEntry).onFocusChanged { bigDockFocused = it.hasFocus },
						onDown = { if (!media.showsContinueRow) { onOpenAllApps(); true } else false },
					)
					}
				}
				if (media.showsContinueRow) Column(Modifier.onSizeChanged { rowBlockPx = it.height }) {
					Spacer(Modifier.height(26.dp))
					ContinueWatchingRow(
						items = media.continueWatching,
						simkl = media.simkl,
						onOpen = onOpenProgress,
						onRemove = onRemoveProgress,
						onHideShow = onHideShow,
						onDetails = actions::progressDetails,
						onMark = actions::markProgress,
						onRest = actions::progressRest,
						onConnectSimkl = onConnectSimkl,
						onDown = onOpenAllApps,
						modifier = Modifier.onFocusChanged { rowFocused = it.hasFocus },
					)
				} else {
					// Classic layout keeps the hero at the same height without the row; full-screen lets it sit low.
					Spacer(Modifier.height(if (fullScreenHero) 24.dp else 120.dp))
				}
			}
		}
	}
	}
}

/** How far the hero and Continue watching sit lower at rest: leaves the row's title and the top of its cards in view. */
private val PeekShift = 100.dp

/** How much of the next section shows at the bottom while it isn't focused. */
private val PeekVisible = 44.dp
