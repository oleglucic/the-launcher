package app.thelauncher.player

import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.MediaBadges
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.images.Images
import app.thelauncher.stream.Badges
import app.thelauncher.stream.TvAbilities
import app.thelauncher.stream.Lang
import app.thelauncher.title.Segment
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import nl.ndat.tvlauncher.R
import java.util.Locale
import android.graphics.Color as AndroidColor

/** What the buttons do; remote keys go through [PlayerActivity]. */
interface PlayerActions {
	fun startOver()
	fun next()
	fun skip()
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(session: PlayerSession?, subtitles: PlayerSubtitles?, ui: PlayerUi, message: String?, actions: PlayerActions) {
	val scale = subtitles?.scale ?: 1f
	val quiet = subtitles?.quiet == true
	var view by remember { mutableStateOf<PlayerView?>(null) }
	/** The layer for subtitles that aren't in the film's own file. */
	var lines by remember { mutableStateOf<SubtitleView?>(null) }
	val raise = with(LocalDensity.current) { SubtitlesUp.toPx() }
	Box(Modifier.fillMaxSize().background(LauncherColors.Black)) {
		// PlayerView only for its picture (right shape, own hardware layer) and subtitles.
		AndroidView(
			factory = { context ->
				PlayerView(context).apply {
					useController = false
					isFocusable = false
					subtitleView?.look()
					descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
					view = this
				}
			},
			update = {
				it.player = session?.player
				it.subtitleView?.size(scale)
				it.subtitleView?.visibility = if (quiet) android.view.View.INVISIBLE else android.view.View.VISIBLE
			},
			onRelease = { it.player = null },
			modifier = Modifier.fillMaxSize(),
		)
		// A better version takes over: the last picture stays until its first one.
		DisposableEffect(view, session) {
			session?.show = { p ->
				view?.let {
					it.setKeepContentOnPlayerReset(true)
					it.player = p
					it.setKeepContentOnPlayerReset(false)
				}
			}
			onDispose { session?.show = null }
		}
		// The setting: the TV switches to the film's own rhythm, even if the screen goes black for a moment.
		val rate = session?.frameRate ?: 0f
		LaunchedEffect(view, session?.player, rate) {
			if (session?.forceFrameRate != true || rate <= 0f || android.os.Build.VERSION.SDK_INT < 31) return@LaunchedEffect
			val surface = (view?.videoSurfaceView as? android.view.SurfaceView)?.holder?.surface ?: return@LaunchedEffect
			runCatching { surface.setFrameRate(rate, android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, android.view.Surface.CHANGE_FRAME_RATE_ALWAYS) }
		}
		if (session != null && subtitles?.shown != null) {
			AndroidView(
				factory = { SubtitleView(it).apply { look(); lines = this } },
				update = { it.size(scale) },
				onRelease = { lines = null },
				modifier = Modifier.fillMaxSize(),
			)
			LaunchedEffect(lines, subtitles) {
				var last: List<Cue>? = null
				while (true) {
					val now = subtitles.at(session.position)
					if (now != last) lines?.setCues(now)
					last = now
					delay(100)
				}
			}
		}
		// While the controls are up, the text sits above them instead of behind.
		LaunchedEffect(view, lines, ui.visible) {
			val up = if (ui.visible) -raise else 0f
			listOfNotNull(view?.subtitleView, lines).forEach { it.animate().translationY(up).setDuration(if (ui.visible) 180 else 250).start() }
		}
		val problem = message ?: if (session?.failed == true) L10n.tr(R.string.player_failed_retry) else null
		// The film's picture and logo until the film itself is there; both stay behind a message.
		AnimatedVisibility(session?.opened != true || problem != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(700))) {
			Loading(ui, calm = problem != null)
		}
		if (problem != null) {
			BasicText(
				problem,
				Modifier.align(Alignment.BottomCenter).padding(horizontal = LauncherSpacing.SafeHorizontal, vertical = 84.dp).widthIn(max = 560.dp),
				style = LauncherType.SectionTitle.copy(textAlign = TextAlign.Center), color = { LauncherColors.TextPrimary },
			)
			return@Box
		}
		if (session == null) return@Box
		if (session.opened && ui.seekTarget == null && session.buffering || session.reconnecting) {
			Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
				Spinner(Modifier)
				if (session.reconnecting) BasicText(L10n.tr(R.string.player_reconnecting), Modifier.padding(top = 14.dp), style = LauncherType.Button, color = { LauncherColors.TextPrimary })
			}
		}
		if (!session.opened) return@Box
		AnimatedVisibility(!ui.visible && session.paused && ui.menu == null, enter = fadeIn(tween(500)), exit = fadeOut(tween(200))) { Paused(session, ui) }
		AnimatedVisibility(ui.visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(250))) { Controls(session, ui, actions) }
		ContentWarning(session, ui)
		ui.next?.let { if (ui.menu == null) NextCard(it, ui.countdown, Modifier.align(Alignment.BottomEnd).padding(end = LauncherSpacing.SafeHorizontal, bottom = if (ui.visible) 130.dp else LauncherSpacing.SafeVertical)) }
		val offer = ui.skip.takeIf { ui.skipOffered && !ui.visible && !session.paused && ui.menu == null && ui.next == null }
		var part by remember { mutableStateOf(offer) }
		if (offer != null) part = offer
		AnimatedVisibility(offer != null, Modifier.align(Alignment.BottomEnd), enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) { part?.let { SkipOffer(it) } }
		ui.menu?.let { menu -> TrackPanel(session, subtitles, menu, ui, Modifier.align(Alignment.CenterEnd)) }
	}
}

