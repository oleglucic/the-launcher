package app.thelauncher.player

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.stream.Lang
import app.thelauncher.title.Episode
import kotlinx.coroutines.delay
import nl.ndat.tvlauncher.R
import java.util.Locale

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(session: PlayerSession?, subtitles: PlayerSubtitles?, ui: PlayerUi, title: String, message: String?) {
	val scale = subtitles?.scale ?: 1f
	var view by remember { mutableStateOf<PlayerView?>(null) }
	Box(Modifier.fillMaxSize().background(LauncherColors.Black)) {
		// PlayerView only for its picture (right shape, own hardware layer) and subtitles.
		AndroidView(
			factory = { context ->
				PlayerView(context).apply {
					useController = false
					isFocusable = false
					descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
					view = this
				}
			},
			update = {
				it.player = session?.player
				it.subtitleView?.size(scale)
			},
			onRelease = { it.player = null },
			modifier = Modifier.fillMaxSize(),
		)
		// The setting: the TV switches to the film's own rhythm, even if the screen goes black for a moment.
		val rate = session?.frameRate ?: 0f
		LaunchedEffect(view, session?.player, rate) {
			if (session?.forceFrameRate != true || rate <= 0f || android.os.Build.VERSION.SDK_INT < 31) return@LaunchedEffect
			val surface = (view?.videoSurfaceView as? android.view.SurfaceView)?.holder?.surface ?: return@LaunchedEffect
			runCatching { surface.setFrameRate(rate, android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, android.view.Surface.CHANGE_FRAME_RATE_ALWAYS) }
		}
		if (session != null && subtitles?.shown != null) {
			var texts by remember { mutableStateOf<SubtitleView?>(null) }
			AndroidView(
				factory = { SubtitleView(it).apply { setUserDefaultStyle(); texts = this } },
				update = { it.size(scale) },
				modifier = Modifier.fillMaxSize(),
			)
			LaunchedEffect(texts, subtitles) {
				var last: List<Cue>? = null
				while (true) {
					val now = subtitles.at(session.position)
					if (now != last) texts?.setCues(now)
					last = now
					delay(100)
				}
			}
		}
		val problem = message ?: if (session?.failed == true) L10n.tr(R.string.player_failed_retry) else null
		if (problem != null) {
			BasicText(problem, Modifier.align(Alignment.Center).padding(horizontal = LauncherSpacing.SafeHorizontal), style = LauncherType.SectionTitle.copy(textAlign = TextAlign.Center), color = { LauncherColors.TextPrimary })
			return@Box
		}
		if (session == null || session.buffering || session.reconnecting) {
			Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
				Spinner(Modifier)
				if (session?.reconnecting == true) BasicText(L10n.tr(R.string.player_reconnecting), Modifier.padding(top = 14.dp), style = LauncherType.Button, color = { LauncherColors.TextPrimary })
			}
		}
		if (session == null) return@Box
		AnimatedVisibility(ui.visible, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(150)), exit = fadeOut(tween(250))) {
			Controls(session, ui, title)
		}
		ui.next?.let { if (ui.menu == null) NextCard(it, ui.countdown, Modifier.align(Alignment.BottomEnd).padding(end = LauncherSpacing.SafeHorizontal, bottom = if (ui.visible) 150.dp else LauncherSpacing.SafeVertical)) }
		ui.menu?.let { menu -> TrackPanel(session, subtitles, menu, Modifier.align(Alignment.CenterEnd)) }
	}
}

/** On top of the size set in the TV's caption settings. */
@OptIn(UnstableApi::class)
private fun SubtitleView.size(scale: Float) {
	if (scale == 1f) setUserDefaultTextSize() else setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale)
}

