package app.thelauncher.player

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import app.thelauncher.designsystem.component.Sunlight
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlin.math.abs
import kotlin.math.PI
import app.thelauncher.designsystem.component.SlidingPanel
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.designsystem.LauncherMotion
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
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
	fun goodNight()
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(session: PlayerSession?, subtitles: PlayerSubtitles?, ui: PlayerUi, message: String?, actions: PlayerActions) {
	val scale = subtitles?.scale ?: 1f
	val quiet = subtitles?.quiet == true
	/** Android's own caption look, or subtitles that are pictures: drawn by the player's layer. */
	val byPlayer = subtitles?.tvLook == true || subtitles?.asFile == true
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
				it.subtitleView?.visibility = if (quiet || !byPlayer) android.view.View.INVISIBLE else android.view.View.VISIBLE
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
		if (session != null && subtitles?.shown != null && !subtitles.tvLook) {
			LaunchedEffect(session, subtitles, subtitles.shown) { while (true) delay(subtitles.follow(session.position)) }
		}
		if (session != null && subtitles?.shown != null && subtitles.tvLook) {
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
			listOfNotNull(view?.subtitleView, lines).forEach { it.animate().translationY(up).setDuration(if (ui.visible) 220 else 300).start() }
		}
		val problem = message ?: if (session?.failed == true) L10n.tr(R.string.player_failed_retry) else null
		// The film's picture and logo until the film itself is there; both stay behind a message.
		AnimatedVisibility(session?.opened != true || problem != null, enter = fadeIn(tween(200)), exit = fadeOut(tween(700))) {
			Loading(ui, calm = problem != null)
		}
		val getting = ui.getting
		if (problem != null && getting != null) { GettingReady(getting, problem); return@Box }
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
		ui.evening?.let { EveningOver(it, actions); return@Box }
		// Paused for a while, the line bends into the path of the sun. All of it follows from [day].
		val resting = !ui.visible && session.paused && ui.menu == null
		val day = remember(session) { Animatable(0f) }
		LaunchedEffect(session, resting) {
			if (resting) {
				app.thelauncher.diag.Diagnostics.count("pause_day")
				day.animateTo(DAY_MS, tween((DAY_MS - day.value).toInt(), easing = LinearEasing))
			} else if (day.value > 0f) day.animateTo(0f, tween((450 * day.value / DAY_MS).toInt(), easing = LinearEasing))
		}
		val risen by remember(day) { derivedStateOf { day.value > 0f } }
		if (risen) {
			Box(Modifier.fillMaxSize().drawBehind { drawRect(LauncherColors.Black, alpha = 0.86f * part(day.value, 0f, 900f)) })
			Paused(session, ui, Modifier.graphicsLayer { alpha = part(day.value, 550f, DAY_MS) })
		}
		AnimatedVisibility(ui.visible || resting || risen, enter = fadeIn(tween(220)), exit = fadeOut(tween(300))) { Controls(session, ui, actions, day) }
		// Over the dark the controls lie on, so both rows stay as light; with the resting screen it goes dark like the picture.
		if (subtitles != null && !subtitles.tvLook) Said(session, subtitles, ui, raise, Modifier.graphicsLayer {
			alpha = 1f - 0.86f * part(day.value, 0f, 900f)
			compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
		})
		ContentWarning(session, ui)
		ui.next?.let { if (ui.menu == null) NextCard(it, ui.countdown, Modifier.align(Alignment.BottomEnd).padding(end = LauncherSpacing.SafeHorizontal, bottom = if (ui.visible) 130.dp else LauncherSpacing.SafeVertical)) }
		val offer = ui.skip.takeIf { ui.skipOffered && !ui.visible && !session.paused && ui.menu == null && ui.next == null }
		var part by remember { mutableStateOf(offer) }
		if (offer != null) part = offer
		AnimatedVisibility(offer != null, Modifier.align(Alignment.BottomEnd), enter = fadeIn(tween(250)), exit = fadeOut(tween(200))) { part?.let { SkipOffer(it) } }
		// What it lists stays while the panel closes.
		var listed by remember { mutableStateOf(ui.menu) }
		ui.menu?.let { listed = it }
		SlidingPanel(visible = ui.menu != null, width = 320.dp, dim = 0f) { listed?.let { TrackPanel(session, subtitles, it, ui) } }
	}
}

