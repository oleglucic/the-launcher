package app.thelauncher.progress

import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.designsystem.component.aboveOthers
import app.thelauncher.designsystem.component.bottomScrim
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.images.Images
import coil.compose.AsyncImage
import coil.request.ImageRequest

private val CardWidth = 161.dp
private val CardHeight = 90.dp

/**
 * "Continue watching": started items show how much is left, "next up" items don't. The one stopped last
 * first tells where its place is kept (see [KeptAt]). Down opens All apps.
 */
@Composable
fun ContinueWatchingRow(
	items: List<ProgressItem>,
	simkl: SimklState,
	state: androidx.compose.foundation.lazy.LazyListState,
	/** The first card. */
	first: androidx.compose.ui.focus.FocusRequester,
	onOpen: (ProgressItem) -> Unit,
	onRemove: (ProgressItem) -> Unit,
	onHideShow: (ProgressItem) -> Unit,
	onDetails: (ProgressItem) -> Unit,
	onMark: (ProgressItem, Boolean) -> Unit,
	/** The whole show on hold or given up, in [Library]'s words. */
	onAside: (ProgressItem, String) -> Unit,
	onRest: (ProgressItem) -> Unit,
	onConnectSimkl: () -> Unit,
	onDown: () -> Unit,
	onUp: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val told = KeptAt.told(context)
	val kept = remember(items, told) { KeptAt.of(context, items) }
	var inside by remember { androidx.compose.runtime.mutableStateOf(false) }
	/** The stop someone has seen here. Told once they've left the row, never while they're in it. */
	var read by remember { androidx.compose.runtime.mutableStateOf<app.thelauncher.player.Watched?>(null) }
	androidx.compose.runtime.LaunchedEffect(inside, kept) {
		if (inside) { if (kept != null && read?.at != kept.at) { read = kept; app.thelauncher.diag.Diagnostics.count("home_kept_at") } }
		// The focus is nowhere for a moment on its way from card to card.
		else read?.let { kotlinx.coroutines.delay(600); KeptAt.tell(context, it); read = null }
	}
	/** A card about to leave because of its menu, and where it stood. Its focus belongs to the card that takes its place, not to whatever is nearest on Home. */
	var leaving by remember { androidx.compose.runtime.mutableStateOf<Leaving?>(null) }
	var heir by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
	val heirFocus = remember { androidx.compose.ui.focus.FocusRequester() }
	androidx.compose.runtime.LaunchedEffect(items) {
		val gone = leaving ?: return@LaunchedEffect
		if (items.any { it.key == gone.key }) return@LaunchedEffect
		leaving = null
		if (android.os.SystemClock.elapsedRealtime() - gone.at > 5_000) return@LaunchedEffect
		app.thelauncher.diag.Diagnostics.count("home_row_card_left")
		if (items.isEmpty()) return@LaunchedEffect onUp()
		heir = items[gone.index.coerceAtMost(items.lastIndex)].key
		app.thelauncher.home.requestWithRetry(heirFocus)
	}
	Column(modifier.onFocusChanged { inside = it.hasFocus }) {
		BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_continue_watching), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
		Spacer(Modifier.height(8.dp))
		LazyRow(
			state = state,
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
					if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
					leaving = null // someone goes on by themselves
					when (e.key) {
						Key.DirectionDown -> { onDown(); true }
						Key.DirectionUp -> { onUp(); true }
						else -> false
					}
				},
		) {
			itemsIndexed(items, key = { _, it -> it.key }, contentType = { _, _ -> "cw" }) { index, item ->
				val goes = { leaving = Leaving(item.key, index, android.os.SystemClock.elapsedRealtime()) }
				Card(
					item, if (index == 0) kept?.let(KeptAt::text) else null,
					(if (index == 0) Modifier.focusRequester(first) else Modifier).then(if (item.key == heir) Modifier.focusRequester(heirFocus) else Modifier),
					onOpen, { goes(); onRemove(it) }, { goes(); onHideShow(it) }, onDetails, { which, watched -> goes(); onMark(which, watched) }, { which, to -> goes(); onAside(which, to) }, onRest,
				)
			}
			// Offer Simkl after what's already there (Android's own list works without it).
			if (simkl is SimklState.SignedOut || simkl is SimklState.Pin) {
				item(key = "simkl", contentType = "simkl") { ConnectSimklCard(simkl, if (items.isEmpty()) Modifier.focusRequester(first) else Modifier, onConnectSimkl) }
			}
		}
	}
}