@Composable
private fun Controls(session: PlayerSession, ui: PlayerUi, title: String) {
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
	Column(
		Modifier
			.fillMaxWidth()
			.background(Brush.verticalGradient(listOf(Color.Transparent, LauncherColors.Scrim)))
			.padding(horizontal = LauncherSpacing.SafeHorizontal)
			.padding(top = 48.dp, bottom = LauncherSpacing.SafeVertical),
	) {
		if (title.isNotBlank()) BasicText(title, style = LauncherType.SectionTitle, maxLines = 1, color = { LauncherColors.TextPrimary })
		Spacer(Modifier.height(12.dp))
		Box(
			Modifier
				.fillMaxWidth()
				.height(14.dp)
				.focusRequester(timeline)
				.focusable()
				.drawBehind {
					if (duration <= 0) return@drawBehind
					val h = 4.dp.toPx()
					val top = (size.height - h) / 2
					val r = CornerRadius(h / 2)
					fun part(ms: Long, color: Color) = drawRoundRect(color, Offset(0f, top), Size(size.width * (ms.toFloat() / duration).coerceIn(0f, 1f), h), r)
					part(duration, LauncherColors.ProgressTrack)
					part(buffered, LauncherColors.ProgressTrack)
					part(shown, LauncherColors.ProgressFill)
					if (!ui.onButtons) drawCircle(LauncherColors.White, 6.dp.toPx(), Offset(size.width * (shown.toFloat() / duration).coerceIn(0f, 1f), size.height / 2))
				},
		)
		Spacer(Modifier.height(4.dp))
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
			BasicText(clock(shown), style = LauncherType.Time, color = { LauncherColors.TextPrimary })
			BasicText(if (duration > 0) "-" + clock((duration - shown).coerceAtLeast(0)) else "", style = LauncherType.Time, color = { LauncherColors.TextSecondary })
		}
		Spacer(Modifier.height(12.dp))
		Row(horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Medium)) {
			PillButton(L10n.tr(R.string.player_audio), { ui.menu = TrackMenu.Audio }, Modifier.focusRequester(buttons), onImagery = false)
			PillButton(L10n.tr(R.string.player_subtitles), { ui.menu = TrackMenu.Subtitles }, onImagery = false)
		}
	}
}

/** Side list of audio or subtitle tracks. OK picks one; Back closes. */
@OptIn(UnstableApi::class)
@Composable
private fun TrackPanel(session: PlayerSession, subtitles: PlayerSubtitles?, menu: TrackMenu, modifier: Modifier) {
	val audio = menu == TrackMenu.Audio
	val type = if (audio) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
	val groups = session.tracks.groups.filter { it.type == type }
	val focus = remember(menu) { FocusRequester() }
	LaunchedEffect(menu) { runCatching { focus.requestFocus() } }
	Column(
		modifier
			.fillMaxHeight()
			.width(320.dp)
			.background(LauncherColors.Tile)
			.verticalScroll(rememberScrollState())
			.padding(horizontal = LauncherSpacing.XLarge, vertical = LauncherSpacing.SafeVertical),
		verticalArrangement = Arrangement.spacedBy(LauncherSpacing.XSmall),
	) {
		BasicText(L10n.tr(if (audio) R.string.player_audio else R.string.player_subtitles), Modifier.padding(bottom = 8.dp), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
		val downloaded = subtitles?.shown
		if (!audio) {
			val none = downloaded == null && groups.none { it.isSelected }
			TrackRow(L10n.tr(R.string.player_off), none, if (none) Modifier.focusRequester(focus) else Modifier) { subtitles?.turnOff(session) }
		}
		groups.forEach { group ->
			for (i in 0 until group.length) {
				val on = group.isTrackSelected(i)
				val playable = group.isTrackSupported(i)
				val name = trackName(group.getTrackFormat(i)) + if (playable) "" else " · " + L10n.tr(R.string.player_unsupported)
				TrackRow(name, on, if (on) Modifier.focusRequester(focus) else Modifier) {
					val choice = TrackSelectionOverride(group.mediaTrackGroup, i)
					if (!playable) return@TrackRow
					if (!audio) subtitles?.pickInFile(session, choice)
					else session.player?.let { p -> p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, false).setOverrideForType(choice).build() }
				}
			}
		}
		if (audio || subtitles == null) return@Column
		val online = subtitles.online.groupBy { it.language }.values.flatMap { it.take(6) }
		if (online.isNotEmpty()) Heading(R.string.player_online_subtitles)
		online.forEach { s ->
			val on = s == downloaded
			TrackRow(listOfNotNull(Lang.name(s.language), s.release.takeIf { it.isNotBlank() }).joinToString(" · "), on, if (on) Modifier.focusRequester(focus) else Modifier) { subtitles.pickOnline(session, s) }
		}
		Heading(R.string.player_subtitle_look)
		TrackRow(L10n.tr(R.string.player_subtitle_size, L10n.tr(SIZES.getValue(subtitles.size))), false, Modifier) { subtitles.nextSize() }
		// Only downloaded ones can be off; the file's own always fit.
		if (downloaded != null) {
			val now = String.format(Locale.ROOT, "%+.1f s", subtitles.offsetMs / 1000.0)
			TrackRow(L10n.tr(R.string.player_subtitles_earlier, now), false, Modifier) { subtitles.offsetMs -= 500 }
			TrackRow(L10n.tr(R.string.player_subtitles_later, now), false, Modifier) { subtitles.offsetMs += 500 }
		}
	}
}