/** Room for the timeline and its buttons, less the room there always is below subtitles. */
private val SubtitlesUp = 84.dp

/** White letters with a thin dark edge, as on the big services; the TV's own caption style when one is switched on. */
@OptIn(UnstableApi::class)
private fun SubtitleView.look() {
	if (context.getSystemService(CaptioningManager::class.java)?.isEnabled == true) return setUserDefaultStyle()
	val letters = runCatching {
		val font = Font.Builder(resources, R.font.instrument_sans).setFontVariationSettings("'wght' 600").setWeight(600).build()
		// Only Latin letters inside: the TV's own font for all others.
		Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).setSystemFallback("sans-serif").build()
	}.getOrNull()
	setStyle(CaptionStyleCompat(AndroidColor.WHITE, AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, AndroidColor.argb(210, 0, 0, 0), letters))
}

/** On top of the size set in the TV's caption settings. */
@OptIn(UnstableApi::class)
private fun SubtitleView.size(scale: Float) {
	if (scale == 1f) setUserDefaultTextSize() else setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale)
}

/** The film's own picture, dark, with its logo breathing in the middle. Still when [calm]. */
@Composable
private fun Loading(ui: PlayerUi, calm: Boolean) {
	val context = LocalContext.current
	val item = ui.details?.item
	Box(Modifier.fillMaxSize().background(LauncherColors.Black), contentAlignment = Alignment.Center) {
		if (item?.backdropUrl != null) AsyncImage(
			model = ImageRequest.Builder(context).data(item.backdropUrl).size(960, 540).crossfade(300).build(),
			imageLoader = Images.loader(context),
			contentDescription = null,
			contentScale = ContentScale.Crop,
			modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.38f },
		)
		val breath = if (calm) null else rememberInfiniteTransition(label = "loading").animateFloat(0f, 1f, infiniteRepeatable(tween(1_300, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
		var noLogo by remember(item?.logoUrl) { mutableStateOf(item?.logoUrl == null) }
		Box(
			Modifier.graphicsLayer {
				val b = breath?.value ?: 1f
				alpha = 0.45f + 0.55f * b
				scaleX = 1f + 0.03f * b
				scaleY = scaleX
			},
		) {
			if (!noLogo) AsyncImage(
				model = ImageRequest.Builder(context).data(item?.logoUrl).size(500, 200).build(),
				imageLoader = Images.loader(context),
				contentDescription = item?.title,
				contentScale = ContentScale.Fit,
				onError = { noLogo = true },
				modifier = Modifier.size(340.dp, 130.dp),
			) else BasicText(ui.heading, Modifier.widthIn(max = 640.dp), style = LauncherType.HeroTitle.copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
		}
	}
}

/** Paused for a while: what this is, over the still picture. Any key brings the controls back. */
@Composable
private fun Paused(session: PlayerSession, ui: PlayerUi) {
	val details = ui.details
	Box(
		Modifier.fillMaxSize()
			.background(LauncherColors.Black.copy(alpha = 0.45f))
			.background(Brush.horizontalGradient(listOf(LauncherColors.Black.copy(alpha = 0.75f), Color.Transparent))),
	) {
		Column(Modifier.align(Alignment.CenterStart).padding(start = LauncherSpacing.SafeHorizontal).width(520.dp)) {
			BasicText(L10n.tr(R.string.player_youre_watching), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
			BasicText(ui.heading, Modifier.padding(top = 6.dp), style = LauncherType.HeroTitle, maxLines = 2, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
			if (ui.subheading.isNotBlank()) BasicText(ui.subheading, Modifier.padding(top = 4.dp), style = LauncherType.SectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
			Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
				listOfNotNull(details?.item?.year, details?.item?.runtime).forEach { BasicText(it, style = LauncherType.HeroMeta, color = { LauncherColors.TextSecondary }) }
				val tv by produceState<TvAbilities?>(null, session) { value = session.abilities.await() }
				MediaBadges(listOfNotNull(details?.certificate) + tv?.let { Badges.of(session.tracks, session.streamName, it) }.orEmpty())
			}
			val text = ui.episode?.overview ?: details?.item?.description
			if (!text.isNullOrBlank()) BasicText(text, Modifier.padding(top = 12.dp), style = LauncherType.Body, maxLines = 4, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextSecondary })
		}
	}
}

/** Readable over any picture. */
private fun TextStyle.withShadow() = copy(shadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 1f), 6f))

/** Top left for the first seconds, as on the big services: age rating and why. */
@Composable
private fun ContentWarning(session: PlayerSession, ui: PlayerUi) {
	val age = ui.details?.certificate
	if (ui.warningsShown || age == null && ui.warnings.isEmpty()) return
	var on by remember { mutableStateOf(false) }
	LaunchedEffect(session) {
		delay(1_200) // the loading screen has gone
		on = true
		delay(7_000)
		on = false
		delay(600)
		ui.warningsShown = true
	}
	AnimatedVisibility(on && !ui.visible, enter = fadeIn(tween(500)), exit = fadeOut(tween(500))) {
		Row(Modifier.padding(start = LauncherSpacing.SafeHorizontal, top = LauncherSpacing.SafeVertical).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
			Box(Modifier.width(3.dp).fillMaxHeight().background(LauncherColors.White))
			Column(Modifier.padding(start = 10.dp, top = 2.dp, bottom = 2.dp).widthIn(max = 420.dp)) {
				if (age != null) BasicText(L10n.tr(R.string.player_rated, age), style = LauncherType.Button.withShadow(), color = { LauncherColors.TextPrimary })
				if (ui.warnings.isNotEmpty()) {
					val text = ui.warnings.map { L10n.tr(it.text) }.joinToString(", ").replaceFirstChar { it.uppercase() }
					BasicText(text, style = LauncherType.Label.withShadow(), color = { LauncherColors.TextPrimary.copy(alpha = 0.85f) })
				}
			}
		}
	}
}

@Composable
private fun Controls(session: PlayerSession, ui: PlayerUi, actions: PlayerActions) {
	// Read twice a second, and only while the controls are on screen.
	var position by remember { mutableLongStateOf(session.position) }
	var duration by remember { mutableLongStateOf(session.duration) }
	var buffered by remember { mutableLongStateOf(session.buffered) }
	LaunchedEffect(session) {
		while (true) {
			position = session.position
			duration = session.duration
			buffered = session.buffered
			delay(500)
		}
	}
	val timeline = remember { FocusRequester() }
	val buttons = remember { FocusRequester() }
	LaunchedEffect(ui.onButtons, ui.menu) {
		if (ui.menu == null) runCatching { (if (ui.onButtons) buttons else timeline).requestFocus() }
	}
	val shown = ui.seekTarget ?: position
	val context = LocalContext.current
	Box(Modifier.fillMaxSize()) {
		Row(
			Modifier.fillMaxWidth()
				.background(Brush.verticalGradient(listOf(LauncherColors.Scrim, Color.Transparent)))
				.padding(horizontal = LauncherSpacing.SafeHorizontal).padding(top = LauncherSpacing.SafeVertical, bottom = 48.dp),
		) {
			Column(Modifier.weight(1f)) {
				BasicText(ui.heading, style = LauncherType.SectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
				if (ui.subheading.isNotBlank()) BasicText(ui.subheading, Modifier.padding(top = 2.dp), style = LauncherType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextSecondary })
			}
			if (duration > 0) {
				val end = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(System.currentTimeMillis() + (duration - shown).coerceAtLeast(0)))
				BasicText(L10n.tr(R.string.player_ends_at, end), Modifier.padding(start = 24.dp), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
			}
		}
		Column(
			Modifier
				.align(Alignment.BottomCenter)
				.fillMaxWidth()
				.background(Brush.verticalGradient(listOf(Color.Transparent, LauncherColors.Scrim)))
				.padding(horizontal = LauncherSpacing.SafeHorizontal)
				.padding(top = 48.dp, bottom = LauncherSpacing.SafeVertical),
		) {
			val share = if (duration > 0) (shown.toFloat() / duration).coerceIn(0f, 1f) else 0f
			Box(Modifier.fillMaxWidth().height(34.dp)) {
				if (ui.seekTarget != null) BasicText(
					clock(shown),
					Modifier
						.layout { text, limits ->
							val t = text.measure(limits.copy(minWidth = 0, minHeight = 0))
							layout(limits.maxWidth, t.height) { t.place((limits.maxWidth * share - t.width / 2f).toInt().coerceIn(0, (limits.maxWidth - t.width).coerceAtLeast(0)), 0) }
						}
						.background(LauncherColors.White, LauncherShapes.Button)
						.padding(horizontal = 10.dp, vertical = 4.dp),
					style = LauncherType.Button, color = { LauncherColors.OnFocus },
				)
			}
			Box(
				Modifier
					.fillMaxWidth()
					.height(14.dp)
					.focusRequester(timeline)
					.focusable()
					.drawBehind {
						if (duration <= 0) return@drawBehind
						val h = (if (ui.onButtons) 3.dp else 5.dp).toPx()
						val top = (size.height - h) / 2
						val r = CornerRadius(h / 2)
						fun part(part: Float, color: Color) = drawRoundRect(color, Offset(0f, top), Size(size.width * part.coerceIn(0f, 1f), h), r)
						part(1f, LauncherColors.ProgressTrack)
						part(buffered.toFloat() / duration, LauncherColors.ProgressTrack)
						part(share, LauncherColors.ProgressFill)
						if (!ui.onButtons) drawCircle(LauncherColors.White, 7.dp.toPx(), Offset(size.width * share, size.height / 2))
					},
			)
			// One line: where the film is, what can be changed, what is left. OK on the timeline plays and pauses.
			Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
				BasicText(clock(shown), Modifier.align(Alignment.CenterStart), style = LauncherType.Time, color = { LauncherColors.TextPrimary })
				Row(horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.XSmall)) {
					if (ui.subheading.isNotBlank()) PlayerButton(LauncherIcons.Replay, R.string.player_start_over, onClick = actions::startOver)
					PlayerButton(LauncherIcons.Sound, R.string.player_audio) { ui.menu = TrackMenu.Audio }
					PlayerButton(LauncherIcons.Subtitles, R.string.player_subtitles, Modifier.focusRequester(buttons)) { ui.menu = TrackMenu.Subtitles }
					ui.skip?.let { PlayerButton(LauncherIcons.Forward, it.kind.text, onClick = actions::skip) }
					if (ui.hasNext) PlayerButton(LauncherIcons.SkipNext, if (ui.subheading.isNotBlank()) R.string.player_next else R.string.player_next_film, onClick = actions::next)
				}
				BasicText(if (duration > 0) "-" + clock((duration - shown).coerceAtLeast(0)) else "", Modifier.align(Alignment.CenterEnd), style = LauncherType.Time, color = { LauncherColors.TextSecondary })
			}
		}
	}
}

