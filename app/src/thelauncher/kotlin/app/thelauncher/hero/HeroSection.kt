package app.thelauncher.hero

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.CarouselDots
import app.thelauncher.designsystem.component.IconSquareButton
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.images.Images
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Darkening at the left edge, behind the hero title and the clock. */
const val LEFT_SCRIM = 0.82f

/** Mutable "last time the user pressed a key", read by the carousel; never triggers recomposition. */
class Idle {
	var lastInputAt: Long = 0L
	var lastSlideAt: Long = System.currentTimeMillis()
	/** True while focus is below the hero (Continue watching): the carousel holds still. */
	var paused: Boolean = false
	/** True while All apps or the weather panel covers Home: no slide changes or pill animation underneath. */
	@Volatile var hidden: Boolean = false
	val holding: Boolean get() = paused || hidden
}

/**
 * Full-bleed backdrop behind the top of Home: the hero's textless backdrop, crossfading
 * (~600 ms) between slides, fading to pure black at the left (behind the text) and bottom.
 */
@Composable
fun HeroBackdrop(item: HeroItem?, modifier: Modifier = Modifier, next: HeroItem? = null) {
	val context = LocalContext.current
	val url = item?.backdropUrl
	// One pre-composed image per slide (backdrop + all scrims baked in), at 60 % of the box's
	// pixel size (≈ the 780 px source, so no visible loss); the crossfade only blends two
	// finished images (cheap on this GPU).
	// High-res TVs (Images.highRes): full screen size from the original TMDB image, so big 4K
	// panels aren't soft.
	var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
	val scale = if (Images.highRes(context)) 1f else 0.6f
	val w = (boxSize.width * scale).toInt()
	val h = (boxSize.height * scale).toInt()
	var composed by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
	LaunchedEffect(url, w, h) {
		if (url == null || w <= 0 || h <= 0) { composed = null; return@LaunchedEffect }
		composed = BackdropComposer.cached(url, w, h) ?: runCatching { BackdropComposer.compose(context, url, w, h) }.getOrNull()
		// Prepare the next slide now, so its change never waits on decoding.
		next?.backdropUrl?.let { runCatching { BackdropComposer.compose(context, it, w, h) } }
	}
	Box(modifier.onSizeChanged { boxSize = it }) {
		Crossfade(targetState = composed, animationSpec = tween(LauncherMotion.Crossfade, easing = LauncherMotion.EaseInOut), label = "backdrop") { image ->
			if (image != null) {
				androidx.compose.foundation.Image(
					bitmap = image,
					contentDescription = null,
					contentScale = ContentScale.FillBounds,
					modifier = Modifier.fillMaxSize(),
				)
			}
		}
	}
}

/**
 * Hero text + buttons for the current Top pick. Left/Right at the ends of the button row step
 * through the carousel; it also auto-advances every ~8 s while Home is idle and resumed.
 */
