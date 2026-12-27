package app.thelauncher.hero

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

/** Darkening at the left edge, behind the hero title and the clock. */
const val LEFT_SCRIM = 0.82f

/** When a key was last pressed, for the screensaver; never triggers recomposition. */
class Idle {
	var lastInputAt: Long = 0L
}

/**
 * Full-bleed backdrop behind the top of Home: the hero's textless backdrop, crossfading
 * (~600 ms) between slides, fading to pure black at the left (behind the text) and bottom.
 */
@Composable
fun HeroBackdrop(item: HeroItem?, modifier: Modifier = Modifier, dusk: Float = 0f) {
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
	LaunchedEffect(w, h) { if (w > 0 && h > 0) HomeTitle.sized(w, h) }
	LaunchedEffect(url, w, h) {
		if (url == null || w <= 0 || h <= 0) { composed = null; return@LaunchedEffect }
		composed = HomeTitle.picture(url, w, h) ?: BackdropComposer.cached(url, w, h) ?: runCatching { BackdropComposer.compose(context, url, w, h) }.getOrNull()
	}
	// Loaded while Home was out of sight: there from the first frame.
	val ready = if (url != null && w > 0) HomeTitle.picture(url, w, h) else null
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

/**
 * Text and buttons of the title on Home. It stays until someone comes back from elsewhere; Left and
 * Right at the ends of the button row go through the others. [leftOff]: this one was stopped halfway.
 */
@Composable
fun HeroContent(
	items: List<HeroItem>,
	index: Int,
	onIndexChange: (Int) -> Unit,
	catalogLabel: String,
	minute: Long,
	mainButtonFocus: FocusRequester,
	onPlay: (HeroItem) -> Unit,
	onInfo: (HeroItem) -> Unit,
	onDownFromButtons: () -> Boolean,
	modifier: Modifier = Modifier,
	playerOn: Boolean = false,
	leftOff: app.thelauncher.player.Watched? = null,
) {
	val item = items.getOrNull(index)
	val context = LocalContext.current
	// Our own player, once it's set up: "Resume" when this title was started.
	val watched by remember { app.thelauncher.home.Repos.history(context).items }.collectAsState()
	val started = remember(item?.id, playerOn, watched) { playerOn && item != null && app.thelauncher.player.Playback.resumePoint(context, item.id)?.started == true }
	// A series: only once its episode was begun, for then its length is known.
	val left = remember(item?.id, item?.runtime, watched, playerOn) {
		if (item == null) null
		else app.thelauncher.player.Playback.leftMs(context, item.id, if (item.type == "movie") app.thelauncher.designsystem.Durations.parse(item.runtime) else null)
	}
	val ends = remember(left, minute) { left?.let { app.thelauncher.designsystem.endsAt(context, minute, it) } }
	// The marks say where you are while you go through the titles, then leave.
	var steps by remember { mutableIntStateOf(0) }
	var marks by remember { mutableStateOf(false) }
	LaunchedEffect(steps) { if (steps > 0) { marks = true; delay(3_000); marks = false } }
	val marksShown = animateFloatAsState(if (marks) 1f else 0f, tween(LauncherMotion.HeroTextOut), label = "marks")
	var kept by remember { mutableStateOf(false) }
	LaunchedEffect(HomeTitle.keptUntil) {
		val rest = HomeTitle.keptUntil - android.os.SystemClock.elapsedRealtime()
		if (rest > 0) { kept = true; app.thelauncher.diag.Diagnostics.count("home_kept_at"); delay(rest); kept = false }
	}

	Column(modifier) {
		// Title (logo artwork or serif title), meta and description crossfade + rise, staggered.
		AnimatedContent(
			targetState = item,
			transitionSpec = {
				// Gentle: the old text fades out softly, the new one rises a few dp after a beat.
				if (HomeTitle.unseen) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
				else (fadeIn(tween(LauncherMotion.HeroTextIn, delayMillis = LauncherMotion.Stagger, easing = LauncherMotion.EaseOut)) +
					slideInVertically(tween(LauncherMotion.HeroTextIn, delayMillis = LauncherMotion.Stagger, easing = LauncherMotion.EaseOut)) { it / 28 }) togetherWith
					fadeOut(tween(LauncherMotion.HeroTextOut, easing = LauncherMotion.EaseInOut))
			},
			label = "heroText",
		) { shown ->
			Column {
				if (leftOff != null) {
					BasicText(
						if (kept) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.home_kept_at, app.thelauncher.media.time(leftOff.positionMs)) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.home_where_you_left_off),
						style = LauncherType.Label,
						color = { LauncherColors.TextSecondary },
					)
					Spacer(Modifier.height(6.dp))
				}
				Box(Modifier.height(96.dp).widthIn(max = if (shown?.logoUrl != null) 300.dp else 460.dp), contentAlignment = Alignment.BottomStart) {
					HeroTitle(shown, 72.dp)
				}
				Spacer(Modifier.height(14.dp))
				val meta = if (leftOff != null) listOfNotNull(
					leftOff.season?.let { "S$it E${leftOff.episode}" },
					app.thelauncher.player.Playback.timeLeft(leftOff.durationMs - leftOff.positionMs),
				) else listOfNotNull(
					shown?.year,
					shown?.genres?.takeIf { it.isNotEmpty() }?.joinToString(", "),
					shown?.runtime,
					shown?.rating?.let { if (shown.ratingSource == "tmdb") "TMDB $it" else "IMDb $it" },
				)
				Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
					meta.forEach { BasicText(it, style = LauncherType.HeroMeta, color = { LauncherColors.TextPrimary.copy(alpha = 0.85f) }) }
					if (ends != null) BasicText(ends, style = LauncherType.HeroMeta.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = { LauncherColors.TextPrimary })
				}
				if (leftOff == null) Spacer(Modifier.height(8.dp))
				if (leftOff == null) BasicText(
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
					e.key == Key.DirectionLeft && isFirst && items.size > 1 -> { steps++; onIndexChange((index - 1 + items.size) % items.size); true }
					e.key == Key.DirectionRight && isLast && items.size > 1 -> { steps++; onIndexChange((index + 1) % items.size); true }
					e.key == Key.DirectionDown -> onDownFromButtons()
					else -> false
				}
			}
			// Two buttons only. Play: one app, picked by the "Play button" setting (installed
			// streaming app that has the title, or Nuvio; the trailer when neither). Info: the
			// title's page in Nuvio when it's installed, else our own info card (with a QR to
			// the title's page for the phone). Streaming apps can't open a title's page from
			// outside, so the info button never goes to them.
			val nuvio = remember(items) { Trailers.nuvioInstalled(context) }
			val playButton = remember(items) { app.thelauncher.config.LauncherConfig(context).playButton }
			val service = item?.watchOn?.takeIf { playButton != "nuvio_only" }
			val serviceName = app.thelauncher.sources.StreamingServices.nameOf(service)
			val useService = service != null && serviceName != null && (playButton == "service" || !nuvio)
			var infoFor by remember { mutableStateOf<HeroItem?>(null) }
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
				modifier = Modifier.focusRequester(mainButtonFocus).seatSpot().carouselKeys(isFirst = true, isLast = false),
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
					targetState = if (leftOff != null) null else (item?.catalog ?: catalogLabel.takeIf { it.isNotBlank() })?.let(::catalogName),
					animationSpec = tween(LauncherMotion.HeroTextIn, easing = LauncherMotion.EaseInOut),
					label = "catalogLabel",
				) { label ->
					if (label != null) BasicText(label, style = LauncherType.Label, color = { LauncherColors.TextTertiary })
				}
				Spacer(Modifier.width(LauncherSpacing.Medium))
				CarouselDots(count = items.size, selected = index, modifier = Modifier.graphicsLayer { alpha = marksShown.value })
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
			model = logoRequest(context, item.logoUrl, fade),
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

