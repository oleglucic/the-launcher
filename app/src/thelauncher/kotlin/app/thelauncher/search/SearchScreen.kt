package app.thelauncher.search

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.Image
import app.thelauncher.designsystem.component.SlidingPanel
import app.thelauncher.designsystem.component.Empty
import app.thelauncher.designsystem.LauncherShapes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.home.requestWithRetry
import app.thelauncher.progress.Library
import app.thelauncher.progress.SimklTrending
import app.thelauncher.progress.Watchlist
import app.thelauncher.settings.QrCode
import app.thelauncher.title.Chip
import app.thelauncher.title.MenuPoster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import nl.ndat.tvlauncher.R

/** Letters on the left, results on the right, changing as you type. [onSpeak]: null when this TV can't listen. */
@Composable
fun SearchScreen(text: String, onSpeak: (() -> Unit)?, onClose: () -> Unit, onText: (String) -> Unit, phoneUrl: String?, onOpen: (HeroItem) -> Unit) {
	val context = LocalContext.current
	val firstKey = remember { FocusRequester() }
	val query = text.trim()
	var popular by remember { mutableStateOf<List<HeroItem>>(emptyList()) }
	/** null while the first answer is on its way. */
	var results by remember { mutableStateOf<List<HeroItem>?>(null) }
	var offline by remember { mutableStateOf(false) }
	// The user's own lists, next to what's popular. Off: nothing is read.
	val library = remember { LauncherConfig(context).library }
	var shelf by rememberSaveable { mutableStateOf<String?>(null) }
	var shelves by remember { mutableStateOf<Map<String, List<HeroItem>>>(emptyMap()) }
	if (library) LaunchedEffect(Unit) {
		val saves = Watchlist.on(context)
		combine(Repos.library(context).entries, Repos.history(context).items) { entries, history ->
			listOf(Library.PLANNED, Library.WATCHING, Library.HOLD, Library.COMPLETED).associateWith { Library.shelf(it, entries, history) }
				// My list is there from the start: how else would anyone know about it.
				.filter { (status, titles) -> titles.isNotEmpty() || status == Library.PLANNED && saves }
		}.flowOn(Dispatchers.Default).collect { shelves = it }
	}
	// Read only when someone opens it. null: not read yet.
	val trends = remember { LauncherConfig(context).let { it.simklTrending && it.simklClientId != null } }
	var trending by remember { mutableStateOf<List<HeroItem>?>(null) }
	if (trends && shelf == TRENDING) LaunchedEffect(Unit) { if (trending.isNullOrEmpty()) trending = SimklTrending.load(context) }
	/** The poster with the focus, and where it stood. Forgotten with the next arrow key. Not a state: moving along must redraw nothing. */
	val at = remember { Spot() }
	var landAt by remember { mutableStateOf(-1) }
	val landing = remember { FocusRequester() }
	val chips = remember { FocusRequester() }
	LaunchedEffect(Unit) {
		requestWithRetry(firstKey)
		popular = Repos.titles(context).popular()
	}
	LaunchedEffect(query) {
		if (query.length < 2) { results = null; offline = false; return@LaunchedEffect }
		delay(300) // a pause in typing
		// The previous results stay until the new ones are here: no flicker between letters.
		val started = System.nanoTime()
		val found = Repos.titles(context).search(query)
		Diagnostics.timing("search_ms", (System.nanoTime() - started) / 1_000_000)
		if (found == null) Diagnostics.count("search_offline") else if (found.isEmpty()) Diagnostics.count("search_none")
		offline = found == null
		results = found.orEmpty()
	}
	/** The panel with the code for the phone. The focus stays on its button. */
	var phone by remember { mutableStateOf(false) }
	// Typing on the phone, or leaving the network, has done with it.
	LaunchedEffect(text, phoneUrl == null) { phone = false }
	BackHandler(enabled = phone) { phone = false }
	Row(
		Modifier.fillMaxSize().background(LauncherColors.Black).onPreviewKeyEvent { e ->
			if (e.type == KeyEventType.KeyDown && e.key in ARROWS) at.key = null
			phone && e.key in ARROWS // nothing moves behind the panel
		}.padding(start = LauncherSpacing.SafeHorizontal, top = LauncherSpacing.SafeVertical),
	) {
		Column(Modifier.width(240.dp).fillMaxHeight()) {
			BasicText(
				text.ifEmpty { L10n.tr(R.string.search_hint) },
				style = LauncherType.ScreenTitle, maxLines = 1, overflow = TextOverflow.StartEllipsis,
				color = { if (text.isEmpty()) LauncherColors.TextTertiary else LauncherColors.TextPrimary },
			)
			Spacer(Modifier.height(16.dp))
			Column(Modifier.focusRestorer(firstKey).focusGroup()) {
				// Everything stands on the letters' own grid: six of 40, or three of 80.
				if (onSpeak != null || phoneUrl != null) Row(Modifier.padding(bottom = 8.dp)) {
					val each = if (onSpeak != null && phoneUrl != null) 120.dp else 240.dp
					if (onSpeak != null) NamedKey(LauncherIcons.Mic, L10n.tr(R.string.search_speak), each, onSpeak)
					if (phoneUrl != null) NamedKey(LauncherIcons.Phone, L10n.tr(R.string.search_phone_button), each) {
						if (!phone) Diagnostics.count("search_phone")
						phone = !phone
					}
				}
				KEYS.chunked(6).forEach { row ->
					Row {
						row.forEach { c -> LetterKey(c.toString(), Modifier.size(40.dp, 34.dp).then(if (c == 'a') Modifier.focusRequester(firstKey) else Modifier), quiet = c.isDigit()) { onText(text + c) } }
					}
				}
				// Down past the letters goes back to Home, unless something is typed.
				Row(
					Modifier.padding(top = 8.dp).onPreviewKeyEvent { e ->
						if (text.isEmpty() && e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && e.nativeKeyEvent.repeatCount == 0) { onClose(); true } else false
					},
				) {
					LetterKey(L10n.tr(R.string.search_space), Modifier.size(80.dp, 34.dp)) { onText("$text ") }
					SignKey(LauncherIcons.Back, L10n.tr(R.string.search_delete)) { onText(text.dropLast(1)) }
					SignKey(LauncherIcons.Close, L10n.tr(R.string.search_clear)) { onText("") }
				}
			}
		}
		Spacer(Modifier.width(34.dp))
		Column(Modifier.weight(1f).fillMaxHeight()) {
			val typed = query.length >= 2
			val open = shelf?.takeIf { it in shelves || it == TRENDING && trends }
			val shown = if (typed) results.orEmpty() else if (open == TRENDING) trending.orEmpty() else open?.let { shelves[it] } ?: popular
			val note = when {
				!typed -> L10n.tr(R.string.search_popular)
				else -> ""
			}
			if (!typed && (trends || shelves.isNotEmpty())) LazyRow(
				Modifier.focusRequester(chips).focusRestorer().focusGroup(),
				contentPadding = PaddingValues(horizontal = 14.dp),
				horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				items(listOfNotNull(TRENDING.takeIf { trends }).let { listOf<String?>(null) + it } + shelves.keys, key = { it ?: "popular" }) { key ->
					val name = when (key) {
						null -> R.string.search_popular
						Library.PLANNED -> R.string.my_list
						TRENDING -> R.string.search_trending
						Library.WATCHING -> R.string.library_watching
						Library.HOLD -> R.string.library_hold
						else -> R.string.title_watched
					}
					Chip(L10n.tr(name), selected = key == open) { if (shelf != key) { shelf = key; if (key != null) Diagnostics.count("library_open:$key") } }
				}
			} else BasicText(note, Modifier.padding(start = 14.dp), style = LauncherType.SectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { LauncherColors.TextSecondary })
			val grid = rememberLazyGridState()
			// A list that changes by itself (something was just marked) stays where it is.
			LaunchedEffect(open, if (typed) results else null) { grid.scrollToItem(0) }
			// Taken off the list it was on: the focus goes to the title that moved into its place.
			LaunchedEffect(shown) {
				val key = at.key ?: return@LaunchedEffect
				if (shown.any { it.type + it.id == key }) return@LaunchedEffect
				landAt = at.index.coerceAtMost(shown.lastIndex)
				requestWithRetry(if (shown.isEmpty()) chips else landing)
			}
			when {
				!typed && open == Library.PLANNED && shown.isEmpty() -> Empty(LauncherIcons.MyList, L10n.tr(R.string.empty_my_list), L10n.tr(R.string.my_list_empty))
				!typed && open == TRENDING && trending?.isEmpty() == true -> Empty(LauncherIcons.NoInternet, L10n.tr(R.string.search_offline), L10n.tr(R.string.empty_apps_here))
				typed && offline -> Empty(LauncherIcons.NoInternet, L10n.tr(R.string.search_offline), L10n.tr(R.string.empty_apps_here))
				typed && results?.isEmpty() == true -> Empty(LauncherIcons.NothingFound, L10n.tr(R.string.search_nothing, query), L10n.tr(R.string.empty_fewer_letters))
			}
			if (shown.isNotEmpty()) LazyVerticalGrid(
				columns = GridCells.FixedSize(104.dp),
				state = grid,
				contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 24.dp, bottom = LauncherSpacing.SafeVertical),
				horizontalArrangement = Arrangement.spacedBy(12.dp),
				verticalArrangement = Arrangement.spacedBy(16.dp),
				modifier = Modifier.fillMaxSize().focusGroup(),
			) {
				itemsIndexed(shown, key = { _, it -> it.type + it.id }, contentType = { _, _ -> "poster" }) { i, item ->
					MenuPoster(
						item, onOpen, if (i == landAt) Modifier.focusRequester(landing) else Modifier,
						onFocus = { at.key = item.type + item.id; at.index = i },
					)
				}
			}
		}
	}
	SlidingPanel(visible = phone && phoneUrl != null, width = 320.dp) {
		if (phoneUrl != null) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
			QrCode(phoneUrl, Modifier.background(LauncherColors.White, LauncherShapes.Card).padding(14.dp).size(212.dp))
			BasicText(L10n.tr(R.string.search_phone), Modifier.padding(top = 18.dp), style = LauncherType.Body, color = { LauncherColors.TextSecondary })
		}
	}
}