/** Only an icon; its name slides out beside it while it's focused. */
@Composable
private fun PlayerButton(icon: ImageVector, name: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	val focused by source.collectIsFocusedAsState()
	Row(
		modifier
			.height(30.dp)
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick)
			.padding(horizontal = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		val color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) }
		Image(rememberVectorPainter(icon), contentDescription = L10n.tr(name), modifier = Modifier.size(17.dp), colorFilter = ColorFilter.tint(color()))
		AnimatedVisibility(focused, enter = expandHorizontally(tween(180)) + fadeIn(tween(180)), exit = shrinkHorizontally(tween(140)) + fadeOut(tween(90))) {
			BasicText(L10n.tr(name), Modifier.padding(start = 7.dp), style = LauncherType.Button, maxLines = 1, softWrap = false, color = { color() })
		}
	}
}

/** Side list: audio tracks, or subtitle languages. Holding a language lists its versions. OK picks; Back closes. */
@Composable
private fun TrackPanel(session: PlayerSession, subtitles: PlayerSubtitles?, menu: TrackMenu, ui: PlayerUi, modifier: Modifier) {
	val focus = remember(menu, ui.versions) { FocusRequester() }
	LaunchedEffect(menu, ui.versions) { runCatching { focus.requestFocus() } }
	val versions = ui.versions
	Column(
		modifier
			.fillMaxHeight()
			.width(320.dp)
			.background(LauncherColors.Tile)
			.verticalScroll(remember(menu, versions) { ScrollState(0) })
			.padding(horizontal = LauncherSpacing.XLarge, vertical = LauncherSpacing.SafeVertical),
		verticalArrangement = Arrangement.spacedBy(LauncherSpacing.XSmall),
	) {
		when {
			menu == TrackMenu.Audio -> AudioTracks(session, focus)
			subtitles == null -> Unit
			versions != null -> SubtitleVersions(session, subtitles, versions, focus)
			else -> SubtitleLanguages(session, subtitles, focus) { ui.versions = it }
		}
	}
}