internal fun logoRequest(context: android.content.Context, url: String, fade: Boolean = false): ImageRequest =
	ImageRequest.Builder(context).data(Images.tmdbSized(context, url))
		.size(if (Images.highRes(context)) 1000 else 500, if (Images.highRes(context)) 400 else 200).crossfade(if (fade) 260 else 0).build()

/** Common catalog names (Cinemeta and most addons) in the UI language; others as the addon names them. */
internal fun catalogName(name: String, serbian: Boolean = app.thelauncher.designsystem.L10n.serbian): String {
	val sr = mapOf(
		"Popular" to "Popularno", "Featured" to "Izdvojeno", "New" to "Novo", "Trending" to "U trendu",
		"Top" to "Najbolje", "Top Rated" to "Najbolje ocenjeno", "Top Picks for You" to "Preporuke za tebe",
		"Top picks for you" to "Preporuke za tebe", "Movies" to "Filmovi", "Series" to "Serije",
	)
	// Words of ours are small; an addon's own names stay as it writes them.
	sr[name.trim()]?.let { return (if (serbian) it else name.trim()).lowercase() }
	// "THE CORE" beside "Top picks for you" shouts: written like the others. Short names stay (HBO, TV).
	if (name.any(Char::isLowerCase) || name.count(Char::isLetter) < 5) return name
	return name.split(' ').map { word ->
		when {
			word in SHORT_NAMES || word.any(Char::isDigit) -> word
			else -> word.lowercase()
		}
	}.joinToString(" ")
}

private val SHORT_NAMES = setOf("HBO", "BBC", "AMC", "ABC", "NBC", "CBS", "TV", "UK", "US", "USA", "DC", "MCU", "IMDB", "HDR")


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
