package app.thelauncher.title

import app.thelauncher.designsystem.component.FillingSign
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherMotion
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.Image
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.designsystem.component.aboveOthers
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.images.Images
import coil.compose.AsyncImage
import coil.request.ImageRequest
import nl.ndat.tvlauncher.R

@Composable
internal fun Picture(url: Any?, width: Int, height: Int, modifier: Modifier, scale: ContentScale = ContentScale.Crop, alignment: Alignment = Alignment.Center, onError: () -> Unit = {}) {
	if (url == null) return
	val context = LocalContext.current
	AsyncImage(
		model = remember(url, width) { ImageRequest.Builder(context).data(url).size(width, height).crossfade(150).build() },
		imageLoader = Images.loader(context),
		contentDescription = null,
		contentScale = scale,
		alignment = alignment,
		modifier = modifier,
		onError = { onError() },
	)
}

/** Small tick on the corner of what has been watched. */
@Composable
internal fun SeenTick(modifier: Modifier = Modifier) {
	Box(modifier.padding(6.dp).size(18.dp).background(LauncherColors.Black.copy(alpha = 0.62f), CircleShape), contentAlignment = Alignment.Center) {
		androidx.compose.foundation.Image(
			LauncherIcons.WatchedFilled, L10n.tr(R.string.title_watched), Modifier.size(14.dp),
			colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(LauncherColors.White),
		)
	}
}

/** What a menu just did, shown on the poster itself: the sign fills, or empties. */
class Told(val sign: ImageVector, val filled: ImageVector, val on: Boolean)

@Composable
private fun ToldSign(told: Told, modifier: Modifier) {
	var on by remember(told) { mutableStateOf(!told.on) }
	LaunchedEffect(told) { withFrameNanos { }; on = told.on }
	Box(modifier.size(LauncherSpacing.ButtonHeight).background(LauncherColors.Black.copy(alpha = 0.72f), LauncherShapes.Button), contentAlignment = Alignment.Center) {
		FillingSign(told.sign, told.filled, on, 20.dp, null, LauncherColors.White)
	}
}

/**
 * Upright poster; the name shows only while there's no picture (posters carry it themselves).
 * [menu], held open by [menuOpen], is placed against the poster's resting frame, not the grown one.
 */
@Composable
fun PosterCard(item: HeroItem, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, menuOpen: Boolean = false, wide: Boolean = false, told: Told? = null, menu: @Composable () -> Unit = {}) {
	val source = remember { MutableInteractionSource() }
	val context = LocalContext.current
	val seen by remember { Repos.library(context).watched }.collectAsState()
	Box(modifier.aboveOthers(source, held = menuOpen)) {
		Box(
			Modifier
				.tvClickable(source, onLongClick = onLongClick, onClick = onClick)
				.launcherFocus(source, cornerRadius = LauncherRadius.Card, held = menuOpen, lit = !menuOpen)
				.size(if (wide) 178.dp else 104.dp, if (wide) 100.dp else 156.dp),
		) {
			Tile(Modifier.fillMaxSize()) {
				BasicText(item.title, Modifier.align(Alignment.Center).padding(8.dp), style = LauncherType.CardTitle.copy(textAlign = TextAlign.Center), maxLines = 4, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextSecondary })
			}
			var bare by remember(item.posterUrl) { mutableStateOf(item.posterUrl == null) }
			val onPicture = item.backdropUrl != null && (wide || bare)
			if (onPicture) LogoOnPicture(item, wide)
			else if (!bare) Picture(item.posterUrl, 210, 315, Modifier.fillMaxSize().clip(LauncherShapes.Card), onError = { bare = true })
			if (item.id in seen) SeenTick(Modifier.align(Alignment.TopEnd))
			if (told != null) ToldSign(told, Modifier.align(Alignment.Center))
		}
		if (menuOpen) menu()
	}
}