@Composable
private fun PanelTitle(text: String) = BasicText(text, Modifier.padding(bottom = 8.dp), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })

@OptIn(UnstableApi::class)
@Composable
private fun AudioTracks(session: PlayerSession, focus: FocusRequester) {
	val tracks = remember(session.tracks) { TrackNames.list(session.tracks, C.TRACK_TYPE_AUDIO) }
	val start = tracks.firstOrNull { it.selected } ?: tracks.firstOrNull()
	PanelTitle(L10n.tr(R.string.player_audio))
	tracks.forEach { t ->
		val name = if (t.playable) t.name else t.name + " · " + L10n.tr(R.string.player_unsupported)
		TrackRow(name, t.selected, if (t === start) Modifier.focusRequester(focus) else Modifier, t.badges) {
			if (t.playable) session.player?.let { p ->
				p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
					.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)).build()
			}
		}
	}
}

/** One line for each language, wherever it comes from; the best version is picked and timed by itself. */
@OptIn(UnstableApi::class)
@Composable
private fun SubtitleLanguages(session: PlayerSession, subtitles: PlayerSubtitles, focus: FocusRequester, onHold: (String) -> Unit) {
	val inFile = remember(session.tracks) { TrackNames.list(session.tracks, C.TRACK_TYPE_TEXT).filter { it.playable } }
	val current = subtitles.shown?.language ?: inFile.firstOrNull { it.selected && !subtitles.quiet }?.let { it.language.orEmpty() }
	val all = remember(inFile, subtitles.online) {
		val found = (inFile.map { it.language.orEmpty() } + subtitles.online.map { it.language }).distinct()
		// The user's own languages first, then the file's, the others by name.
		found.map { it to (Lang.name(it) ?: L10n.tr(R.string.player_unknown)) }
			.sortedWith(compareBy<Pair<String, String>>({ (l, _) -> subtitles.languages.indexOf(l).let { if (it < 0) Int.MAX_VALUE else it } }, { it.second }))
	}
	// What a file or the user speaks for is short; dozens of others wait behind one row, as on Netflix.
	var others by remember { mutableStateOf(false) }
	// As it was on opening: a row must not move away from under the focus when it's picked.
	val before = remember { current }
	val near = remember(all) { all.filter { (l, _) -> l == before || l in subtitles.languages || inFile.any { it.language.orEmpty() == l } } }
	val firstOther = remember { FocusRequester() }
	LaunchedEffect(others) { if (others) runCatching { firstOther.requestFocus() } }
	PanelTitle(L10n.tr(R.string.player_subtitles))
	TrackRow(L10n.tr(R.string.player_off), current == null, if (current == null) Modifier.focusRequester(focus) else Modifier) { subtitles.turnOff(session) }
	@Composable fun row(language: String, name: String, modifier: Modifier) =
		TrackRow(name, language == current, modifier, onLongClick = { onHold(language) }) { if (language != current) subtitles.pick(session, language) }
	near.forEach { (language, name) -> row(language, name, if (language == current) Modifier.focusRequester(focus) else Modifier) }
	val rest = all - near.toSet()
	if (rest.isNotEmpty() && !others) TrackRow(L10n.tr(R.string.player_other_languages), false, Modifier) { others = true }
	if (others) rest.forEachIndexed { i, (language, name) -> row(language, name, if (i == 0) Modifier.focusRequester(firstOther) else Modifier) }
	Spacer(Modifier.height(10.dp))
	TrackRow(L10n.tr(R.string.player_subtitle_size, L10n.tr(SIZES.getValue(subtitles.size))), false, Modifier) { subtitles.nextSize() }
	if (all.isNotEmpty()) Heading(R.string.player_versions_hint)
}

