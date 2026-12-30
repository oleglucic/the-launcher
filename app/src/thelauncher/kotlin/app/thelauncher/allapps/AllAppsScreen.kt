package app.thelauncher.allapps

import androidx.compose.foundation.layout.wrapContentHeight
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.thelauncher.apps.Banners
import app.thelauncher.apps.HiddenApps
import app.thelauncher.apps.LauncherItem
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.aboveOthers
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.isFreshSelectDown
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.dock.AppLogo
import app.thelauncher.dock.DockApp
import app.thelauncher.dock.DockStore
import app.thelauncher.dock.toDockApp
import app.thelauncher.icons.IconDatabase
import app.thelauncher.lock.PinLock
import kotlinx.coroutines.delay
import nl.ndat.tvlauncher.R

/** What the All apps screen can ask Home to do. */
interface AllAppsActions {
	fun open(item: LauncherItem)
	fun addToDock(key: String, replacing: String? = null)
	fun removeFromDock(key: String)
	fun setDockOrder(keys: List<String>)
	fun appInfo(item: LauncherItem)
	fun uninstall(item: LauncherItem)
	fun hide(item: LauncherItem)
	fun close()
}

private const val COLUMNS = 7
private const val ON_SHELF = 5
private val ShelfGap = 16.dp
private val SmallGap = 8.dp
/** The screen less its margins. */
private val Wide = 960.dp - LauncherSpacing.SafeHorizontal * 2

/** An app on its way: its tile goes to the middle until the app covers it. */
private class Opening(val item: LauncherItem, val from: Rect, val small: Boolean)

/**
 * All apps as a shelf: the dock's own apps stand large on the horizon, everything else is smaller
 * below. Logos rest in white; only the app with the focus shows its colours. Hold OK (or Menu) for
 * options. Up from the first row closes.
 */
