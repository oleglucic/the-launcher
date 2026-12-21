package app.thelauncher.media

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.palette.graphics.Palette
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.CircleIconButton
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.MarqueeText
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.designsystem.component.ProgressBar
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val ArtSize = 200.dp

/** The best cover we can find for [music] (session picture, its link, Spotify, public lookup): [CoverArt]. */
@Composable
fun rememberCover(music: NowPlaying.Music): Bitmap? {
	val context = androidx.compose.ui.platform.LocalContext.current
	val cover by androidx.compose.runtime.produceState(CoverArt.cached(music.title, music.artist)?.bitmap ?: music.art, music.title, music.artist, music.art, music.artUri) {
		value = CoverArt.resolve(context, music).bitmap ?: music.art
	}
	return cover
}

/**
 * Ambient glow from the album art's palette: glows from behind the art (left) and fades to pure
 * black before mid-screen; corners and the right half stay black. Colour eases over ~1 s on
 * track change. Drawn only over the left part of the screen (cheap on this GPU).
 */
@Composable
fun AmbientGlow(art: Bitmap?, modifier: Modifier = Modifier) {
	var target by remember { mutableStateOf(Color.Transparent) }
	LaunchedEffect(art) {
		target = if (art == null) Color.Transparent else withContext(Dispatchers.Default) {
			runCatching {
				val p = Palette.from(art).maximumColorCount(12).generate()
				val rgb = p.vibrantSwatch?.rgb ?: p.dominantSwatch?.rgb ?: return@runCatching Color.Transparent
				lerp(Color(rgb), Color.Black, 0.35f) // keep it deep, never washed out
			}.getOrDefault(Color.Transparent)
		}
	}
	val color by animateColorAsState(target, tween(LauncherMotion.AmbientColor), label = "ambient")
	Box(
		modifier.drawBehind {
			if (color.alpha > 0f) {
				drawRect(
					Brush.radialGradient(
						0f to color.copy(alpha = 0.55f),
						0.55f to color.copy(alpha = 0.18f),
						1f to Color.Transparent,
						center = Offset(size.width * 0.18f, size.height * 0.42f),
						radius = size.width * 0.42f,
					),
					size = androidx.compose.ui.geometry.Size(size.width * 0.62f, size.height),
				)
			}
		},
	)
}

/** Music hero (Spotify): art | title, artist, progress, controls | Up next. */
@Composable
fun MusicHero(
	music: NowPlaying.Music,
	mainFocus: FocusRequester,
	onOpenApp: () -> Unit,
	onDown: () -> Boolean,
	onUp: () -> Unit,
	modifier: Modifier = Modifier,
) {
	// Progress ticks once a second only while this hero is on screen and Home is resumed.
	var position by remember { mutableLongStateOf(music.positionNow()) }
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	LaunchedEffect(music) {
		position = music.positionNow()
		if (!music.playing) return@LaunchedEffect
		lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			while (true) {
				position = music.positionNow()
				delay(1_000)
			}
		}
	}
	val downKey = Modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) onDown() else false }
	// Explicit route (streaming-app style): Up from the playback controls always goes to the dock,
	// never sideways into Up next just because it sits higher on screen.
	val controlKeys = downKey.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp) { onUp(); true } else false }

	Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		val cover = rememberCover(music)
		Crossfade(targetState = cover, animationSpec = tween(LauncherMotion.PanelInOut), label = "art") { art ->
			ArtBox(art, Modifier.size(ArtSize))
		}
		Spacer(Modifier.width(28.dp))
		Column(Modifier.weight(1f)) {
			BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_playing_on_spotify), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
			Spacer(Modifier.height(4.dp))
			Crossfade(targetState = music.title, animationSpec = tween(LauncherMotion.PanelInOut), label = "title") { title ->
				MarqueeText(title, LauncherType.TrackTitle, Modifier.fillMaxWidth())
			}
			BasicText(
				// "Album by Artist" (reads better than "Artist · Album").
				when {
					music.album != null && music.artist != null -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_by, music.album, music.artist)
					else -> music.artist ?: music.album.orEmpty()
				},
				style = LauncherType.Subtitle,
				color = { LauncherColors.TextSecondary },
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
			)
			Spacer(Modifier.height(14.dp))
			ProgressBar(if (music.durationMs > 0) position.toFloat() / music.durationMs else 0f)
			Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
				BasicText(time(position), style = LauncherType.Time, color = { LauncherColors.TextSecondary })
				Spacer(Modifier.weight(1f))
				BasicText(time(music.durationMs), style = LauncherType.Time, color = { LauncherColors.TextSecondary })
			}
			Spacer(Modifier.height(10.dp))
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Medium)) {
				CircleIconButton(LauncherIcons.SkipPrevious, app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_previous), { music.controls.previous() }, modifier = controlKeys)
				CircleIconButton(
					if (music.playing) LauncherIcons.Pause else LauncherIcons.Play,
					if (music.playing) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_pause) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_play),
					{ music.controls.playPause(music.playing) },
					large = true,
					modifier = Modifier.focusRequester(mainFocus).then(controlKeys),
				)
				CircleIconButton(LauncherIcons.SkipNext, app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_next), { music.controls.next() }, modifier = controlKeys)
			}
		}
		if (music.upNext.isNotEmpty()) {
			Spacer(Modifier.width(28.dp))
			UpNextPanel(music, downKey, onUp)
		}
	}
}