@Composable
fun HeroContent(
	items: List<HeroItem>,
	index: Int,
	onIndexChange: (Int) -> Unit,
	catalogLabel: String,
	idle: Idle,
	mainButtonFocus: FocusRequester,
	onPlay: (HeroItem) -> Unit,
	onInfo: (HeroItem) -> Unit,
	onDownFromButtons: () -> Boolean,
	modifier: Modifier = Modifier,
	playerOn: Boolean = false,
) {
	val item = items.getOrNull(index)
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	// The loop below outlives recompositions: read the *current* index/callback, not the
	// values captured when it started (that bug made it advance once and then stop).
	val currentIndex by rememberUpdatedState(index)
	val currentOnIndexChange by rememberUpdatedState(onIndexChange)

	// Auto-advance every ~8 s while Home is in front and the remote hasn't been touched for ~8 s.
	LaunchedEffect(items.size) {
		if (items.size < 2) return@LaunchedEffect
		lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			while (true) {
				delay(1_000)
				val now = System.currentTimeMillis()
				if (!idle.holding && now - idle.lastInputAt >= LauncherMotion.CarouselInterval && now - idle.lastSlideAt >= LauncherMotion.CarouselInterval) {
					idle.lastSlideAt = now
					currentOnIndexChange((currentIndex + 1) % items.size)
				}
			}
		}
	}

	// Time left on this slide, shown by the active dot: counts from the later of the last slide
	// change and the last key press (that's when the auto-advance timer restarts); empty while
	// paused. One smooth linear animation per slide; the dot reads it only in its graphics layer
	// (scaleX), so each frame is a RenderThread property change: no recomposition, no redraw.
	val slideProgress = remember { androidx.compose.animation.core.Animatable(0f) }
	LaunchedEffect(items.size) {
		if (items.size < 2) return@LaunchedEffect
		lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			var shown: Pair<Long, Boolean>? = null
			var run: kotlinx.coroutines.Job? = null
			while (true) {
				val start = maxOf(idle.lastSlideAt, idle.lastInputAt)
				val now = start to idle.holding
				if (now != shown) {
					shown = now
					run?.cancel()
					run = launch {
						if (idle.holding) { slideProgress.snapTo(0f); return@launch }
						val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(0L)
						slideProgress.snapTo((elapsed.toFloat() / LauncherMotion.CarouselInterval).coerceIn(0f, 1f))
						val left = (LauncherMotion.CarouselInterval - elapsed).coerceAtLeast(0L)
						slideProgress.animateTo(1f, androidx.compose.animation.core.tween(left.toInt(), easing = androidx.compose.animation.core.LinearEasing))
					}
				}
				delay(250) // only notices slide changes, key presses and pauses; the fill animates itself
			}
		}
	}


	Column(modifier) {
		// Title (logo artwork or serif title), meta and description crossfade + rise, staggered.
		AnimatedContent(
			targetState = item,
			transitionSpec = {
				// Gentle: the old text fades out softly, the new one rises a few dp after a beat.
				(fadeIn(tween(LauncherMotion.HeroTextIn, delayMillis = LauncherMotion.Stagger, easing = LauncherMotion.EaseOut)) +
					slideInVertically(tween(LauncherMotion.HeroTextIn, delayMillis = LauncherMotion.Stagger, easing = LauncherMotion.EaseOut)) { it / 28 }) togetherWith
					fadeOut(tween(LauncherMotion.HeroTextOut, easing = LauncherMotion.EaseInOut))
			},
			label = "heroText",
		) { shown ->
			Column {
				Box(Modifier.height(96.dp).widthIn(max = if (shown?.logoUrl != null) 300.dp else 460.dp), contentAlignment = Alignment.BottomStart) {
					HeroTitle(shown, 72.dp)
				}
				Spacer(Modifier.height(14.dp))
				val meta = listOfNotNull(
					shown?.year,
					shown?.genres?.takeIf { it.isNotEmpty() }?.joinToString(", "),
					shown?.runtime,
					shown?.rating?.let { if (shown.ratingSource == "tmdb") "TMDB $it" else "IMDb $it" },
				)
				Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
					meta.forEach { BasicText(it, style = LauncherType.HeroMeta, color = { LauncherColors.TextPrimary.copy(alpha = 0.85f) }) }
				}
				Spacer(Modifier.height(8.dp))
				BasicText(
					shown?.description.orEmpty(),
					Modifier.width(470.dp).heightIn(min = 40.dp),
					style = LauncherType.Body,
					color = { LauncherColors.TextSecondary },
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
		Spacer(Modifier.height(16.dp))
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Medium)) {
			fun Modifier.carouselKeys(isFirst: Boolean, isLast: Boolean) = onPreviewKeyEvent { e ->
				if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
				when {
					e.key == Key.DirectionLeft && isFirst && items.size > 1 -> { onIndexChange((index - 1 + items.size) % items.size); true }
					e.key == Key.DirectionRight && isLast && items.size > 1 -> { onIndexChange((index + 1) % items.size); true }
					e.key == Key.DirectionDown -> onDownFromButtons()
					else -> false
				}
			}
			// Two buttons only. Play: one app, picked by the "Play button" setting (installed
			// streaming app that has the title, or Nuvio; the trailer when neither). Info: the
			// title's page in Nuvio when it's installed, else our own info card (with a QR to
			// the title's page for the phone). Streaming apps can't open a title's page from
			// outside, so the info button never goes to them.
			val context = LocalContext.current
			val nuvio = remember(items) { Trailers.nuvioInstalled(context) }
			val playButton = remember(items) { app.thelauncher.config.LauncherConfig(context).playButton }
			val service = item?.watchOn?.takeIf { playButton != "nuvio_only" }
			val serviceName = app.thelauncher.sources.StreamingServices.nameOf(service)
			val useService = service != null && serviceName != null && (playButton == "service" || !nuvio)
			var infoFor by remember { mutableStateOf<HeroItem?>(null) }
			// Our own player, once it's set up: "Resume" when this title was started.
			val watched by remember { app.thelauncher.home.Repos.history(context).items }.collectAsState()
			val started = remember(item?.id, playerOn, watched) { playerOn && item != null && app.thelauncher.player.Playback.resumePoint(context, item.id)?.started == true }
			var menuFor by remember { mutableStateOf<HeroItem?>(null) }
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
				modifier = Modifier.focusRequester(mainButtonFocus).carouselKeys(isFirst = true, isLast = false),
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
			IconSquareButton(
				icon = LauncherIcons.Info,
				contentDescription = app.thelauncher.designsystem.L10n.tr(if (nuvio && !playerOn) nl.ndat.tvlauncher.R.string.hero_more_info_in_nuvio else nl.ndat.tvlauncher.R.string.hero_more_info),
				onClick = {
					item?.let {
						if (playerOn || nuvio) onInfo(it) else {
							infoFor = it
							app.thelauncher.diag.Diagnostics.count("hero_info_card")
						}
					}
				},
				modifier = Modifier.carouselKeys(isFirst = false, isLast = true),
			)
			infoFor?.let { shown -> InfoCard(shown) { infoFor = null } }
			Spacer(Modifier.weight(1f))
			if (items.size > 1) {
				// The catalog the current title comes from (mixed catalogs: changes per slide).
				// Fades with the title when the slide changes catalog.
				Crossfade(
					targetState = (item?.catalog ?: catalogLabel.takeIf { it.isNotBlank() })?.let(::catalogName),
					animationSpec = tween(LauncherMotion.HeroTextIn, easing = LauncherMotion.EaseInOut),
					label = "catalogLabel",
				) { label ->
					if (label != null) BasicText(label, style = LauncherType.Label, color = { LauncherColors.TextTertiary })
				}
				Spacer(Modifier.width(LauncherSpacing.Medium))
				CarouselDots(count = items.size, selected = index, progress = { slideProgress.value })
			}
		}
	}
}