private class Leaving(val key: String, val index: Int, val at: Long)

@Composable
private fun Card(
	item: ProgressItem,
	/** Said in the place of how much is left. */
	kept: String?,
	modifier: Modifier,
	onOpen: (ProgressItem) -> Unit,
	onRemove: (ProgressItem) -> Unit,
	onHideShow: (ProgressItem) -> Unit,
	onDetails: (ProgressItem) -> Unit,
	onMark: (ProgressItem, Boolean) -> Unit,
	onAside: (ProgressItem, String) -> Unit,
	onRest: (ProgressItem) -> Unit,
) {
	val context = LocalContext.current
	val interaction = remember { MutableInteractionSource() }
	var menu by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
	val focused by interaction.collectIsFocusedAsState()
	androidx.compose.runtime.LaunchedEffect(focused, item.key) {
		// Not while passing by: resting on a card says it's probably next.
		if (focused) { kotlinx.coroutines.delay(900); onRest(item) }
	}
	Box(
		modifier
			.aboveOthers(interaction, held = menu)
			.onPreviewKeyEvent { e ->
				val n = e.nativeKeyEvent
				if (n.keyCode == android.view.KeyEvent.KEYCODE_MENU && n.action == android.view.KeyEvent.ACTION_DOWN && n.repeatCount == 0) { menu = true; true } else false
			}
			.tvClickable(interaction, onLongClick = { menu = true }) { onOpen(item) }
			.launcherFocus(interaction, cornerRadius = LauncherRadius.Card, held = menu, lit = !menu)
			.size(CardWidth, CardHeight),
	) {
		// Hold OK: about the title, or take it off the row. Other apps' cards say too little for the first three.
		if (menu) {
			val close = { menu = false }
			app.thelauncher.allapps.AppMenu(
				title = null,
				entries = buildList {
					val card = app.thelauncher.player.Playback.card(item)
					fun entry(text: String, action: () -> Unit) = add(app.thelauncher.allapps.MenuEntry(text) { close(); action() })
					if (card != null) {
						entry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_details)) { onDetails(item) }
						val here = if (card.season != null && card.episode != null) "S${card.season} E${card.episode}" else null
						if (card.type == "movie" || here != null) {
							entry(if (here != null) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_mark_watched, here) else app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.title_mark_watched)) { onMark(item, true) }
						}
						val undo = Marks.undoes(item, card)?.let { (s, e) -> "S$s E$e" }
						if (undo != null) entry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_mark_unwatched, undo)) { onMark(item, false) }
						else if (card.type == "movie" && item.progress != null) entry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.title_mark_unwatched)) { onMark(item, false) }
						if (card.type != "movie" && card.id.startsWith("tt") && !item.key.startsWith(SimklRepository.OUT) && Marks.canMove(context)) {
							entry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.show_hold)) { onAside(item, Library.HOLD) }
							entry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.show_drop)) { onAside(item, Library.DROPPED) }
						}
					}
					add(app.thelauncher.allapps.MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_remove_from_row)) { close(); onRemove(item) })
					add(app.thelauncher.allapps.MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_hide_this_show)) { close(); onHideShow(item) })
				},
				onDismiss = close,
				width = 250.dp,
				joined = androidx.compose.ui.unit.DpSize(CardWidth, CardHeight),
			)
		}
		Tile(Modifier.fillMaxSize()) {}
		val still = if (app.thelauncher.config.LauncherConfig(context).episodePictures) app.thelauncher.player.Playback.still(item) else null
		var noStill by remember(still) { androidx.compose.runtime.mutableStateOf(still in withoutStill) }
		// The episode itself; the show's picture when nobody has one (it hasn't aired yet, say).
		val picture = foundStills[still] ?: still?.takeIf { !noStill } ?: item.artUri
		androidx.compose.runtime.LaunchedEffect(still, noStill) {
			if (!noStill || still == null || still in foundStills || !askedTmdb.add(still)) return@LaunchedEffect
			val card = app.thelauncher.player.Playback.card(item) ?: return@LaunchedEffect
			app.thelauncher.home.Repos.titles(context).still(app.thelauncher.hero.HeroItem(id = card.id, type = card.type, title = item.title), card.season ?: return@LaunchedEffect, card.episode ?: return@LaunchedEffect)?.let { foundStills[still] = it }
		}
		if (picture != null) {
			// Spoiler-free: an episode's picture decoded tiny, so it scales up as a soft blur (works on every Android).
			val spoilerFree = (item.episode || picture != item.artUri) && Spoilers.of(context).pictures
			AsyncImage(
				onError = { if (picture == still) { withoutStill += picture; noStill = true } },
				model = ImageRequest.Builder(context).data(picture).size(if (spoilerFree) 20 else 300, if (spoilerFree) 11 else 169).crossfade(200).build(),
				imageLoader = Images.loader(context),
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = Modifier.fillMaxSize().clip(LauncherShapes.Card),
			)
		}
		Box(Modifier.fillMaxSize().bottomScrim(LauncherShapes.Card))
		Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 8.dp)) {
			BasicText(item.title, style = LauncherType.CardTitle, color = { LauncherColors.TextPrimary }, maxLines = 1, overflow = TextOverflow.Ellipsis)
			val sub = kept ?: item.subtitle?.let { if (item.newEpisode) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_new_episode) + " · " + it else it }
			sub?.let { BasicText(it, style = LauncherType.CardSubtitle, color = { if (item.newEpisode) LauncherColors.TextPrimary else LauncherColors.TextSecondary }, maxLines = 1) }
		}
		// Along the lower edge, over the full width; the words stand at the same height on every card.
		if (item.progress != null) Box(
			Modifier.fillMaxSize().clip(LauncherShapes.Card).drawBehind {
				val high = 2.dp.toPx()
				drawRect(LauncherColors.White, Offset(0f, size.height - high), Size(size.width, high), alpha = 0.25f)
				drawRect(LauncherColors.White, Offset(0f, size.height - high), Size(size.width * item.progress.coerceIn(0f, 1f), high))
			},
		)
	}
}