/**
 * Up next: frosted glass, same size and corners as the album art.
 */
@Composable
private fun UpNextPanel(music: NowPlaying.Music, downKey: Modifier, onUp: () -> Unit) {
	// Frosted glass panel (translucent tint + hairline), same size and corners as the album art.
	app.thelauncher.designsystem.component.GlassPanel(Modifier.size(ArtSize), strong = true) {
		Column(Modifier.padding(12.dp)) {
			BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_up_next), Modifier.padding(start = 6.dp), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
			Spacer(Modifier.height(6.dp))
			val scope = rememberCoroutineScope()
			music.upNext.forEachIndexed { index, track ->
				val keys = if (index == 0) downKey.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp) { onUp(); true } else false } else downKey
				QueueRow(track, {
					// Web API queue (has artUrl): id = position → skip ahead; session queue: real queue id.
					if (track.artUrl != null || track.art == null) scope.launch { music.controls.skipAhead(track.id.toInt() + 1) }
					else music.controls.skipTo(track.id)
				}, keys)
			}
		}
	}
}

@Composable
private fun QueueRow(track: QueueTrack, onClick: () -> Unit, downKey: Modifier) {
	val interaction = remember { MutableInteractionSource() }
	val progress by animateFocus(interaction)
	Row(
		Modifier
			.fillMaxWidth()
			.drawBehind {
				if (progress > 0f) drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = androidx.compose.ui.geometry.CornerRadius(LauncherRadius.Button.toPx()))
			}
			.then(downKey)
			.tvClickable(interaction, onClick = onClick)
			.padding(6.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		if (track.artUrl != null) {
			val context = androidx.compose.ui.platform.LocalContext.current
			coil.compose.AsyncImage(
				model = coil.request.ImageRequest.Builder(context).data(track.artUrl).size(96, 96).build(),
				imageLoader = app.thelauncher.images.Images.loader(context),
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = Modifier.size(34.dp).clip(LauncherShapes.Card).background(LauncherColors.Tile),
			)
		} else {
			ArtBox(track.art, Modifier.size(34.dp))
		}
		Spacer(Modifier.width(10.dp))
		Column {
			BasicText(track.title, style = LauncherType.CardTitle, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
			track.subtitle?.let { BasicText(it, style = LauncherType.CardSubtitle, color = { lerp(LauncherColors.TextSecondary, LauncherColors.OnFocus.copy(alpha = 0.7f), progress) }, maxLines = 1, overflow = TextOverflow.Ellipsis) }
		}
	}
}

/** Paused Nuvio movie/episode: art | "Paused in Nuvio", title, episode, time left, Resume / Start over. */
@Composable
fun VideoPausedHero(
	video: NowPlaying.VideoPaused,
	mainFocus: FocusRequester,
	onResume: () -> Unit,
	onStartOver: () -> Unit,
	onDown: () -> Boolean,
	onUp: () -> Unit = {},
	modifier: Modifier = Modifier,
) {
	val downKey = Modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) onDown() else false }
	Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		ArtBox(video.art, Modifier.width(300.dp).height(169.dp))
		Spacer(Modifier.width(28.dp))
		Column(Modifier.weight(1f)) {
			BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_paused_in_nuvio), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
			Spacer(Modifier.height(4.dp))
			BasicText(video.title, style = LauncherType.HeroTitle, color = { LauncherColors.TextPrimary }, maxLines = 2, overflow = TextOverflow.Ellipsis)
			video.subtitle?.let { BasicText(it, style = LauncherType.Subtitle, color = { LauncherColors.TextSecondary }, maxLines = 1) }
			if (video.durationMs > 0) {
				Spacer(Modifier.height(12.dp))
				ProgressBar(video.positionMs.toFloat() / video.durationMs, Modifier.width(380.dp))
				BasicText(
					app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_left, minutesLeft(video.durationMs - video.positionMs)),
					Modifier.padding(top = 5.dp),
					style = LauncherType.Time,
					color = { LauncherColors.TextSecondary },
				)
			}
			Spacer(Modifier.height(14.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Medium)) {
				val keys = downKey.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionUp) { onUp(); true } else false }
				PillButton(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_resume), onResume, icon = LauncherIcons.Play, modifier = Modifier.focusRequester(mainFocus).then(keys))
				PillButton(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_start_over), onStartOver, modifier = keys)
			}
		}
	}
}

@Composable
private fun ArtBox(art: Bitmap?, modifier: Modifier) {
	val image = remember(art) { art?.asImageBitmap() }
	Box(modifier.clip(LauncherShapes.Panel).background(LauncherColors.Tile)) {
		if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
	}
}

private fun time(ms: Long): String {
	val s = (ms / 1000).coerceAtLeast(0)
	return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private fun minutesLeft(ms: Long): String {
	return app.thelauncher.designsystem.Durations.minutes((ms / 60_000).toInt())
}