/** [fade]: a logo that has to be loaded first comes up softly. */
@Composable
internal fun HeroTitle(item: HeroItem?, logoHeight: androidx.compose.ui.unit.Dp = 90.dp, fade: Boolean = false) {
	val context = LocalContext.current
	if (item == null) return
	var logoFailed by remember(item.logoUrl) { mutableStateOf(false) }
	if (item.logoUrl != null && !logoFailed) {
		AsyncImage(
			model = ImageRequest.Builder(context).data(Images.tmdbSized(context, item.logoUrl))
				.size(if (Images.highRes(context)) 1000 else 500, if (Images.highRes(context)) 400 else 200).crossfade(if (fade) 260 else 0).build(),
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

/** Keeps a stable carousel index across item list refreshes. */
@Composable
fun rememberHeroIndex(items: List<HeroItem>) = remember { mutableIntStateOf(0) }.also { state ->
	if (state.intValue >= items.size) state.intValue = 0
}

/** Common catalog names (Cinemeta and most addons) in the UI language; others as the addon names them. */
private fun catalogName(name: String): String {
	val sr = mapOf(
		"Popular" to "Popularno", "Featured" to "Izdvojeno", "New" to "Novo", "Trending" to "U trendu",
		"Top" to "Najbolje", "Top Rated" to "Najbolje ocenjeno", "Top Picks for You" to "Preporuke za tebe",
		"Top picks for you" to "Preporuke za tebe", "Movies" to "Filmovi", "Series" to "Serije",
	)
	return if (app.thelauncher.designsystem.L10n.serbian) sr[name] ?: sr[name.trim()] ?: name else name
}


/** Page for a title on the phone: IMDb when known, else TMDB. */
private fun phoneUrl(item: HeroItem): String = when {
	item.id.startsWith("tt") -> "https://www.imdb.com/title/" + item.id.substringBefore(":") + "/"
	item.id.startsWith("tmdb:") -> "https://www.themoviedb.org/" + (if (item.type == "movie") "movie" else "tv") + "/" + item.id.removePrefix("tmdb:").substringBefore(":")
	else -> "https://www.themoviedb.org/search?query=" + java.net.URLEncoder.encode(item.title, "UTF-8")
}

/** Frosted card with the title's details and a QR to its page for the phone; Back or OK closes it. */
@Composable
private fun InfoCard(item: HeroItem, onClose: () -> Unit) {
	androidx.compose.ui.window.Popup(
		alignment = Alignment.Center,
		onDismissRequest = onClose,
		properties = androidx.compose.ui.window.PopupProperties(focusable = true, dismissOnBackPress = true),
	) {
		val focus = remember { FocusRequester() }
		LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
		app.thelauncher.designsystem.component.GlassPanel(strong = true) {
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