private const val TRENDING = "trending"

private val ARROWS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

private class Spot(var key: String? = null, var index: Int = 0)

private const val KEYS = "abcdefghijklmnopqrstuvwxyz1234567890"

@Composable
private fun LetterKey(label: String, modifier: Modifier, quiet: Boolean = false, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	Box(
		modifier
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		BasicText(label, style = if (label.length == 1) LauncherType.Button.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium) else LauncherType.Button, maxLines = 1, color = { lerp(if (quiet) LauncherColors.TextSecondary else LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
	}
}

/** A sign that turns into its name while it has the seat. Its size never changes, so nothing beside it moves. */
@Composable
private fun SignKey(sign: ImageVector, name: String, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	Box(
		Modifier.size(80.dp, 34.dp)
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		Image(sign, name, Modifier.size(18.dp).graphicsLayer { alpha = 1f - progress }, colorFilter = ColorFilter.tint(LauncherColors.TextPrimary))
		BasicText(name, Modifier.graphicsLayer { alpha = progress }.clearAndSetSemantics { }, style = LauncherType.Button, maxLines = 1, color = { LauncherColors.OnFocus })
	}
}

/** A sign over the first letter with its name beside it: half of the letters' width, or all of it when it stands alone. */
@Composable
private fun NamedKey(sign: ImageVector, name: String, width: Dp, onClick: () -> Unit) {
	val alone = width > 120.dp // as wide as the letters: its name stands in the middle
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	Row(
		Modifier.size(width, 34.dp)
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick)
			.padding(start = if (alone) 0.dp else 11.dp),
		horizontalArrangement = if (alone) Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
	) {
		Image(sign, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress)))
		BasicText(name, style = LauncherType.Button, maxLines = 1, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
	}
}
