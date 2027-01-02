package app.thelauncher.home

import android.content.Context
import app.thelauncher.apps.AppCatalog
import app.thelauncher.apps.LauncherItem
import app.thelauncher.dock.DockApp
import app.thelauncher.dock.DockDefaults
import app.thelauncher.dock.DockStore
import app.thelauncher.dock.toDockApp
import app.thelauncher.progress.ContinueWatching
import app.thelauncher.progress.ProgressItem
import app.thelauncher.tvinput.PlayStationInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Home's state: installed items, the dock, weather. Lives as long as the Home activity. */
class LauncherModel(private val context: Context, private val scope: CoroutineScope) {
	val playStation = PlayStationInput(context)
	val weather = Repos.weather(context)
	val hero = Repos.hero(context)
	val continueWatching = ContinueWatching(context)

	val simkl = Repos.simkl(context)
	val media = app.thelauncher.media.MediaSessions(context)
	val spotify = Repos.spotify(context)

	/**
	 * Continue watching: Simkl, which Nuvio syncs to; without it, the TV's own Watch Next rows as
	 * far as Android lets us read them (live via ContentObserver).
	 */
	/** Bumped when a card is removed or a show hidden, so the row updates at once. */
	private val progressEdits = MutableStateFlow(0)

	/** Without what has since been watched on another device. */
	private val open = combine(Repos.history(context).items, Repos.library(context).entries) { mine, library -> app.thelauncher.player.Playback.stillOpen(mine, library) }

	/** Android's own rows know nothing of profiles: they are the first person's, or whose the TV is alone. */
	private val ofTheTv = if (app.thelauncher.profile.Profiles.isFirst(context) || app.thelauncher.profile.Profiles.list(context).let { it.all.size == 1 && !it.isGuest }) continueWatching.items() else kotlinx.coroutines.flow.flowOf(emptyList())

	val progress: StateFlow<List<ProgressItem>> = combine(ofTheTv, simkl.items, simkl.state, open, progressEdits) { watchNext, fromSimkl, simklState, history, _ ->
		// Simkl connected: Simkl, which hears from every device (Nuvio's rows on this TV can be weeks old).
		// Nuvio's only while Simkl has nothing. Not connected: Android's own Continue watching,
		// every app that publishes to it (Nuvio, Netflix, Prime Video…).
		val all = if (simklState is app.thelauncher.progress.SimklState.SignedIn) fromSimkl.ifEmpty { watchNext.filter { it.fromNuvio } }
		else watchNext
		app.thelauncher.progress.HiddenProgress.filter(context, app.thelauncher.player.Playback.merge(history, all)).also(app.thelauncher.profile.Stopped::row)
	}.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())
	private val dockStore = DockStore(context)

	private val _items = MutableStateFlow<List<LauncherItem>>(emptyList())
	val items: StateFlow<List<LauncherItem>> = _items.asStateFlow()

	private val dockKeys = MutableStateFlow(dockStore.load())

	/** Dock items in order; keys whose app is gone are simply not shown. */
	val dock: StateFlow<List<DockApp>> = combine(_items, dockKeys) { items, keys ->
		val byKey = items.associateBy { it.key }
		(keys ?: emptyList()).mapNotNull { byKey[it]?.toDockApp() }
	}.stateIn(scope, SharingStarted.Eagerly, emptyList())

	val dockKeySet: StateFlow<Set<String>> = dock.map { apps -> apps.map { it.key }.toSet() }
		.stateIn(scope, SharingStarted.Eagerly, emptySet())

	fun refresh() = scope.launch(Dispatchers.Default) {
		dockStore.load()?.let { if (it != dockKeys.value) dockKeys.value = it } // a setup loaded from the phone
		val all = AppCatalog.load(context, playStation)
		app.thelauncher.apps.HiddenApps.applyDefaults(context, all)
		val hidden = app.thelauncher.apps.HiddenApps.keys(context)
		val loaded = all.filter { it.key !in hidden }
		_items.value = loaded
		if (dockKeys.value == null) saveDock(DockDefaults.keys(loaded.map { it.key }.toSet()))
	}

	fun onPackageRemoved(packageName: String) {
		dockKeys.value?.let { keys -> if (packageName in keys) keep(keys - packageName) }
		refresh()
	}

	fun removeProgress(item: ProgressItem) { app.thelauncher.diag.Diagnostics.count("progress_remove"); app.thelauncher.progress.HiddenProgress.remove(context, item); app.thelauncher.profile.Stopped.forget(context); progressEdits.value++
		// Simkl's list of what was begun is the same row on other devices.
		scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { app.thelauncher.progress.Marks.remove(context, item) } }
	}
	fun asideProgress(item: ProgressItem, to: String) {
		val card = app.thelauncher.player.Playback.card(item) ?: return
		scope.launch {
			kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { app.thelauncher.progress.Marks.move(context, app.thelauncher.hero.HeroItem(id = card.id, type = card.type, title = item.title), to) }
			app.thelauncher.profile.Stopped.forget(context)
			progressEdits.value++
		}
	}
	fun hideShow(item: ProgressItem) { app.thelauncher.diag.Diagnostics.count("progress_hide_show"); app.thelauncher.progress.HiddenProgress.hideShow(context, item); app.thelauncher.profile.Stopped.forget(context); progressEdits.value++ }
	fun markProgress(item: ProgressItem, watched: Boolean) {
		scope.launch {
			kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { app.thelauncher.progress.Marks.card(context, item, watched) }
			app.thelauncher.profile.Stopped.forget(context)
			progressEdits.value++
		}
	}

	/** Finds the streams of a card before it's opened. */
	fun lookAhead(item: ProgressItem) {
		scope.launch(Dispatchers.Default) {
			val card = app.thelauncher.player.Playback.card(item)?.takeIf { it.id.startsWith("tt") } ?: return@launch
			val given = app.thelauncher.hero.HeroItem(id = card.id, type = card.type, title = item.title)
			app.thelauncher.player.Playback.headStart(context, given)
			val details = Repos.titles(context).details(given) ?: return@launch
			app.thelauncher.player.Playback.lookAhead(context, details, card.season, card.episode)
		}
	}
	/** Settings may have shown a hidden show again: re-filter on Home resume. */
	fun refreshProgress() { progressEdits.value++ }

	/** Hide from All apps and the dock (its dock place comes back with it). */
	fun hide(key: String) {
		app.thelauncher.diag.Diagnostics.count("app_hide")
		app.thelauncher.apps.HiddenApps.hide(context, key)
		_items.value = _items.value.filter { it.key != key }
	}

	fun setDockOrder(keys: List<String>) = saveDock(keys)

	/** [keys]: what is seen in it. */
	private fun saveDock(keys: List<String>) = keep(app.thelauncher.dock.dockKeys(dockKeys.value, keys, _items.value.mapTo(HashSet()) { it.key }))

	private fun keep(keys: List<String>) {
		dockStore.save(keys)
		dockKeys.value = keys
	}
}