/** For the rare time the automatic pick is wrong. */
@OptIn(UnstableApi::class)
@Composable
private fun SubtitleVersions(session: PlayerSession, subtitles: PlayerSubtitles, language: String, focus: FocusRequester) {
	val inFile = remember(session.tracks, language) { TrackNames.list(session.tracks, C.TRACK_TYPE_TEXT).filter { it.playable && it.language.orEmpty() == language } }
	val online = subtitles.online.filter { it.language == language }.take(12)
	val shown = subtitles.shown
	val picked = inFile.firstOrNull { it.selected && shown == null && !subtitles.quiet }
	val start: Any? = online.firstOrNull { it == shown } ?: picked ?: inFile.firstOrNull() ?: online.firstOrNull()
	PanelTitle(Lang.name(language) ?: L10n.tr(R.string.player_unknown))
	inFile.forEach { t ->
		TrackRow(t.name, t === picked, if (t === start) Modifier.focusRequester(focus) else Modifier, listOf(L10n.tr(R.string.player_in_file))) {
			subtitles.pickInFile(session, TrackSelectionOverride(t.group.mediaTrackGroup, t.index), language)
		}
	}
	online.forEachIndexed { i, s ->
		// Many services only give a number.
		val name = s.release.takeIf { r -> r.any(Char::isLetter) } ?: L10n.tr(R.string.player_version, i + 1)
		TrackRow(name, s == shown, if (s === start) Modifier.focusRequester(focus) else Modifier) { subtitles.pickOnline(session, s) }
	}
	// Only downloaded ones can be off; the file's own always fit.
	if (shown?.language == language) {
		val now = String.format(Locale.ROOT, "%+.1f s", subtitles.offsetMs / 1000.0)
		Heading(R.string.player_subtitle_timing)
		TrackRow(L10n.tr(R.string.player_subtitles_earlier, now), false, Modifier) { subtitles.move(-500) }
		TrackRow(L10n.tr(R.string.player_subtitles_later, now), false, Modifier) { subtitles.move(500) }
	}
}