internal val SIZES = mapOf("small" to R.string.size_small, "normal" to R.string.size_normal, "large" to R.string.size_large, "huge" to R.string.size_huge)

@Composable
private fun Heading(text: Int) = BasicText(L10n.tr(text), Modifier.padding(top = 14.dp, bottom = 4.dp), style = LauncherType.Label, color = { LauncherColors.TextTertiary })

/** Bottom right, over the last seconds of an episode. OK plays now, Back stays. */
@Composable
private fun NextCard(next: Episode, seconds: Int, modifier: Modifier) {
	Column(modifier.width(300.dp).background(LauncherColors.Tile, LauncherShapes.Panel).padding(18.dp)) {
		BasicText(L10n.tr(R.string.player_next_in, seconds.coerceAtLeast(0)), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
		BasicText(listOfNotNull("S${next.season} E${next.number}", next.name).joinToString(" · "), Modifier.padding(vertical = 6.dp), style = LauncherType.SectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
		BasicText(L10n.tr(R.string.player_next_hint), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
	}
}

@Composable
private fun TrackRow(name: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	Row(
		modifier
			.fillMaxWidth()
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick)
			.padding(horizontal = 12.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(
			Modifier.size(6.dp).drawBehind {
				if (selected) drawCircle(lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress))
			},
		)
		Spacer(Modifier.width(10.dp))
		BasicText(name, style = LauncherType.Button, maxLines = 2, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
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

/** "English · 5.1 · EAC3": language, then what tells two tracks of one language apart. */
@OptIn(UnstableApi::class)
private fun trackName(format: Format): String {
	val display = if (L10n.serbian) Locale.forLanguageTag("sr-Latn") else Locale.ENGLISH
	val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
		?.let { Locale.forLanguageTag(it).getDisplayLanguage(display) }
		?.takeIf { it.isNotBlank() }
		?.replaceFirstChar { it.titlecase(display) }
	val channels = when (format.channelCount) {
		Format.NO_VALUE -> null
		1 -> "Mono"
		2 -> "Stereo"
		6 -> "5.1"
		8 -> "7.1"
		else -> "${format.channelCount} ch"
	}
	val codec = format.sampleMimeType?.takeIf { it.startsWith("audio/") }?.substringAfter('/')?.uppercase(Locale.ROOT)?.let { if (it == "MP4A-LATM") "AAC" else it }
	return listOfNotNull(language ?: L10n.tr(R.string.player_unknown), format.label, channels, codec).distinct().joinToString(" · ")
}

private fun clock(ms: Long): String {
	val s = ms / 1000
	return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}
