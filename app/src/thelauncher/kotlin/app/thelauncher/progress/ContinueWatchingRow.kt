package app.thelauncher.progress

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import androidx.compose.ui.layout.layout
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.ProgressBar
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.designsystem.component.bottomScrim
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.images.Images
import coil.compose.AsyncImage
import coil.request.ImageRequest

private val CardWidth = 161.dp
private val CardHeight = 90.dp

/** "Continue watching": started items show a progress bar, "next up" items don't. Down opens All apps. */
@Composable
fun ContinueWatchingRow(
	items: List<ProgressItem>,
	simkl: SimklState,
	onOpen: (ProgressItem) -> Unit,
	onRemove: (ProgressItem) -> Unit,
	onHideShow: (ProgressItem) -> Unit,
	onConnectSimkl: () -> Unit,
	onDown: () -> Unit,
	modifier: Modifier = Modifier,
) {
	Column(modifier) {
		BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_continue_watching), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
		Spacer(Modifier.height(8.dp))
		LazyRow(
			horizontalArrangement = Arrangement.spacedBy(14.dp),
			// Full-bleed: the row reaches the screen edges and pads its content back to the safe
			// area, so a focused (scaled) card at either end is never clipped.
			contentPadding = PaddingValues(horizontal = LauncherSpacing.SafeHorizontal, vertical = 10.dp),
			modifier = Modifier
				.layout { measurable, constraints ->
					val bleed = LauncherSpacing.SafeHorizontal.roundToPx()
					val wide = constraints.copy(minWidth = constraints.minWidth + 2 * bleed, maxWidth = constraints.maxWidth + 2 * bleed)
					val placeable = measurable.measure(wide)
					layout(placeable.width - 2 * bleed, placeable.height) { placeable.place(-bleed, 0) }
				}
				.onPreviewKeyEvent { e ->
					if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) { onDown(); true } else false
				},
		) {
			items(items, key = { it.key }, contentType = { "cw" }) { item -> Card(item, onOpen, onRemove, onHideShow) }
			// Offer Simkl after what's already there (Android's own list works without it).
			if (simkl is SimklState.SignedOut || simkl is SimklState.Pin) {
				item(key = "simkl", contentType = "simkl") { ConnectSimklCard(simkl, onConnectSimkl) }
			}
		}
	}
}

@Composable
private fun Card(item: ProgressItem, onOpen: (ProgressItem) -> Unit, onRemove: (ProgressItem) -> Unit, onHideShow: (ProgressItem) -> Unit) {
	val context = LocalContext.current
	val interaction = remember { MutableInteractionSource() }
	var menu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
	Box(
		Modifier
			.launcherFocus(interaction, cornerRadius = LauncherRadius.Card)
			.size(CardWidth, CardHeight)
			.onPreviewKeyEvent { e ->
				val n = e.nativeKeyEvent
				if (n.keyCode == android.view.KeyEvent.KEYCODE_MENU && n.action == android.view.KeyEvent.ACTION_DOWN && n.repeatCount == 0) { menu = true; true } else false
			}
			.tvClickable(interaction, onLongClick = { menu = true }) { onOpen(item) },
	) {
		// Hold OK: take it off the row, or hide the whole show.
		if (menu) {
			val close = { menu = false }
			app.thelauncher.allapps.AppMenu(
				title = null,
				entries = listOf(
					app.thelauncher.allapps.MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_remove_from_row)) { close(); onRemove(item) },
					app.thelauncher.allapps.MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_hide_this_show)) { close(); onHideShow(item) },
				),
				onDismiss = close,
			)
		}
		Tile(Modifier.fillMaxSize()) {}
		if (item.artUri != null) {
			// Spoiler-free: an episode's picture decoded tiny, so it scales up as a soft blur (works on every Android).
			val spoilerFree = item.episode && app.thelauncher.config.LauncherConfig(context).spoilerFree
			AsyncImage(
				model = ImageRequest.Builder(context).data(item.artUri).size(if (spoilerFree) 20 else 300, if (spoilerFree) 11 else 169).crossfade(200).build(),
				imageLoader = Images.loader(context),
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = Modifier.fillMaxSize().clip(LauncherShapes.Card),
			)
		}
		Box(Modifier.fillMaxSize().bottomScrim(LauncherShapes.Card))
		Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 8.dp)) {
			BasicText(item.title, style = LauncherType.CardTitle, color = { LauncherColors.TextPrimary }, maxLines = 1, overflow = TextOverflow.Ellipsis)
			val sub = item.subtitle?.let { if (item.newEpisode) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_new_episode) + " · " + it else it }
			sub?.let { BasicText(it, style = LauncherType.CardSubtitle, color = { if (item.newEpisode) LauncherColors.TextPrimary else LauncherColors.TextSecondary }, maxLines = 1) }
			if (item.progress != null) {
				Spacer(Modifier.height(5.dp))
				ProgressBar(item.progress)
			}
		}
	}
}

/** Sign-in card: OK shows a code to enter at simkl.com/pin (Simkl's TV sign-in). */
@Composable
private fun ConnectSimklCard(state: SimklState, onConnect: () -> Unit) {
	val interaction = remember { MutableInteractionSource() }
	Box(
		Modifier
			.launcherFocus(interaction, cornerRadius = LauncherRadius.Card)
			.size(CardWidth * 1.4f, CardHeight)
			.tvClickable(interaction, onClick = onConnect),
	) {
		app.thelauncher.designsystem.component.GlassPanel(Modifier.fillMaxSize(), shape = app.thelauncher.designsystem.LauncherShapes.Card, strong = true, corner = app.thelauncher.designsystem.LauncherRadius.Card) {}
		Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp)) {
			if (state is SimklState.Pin) {
				BasicText("Enter at " + state.url.removePrefix("https://"), style = LauncherType.CardSubtitle, color = { LauncherColors.TextSecondary })
				BasicText(state.code, style = LauncherType.Clock, color = { LauncherColors.TextPrimary })
			} else {
				BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_connect_simkl), style = LauncherType.CardTitle, color = { LauncherColors.TextPrimary })
				BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_to_see_what_you_are), style = LauncherType.CardSubtitle, color = { LauncherColors.TextSecondary })
			}
		}
	}
}
