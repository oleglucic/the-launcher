package app.thelauncher.hero

import androidx.lifecycle.repeatOnLifecycle
import app.thelauncher.designsystem.component.FactsRow
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import app.thelauncher.home.seatSpot
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.CarouselDots
import app.thelauncher.designsystem.component.IconSquareButton
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.images.Images
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay

/** When a key was last pressed, for the screensaver; never triggers recomposition. */
class Idle {
	var lastInputAt: Long = 0L
}

/**
 * Full-bleed backdrop behind the top of Home: the hero's textless backdrop, crossfading
 * (~600 ms) between slides, with its shade already in it.
 */
@Composable
fun HeroBackdrop(item: HeroItem?, modifier: Modifier = Modifier, dusk: Float = 0f, page: Boolean = false) {
	val context = LocalContext.current
	val url = item?.backdropUrl
	// One pre-composed image per slide (backdrop + all scrims baked in) at the screen's own size;
	// the crossfade only blends two finished images (cheap on this GPU). At 60 % it was visibly soft.
	var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
	val w = boxSize.width
	val h = boxSize.height
	var composed by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
	LaunchedEffect(w, h) { if (w > 0 && h > 0) HomeTitle.sized(w, h) }
	LaunchedEffect(url, w, h) {
		if (url == null || w <= 0 || h <= 0) { composed = null; return@LaunchedEffect }
		// A page opened from Home begins with Home's picture and gets its own shade within the crossfade.
		if (page) composed = BackdropComposer.cached(url, w, h, page = true) ?: HomeTitle.picture(url, w, h) ?: BackdropComposer.cached(url, w, h)
		val own = if (page) null else HomeTitle.picture(url, w, h)
		composed = own ?: BackdropComposer.cached(url, w, h, page) ?: runCatching { BackdropComposer.compose(context, url, w, h, page) }.getOrNull() ?: composed.takeIf { page }
	}
	// Loaded while Home was out of sight: there from the first frame.
	val ready = if (url != null && w > 0 && !page) HomeTitle.picture(url, w, h) else null
	LaunchedEffect(HomeTitle.shown) { delay(1_000); HomeTitle.settled() }
	// Evening light: multiplied, so black stays black.
	val light = remember(dusk) { if (dusk <= 0f) null else androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.ui.graphics.lerp(Color.White, EVENING, dusk), androidx.compose.ui.graphics.BlendMode.Modulate) }
	Box(modifier.onSizeChanged { boxSize = it }) {
		Crossfade(targetState = ready ?: composed, animationSpec = if (HomeTitle.unseen) androidx.compose.animation.core.snap() else tween(LauncherMotion.Crossfade, easing = LauncherMotion.EaseInOut), label = "backdrop") { image ->
			if (image != null) {
				androidx.compose.foundation.Image(
					bitmap = image,
					contentDescription = null,
					contentScale = ContentScale.FillBounds,
					colorFilter = light,
					modifier = Modifier.fillMaxSize(),
				)
			}
		}
	}
}

/** What's left of the picture's red, green and blue at night. */
private val EVENING = Color(0.82f, 0.74f, 0.64f)

/** Its line on Home: the middle is here, and it is never higher. */
private val LineHeight = 120.dp

/**
 * The title on Home, one line that reads like a sentence: its name, what it is about, play. It stays
 * until someone comes back from elsewhere; Right from play and Left from info go through the others.
 */