/** Room for the timeline and its buttons, less the room there always is below subtitles. */
private val SubtitlesUp = 84.dp

/** The line, wherever it comes from. Beside the subtitle panel while that is open, so a change is seen at once. */
@Composable
private fun Said(session: PlayerSession, subtitles: PlayerSubtitles, ui: PlayerUi, raise: Float, modifier: Modifier) {
	val hdr = remember(session.tracks) {
		session.tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.let { g -> (0 until g.length).firstOrNull(g::isTrackSelected)?.let { g.getTrackFormat(it).colorInfo?.colorTransfer } }
			.let { it == C.COLOR_TRANSFER_ST2084 || it == C.COLOR_TRANSFER_HLG }
	}
	val lines = subtitles.lines.ifEmpty { if (subtitles.sizing) listOf(sample()) else emptyList() }
	val look = if (lines.isEmpty()) null else LineLook(
		lines, 0, 0, subtitles.scale, hdr,
		taken = if (ui.menu == TrackMenu.Subtitles) PANEL_TAKES else 0f,
		aspect = if (lines.any { it.place != null }) session.player?.videoSize?.let { v -> if (v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else 0f } ?: 0f else 0f,
	)
	SubtitleLine(look, modifier.fillMaxSize(), if (ui.visible) raise else 0f, onFail = { subtitles.tvLook = true })
}

/** Stands there while the size is chosen and nobody speaks. */
internal fun sample() = Spoken(Voice.SAY, listOf(listOf(Bit(L10n.tr(R.string.subtitle_size_sample)))))

/** The panel and what is kept free around it. */
private const val PANEL_TAKES = 384f

/** For what the player draws itself: light letters with a dark shadow; the TV's own caption style when one is switched on. */
@OptIn(UnstableApi::class)
private fun SubtitleView.look() {
	if (context.getSystemService(CaptioningManager::class.java)?.isEnabled == true) return setUserDefaultStyle()
	val letters = runCatching {
		val font = Font.Builder(resources, R.font.instrument_sans).setFontVariationSettings("'wght' 500").setWeight(500).build()
		// Only Latin letters inside: the TV's own font for all others.
		Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).setSystemFallback("sans-serif").build()
	}.getOrNull()
	setStyle(CaptionStyleCompat(AndroidColor.rgb(0xEB, 0xEB, 0xEB), AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, AndroidColor.BLACK, letters))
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
		val breath = if (calm) null else rememberInfiniteTransition(label = "loading").animateFloat(
			0f, 0f,
			// In for four seconds, out for six: the pace of someone at rest.
			infiniteRepeatable(keyframes {
				durationMillis = 10_000
				0f at 0 using LauncherMotion.EaseInOut
				1f at 4_000 using LauncherMotion.EaseInOut
				0f at 10_000
			}),
			label = "breath",
		)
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

/** 0 to 1 while the day goes [from] one moment [to] another. */
private fun part(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

private const val DAY_MS = 1_150f

/** Paused for a while: what this is, over the still picture. Any key brings the controls back. */
@Composable
private fun Paused(session: PlayerSession, ui: PlayerUi, modifier: Modifier) {
	val details = ui.details
	Box(modifier.fillMaxSize()) {
		Column(Modifier.align(Alignment.CenterStart).padding(start = LauncherSpacing.SafeHorizontal, bottom = 110.dp).width(560.dp)) {
			BasicText(L10n.tr(R.string.player_youre_watching), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
			BasicText(ui.heading, Modifier.padding(top = 6.dp), style = LauncherType.TrackTitle, maxLines = 2, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
			if (ui.subheading.isNotBlank()) BasicText(ui.subheading, Modifier.padding(top = 4.dp), style = LauncherType.Subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
			Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
				listOfNotNull(details?.item?.year, details?.item?.runtime).forEach { BasicText(it, style = LauncherType.HeroMeta, color = { LauncherColors.TextSecondary }) }
				val tv by produceState<TvAbilities?>(null, session) { value = session.abilities.await() }
				MediaBadges(listOfNotNull(details?.certificate) + tv?.let { Badges.of(session.tracks, session.streamName, it) }.orEmpty())
			}
			val text = ui.episode?.overview ?: details?.item?.description
			if (!text.isNullOrBlank()) BasicText(text, Modifier.padding(top = 12.dp), style = LauncherType.Body, maxLines = 4, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary.copy(alpha = 0.62f) })
		}
	}
}

/** The film's line, and the path of the sun it bends into. Paths are kept: this is drawn on every frame. */
private class DayLine {
	private val gone = Path()
	private val ahead = Path()
	private val light = Sunlight.ofPause()

	fun draw(scope: DrawScope, t: Float, share: Float, focused: Boolean) = with(scope) {
		val bend = LauncherMotion.EaseInOut.transform(part(t, 150f, DAY_MS))
		val high = 66.dp.toPx() * bend
		val open = part(t, 350f, DAY_MS)
		val sun = LauncherMotion.EaseOut.transform(part(t, 250f, 1_000f))
		val line = size.height / 2
		fun y(x: Float) = line - high * sin(PI.toFloat() * (x / size.width).coerceIn(0f, 1f))
		val here = size.width * share
		val h = bend * sin(PI.toFloat() * share)
		gone.rewind()
		gone.moveTo(0f, y(0f))
		for (i in 1..64) (here * i / 64).let { gone.lineTo(it, y(it)) }
		ahead.rewind()
		// The dots beside the sun, lit by it.
		var from = 0f
		var each = 0f
		var count = 0
		if (open <= 0f) {
			ahead.moveTo(here, y(here))
			for (i in 1..64) (here + (size.width - here) * i / 64).let { ahead.lineTo(it, y(it)) }
		} else {
			// Pieces that touch at first; each shrinks to a dot. The first is 12 dp from the sun.
			from = here + 5.dp.toPx()
			count = ((size.width - from) / 14.dp.toPx()).roundToInt()
			if (count >= 2) {
				each = (size.width - from) / count
				val half = (each / 2 * (1f - open)).coerceAtLeast(0.1f)
				for (i in 0 until count) {
					val middle = from + each * (i + 0.5f)
					ahead.moveTo(middle - half, y(middle - half))
					ahead.lineTo(middle + half, y(middle + half))
				}
			}
		}
		drawPath(ahead, LauncherColors.White, alpha = 0.25f + 0.2f * open, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
		if (each > 0f && sun > 0f) {
			val reach = 100.dp.toPx()
			val warm = Sunlight.colorAt(h)
			for (i in 0 until count) {
				val x = from + each * (i + 0.5f)
				if (x - here >= reach) break
				drawCircle(warm, 1.5.dp.toPx(), Offset(x, y(x)), alpha = Sunlight.onDot(x - here, reach) * open * sun)
			}
		}
		if (share > 0f) drawPath(gone, LauncherColors.White, alpha = 1f - 0.4f * bend, style = Stroke((3f - bend).dp.toPx(), cap = StrokeCap.Round))
		if (focused && t < 250f) drawCircle(LauncherColors.White, 7.dp.toPx(), Offset(here, line), alpha = 1f - part(t, 0f, 250f))
		light.draw(this, Offset(here, y(here)), h, sun)
	}
}

/** TorBox gets the film ready: the seat fills as far as it is. */
@Composable
private fun GettingReady(progress: Float, text: String) {
	val filled = animateFloatAsState(progress.coerceIn(0f, 1f), tween(300, easing = LauncherMotion.EaseOut), label = "getting ready")
	Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
		Box(
			Modifier.size(150.dp, 90.dp).drawBehind {
				val corner = CornerRadius(9.dp.toPx())
				drawRoundRect(LauncherColors.White, cornerRadius = corner, alpha = 0.16f)
				clipRect(top = size.height * (1f - filled.value)) { drawRoundRect(LauncherColors.White, cornerRadius = corner) }
			},
			contentAlignment = Alignment.Center,
		) {
			val number = "${(progress * 100).toInt()}"
			val style = LauncherType.HeroTitle.copy(fontSize = 36.sp, lineHeight = 44.sp)
			@Composable fun number(color: Color, white: Boolean) = Box(
				Modifier.fillMaxSize().drawWithContent {
					val edge = size.height * (1f - filled.value)
					clipRect(top = if (white) 0f else edge, bottom = if (white) edge else size.height) { this@drawWithContent.drawContent() }
				},
				contentAlignment = Alignment.Center,
			) { BasicText(number, style = style, color = { color }) }
			number(LauncherColors.White, white = true)
			number(LauncherColors.Black, white = false)
		}
		BasicText(L10n.tr(R.string.ready_getting), Modifier.padding(top = 22.dp), style = LauncherType.PanelTitle, color = { LauncherColors.TextPrimary })
		BasicText(text, Modifier.padding(top = 8.dp).widthIn(max = 460.dp), style = LauncherType.Body.copy(textAlign = TextAlign.Center), color = { LauncherColors.TextSecondary })
	}
}

/** The end of an episode on a quiet evening: nothing starts by itself. */
@Composable
private fun EveningOver(evening: Evening, actions: PlayerActions) {
	val dark = remember { Animatable(0f) }
	val focus = remember { FocusRequester() }
	LaunchedEffect(Unit) {
		runCatching { focus.requestFocus() }
		dark.animateTo(1f, tween(900, easing = LauncherMotion.EaseInOut))
	}
	Box(Modifier.fillMaxSize().drawBehind { drawRect(LauncherColors.Black, alpha = 0.84f * dark.value) }, contentAlignment = Alignment.Center) {
		Column(Modifier.graphicsLayer { alpha = dark.value }, horizontalAlignment = Alignment.CenterHorizontally) {
			BasicText(L10n.tr(R.string.evening_that_was, evening.name), Modifier.widthIn(max = 640.dp), style = LauncherType.PanelTitle.copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
			BasicText(L10n.tr(if (evening.more) R.string.evening_tomorrow else R.string.evening_last), Modifier.padding(top = 8.dp, bottom = 26.dp), style = LauncherType.Body, color = { LauncherColors.TextSecondary })
			Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				PillButton(L10n.tr(R.string.evening_good_night), actions::goodNight, Modifier.focusRequester(focus), onImagery = false)
				if (evening.more) PillButton(L10n.tr(R.string.evening_one_more), actions::next, onImagery = false)
			}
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
					val text = ui.warnings.map { L10n.tr(it.text) }.joinToString(", ")
					BasicText(text, style = LauncherType.Label.withShadow(), color = { LauncherColors.TextPrimary.copy(alpha = 0.85f) })
				}
			}
		}
	}
}

/** The controls, and the day they become: [day] runs from 0 (controls) to [DAY_MS] (pause screen). */
@Composable
private fun Controls(session: PlayerSession, ui: PlayerUi, actions: PlayerActions, day: Animatable<Float, *>) {
	// Read twice a second, and only while the controls are on screen.
	var position by remember { mutableLongStateOf(session.position) }
	var duration by remember { mutableLongStateOf(session.duration) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	LaunchedEffect(session) {
		while (true) {
			position = session.position
			duration = session.duration
			now = System.currentTimeMillis() / 15_000 * 15_000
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
	val left = (duration - shown).coerceAtLeast(0)
	val ends = if (duration > 0) app.thelauncher.designsystem.endsAt(context, now, left) else null
	val going = Modifier.graphicsLayer { alpha = 1f - part(day.value, 0f, 250f) }
	val coming = Modifier.graphicsLayer { alpha = part(day.value, 550f, DAY_MS) }
	Box(Modifier.fillMaxSize()) {
		Row(
			going.fillMaxWidth()
				.background(Brush.verticalGradient(listOf(LauncherColors.Black.copy(alpha = 0.6f), Color.Transparent)))
				.padding(horizontal = LauncherSpacing.SafeHorizontal).padding(top = LauncherSpacing.SafeVertical, bottom = 48.dp),
		) {
			val first = LauncherType.SectionTitle
			val second = LauncherType.CardSubtitle.copy(fontSize = 13.sp)
			Column(Modifier.weight(1f)) {
				BasicText(ui.heading, style = first.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
				if (ui.subheading.isNotBlank()) BasicText(ui.subheading, Modifier.padding(top = 2.dp), style = second, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextSecondary })
			}
			if (ends != null) Column(Modifier.padding(start = 24.dp), horizontalAlignment = Alignment.End) {
				BasicText(ends, style = first.copy(fontSize = 15.sp, fontFeatureSettings = "tnum"), color = { LauncherColors.TextPrimary })
				BasicText(Playback.timeLeft(left), Modifier.padding(top = 2.dp), style = second, color = { LauncherColors.TextSecondary })
			}
		}
		Box(going.align(Alignment.BottomCenter).fillMaxWidth().height(170.dp).background(Brush.verticalGradient(listOf(Color.Transparent, LauncherColors.Scrim))))
		Column(
			Modifier
				.align(Alignment.BottomCenter)
				.fillMaxWidth()
				.padding(horizontal = LauncherSpacing.SafeHorizontal)
				.padding(bottom = LauncherSpacing.SafeVertical),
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
			val sky = remember { DayLine() }
			Box(
				Modifier
					.fillMaxWidth()
					.height(14.dp)
					.focusRequester(timeline)
					.focusable()
					.drawBehind {
						if (duration > 0) sky.draw(this, day.value, share, focused = !ui.onButtons)
						// Live, or a length nobody knows: a full line that leaves with the buttons.
						else drawLine(LauncherColors.White, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 3.dp.toPx(), StrokeCap.Round, alpha = 1f - part(day.value, 0f, 250f))
					},
			)
			// One line: where the film is, what can be changed, how long it is. OK on the timeline plays and pauses.
			Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
				if (duration > 0) {
					BasicText(clock(shown), going.align(Alignment.CenterStart), style = LauncherType.Time, color = { LauncherColors.TextSecondary })
					BasicText(clock(duration), going.align(Alignment.CenterEnd), style = LauncherType.Time, color = { LauncherColors.TextSecondary })
					BasicText(Playback.timeLeft(left), coming.align(Alignment.CenterStart), style = LauncherType.Time, color = { LauncherColors.TextSecondary })
					if (ends != null) BasicText(ends, coming.align(Alignment.CenterEnd), style = LauncherType.Time, color = { LauncherColors.TextSecondary })
				}
				Row(going, horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.XSmall)) {
					if (ui.subheading.isNotBlank()) PlayerButton(LauncherIcons.Replay, R.string.player_start_over, onClick = actions::startOver)
					PlayerButton(LauncherIcons.Sound, R.string.player_audio) { ui.menu = TrackMenu.Audio }
					PlayerButton(LauncherIcons.Subtitles, R.string.player_subtitles, Modifier.focusRequester(buttons)) { ui.menu = TrackMenu.Subtitles }
					ui.skip?.let { PlayerButton(LauncherIcons.SkipIntro, it.kind.text, onClick = actions::skip) }
					if (ui.hasNext) PlayerButton(LauncherIcons.SkipNext, if (ui.subheading.isNotBlank()) R.string.player_next else R.string.player_next_film, onClick = actions::next)
				}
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
			.height(LauncherSpacing.ButtonHeight)
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick)
			.padding(horizontal = 8.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		val color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) }
		Image(rememberVectorPainter(icon), contentDescription = L10n.tr(name), modifier = Modifier.size(17.dp), colorFilter = ColorFilter.tint(color()))
		AnimatedVisibility(focused, enter = expandHorizontally(tween(LauncherMotion.FocusIn, easing = LauncherMotion.EaseOut)) + fadeIn(tween(LauncherMotion.FocusIn)), exit = shrinkHorizontally(tween(LauncherMotion.FocusOut, easing = LauncherMotion.EaseOut)) + fadeOut(tween(120))) {
			BasicText(L10n.tr(name), Modifier.padding(start = 7.dp), style = LauncherType.Button, maxLines = 1, softWrap = false, color = { color() })
		}
	}
}

/** Side list: audio tracks, or subtitle languages. Holding a language lists its versions. OK picks; Back closes. */
@Composable
private fun TrackPanel(session: PlayerSession, subtitles: PlayerSubtitles?, menu: TrackMenu, ui: PlayerUi) {
	val focus = remember(menu, ui.versions) { FocusRequester() }
	LaunchedEffect(menu, ui.versions) { runCatching { focus.requestFocus() } }
	val versions = ui.versions
	Column(
		Modifier
			.fillMaxSize()
			// Below the last row lie the player's own buttons, unseen: arrows stay in the list, only Back leaves it.
			.focusProperties { onExit = { if (requestedFocusDirection in ARROWS) cancelFocusChange() } }
			.focusGroup()
			.verticalScroll(remember(menu, versions) { ScrollState(0) })
			.padding(LauncherSpacing.Large),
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
	TrackRow(L10n.tr(R.string.player_subtitle_size, L10n.tr(SIZES.getValue(subtitles.size))), false, Modifier.onFocusChanged { subtitles.sizing = it.hasFocus }) { subtitles.nextSize() }
	DisposableEffect(subtitles) { onDispose { subtitles.sizing = false } }
	if (!subtitles.tvLook) TrackRow(
		L10n.tr(R.string.living_subtitles), false, Modifier, listOf(L10n.tr(if (subtitles.living) R.string.settings_on else R.string.settings_off)), detail = L10n.tr(R.string.living_subtitles_hint),
	) { subtitles.switchLiving() }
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
	// Numbered from the best guess on; what the file is called only matters to the one being looked at.
	inFile.forEachIndexed { i, t ->
		TrackRow(L10n.tr(R.string.player_version, i + 1), t === picked, if (t === start) Modifier.focusRequester(focus) else Modifier, listOf(L10n.tr(R.string.player_in_file)), detail = t.name) {
			subtitles.pickInFile(session, TrackSelectionOverride(t.group.mediaTrackGroup, t.index), language)
		}
	}
	online.forEachIndexed { i, s ->
		// Many services only give a number.
		TrackRow(L10n.tr(R.string.player_version, inFile.size + i + 1), s == shown, if (s === start) Modifier.focusRequester(focus) else Modifier, detail = s.release.takeIf { r -> r.any(Char::isLetter) }) { subtitles.pickOnline(session, s) }
	}
	// Only downloaded ones can be off; the file's own always fit.
	if (shown?.language == language) {
		val ms = subtitles.offsetMs
		val by = String.format(Locale.ROOT, "%.1f", abs(ms) / 1000.0).let { if (L10n.serbian) it.replace('.', ',') else it }
		val state = if (ms == 0L) L10n.tr(R.string.subtitles_in_step) else L10n.tr(if (ms < 0) R.string.subtitles_ahead else R.string.subtitles_behind, by)
		Spacer(Modifier.height(10.dp))
		TrackRow(
			L10n.tr(R.string.player_subtitle_timing), false,
			Modifier.onPreviewKeyEvent { e ->
				val step = when (e.key) { Key.DirectionLeft -> -500L; Key.DirectionRight -> 500L; else -> return@onPreviewKeyEvent false }
				if (e.type == KeyEventType.KeyDown) subtitles.move(step)
				true
			},
			listOf("\u2039  $state  \u203A"),
		) {}
	}
}

private val ARROWS = setOf(FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right)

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
	Image(rememberVectorPainter(LauncherIcons.SkipIntro), contentDescription = null, modifier = Modifier.padding(start = 8.dp).size(16.dp), colorFilter = ColorFilter.tint(LauncherColors.OnFocus))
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
private fun TrackRow(name: String, selected: Boolean, modifier: Modifier, badges: List<String> = emptyList(), detail: String? = null, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	val focused by source.collectIsFocusedAsState()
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
		Column(Modifier.weight(1f)) {
			BasicText(name, style = LauncherType.Button, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
			if (focused && detail != null) BasicText(detail, Modifier.padding(top = 2.dp), style = LauncherType.Label, maxLines = 2, overflow = TextOverflow.Ellipsis, color = { LauncherColors.OnFocus.copy(alpha = 0.6f) })
		}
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