@Composable
fun AllAppsScreen(
	items: List<LauncherItem>,
	dock: List<DockApp>,
	actions: AllAppsActions,
	firstFocus: FocusRequester,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val byKey = remember(items) { items.associateBy { it.key } }
	// As they stand on Home: the first app of the dock on the far right.
	val dockKeys = remember(dock, byKey) { dock.map { it.key }.filter { it in byKey }.asReversed().toList() }
	// HDMI inputs live in Quick settings; here only the ones in the dock (Move).
	val others = remember(items, dockKeys) { items.filter { it.key !in dockKeys && !it.isInput }.sortedBy { it.label.lowercase() } }

	var menuFor by remember { mutableStateOf<String?>(null) }
	var replacing by remember { mutableStateOf(false) }
	/** The app that's lifted off the shelf, and the order while it is. */
	var moving by remember { mutableStateOf<String?>(null) }
	var order by remember { mutableStateOf<List<String>?>(null) }
	val shown = order?.takeIf { it.size == dockKeys.size && it.containsAll(dockKeys) } ?: dockKeys
	LaunchedEffect(dockKeys) { if (moving == null) order = null }
	/** Just put on the shelf: the focus follows it there. */
	var arrived by remember { mutableStateOf<String?>(null) }
	/** True while the focus is in the row that Up leaves. Not a state: nothing is drawn from it. */
	val top = remember { booleanArrayOf(true) }

	var opening by remember { mutableStateOf<Opening?>(null) }
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	DisposableEffect(lifecycle) {
		// Covered by the app, or back from it.
		val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP || e == Lifecycle.Event.ON_RESUME) opening = null }
		lifecycle.addObserver(watch)
		onDispose { lifecycle.removeObserver(watch) }
	}
	fun open(item: LauncherItem, from: Rect?, small: Boolean) {
		actions.open(item)
		// Our own panels open over Home, they don't cover it.
		if (from != null && item.launchIntent.component?.packageName != context.packageName) opening = Opening(item, from, small)
	}

	@Composable
	fun Menu(item: LauncherItem, size: DpSize) {
		if (menuFor != item.key) return
		val inDock = item.key in dockKeys
		val dismiss = { menuFor = null; replacing = false }
		if (replacing) AppMenu(
			title = L10n.tr(R.string.allapps_dock_is_full_replace),
			entries = dock.map { d -> MenuEntry(d.label) { dismiss(); actions.addToDock(item.key, replacing = d.key); arrived = item.key } },
			onDismiss = dismiss,
			joined = size,
		) else AppMenu(
			title = null,
			entries = buildList {
				fun entry(text: Int, action: () -> Unit) = add(MenuEntry(L10n.tr(text)) { dismiss(); action() })
				if (inDock) {
					if (dockKeys.size > 1) entry(R.string.allapps_move_in_dock) { order = dockKeys; moving = item.key; Diagnostics.count("shelf_move") }
					entry(R.string.allapps_remove_from_dock) {
						// The seat stays on the shelf, on the neighbour.
						arrived = beside(dockKeys, item.key)
						actions.removeFromDock(item.key)
					}
				} else add(MenuEntry(L10n.tr(R.string.allapps_add_to_dock)) {
					if (dock.size >= DockStore.MAX_APPS) replacing = true
					else {
						// It goes up onto the shelf, still lifted, so its place can be chosen at once.
						dismiss()
						actions.addToDock(item.key)
						order = listOf(item.key) + dockKeys
						moving = item.key
						arrived = item.key
						Diagnostics.count("shelf_add")
					}
				})
				if (item.packageName != null) entry(R.string.allapps_app_info) { actions.appInfo(item) }
				val locked = PinLock.isSet(context)
				if (!locked && HiddenApps.canHide(item.key)) entry(R.string.allapps_hide) { arrived = beside(if (inDock) dockKeys else others.map { it.key }, item.key); actions.hide(item) }
				if (!locked && !item.isInput && !item.isSystemApp) entry(R.string.allapps_uninstall) { actions.uninstall(item) }
			},
			onDismiss = dismiss,
			joined = size,
		)
	}

	Box(
		modifier
			.fillMaxSize()
			.background(LauncherColors.Black)
			.onPreviewKeyEvent { e ->
				if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
				// Any key ends the movement and does its own job.
				if (opening != null) opening = null
				// Decided by row, not by focus search: Home is still composed above, off screen.
				if (e.key == Key.DirectionUp && top[0] && moving == null) { actions.close(); true } else false
			},
	) {
		val density = LocalDensity.current
		LazyVerticalGrid(
			columns = GridCells.Fixed(COLUMNS),
			contentPadding = PaddingValues(start = LauncherSpacing.SafeHorizontal, end = LauncherSpacing.SafeHorizontal, top = LauncherSpacing.SafeVertical, bottom = LauncherSpacing.SafeVertical),
			horizontalArrangement = Arrangement.spacedBy(SmallGap),
			verticalArrangement = Arrangement.spacedBy(16.dp),
		) {
			item(key = "title", span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
				BasicText(L10n.tr(R.string.allapps_all_apps), style = LauncherType.ScreenTitle, color = { LauncherColors.TextPrimary })
			}
			if (dockKeys.isNotEmpty()) item(key = "shelf", span = { GridItemSpan(maxLineSpan) }, contentType = "shelf") {
				Column(Modifier.onFocusChanged { if (it.hasFocus) top[0] = true }) {
					BasicText(L10n.tr(R.string.shelf_in_dock), Modifier.padding(top = 8.dp, bottom = 10.dp), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
					// Five fit at full size; more stand closer.
					val count = maxOf(ON_SHELF, shown.size)
					val tile = (Wide - ShelfGap * (count - 1)) / count
					val high = tile * 9 / 16
					Box(Modifier.fillMaxWidth().height(high + 9.dp).drawBehind {
						val line = 2.dp.toPx()
						drawRect(LauncherColors.White, androidx.compose.ui.geometry.Offset(0f, size.height - line), androidx.compose.ui.geometry.Size(size.width, line), alpha = 0.8f)
					}) {
						dockKeys.forEachIndexed { i, itemKey ->
							key(itemKey) {
								val item = byKey.getValue(itemKey)
								val slot = shown.indexOf(itemKey)
								val x = animateFloatAsState(slot.toFloat(), tween(280, easing = LauncherMotion.EaseOut), label = "slot")
								val step = with(density) { (tile + ShelfGap).toPx() }
								AppTile(
									item, small = false, lifted = moving == itemKey,
									modifier = Modifier
										.layout { m, c -> val placed = m.measure(c); layout(placed.width, placed.height) { placed.place((x.value * step).toInt(), 0) } }
										.then(if (slot == 0) Modifier.focusRequester(firstFocus) else Modifier)
										.onPreviewKeyEvent { e -> if (moving == itemKey) moveKey(e.nativeKeyEvent, { by ->
											val list = order ?: dockKeys
											val from = list.indexOf(itemKey)
											val to = (from + by).coerceIn(0, list.lastIndex)
											if (from >= 0 && from != to) order = list.toMutableList().apply { add(to, removeAt(from)) }
										}) { keep ->
											if (keep) order?.let { actions.setDockOrder(it.asReversed().toList()) } else order = null
											moving = null
										} else false },
									size = DpSize(tile, high), menuOpen = menuFor == itemKey, wanted = arrived == itemKey, onWanted = { arrived = null },
									onOpen = { open(item, it, false) }, onMenu = { replacing = false; menuFor = itemKey },
								) { Menu(item, DpSize(tile, high)) }
							}
						}
					}
					// The name once, for the app with the focus.
					Box(Modifier.fillMaxWidth().padding(top = 26.dp)) {
						BasicText(L10n.tr(R.string.allapps_hold_ok_on_an_app), Modifier.align(Alignment.CenterEnd), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
					}
				}
			}
			if (others.isNotEmpty() && dockKeys.isNotEmpty()) item(key = "others", span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
				BasicText(L10n.tr(R.string.shelf_everything_else), Modifier.padding(top = 4.dp), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
			}
			itemsIndexed(others, key = { _, item -> item.key }, contentType = { _, _ -> "app" }) { index, item ->
				val tile = (Wide - SmallGap * (COLUMNS - 1)) / COLUMNS
				val size = DpSize(tile, tile * 9 / 16)
				AppTile(
					item, small = true, lifted = false,
					modifier = (if (index == 0 && dockKeys.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier)
						.onFocusChanged { if (it.hasFocus) top[0] = dockKeys.isEmpty() && index < COLUMNS },
					size = size, menuOpen = menuFor == item.key, wanted = arrived == item.key, onWanted = { arrived = null },
					onOpen = { open(item, it, true) }, onMenu = { replacing = false; menuFor = item.key },
				) { Menu(item, size) }
			}
		}
		opening?.let { o -> key(o) { OpeningTile(o) { opening = null } } }
	}
	BackHandler(enabled = moving != null) { order = null; moving = null }
}

/** Who has the seat when [key] is gone: the next one, or the last. */
private fun beside(keys: List<String>, key: String): String? = keys.indexOf(key).let { i -> keys.getOrNull(i + 1) ?: keys.getOrNull(i - 1) }

/** Left and right move it, OK sets it down, Back leaves everything as it was. Nothing else happens meanwhile. */
private fun moveKey(e: KeyEvent, move: (Int) -> Unit, end: (keep: Boolean) -> Unit): Boolean {
	val down = e.action == KeyEvent.ACTION_DOWN
	when {
		e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> if (down) move(-1)
		e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) move(1)
		e.keyCode == KeyEvent.KEYCODE_BACK -> return false // the screen's own Back ends it
		e.isFreshSelectDown() -> end(true)
	}
	return true
}

private sealed interface Art {
	data object Loading : Art
	data object Logo : Art
	class Banner(val bitmap: ImageBitmap) : Art
	class Plain(val monochrome: ImageBitmap?) : Art
}

@Composable
private fun AppTile(
	item: LauncherItem,
	small: Boolean,
	lifted: Boolean,
	modifier: Modifier,
	size: DpSize,
	menuOpen: Boolean,
	wanted: Boolean,
	onWanted: () -> Unit,
	onOpen: (Rect?) -> Unit,
	onMenu: () -> Unit,
	menu: @Composable () -> Unit,
) {
	val interaction = remember { MutableInteractionSource() }
	val progress by animateFocus(interaction, label = "tile", held = menuOpen)
	val requester = remember { FocusRequester() }
	LaunchedEffect(wanted) { if (wanted) { app.thelauncher.home.requestWithRetry(requester); onWanted() } }
	val up = animateFloatAsState(if (lifted) 1f else 0f, tween(if (lifted) 220 else 260, easing = LauncherMotion.EaseOut), label = "lift")
	val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
	val name = remember(item) { item.toDockApp().label }
	// The name may stand lower than the shelf it's in.
	Column(modifier.aboveOthers(interaction, held = menuOpen).width(size.width).wrapContentHeight(Alignment.Top, unbounded = true)) {
		Box(
			Modifier
				.graphicsLayer { translationY = -8.dp.toPx() * up.value }
				.focusRequester(requester)
				.onPreviewKeyEvent { e ->
					val n = e.nativeKeyEvent
					if (n.keyCode == KeyEvent.KEYCODE_MENU && n.action == KeyEvent.ACTION_DOWN && n.repeatCount == 0) { onMenu(); true } else false
				}
				.tvClickable(interactionSource = interaction, onLongClick = onMenu) { onOpen(at[0]?.takeIf { it.isAttached }?.boundsInRoot()) }
				.launcherFocus(interaction, cornerRadius = LauncherRadius.Card, held = menuOpen, lit = !menuOpen)
				.onGloballyPositioned { at[0] = it }
				.size(size.width, size.height),
		) {
			TileFace(item, name, small, size.width, progress)
			menu()
		}
		if (small) BasicText(
			name, Modifier.padding(top = 6.dp),
			style = LauncherType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis,
			color = { lerp(LauncherColors.TextTertiary, LauncherColors.TextPrimary, progress) },
		) else BasicText(
			// Under the horizon; it takes no width from its neighbours.
			name, Modifier.padding(top = 21.dp).graphicsLayer { alpha = progress },
			style = LauncherType.Body.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false, overflow = TextOverflow.Visible,
			color = { LauncherColors.TextPrimary },
		)
	}
}

private val Quiet = ColorFilter.colorMatrix(ColorMatrix().apply {
	setToSaturation(0f)
	for (row in 0..2) for (column in 0..2) this[row, column] *= 0.55f
})

/** Black with a white logo; white with the logo's own colours while [progress] is 1. */
@Composable
private fun TileFace(item: LauncherItem, name: String, small: Boolean, width: Dp, progress: Float) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val entry = IconDatabase[item.key]
	val art by produceState<Art>(if (entry != null) Art.Logo else Art.Loading, item.key) {
		if (entry != null) { value = Art.Logo; return@produceState }
		// One size for both kinds of tile: an app that moves up keeps its picture.
		val w = with(density) { 160.dp.roundToPx() }
		val banner = if (item.isInput || item.packageName == null) null else Banners.banner(context, item, w, w * 9 / 16)
		value = if (banner != null) Art.Banner(banner) else Art.Plain(Banners.monochromeIcon(context, item, w * 9 / 32))
	}
	val rest = LauncherColors.White.copy(alpha = 0.8f)
	val brand = entry?.focusTile
	Box(
		Modifier.fillMaxSize().drawBehind {
			val corner = CornerRadius(LauncherRadius.Card.toPx())
			val banner = art is Art.Banner
			drawRoundRect(if (brand != null || banner) LauncherColors.Tile else lerp(LauncherColors.Tile, LauncherColors.White, progress), cornerRadius = corner)
			if (brand != null && progress > 0f) drawRoundRect(Brush.linearGradient(brand.map { Color(it).copy(alpha = progress) }), cornerRadius = corner)
		},
		contentAlignment = Alignment.Center,
	) {
		when (val a = art) {
			Art.Loading -> Unit
			Art.Logo -> AppLogo(remember(item) { item.toDockApp() }, progress, 1.7f * (width / 160.dp) * if (small) 1.05f else 1f, rest)
			is Art.Banner -> {
				Image(a.bitmap, name, Modifier.fillMaxSize().clip(LauncherShapes.Card), contentScale = ContentScale.Crop, colorFilter = Quiet)
				Image(a.bitmap, null, Modifier.fillMaxSize().clip(LauncherShapes.Card).graphicsLayer { alpha = progress }, contentScale = ContentScale.Crop)
			}
			is Art.Plain -> {
				val color = lerp(rest, LauncherColors.Black, progress)
				if (a.monochrome != null) Image(a.monochrome, name, Modifier.fillMaxSize(0.42f), contentScale = ContentScale.Fit, colorFilter = ColorFilter.tint(color))
				else BasicText(name, Modifier.padding(horizontal = 8.dp), style = LauncherType.CardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { color })
			}
		}
	}
}

/** The rest goes dark and the tile moves to the middle, while the app is already starting. */
@Composable
private fun OpeningTile(o: Opening, onLate: () -> Unit) {
	val density = LocalDensity.current
	val dark = remember { Animatable(0f) }
	val go = remember { Animatable(0f) }
	LaunchedEffect(Unit) { dark.animateTo(1f, tween(280)) }
	LaunchedEffect(Unit) {
		go.animateTo(1f, tween(380, easing = LauncherMotion.EaseOut))
		delay(8_000)
		Diagnostics.count("app_open_slow")
		onLate()
	}
	Box(Modifier.fillMaxSize().drawBehind { drawRect(LauncherColors.Black, alpha = dark.value) }) {
		val size = with(density) { DpSize(o.from.width.toDp(), o.from.height.toDp()) }
		Box(
			Modifier
				.layout { m, c ->
					val tile = m.measure(androidx.compose.ui.unit.Constraints())
					layout(c.maxWidth, c.maxHeight) {
						tile.placeWithLayer(0, 0) {
							translationX = o.from.left + ((c.maxWidth - o.from.width) / 2f - o.from.left) * go.value
							translationY = o.from.top + ((c.maxHeight - o.from.height) / 2f - o.from.top) * go.value
						}
					}
				}
				.size(size.width, size.height),
		) { TileFace(o.item, o.item.label, o.small, size.width, 1f) }
	}
}