@Composable
fun HeroContent(
	items: List<HeroItem>,
	index: Int,
	onIndexChange: (Int) -> Unit,
	mainButtonFocus: FocusRequester,
	onPlay: (HeroItem) -> Unit,
	onInfo: (HeroItem) -> Unit,
	onDown: () -> Boolean,
	modifier: Modifier = Modifier,
	playerOn: Boolean = false,
) {
	val item = items.getOrNull(index)
	val context = LocalContext.current
	// Our own player, once it's set up: "Resume" when this title was started.
	val watched by remember { app.thelauncher.home.Repos.history(context).items }.collectAsState()
	val started = remember(item?.id, playerOn, watched) { playerOn && item != null && app.thelauncher.player.Playback.resumePoint(context, item.id)?.started == true }
	// The marks say where you are while you go through the titles, then leave.
	var steps by remember { mutableIntStateOf(0) }
	var marks by remember { mutableStateOf(false) }
	LaunchedEffect(steps) { if (steps > 0) { marks = true; delay(3_000); marks = false } }
	val marksShown = animateFloatAsState(if (marks) 1f else 0f, tween(LauncherMotion.HeroTextOut), label = "marks")
	// The words wait for the logo: they stand beside its real width and never move afterwards.
	var stands by remember { mutableStateOf<HeroItem?>(null) }
	LaunchedEffect(item) {
		if (item != null && stands?.id != item.id && !HomeTitle.logoReady(item)) withTimeoutOrNull(900) { HomeTitle.logo(context, item) }
		stands = item
		// The next one either way is ready when it's asked for.
		if (steps > 0 && items.size > 1) for (by in listOf(1, items.size - 1)) HomeTitle.logo(context, items[(index + by) % items.size])
	}
	LaunchedEffect(Unit) { HomeBadges.pictures(context) }
	val life = androidx.lifecycle.compose.LocalLifecycleOwner.current
	LaunchedEffect(items, index) {
		life.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
			delay(4_000)
			try { HomeBadges.prepareAround(context, items, index) }
			catch (e: kotlinx.coroutines.CancellationException) { throw e }
			catch (e: Exception) { timber.log.Timber.w("Home badges: %s", e.javaClass.simpleName) }
		}
	}
	val now = if (item != null && HomeTitle.unseen && HomeTitle.logoReady(item)) item else stands

	Box(modifier.fillMaxWidth().height(LineHeight)) {
		Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
			AnimatedContent(
				targetState = now,
				modifier = Modifier.weight(1f),
				contentKey = { it?.id },
				contentAlignment = Alignment.CenterStart,
				transitionSpec = {
					// Gentle: the old text fades out softly, the new one rises a few dp after a beat.
					(if (HomeTitle.unseen) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
					else (fadeIn(tween(LauncherMotion.HeroTextIn, delayMillis = LauncherMotion.Stagger, easing = LauncherMotion.EaseOut)) +
						slideInVertically(tween(LauncherMotion.HeroTextIn, delayMillis = LauncherMotion.Stagger, easing = LauncherMotion.EaseOut)) { it / 28 }) togetherWith
						fadeOut(tween(LauncherMotion.HeroTextOut, easing = LauncherMotion.EaseInOut))) using null
				},
				label = "heroText",
			) { shown -> if (shown != null) Row(Modifier.height(LineHeight), verticalAlignment = Alignment.CenterVertically) { Sentence(shown) } }
			// Two buttons only. Play: one app, picked by the "Play button" setting (installed
			// streaming app that has the title, or Nuvio; the trailer when neither). Info: the
			// title's page in Nuvio when it's installed, else our own info card (with a QR to
			// the title's page for the phone). Streaming apps can't open a title's page from
			// outside, so the info button never goes to them.
			val infoFocus = remember { FocusRequester() }
			fun Modifier.keys(left: () -> Unit, right: () -> Unit) = onPreviewKeyEvent { e ->
				if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
				when (e.key) {
					Key.DirectionLeft -> { left(); true }
					Key.DirectionRight -> { right(); true }
					Key.DirectionDown -> onDown()
					else -> false
				}
			}
			fun step(by: Int) { if (items.size > 1) { steps++; onIndexChange((index + by + items.size) % items.size) } }
			val nuvio = remember(items) { Trailers.nuvioInstalled(context) }
			val playButton = remember(items) { app.thelauncher.config.LauncherConfig(context).playButton }
			val service = item?.watchOn?.takeIf { playButton != "nuvio_only" }
			val serviceName = app.thelauncher.sources.StreamingServices.nameOf(service)
			val useService = service != null && serviceName != null && (playButton == "service" || !nuvio)
			var infoFor by remember { mutableStateOf<HeroItem?>(null) }
			var menuFor by remember { mutableStateOf<HeroItem?>(null) }
			// 24 between the story and the sign, which stands in the middle of its place.
			Spacer(Modifier.width(15.dp))
			IconSquareButton(
				icon = LauncherIcons.Info,
				contentDescription = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.home_info),
				bare = true,
				onClick = {
					item?.let {
						if (playerOn || nuvio) onInfo(it) else {
							infoFor = it
							app.thelauncher.diag.Diagnostics.count("hero_info_card")
						}
					}
				},
				modifier = Modifier.focusRequester(infoFocus).keys(left = { step(-1) }, right = { runCatching { mainButtonFocus.requestFocus() } }),
			)
			infoFor?.let { title -> InfoCard(title) { infoFor = null } }
			Spacer(Modifier.width(8.dp))
			Box {
				PillButton(
					text = when {
						playerOn -> app.thelauncher.designsystem.L10n.tr(if (started) nl.ndat.tvlauncher.R.string.title_resume else nl.ndat.tvlauncher.R.string.title_play)
						useService -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.hero_watch_on, serviceName!!)
						nuvio -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.hero_play_in_nuvio)
						else -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.hero_trailer)
					},
					onClick = {
						item?.let {
							when {
								playerOn -> onPlay(it)
								useService -> {
									app.thelauncher.diag.Diagnostics.count("hero_watch_on")
									HeroTaste.record(context, it)
									app.thelauncher.sources.StreamingServices.open(context, service!!, it.title)
								}
								nuvio -> onPlay(it)
								else -> Trailers.open(context, it)
							}
						}
					},
					icon = LauncherIcons.Play,
					onLongClick = if (playerOn) ({ menuFor = item }) else null,
					modifier = Modifier.focusRequester(mainButtonFocus).seatSpot().keys(left = { runCatching { infoFocus.requestFocus() } }, right = { step(1) }),
				)
				menuFor?.let { title ->
					val close = { menuFor = null }
					fun go(intent: android.content.Intent) { close(); runCatching { context.startActivity(intent) } }
					app.thelauncher.allapps.AppMenu(
						title = null,
						entries = buildList {
							add(app.thelauncher.allapps.MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.title_start_over)) { go(app.thelauncher.player.Playback.intent(context, title, fromStart = true)) })
							add(app.thelauncher.allapps.MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.title_versions)) { go(app.thelauncher.title.TitleActivity.intent(context, title, versions = true)) })
							if (nuvio) add(app.thelauncher.allapps.MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.title_open_in_nuvio)) { go(NuvioLinks.details(title.type, title.id)) })
						},
						onDismiss = close,
					)
				}
			}
		}
		if (items.size > 1) CarouselDots(count = items.size, selected = index, modifier = Modifier.align(Alignment.TopEnd).padding(top = 20.dp).graphicsLayer { alpha = marksShown.value })
	}
}