/** Not asked for again until the launcher restarts. Main thread only. */
private val withoutStill = mutableSetOf<String?>()
private val askedTmdb = mutableSetOf<String>()
/** TMDB's picture where the usual address has none. */
private val foundStills = androidx.compose.runtime.mutableStateMapOf<String?, String>()

/** Sign-in card: OK shows a code to enter at simkl.com/pin (Simkl's TV sign-in). */
@Composable
private fun ConnectSimklCard(state: SimklState, modifier: Modifier, onConnect: () -> Unit) {
	val interaction = remember { MutableInteractionSource() }
	Box(
		modifier
			.tvClickable(interaction, onClick = onConnect)
			.launcherFocus(interaction, cornerRadius = LauncherRadius.Card)
			.size(CardWidth * 1.4f, CardHeight),
	) {
		app.thelauncher.designsystem.component.Panel(Modifier.fillMaxSize(), shape = LauncherShapes.Card) {}
		Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 12.dp)) {
			if (state is SimklState.Pin) {
				val lines = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.simkl_enter_code, state.url.removePrefix("https://"), "\n").trim()
				BasicText(lines, style = LauncherType.CardSubtitle, maxLines = 1, color = { LauncherColors.TextSecondary })
				BasicText(state.code, style = LauncherType.Clock, color = { LauncherColors.TextPrimary })
			} else {
				BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_connect_simkl), style = LauncherType.CardTitle, color = { LauncherColors.TextPrimary })
				BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.progress_to_see_what_you_are), style = LauncherType.CardSubtitle, color = { LauncherColors.TextSecondary })
			}
		}
	}
}
