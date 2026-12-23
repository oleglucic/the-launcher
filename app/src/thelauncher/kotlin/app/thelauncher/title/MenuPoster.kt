package app.thelauncher.title

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.thelauncher.allapps.AppMenu
import app.thelauncher.allapps.MenuEntry
import app.thelauncher.designsystem.L10n
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.player.Playback
import app.thelauncher.progress.Marks
import app.thelauncher.progress.Watchlist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.ndat.tvlauncher.R

/** What the menu needs to know, read before it opens so it never changes under the focus. */
private class PosterState(val list: Watchlist.State, val watched: Boolean, val play: Boolean, val resume: Boolean)

/** A poster whose menu (hold OK, or the menu key) slides out beside it, over its neighbours. */
@Composable
internal fun MenuPoster(item: HeroItem, onOpen: (HeroItem) -> Unit, modifier: Modifier = Modifier, wide: Boolean = false, onFocus: () -> Unit = {}) {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	var menu by remember { mutableStateOf<PosterState?>(null) }
	fun open() {
		onFocus()
		scope.launch {
			menu = withContext(Dispatchers.IO) {
				val seen = Marks.state(item.id, Repos.history(context).items.value, listOfNotNull(Repos.library(context).entry(item.id)?.copy(id = item.id)))
				PosterState(Watchlist.state(context, item), seen.film, Playback.ready(context), Playback.resumePoint(context, item.id)?.started == true)
			}
			Diagnostics.count("poster_menu")
		}
	}
	PosterCard(
		item, { onOpen(item) },
		modifier
			.onFocusChanged { if (it.hasFocus) onFocus() }
			.onPreviewKeyEvent { e ->
				if (e.key == Key.Menu && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) { open(); true } else false
			},
		onLongClick = ::open,
		menuOpen = menu != null,
		wide = wide,
	) {
		val state = menu ?: return@PosterCard
		val film = item.type == "movie"
		// Leaving the screen must not leave it half done.
		fun later(work: suspend () -> Unit) { scope.launch { withContext(NonCancellable) { work() } } }
		AppMenu(
			title = item.title,
			entries = buildList {
				fun entry(text: Int, action: () -> Unit) = add(MenuEntry(L10n.tr(text)) { menu = null; action() })
				if (state.play) entry(if (state.resume) R.string.title_resume else R.string.title_play) { runCatching { context.startActivity(Playback.intent(context, item)) } }
				entry(R.string.progress_details) { onOpen(item) }
				if (state.list.available && (!state.list.listed || state.list.removable)) {
					entry(if (state.list.listed) R.string.my_list_remove else R.string.my_list_add) { later { Watchlist.toggle(context, item, state.list) } }
				}
				entry(
					when {
						film -> if (state.watched) R.string.title_mark_unwatched else R.string.title_mark_watched
						else -> if (state.watched) R.string.title_series_unwatched else R.string.title_series_watched
					},
				) { later { Marks.title(context, item, !state.watched) } }
			},
			onDismiss = { menu = null },
			width = 230.dp,
			joined = if (wide) 100.dp else 156.dp,
		)
	}
}