/** The name, and beside its real width what it is about. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.Sentence(item: HeroItem) {
	val context = LocalContext.current
	// As it was when the title came: nothing is added while someone is looking.
	val badges = remember(item.id) { HomeBadges.of(context, item.id) }
	var logoFailed by remember(item.logoUrl) { mutableStateOf(false) }
	// As it was when the title came, like the badges.
	val logo = remember(item.logoUrl) { item.logoUrl?.let { app.thelauncher.images.BlackLogos.known(context, it) ?: it } }
	if (logo != null && !logoFailed) AsyncImage(
		model = logoRequest(context, logo),
		imageLoader = Images.loader(context),
		contentDescription = item.title,
		contentScale = ContentScale.Fit,
		onError = { logoFailed = true },
		modifier = Modifier.widthIn(max = 210.dp).heightIn(max = 72.dp),
	) else BasicText(
		item.title,
		Modifier.widthIn(max = 210.dp).heightIn(max = 96.dp),
		style = LauncherType.HeroTitle.copy(lineHeight = 1.1.em),
		color = { LauncherColors.TextPrimary },
		maxLines = 2,
		overflow = TextOverflow.Ellipsis,
		// A long name gets smaller before it's cut.
		autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = LauncherType.HeroTitle.fontSize, stepSize = 1.sp),
	)
	Spacer(Modifier.width(36.dp))
	androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f, fill = false).widthIn(max = 470.dp)) {
		val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 0)
		val width = constraints.maxWidth
		val story = remember(item.description, width) {
			wholeSentences(item.description.orEmpty()) { text ->
				!measurer.measure(text, StoryStyle, maxLines = 2, constraints = androidx.compose.ui.unit.Constraints(maxWidth = width)).hasVisualOverflow
			}
		}
		Column {
			val noRating = remember(item.id) { app.thelauncher.progress.Spoilers.hidesRating(context, item.id) }
			FactsRow(
				listOfNotNull(item.genres.firstOrNull()?.lowercase(app.thelauncher.designsystem.L10n.dateLocale), item.runtime),
				rating = item.rating?.takeIf { item.ratingSource != "tmdb" && !noRating },
				badges = badges,
			)
			if (story.isNotEmpty()) {
				Spacer(Modifier.height(5.dp))
				BasicText(story, style = StoryStyle, color = { LauncherColors.TextPrimary.copy(alpha = 0.72f) }, maxLines = 2, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

private val StoryStyle = LauncherType.Body.copy(lineHeight = 22.sp)

/** [fade]: a logo that has to be loaded first comes up softly. */
@Composable
internal fun HeroTitle(item: HeroItem?, logoHeight: androidx.compose.ui.unit.Dp = 90.dp, fade: Boolean = false) {
	val context = LocalContext.current
	if (item == null) return
	var logoFailed by remember(item.logoUrl) { mutableStateOf(false) }
	val logo = app.thelauncher.images.rememberLogo(item.logoUrl, patienceMs = 1_500)
	if (item.logoUrl != null && !logoFailed) {
		if (logo == null) Spacer(Modifier.fillMaxWidth().height(logoHeight))
		else AsyncImage(
			model = logoRequest(context, logo, fade),
			imageLoader = Images.loader(context),
			contentDescription = item.title,
			contentScale = ContentScale.Fit,
			alignment = Alignment.BottomStart,
			onError = { logoFailed = true },
			modifier = Modifier.fillMaxWidth().height(logoHeight),
		)
	} else {
		BasicText(item.title, style = LauncherType.HeroTitle, color = { LauncherColors.TextPrimary }, maxLines = 2, overflow = TextOverflow.Ellipsis)
	}
}

