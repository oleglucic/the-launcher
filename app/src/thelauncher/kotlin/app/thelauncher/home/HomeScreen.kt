package app.thelauncher.home

import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import app.thelauncher.dock.DockLine
import app.thelauncher.dock.DockApp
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
	LaunchedEffect(media.hero.isNotEmpty()) {
		if (!allAppsOpen && movingKey == null) requestWithRetry(heroFocus)
	}
	LaunchedEffect(allAppsOpen) {
		if (allAppsOpen) requestWithRetry(allAppsFocus)
		else requestWithRetry(heroFocus)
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
		targetValue = if (preDream) 1f else 0f, // black before the screensaver comes: nobody sees them change places
		animationSpec = tween(if (preDream) PreDreamMs.toInt() else 300, easing = LauncherMotion.EaseInOut),
		label = "preDream",
	)

	// The first photo is opened while Home dims.
	LaunchedEffect(preDream) {
		if (preDream) app.thelauncher.screensaver.NextPhoto.homeDims(context) else app.thelauncher.screensaver.NextPhoto.homeIsBack()
	}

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
				if (night.value > 0f) arrival(night.value, 150.dp, alpha = ((REST - night.value) / 220f).coerceIn(0f, 1f))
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
				playStationOn = playStationOn,
				weather = weather,
				heroFocus = heroFocus,
				movingKey = movingKey,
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
				onOpenAllApps = { allAppsOpen = true },
				onOpenNuvio = actions::openNuvio,
				fullScreenHero = fullScreenHero,
				weatherFocus = weatherFocus,
				onOpenWeather = { weatherOpen = true; app.thelauncher.diag.Diagnostics.count("weather_panel") },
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
 * Home: one line about one title over its picture, one line of apps under it, and Continue watching
 * below the edge until Down is pressed. Whatever is Home's last row, Down from it opens All apps.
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
	playStationOn: Boolean,
	weather: Weather?,
	heroFocus: FocusRequester,
	movingKey: String?,
	onDockLongPress: (String) -> Unit,
	onDockMoveBy: (Int) -> Unit,
	onDockMoveEnd: (Boolean) -> Unit,
	onOpenAllApps: () -> Unit,
	onOpenNuvio: () -> Unit,
	fullScreenHero: Boolean,
	weatherFocus: FocusRequester,
	onOpenWeather: () -> Unit,
) {
	// One title, which stays: see HomeTitle.
	val titles = media.hero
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
	val scope = androidx.compose.runtime.rememberCoroutineScope()
	val firstApp = remember { FocusRequester() }
	val lastApp = remember { FocusRequester() }
	val firstCard = remember { FocusRequester() }
	val row = androidx.compose.foundation.lazy.rememberLazyListState()
	/** False when there is nobody to take the focus. */
	fun focus(on: FocusRequester): Boolean {
		val moved: Any? = runCatching { on.requestFocus() }.getOrNull()
		return moved != null && moved != false
	}
	// One way down: play, the apps, Continue watching from its first card, All apps.
	val belowApps: () -> Unit = {
		if (media.showsContinueRow) scope.launch { row.scrollToItem(0); requestWithRetry(firstCard) } else onOpenAllApps()
	}
	val downFromHero = { if (dock.isEmpty() || !focus(firstApp)) belowApps(); true }
	// Up from the music / paused-video hero: the weather, else what lies above Home.
	val upFromMedia = { if (!focus(weatherFocus) && media.search) actions.openSearch() }
	// At rest only the title's line and the apps are there; Continue watching waits below the edge. On the
	// apps everything rises until it shows, in it until it is whole. Translation only, never recomposes.
	val line = playing == NowPlaying.None
	var rowFocused by remember { mutableStateOf(false) }
	var dockFocused by remember { mutableStateOf(false) }
	val riseTo = when {
		!line || !media.showsContinueRow -> 0.dp
		rowFocused -> RowRise
		dockFocused || !fullScreenHero -> DockRise
		else -> 0.dp
	}
	val rise = animateFloatAsState(with(androidx.compose.ui.platform.LocalDensity.current) { riseTo.toPx() }, tween(LauncherMotion.ScreenSlide, easing = LauncherMotion.EaseInOut), label = "homeRise")
	val below = animateFloatAsState(
		targetValue = if (line && (rowFocused || dockFocused && media.showsContinueRow)) 1f else 0f,
		animationSpec = tween(LauncherMotion.ScreenSlide, easing = LauncherMotion.EaseInOut),
		label = "homeBelow",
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
			NowPlaying.None -> if (current != null) HeroBackdrop(current, Modifier.fillMaxSize(), dusk = dusk)
		}
		// Search lies above Home, as All apps lies below: Up from whatever is on top brings it in.
		// A held Up stops at the top row first.
		val manager = androidx.compose.ui.platform.LocalFocusManager.current
		Box(
			Modifier.fillMaxSize()
				.onKeyEvent { e ->
					if (!media.search || movingKey != null || e.type != KeyEventType.KeyDown || e.key != Key.DirectionUp) return@onKeyEvent false
					if (!manager.moveFocus(androidx.compose.ui.focus.FocusDirection.Up) && e.nativeKeyEvent.repeatCount == 0) actions.openSearch()
					true
				},
		) {
			val dockLine: @Composable (Modifier) -> Unit = { place ->
				DockLine(
					apps = dock,
					playStationOn = playStationOn,
					movingKey = movingKey,
					first = firstApp,
					last = lastApp,
					onLongPress = onDockLongPress,
					onMoveBy = onDockMoveBy,
					onMoveEnd = onDockMoveEnd,
					onUp = { focus(heroFocus) },
					onDown = belowApps,
					modifier = place.onFocusChanged { dockFocused = it.hasFocus },
				)
			}
			val watching: @Composable (Modifier) -> Unit = { place ->
				ContinueWatchingRow(
					items = media.continueWatching,
					simkl = media.simkl,
					state = row,
					first = firstCard,
					onOpen = onOpenProgress,
					onRemove = onRemoveProgress,
					onHideShow = onHideShow,
					onDetails = actions::progressDetails,
					onMark = actions::markProgress,
					onRest = actions::progressRest,
					onConnectSimkl = onConnectSimkl,
					onDown = onOpenAllApps,
					onUp = { if (dock.isEmpty() || !focus(lastApp)) focus(heroFocus) },
					modifier = place.onFocusChanged { rowFocused = it.hasFocus },
				)
			}
			TopBar(Modifier.padding(horizontal = LauncherSpacing.SafeHorizontal, vertical = LauncherSpacing.SafeVertical), weather, weatherFocus, onOpenWeather)
			if (line) {
				// Darker behind what has come up.
				Box(Modifier.fillMaxSize().graphicsLayer { alpha = below.value * 0.35f }.background(LauncherColors.Black))
				// Taller than the screen: what waits below the edge is part of it.
				Box(
					Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(SheetHeight)
						.graphicsLayer { translationY = -rise.value }
						.padding(horizontal = LauncherSpacing.SafeHorizontal),
				) {
					if (titles.isNotEmpty()) HeroContent(
						items = titles,
						index = heroIndex,
						onIndexChange = { HomeTitle.step(titles[it].id) },
						mainButtonFocus = heroFocus,
						onPlay = onPlayHero,
						onInfo = onInfoHero,
						onDown = downFromHero,
						playerOn = media.playerOn,
						modifier = Modifier.padding(top = TitleTop),
					)
					// No catalog configured yet (or never loaded): only a quiet stand-in for play.
					else Box(Modifier.padding(top = TitleTop).fillMaxWidth().height(120.dp), contentAlignment = Alignment.CenterEnd) {
						PillButton(
							text = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.home_open_nuvio),
							onClick = onOpenNuvio,
							icon = LauncherIcons.Play,
							onImagery = false,
							modifier = Modifier
								.focusRequester(heroFocus)
								.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) downFromHero() else false },
						)
					}
					if (dock.isNotEmpty()) dockLine(Modifier.padding(top = DockTop))
					if (media.showsContinueRow) watching(Modifier.padding(top = RowTop))
				}
			} else Column(Modifier.fillMaxSize().padding(horizontal = LauncherSpacing.SafeHorizontal, vertical = LauncherSpacing.SafeVertical)) {
				// Music and a paused video take the title's place; everything under them is in sight.
				Spacer(Modifier.weight(1f))
				if (playing is NowPlaying.Music) {
					MusicHero(playing, mainFocus = heroFocus, onOpenApp = actions::openSpotify, onDown = downFromHero, onUp = upFromMedia)
				} else if (playing is NowPlaying.VideoPaused) {
					VideoPausedHero(
						playing,
						mainFocus = heroFocus,
						onResume = { actions.resumeVideo(playing) },
						onStartOver = { actions.startOverVideo(playing) },
						onDown = downFromHero,
						onUp = upFromMedia,
					)
				}
				Spacer(Modifier.height(14.dp))
				if (dock.isNotEmpty()) dockLine(Modifier)
				if (media.showsContinueRow) {
					Spacer(Modifier.height(10.dp))
					watching(Modifier)
				}
			}
		}
	}
	}
}

/** Where the three parts of Home stand, on 960 x 540: the middle of the title's line at 400, of the apps at 500. */
private val TitleTop = 340.dp
private val DockTop = 476.dp
private val RowTop = 540.dp
private val SheetHeight = 720.dp

/** How far they rise when the apps have the focus, and when Continue watching has it. */
private val DockRise = 96.dp
private val RowRise = 154.dp