/** The wide picture, darkened, with the logo (or the name, when there's none) on it. */
@Composable
private fun LogoOnPicture(item: HeroItem, wide: Boolean) = Box(Modifier.fillMaxSize().clip(LauncherShapes.Card), contentAlignment = Alignment.Center) {
	val context = LocalContext.current
	Picture(item.backdropUrl, 356, if (wide) 200 else 315, Modifier.fillMaxSize())
	Box(Modifier.fillMaxSize().background(LauncherColors.Black.copy(alpha = 0.42f)))
	// null: not known yet, nothing is written so the name doesn't flash before the logo.
	var logo by remember(item.id) { mutableStateOf(item.logoUrl) }
	LaunchedEffect(item.id) { logo = Repos.titles(context).logo(item) }
	val url = logo
	// Only what's known already: nothing is worked out while someone moves through a row.
	val drawn = remember(url) { url?.takeIf { it.isNotEmpty() }?.let { app.thelauncher.images.BlackLogos.known(context, it) ?: it } }
	if (drawn != null) Picture(drawn, 250, 120, if (wide) Modifier.size(124.dp, 56.dp) else Modifier.size(84.dp, 60.dp), ContentScale.Fit, onError = { logo = "" })
	else if (url != null) BasicText(item.title, Modifier.padding(8.dp), style = LauncherType.CardTitle.copy(textAlign = TextAlign.Center), maxLines = 4, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
}

/** [hidden]: spoiler-free, the picture is only a soft blur; [nameless]: its name isn't told either. [menu] opens next to the picture. */
@Composable
internal fun EpisodeCard(episode: Episode, caption: String?, progress: Float?, hidden: Boolean, watched: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier, menuOpen: Boolean = false, nameless: Boolean = false, menu: @Composable () -> Unit = {}) {
	val source = remember { MutableInteractionSource() }
	val focused by source.collectIsFocusedAsState()
	val dark = animateFloatAsState(if (watched && !focused && !menuOpen) 0.58f else 0f, tween(300), label = "watched")
	val atFirst = remember { watched }
	Column(modifier.aboveOthers(source, held = menuOpen).width(178.dp)) {
		Box(
			Modifier
				.tvClickable(source, onLongClick = onLongClick, onClick = onClick)
				.launcherFocus(source, cornerRadius = LauncherRadius.Card, held = menuOpen, lit = !menuOpen)
				.size(178.dp, 100.dp),
		) {
			menu()
			Tile(Modifier.fillMaxSize()) {
				BasicText("${episode.number}", Modifier.align(Alignment.Center), style = LauncherType.ScreenTitle, color = { LauncherColors.TextTertiary })
			}
			// Decoded tiny, it scales up as a blur (works on every Android).
			Picture(episode.picture, if (hidden) 20 else 356, if (hidden) 11 else 200, Modifier.fillMaxSize().clip(LauncherShapes.Card))
			// Seen, it steps back; the one you're on shows its whole picture.
			Box(Modifier.fillMaxSize().clip(LauncherShapes.Card).drawBehind { if (dark.value > 0f) drawRect(LauncherColors.Black, alpha = dark.value) })
			if (progress != null) Box(
				Modifier.fillMaxSize().clip(LauncherShapes.Card).drawBehind {
					val high = 2.dp.toPx()
					drawRect(LauncherColors.White, Offset(0f, size.height - high), Size(size.width, high), alpha = 0.25f)
					drawRect(LauncherColors.White, Offset(0f, size.height - high), Size(size.width * progress.coerceIn(0f, 1f), high))
				},
			)
			if (watched) {
				// Marked just now: the tick drops into its place.
				val drop = remember { Animatable(if (atFirst) 1f else 0f) }
				LaunchedEffect(Unit) { drop.animateTo(1f, tween(260, easing = LauncherMotion.EaseOut)) }
				SeenTick(Modifier.align(Alignment.TopEnd).graphicsLayer { alpha = drop.value; translationY = (drop.value - 1f) * 6.dp.toPx() })
			}
		}
		Spacer(Modifier.height(8.dp))
		BasicText(if (nameless) L10n.tr(R.string.title_episode_number, episode.number) else listOfNotNull("${episode.number}.", episode.name).joinToString(" "), style = LauncherType.CardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
		BasicText(caption.orEmpty(), style = LauncherType.CardSubtitle, maxLines = 1, color = { LauncherColors.TextTertiary })
	}
}

@Composable
internal fun PersonCard(person: Person, modifier: Modifier = Modifier) {
	val source = remember { MutableInteractionSource() }
	Column(modifier.aboveOthers(source).width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
		Box(Modifier.tvClickable(source) {}.launcherFocus(source, cornerRadius = LauncherRadius.Card).size(72.dp, 90.dp)) {
			Tile(Modifier.fillMaxSize()) {
				Image(LauncherIcons.Person, null, Modifier.align(Alignment.Center).size(32.dp), colorFilter = ColorFilter.tint(LauncherColors.TextTertiary))
			}
			// Held at the top, so only the bottom is cut and nobody loses their forehead.
			Picture(person.photo, 144, 216, Modifier.fillMaxSize().clip(LauncherShapes.Card), alignment = Alignment.TopCenter)
		}
		Spacer(Modifier.height(8.dp))
		BasicText(person.name, Modifier.fillMaxWidth(), style = LauncherType.CardSubtitle.copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
		BasicText(person.role.orEmpty(), Modifier.fillMaxWidth(), style = LauncherType.CardSubtitle.copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextTertiary })
	}
}
