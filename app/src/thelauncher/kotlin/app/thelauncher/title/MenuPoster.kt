package app.thelauncher.title

import app.thelauncher.designsystem.component.LauncherIcons
import androidx.compose.ui.unit.DpSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import app.thelauncher.progress.Library
import app.thelauncher.progress.Marks
import app.thelauncher.progress.Watchlist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.ndat.tvlauncher.R

private const val REST_MS = 600L
private const val TOLD_MS = 2_000L

/** What the menu needs to know, read before it opens so it never changes under the focus. */
private class PosterState(val list: Watchlist.State, val watched: Boolean, val play: Boolean, val resume: Boolean, /** Of a series on Simkl: where it is now. */ val status: String?)

/** A poster whose menu (hold OK, or the menu key) slides out beside it, over its neighbours. */
@Composable
internal fun MenuPoster(item: HeroItem, onOpen: (HeroItem) -> Unit, modifier: Modifier = Modifier, wide: Boolean = false, onFocus: () -> Unit = {}) {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	var menu by remember { mutableStateOf<PosterState?>(null) }
	var told by remember { mutableStateOf<Told?>(null) }
	LaunchedEffect(told) { if (told != null) { delay(TOLD_MS); told = null } }
	fun open() {
		onFocus()
		scope.launch {
			menu = withContext(Dispatchers.IO) {
				val seen = Marks.state(item.id, Repos.history(context).items.value, listOfNotNull(Repos.library(context).entry(item.id)?.copy(id = item.id)))
				val status = if (item.type != "movie" && item.id.startsWith("tt") && Marks.canMove(context)) Repos.library(context).entry(item.id)?.status else null
				PosterState(Watchlist.state(context, item), seen.film, Playback.ready(context), Playback.resumePoint(context, item.id)?.started == true, status)
			}
			Diagnostics.count("poster_menu")
		}
	}
	// Resting on a poster loads its page, so most open complete. Passing by asks for nothing.
	var resting by remember { mutableStateOf(false) }
	LaunchedEffect(resting, item.id) {
		if (!resting) return@LaunchedEffect
		delay(REST_MS)
		Diagnostics.count("title_ahead")
		Repos.titles(context).details(item)
	}
	PosterCard(
		item, { onOpen(item) },
		modifier
			.onFocusChanged { resting = it.hasFocus; if (it.hasFocus) onFocus() }
			.onPreviewKeyEvent { e ->
				if (e.key == Key.Menu && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) { open(); true } else false
			},
		onLongClick = ::open,
		menuOpen = menu != null,
		wide = wide,
		told = told,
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
					entry(if (state.list.listed) R.string.my_list_remove else R.string.my_list_add) { later {
						Watchlist.toggle(context, item, state.list)
						// Only when a service really took it.
						val now = Watchlist.state(context, item).listed
						if (now != state.list.listed) told = Told(LauncherIcons.MyList, LauncherIcons.MyListFilled, now)
					} }
				}
				when (state.status) {
					Library.WATCHING -> entry(R.string.show_hold) { later { Marks.move(context, item, Library.HOLD) } }
					Library.HOLD, Library.DROPPED -> entry(R.string.show_resume) { later { Marks.move(context, item, Library.WATCHING) } }
				}
				entry(
					when {
						film -> if (state.watched) R.string.title_mark_unwatched else R.string.title_mark_watched
						else -> if (state.watched) R.string.title_series_unwatched else R.string.title_series_watched
					},
				) { later {
					if (film) told = Told(LauncherIcons.Watched, LauncherIcons.WatchedFilled, !state.watched)
					Marks.title(context, item, !state.watched)
				} }
			},
			onDismiss = { menu = null },
			width = 230.dp,
			joined = if (wide) DpSize(178.dp, 100.dp) else DpSize(104.dp, 156.dp),
		)
	}
}