/** [logo]: as [app.thelauncher.images.BlackLogos] says. */
internal fun logoRequest(context: android.content.Context, logo: Any, fade: Boolean = false): ImageRequest =
	ImageRequest.Builder(context).data(if (logo is String) Images.tmdbSized(context, logo) else logo)
		.size(if (Images.highRes(context)) 1000 else 500, if (Images.highRes(context)) 400 else 200).crossfade(if (fade) 260 else 0).build()

/** Page for a title on the phone: IMDb when known, else TMDB. */
private fun phoneUrl(item: HeroItem): String = when {
	item.id.startsWith("tt") -> "https://www.imdb.com/title/" + item.id.substringBefore(":") + "/"
	item.id.startsWith("tmdb:") -> "https://www.themoviedb.org/" + (if (item.type == "movie") "movie" else "tv") + "/" + item.id.removePrefix("tmdb:").substringBefore(":")
	else -> "https://www.themoviedb.org/search?query=" + java.net.URLEncoder.encode(item.title, "UTF-8")
}

/** Card with the title's details and a QR to its page for the phone; Back or OK closes it. */
@Composable
private fun InfoCard(item: HeroItem, onClose: () -> Unit) {
	androidx.compose.ui.window.Popup(
		alignment = Alignment.Center,
		onDismissRequest = onClose,
		properties = androidx.compose.ui.window.PopupProperties(focusable = true, dismissOnBackPress = true),
	) {
		val focus = remember { FocusRequester() }
		LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
		app.thelauncher.designsystem.component.Panel {
			androidx.compose.foundation.layout.Column(
				Modifier.padding(24.dp).focusRequester(focus).focusable()
					.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyUp && (e.key == Key.DirectionCenter || e.key == Key.Enter)) { onClose(); true } else false },
				horizontalAlignment = Alignment.CenterHorizontally,
			) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Column(Modifier.width(420.dp)) {
						BasicText(item.title, style = LauncherType.SectionTitle, color = { app.thelauncher.designsystem.LauncherColors.TextPrimary })
						Spacer(Modifier.height(6.dp))
						val meta = listOfNotNull(item.year, item.genres.take(3).joinToString(", ").takeIf { it.isNotBlank() }, item.runtime, item.rating?.let { "★ $it" }).joinToString("   ")
						if (meta.isNotBlank()) BasicText(meta, style = LauncherType.Label, color = { app.thelauncher.designsystem.LauncherColors.TextSecondary })
						item.description?.let {
							Spacer(Modifier.height(12.dp))
							BasicText(it, style = LauncherType.Label, maxLines = 9, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = { app.thelauncher.designsystem.LauncherColors.TextPrimary })
						}
					}
					Spacer(Modifier.width(24.dp))
					Column(horizontalAlignment = Alignment.CenterHorizontally) {
						androidx.compose.foundation.layout.Box(Modifier.size(160.dp).background(app.thelauncher.designsystem.LauncherColors.White).padding(10.dp)) {
							app.thelauncher.settings.QrCode(phoneUrl(item), Modifier.fillMaxSize())
						}
						Spacer(Modifier.height(8.dp))
						BasicText(
							app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.hero_scan_for_more),
							Modifier.width(160.dp),
							style = LauncherType.Label,
							color = { app.thelauncher.designsystem.LauncherColors.TextSecondary },
						)
					}
				}
			}
		}
	}
}
