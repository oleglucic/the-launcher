package app.thelauncher.title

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import app.thelauncher.designsystem.component.ProgressBar
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.designsystem.component.bottomScrim
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.images.Images
import coil.compose.AsyncImage
import coil.request.ImageRequest
import nl.ndat.tvlauncher.R

@Composable
internal fun Picture(url: String?, width: Int, height: Int, modifier: Modifier) {
	if (url == null) return
	val context = LocalContext.current
	AsyncImage(
		model = remember(url, width) { ImageRequest.Builder(context).data(url).size(width, height).crossfade(150).build() },
		imageLoader = Images.loader(context),
		contentDescription = null,
		contentScale = ContentScale.Crop,
		modifier = modifier,
	)
}

/** Small tick on the corner of what has been watched. */
@Composable
internal fun SeenTick(modifier: Modifier = Modifier) {
	Box(modifier.padding(6.dp).size(18.dp).background(LauncherColors.Black.copy(alpha = 0.62f), CircleShape), contentAlignment = Alignment.Center) {
		androidx.compose.foundation.Image(
			LauncherIcons.Check, L10n.tr(R.string.title_watched), Modifier.size(12.dp),
			colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(LauncherColors.White),
		)
	}
}

/** Upright poster; the name shows only while there's no picture (posters carry it themselves). */
@Composable
fun PosterCard(item: HeroItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
	val source = remember { MutableInteractionSource() }
	val context = LocalContext.current
	val seen by remember { Repos.library(context).watched }.collectAsState()
	Box(
		modifier
			.launcherFocus(source, cornerRadius = LauncherRadius.Card)
			.size(104.dp, 156.dp)
			.tvClickable(source, onClick = onClick),
	) {
		Tile(Modifier.fillMaxSize()) {
			BasicText(item.title, Modifier.align(Alignment.Center).padding(8.dp), style = LauncherType.CardTitle.copy(textAlign = TextAlign.Center), maxLines = 4, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextSecondary })
		}
		Picture(item.posterUrl, 210, 315, Modifier.fillMaxSize().clip(LauncherShapes.Card))
		if (item.id in seen) SeenTick(Modifier.align(Alignment.TopEnd))
	}
}

/** Wide picture with the name under it, for the rows of the details page: less tall, so more fits. */
@Composable
internal fun WideCard(item: HeroItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
	val source = remember { MutableInteractionSource() }
	val context = LocalContext.current
	val seen by remember { Repos.library(context).watched }.collectAsState()
	Column(modifier.width(178.dp)) {
		Box(
			Modifier
				.launcherFocus(source, cornerRadius = LauncherRadius.Card)
				.size(178.dp, 100.dp)
				.tvClickable(source, onClick = onClick),
		) {
			Tile(Modifier.fillMaxSize()) {}
			// Without a wide picture, the middle of the poster.
			Picture(item.backdropUrl ?: item.posterUrl, 356, 200, Modifier.fillMaxSize().clip(LauncherShapes.Card))
			if (item.id in seen) SeenTick(Modifier.align(Alignment.TopEnd))
		}
		Spacer(Modifier.height(8.dp))
		BasicText(item.title, style = LauncherType.CardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
		BasicText(item.year.orEmpty(), style = LauncherType.CardSubtitle, maxLines = 1, color = { LauncherColors.TextTertiary })
	}
}

/** [hidden]: spoiler-free, the picture is only a soft blur. [menu] opens next to the picture. */
@Composable
internal fun EpisodeCard(episode: Episode, caption: String?, progress: Float?, hidden: Boolean, watched: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier, menu: @Composable () -> Unit = {}) {
	val source = remember { MutableInteractionSource() }
	Column(modifier.width(178.dp)) {
		Box(
			Modifier
				.launcherFocus(source, cornerRadius = LauncherRadius.Card)
				.size(178.dp, 100.dp)
				.tvClickable(source, onLongClick = onLongClick, onClick = onClick),
		) {
			menu()
			Tile(Modifier.fillMaxSize()) {
				BasicText("${episode.number}", Modifier.align(Alignment.Center), style = LauncherType.ScreenTitle, color = { LauncherColors.TextTertiary })
			}
			// Decoded tiny, it scales up as a blur (works on every Android).
			Picture(episode.picture, if (hidden) 20 else 356, if (hidden) 11 else 200, Modifier.fillMaxSize().clip(LauncherShapes.Card))
			if (progress != null) {
				Box(Modifier.fillMaxSize().bottomScrim(LauncherShapes.Card))
				ProgressBar(progress, Modifier.align(Alignment.BottomCenter).padding(8.dp))
			}
			if (watched) SeenTick(Modifier.align(Alignment.TopEnd))
		}
		Spacer(Modifier.height(8.dp))
		BasicText(listOfNotNull("${episode.number}.", episode.name).joinToString(" "), style = LauncherType.CardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
		BasicText(caption.orEmpty(), style = LauncherType.CardSubtitle, maxLines = 1, color = { LauncherColors.TextTertiary })
	}
}

@Composable
internal fun PersonCard(person: Person, modifier: Modifier = Modifier) {
	val source = remember { MutableInteractionSource() }
	Column(modifier.width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
		Box(Modifier.launcherFocus(source, cornerRadius = 36.dp).size(72.dp).tvClickable(source) {}) {
			Tile(Modifier.fillMaxSize(), shape = CircleShape) {
				BasicText(person.name.split(' ').mapNotNull { it.firstOrNull() }.take(2).joinToString(""), Modifier.align(Alignment.Center), style = LauncherType.SectionTitle, color = { LauncherColors.TextTertiary })
			}
			Picture(person.photo, 144, 144, Modifier.fillMaxSize().clip(CircleShape))
		}
		Spacer(Modifier.height(8.dp))
		BasicText(person.name, Modifier.fillMaxWidth(), style = LauncherType.CardSubtitle.copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextPrimary })
		BasicText(person.role.orEmpty(), Modifier.fillMaxWidth(), style = LauncherType.CardSubtitle.copy(textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextTertiary })
	}
}
