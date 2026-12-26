package app.thelauncher.search

import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
			listOf(Library.PLANNED, Library.WATCHING, Library.COMPLETED).associateWith { Library.shelf(it, entries, history) }
				// My list is there from the start: how else would anyone know about it.
				.filter { (status, titles) -> titles.isNotEmpty() || status == Library.PLANNED && saves }
		}.flowOn(Dispatchers.Default).collect { shelves = it }
	}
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
	Row(Modifier.fillMaxSize().background(LauncherColors.Black).onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key in ARROWS) at.key = null; false }.padding(start = LauncherSpacing.SafeHorizontal, top = LauncherSpacing.SafeVertical)) {
		Column(Modifier.width(240.dp).fillMaxHeight()) {
			BasicText(
				text.ifEmpty { L10n.tr(R.string.search_hint) },
				style = LauncherType.ScreenTitle, maxLines = 1, overflow = TextOverflow.StartEllipsis,
				color = { if (text.isEmpty()) LauncherColors.TextTertiary else LauncherColors.TextPrimary },
			)
			Spacer(Modifier.height(16.dp))
			Column(Modifier.focusRestorer(firstKey).focusGroup()) {
				if (onSpeak != null) SpeakKey(onSpeak)
				KEYS.chunked(6).forEach { row ->
					Row {
						row.forEach { c -> LetterKey(c.uppercase(), Modifier.size(40.dp, 34.dp).then(if (c == 'a') Modifier.focusRequester(firstKey) else Modifier)) { onText(text + c) } }
					}
				}
				// Down past the letters goes back to Home, unless something is typed.
				Row(
					Modifier.onPreviewKeyEvent { e ->
						if (text.isEmpty() && e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && e.nativeKeyEvent.repeatCount == 0) { onClose(); true } else false
					},
				) {
					LetterKey(L10n.tr(R.string.search_space), Modifier.size(80.dp, 34.dp)) { onText("$text ") }
					LetterKey(L10n.tr(R.string.search_delete), Modifier.size(80.dp, 34.dp)) { onText(text.dropLast(1)) }
					LetterKey(L10n.tr(R.string.search_clear), Modifier.size(80.dp, 34.dp)) { onText("") }
				}
			}
			Spacer(Modifier.weight(1f))
			if (phoneUrl != null) Row(Modifier.padding(bottom = LauncherSpacing.SafeVertical), verticalAlignment = Alignment.CenterVertically) {
				QrCode(phoneUrl, Modifier.background(LauncherColors.White, app.thelauncher.designsystem.LauncherShapes.Button).padding(6.dp).size(76.dp))
				Spacer(Modifier.width(12.dp))
				BasicText(L10n.tr(R.string.search_phone), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
			}
		}
		Spacer(Modifier.width(34.dp))
		Column(Modifier.weight(1f).fillMaxHeight()) {
			val typed = query.length >= 2
			val open = shelf?.takeIf { it in shelves }
			val shown = if (typed) results.orEmpty() else open?.let { shelves[it] } ?: popular
			val note = when {
				!typed -> L10n.tr(R.string.search_popular)
				offline -> L10n.tr(R.string.search_offline)
				results?.isEmpty() == true -> L10n.tr(R.string.search_nothing, query)
				else -> ""
			}
			if (!typed && shelves.isNotEmpty()) LazyRow(
				Modifier.focusRequester(chips).focusRestorer().focusGroup(),
				contentPadding = PaddingValues(horizontal = 14.dp),
				horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				items(listOf<String?>(null) + shelves.keys, key = { it ?: "popular" }) { key ->
					val name = when (key) {
						null -> R.string.search_popular
						Library.PLANNED -> R.string.my_list
						Library.WATCHING -> R.string.library_watching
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
			if (!typed && open == Library.PLANNED && shown.isEmpty()) {
				BasicText(L10n.tr(R.string.my_list_empty), Modifier.padding(start = 28.dp, top = 24.dp), style = LauncherType.Body, color = { LauncherColors.TextSecondary })
			}
			LazyVerticalGrid(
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
}

private val ARROWS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

private class Spot(var key: String? = null, var index: Int = 0)

private const val KEYS = "abcdefghijklmnopqrstuvwxyz1234567890"

@Composable
private fun SpeakKey(onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	val shape = app.thelauncher.designsystem.LauncherShapes.Button
	Row(
		Modifier.padding(bottom = 8.dp).size(240.dp, 36.dp)
			.background(LauncherColors.White.copy(alpha = 0.10f), shape)
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick),
		horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
	) {
		val color = lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress)
		Image(rememberVectorPainter(LauncherIcons.Mic), contentDescription = null, modifier = Modifier.size(17.dp), colorFilter = ColorFilter.tint(color))
		Spacer(Modifier.width(8.dp))
		BasicText(L10n.tr(R.string.search_speak), style = LauncherType.Button, maxLines = 1, color = { color })
	}
}

@Composable
private fun LetterKey(label: String, modifier: Modifier, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	Box(
		modifier
			.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		BasicText(label, style = LauncherType.Button, maxLines = 1, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
	}
}