internal val SIZES = mapOf("small" to R.string.size_small, "normal" to R.string.size_normal, "large" to R.string.size_large, "huge" to R.string.size_huge)

@Composable
private fun Heading(text: Int) = BasicText(L10n.tr(text), Modifier.padding(top = 14.dp, bottom = 4.dp), style = LauncherType.Label, color = { LauncherColors.TextTertiary })

/** On the picture for the first seconds of an intro, recap or credits. OK skips; it looks focused because it is what OK does. */
@Composable
private fun SkipOffer(part: Segment) = Row(
	Modifier.padding(end = LauncherSpacing.SafeHorizontal, bottom = LauncherSpacing.SafeVertical).background(LauncherColors.White, LauncherShapes.Button).padding(horizontal = 14.dp, vertical = 8.dp),
	verticalAlignment = Alignment.CenterVertically,
) {
	BasicText(L10n.tr(part.kind.text), style = LauncherType.Button, color = { LauncherColors.OnFocus })
	Image(rememberVectorPainter(LauncherIcons.Forward), contentDescription = null, modifier = Modifier.padding(start = 8.dp).size(16.dp), colorFilter = ColorFilter.tint(LauncherColors.OnFocus))
}

/** Bottom right, from the credits on. OK plays now, Back stays. Episodes count down; a film is a bigger decision and waits. */
@Composable
private fun NextCard(next: UpNext, seconds: Int, modifier: Modifier) {
	Column(modifier.width(300.dp).background(LauncherColors.Tile, LauncherShapes.Panel).padding(18.dp)) {
		BasicText(if (next.film != null) L10n.tr(R.string.player_next_in_series) else L10n.tr(R.string.player_next_in, seconds.coerceAtLeast(0)), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
		BasicText(next.name, Modifier.padding(vertical = 6.dp), style = LauncherType.SectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
		BasicText(L10n.tr(R.string.player_next_hint), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
	}
}

@Composable
private fun TrackRow(name: String, selected: Boolean, modifier: Modifier, badges: List<String> = emptyList(), onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	Row(
		modifier
			.fillMaxWidth()
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onLongClick = onLongClick, onClick = onClick)
			.padding(horizontal = 12.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			Modifier.size(6.dp).drawBehind {
				if (selected) drawCircle(lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress))
			},
		)
		Spacer(Modifier.width(10.dp))
		BasicText(name, Modifier.weight(1f), style = LauncherType.Button, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
		if (badges.isNotEmpty()) BasicText(badges.joinToString("  "), Modifier.padding(start = 8.dp), style = LauncherType.Time, maxLines = 1, color = { lerp(LauncherColors.TextTertiary, LauncherColors.OnFocus.copy(alpha = 0.6f), progress) })
	}
}

@Composable
private fun Spinner(modifier: Modifier) {
	val angle by rememberInfiniteTransition(label = "buffering").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "angle")
	Box(
		modifier.size(40.dp).drawBehind {
			drawArc(LauncherColors.White, angle, 270f, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
		},
	)
}

private fun clock(ms: Long): String {
	val s = ms / 1000
	return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}
