package app.thelauncher.allapps

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.thelauncher.apps.HiddenApps
import app.thelauncher.apps.LauncherItem
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.clockText
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.designsystem.rememberMinute
import app.thelauncher.diag.Diagnostics
import app.thelauncher.dock.AppSign
import app.thelauncher.dock.DockApp
import app.thelauncher.dock.DockLine
import app.thelauncher.dock.DockPage
import app.thelauncher.dock.DockStore
import app.thelauncher.dock.toDockApp
import app.thelauncher.home.requestWithRetry
import app.thelauncher.icons.IconDatabase
import app.thelauncher.icons.IconEntry
import app.thelauncher.lock.PinLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** What the All apps screen can ask Home to do. */
interface AllAppsActions {
	fun open(item: LauncherItem)
	fun setDockOrder(keys: List<String>)
	fun appInfo(item: LauncherItem)
	fun uninstall(item: LauncherItem)
	fun hide(item: LauncherItem)
	fun close()
}

private val Edge = LauncherSpacing.SafeHorizontal
private val DockTop = 110.dp // the middle of its seats at 134
private val LineTop = 174.dp
/** The first name's seat, and without a dock. */
private val NamesTop = 201.dp
private val NamesAlone = 178.dp
/** Above the names: room for the seat's light, and nothing of the row that went up. */
private val AboveNames = 15.dp
private val ColumnStep = 223.dp
private val RowStep = 57.dp
private val NameHigh = 45.dp
private val NamePad = 13.5.dp
private val NameMax = 174.dp

/** What the dock calls back, always the newest. */
private class Latest {
	var open: (DockApp) -> Unit = {}
	var menu: @Composable (String) -> Unit = {}
}

/** One name below the line. */
private class Below(val item: LauncherItem, val shown: ShownName, val icon: IconEntry?)

/**
 * All apps: Home goes on. The dock stands on its line exactly as on Home, everything else is only names
 * under it, and an app's logo joins its name with the focus. Hold OK (or Menu) for options. No picture
 * is loaded here.
 */
@Composable
fun AllAppsScreen(
	items: List<LauncherItem>,
	dock: List<DockApp>,
	playStationOn: Boolean,
	/** False while Home covers it. */
	open: Boolean,
	actions: AllAppsActions,
	firstFocus: FocusRequester,
	modifier: Modifier = Modifier,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val scope = rememberCoroutineScope()
	val byKey = remember(items) { items.associateBy { it.key } }

	/** The app that's lifted, and the dock's order while it is and until Home has taken it over. */
	var moving by remember { mutableStateOf<String?>(null) }
	var order by remember { mutableStateOf<List<String>?>(null) }
	LaunchedEffect(dock) { if (moving == null) order = null }
	val shown = remember(dock, order, byKey) {
		val here = dock.associateBy { it.key }
		order?.mapNotNull { here[it] ?: byKey[it]?.toDockApp() } ?: dock
	}
	// HDMI inputs live in Quick settings; here only the ones in the dock.
	val below = remember(items, shown) { below(items, shown) }
	val rows = (below.size + COLUMNS - 1) / COLUMNS
	val fit = if (shown.isEmpty()) 6 else 5
	val namesTop = if (shown.isEmpty()) NamesAlone else NamesTop

	val requesters = remember { HashMap<String, FocusRequester>() }
	fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
	/** Where everything stands. Not states: read when a key comes. */
	val at = remember { HashMap<String, LayoutCoordinates>() }
	val focused = remember { arrayOfNulls<String>(1) }
	/** Gets the focus as soon as it's there. */
	var wanted by remember { mutableStateOf<String?>(null) }
	LaunchedEffect(wanted, shown, below) { wanted?.let { requestWithRetry(requester(it)); wanted = null } }

	var topRow by remember { mutableIntStateOf(0) }
	val scrolled = animateFloatAsState(with(density) { (RowStep * topRow).toPx() }, tween(LauncherMotion.ScreenSlide, easing = LauncherMotion.EaseOut), label = "names")

	val menuFor = remember { mutableStateOf<String?>(null) }
	var replacing by remember { mutableStateOf(false) }
	var opening by remember { mutableStateOf<String?>(null) }
	/** Asked to go; the system asks once more, so it may well stay. */
	val leaving = remember { arrayOfNulls<String>(1) }

	// Someone has held OK once: the hint has done its work.
	val config = remember { LauncherConfig(context) }
	var held by remember { mutableStateOf(config.raw(LauncherConfig.KEY_APPS_HELD) != null) }

	// Lifted: everything else steps back. Opening: everything else goes dark.
	var lifted by remember { mutableStateOf<String?>(null) }
	val back = animateFloatAsState(if (moving != null) 0.3f else 1f, tween(LauncherMotion.FocusIn, easing = LauncherMotion.EaseOut), label = "back")
	val dark = remember { Animatable(0f) }
	fun seen(key: String?) = (if (key != null && key == lifted) 1f else back.value) * (if (key != null && key == opening) 1f else 1f - dark.value)

	// On its way up into the dock, or down again.
	var rising by remember { mutableStateOf<String?>(null) }
	var riseFrom by remember { mutableStateOf(Offset.Zero) }
	var riseTo by remember { mutableStateOf<Offset?>(null) }
	val rise = remember { Animatable(0f) }
	val comesFrom = remember { HashMap<String, Offset>() }
	fun place(key: String) = at[key]?.takeIf { it.isAttached }?.positionInRoot()
	fun goesDown(key: String) { place(key)?.let { comesFrom[key] = it } }

	LaunchedEffect(opening) {
		if (opening == null) { dark.snapTo(0f); return@LaunchedEffect }
		dark.animateTo(1f, tween(280))
		delay(8_000)
		Diagnostics.count("app_open_slow")
		opening = null
	}
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	DisposableEffect(lifecycle) {
		// Covered by the app, or back from it.
		val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP || e == Lifecycle.Event.ON_RESUME) opening = null }
		lifecycle.addObserver(watch)
		onDispose { lifecycle.removeObserver(watch) }
	}

	fun start(item: LauncherItem) {
		actions.open(item)
		Diagnostics.count(if (shown.any { it.key == item.key }) "allapps_from:dock" else "allapps_from:names")
		// Our own panels open over Home, they don't cover it.
		if (item.launchIntent.component?.packageName != context.packageName) opening = item.key
	}
	fun askMenu(key: String) {
		replacing = false
		menuFor.value = key
		Diagnostics.count("allapps_menu")
		if (!held) { held = true; config.set(LauncherConfig.KEY_APPS_HELD, "done") }
	}
	fun lift(key: String, inOrder: List<String>) {
		order = inOrder
		lifted = key
		moving = key
	}
	/** Set down where it is, or back to where it was. */
	fun setDown(keep: Boolean) {
		val key = moving ?: return
		moving = null
		if (keep) {
			order?.let(actions::setDockOrder)
			if (order == dock.map { it.key }) order = null
		} else {
			if (dock.none { it.key == key }) { goesDown(key); wanted = key }
			order = null
			Diagnostics.count("allapps_lift_back")
		}
	}
	// Home was pressed, or an app came: nothing stays half done.
	LaunchedEffect(open) { if (!open) { menuFor.value = null; replacing = false; opening = null; if (moving != null) { moving = null; order = null }; topRow = 0 } }

	val lists = remember { arrayOf(emptyList<String>()) }
	LaunchedEffect(shown, below) {
		val now = shown.asReversed().map { it.key } + below.map { it.item.key }
		val gone = leaving[0]
		if (gone != null && gone !in now) { leaving[0] = null; if (open) wanted = beside(lists[0], gone) }
		lists[0] = now
		at.keys.retainAll(now.toSet())
		topRow = topRow.coerceIn(0, maxOf(0, rows - fit))
	}

	@Composable
	fun Menu(key: String) {
		if (menuFor.value != key) return
		val item = byKey[key] ?: return
		val inDock = shown.any { it.key == key }
		val size = remember { at[key]?.takeIf { it.isAttached }?.size?.let { with(density) { DpSize(it.width.toDp(), it.height.toDp()) } } }
		val dismiss = { menuFor.value = null; replacing = false }
		val keys = shown.map { it.key }
		// The second question is a menu of its own, which unfolds again.
		key(replacing) { AppMenu(
			title = if (replacing) L10n.tr(R.string.allapps_dock_is_full_replace) else null,
			entries = if (replacing) shown.map { d ->
				MenuEntry(d.label) {
					dismiss()
					Diagnostics.count("allapps_replace")
					goesDown(d.key)
					order = keys.map { if (it == d.key) key else it }.also(actions::setDockOrder)
					wanted = key
				}
			} else buildList {
				fun entry(text: Int, action: () -> Unit) = add(MenuEntry(L10n.tr(text)) { dismiss(); action() })
				if (inDock) {
					if (shown.size > 1) entry(R.string.allapps_move_in_dock) { lift(key, keys); Diagnostics.count("allapps_move") }
					entry(R.string.allapps_remove_from_dock) {
						Diagnostics.count("allapps_remove")
						goesDown(key)
						// The seat stays in the dock, on the neighbour.
						wanted = beside(keys.asReversed(), key) ?: key
						order = (keys - key).also(actions::setDockOrder)
					}
				} else if (shown.size >= DockStore.MAX_APPS) add(MenuEntry(L10n.tr(R.string.allapps_add_to_dock)) { replacing = true })
				else entry(R.string.allapps_add_to_dock) {
					// It goes up and stays lifted, so its place can be chosen at once. Nothing is kept until it's set down.
					Diagnostics.count("allapps_add")
					riseFrom = place(key) ?: Offset.Zero
					scope.launch {
						rise.snapTo(1f)
						riseTo = null
						rising = key
						lift(key, keys + key)
						wanted = key
						rise.animateTo(0f, tween(280, easing = LauncherMotion.EaseOut))
						rising = null
					}
				}
				if (item.packageName != null) entry(R.string.allapps_app_info) { actions.appInfo(item) }
				val locked = PinLock.isSet(context)
				if (!locked && HiddenApps.canHide(key)) entry(R.string.allapps_hide) {
					wanted = beside(if (inDock) keys.asReversed() else below.map { it.item.key }, key)
					actions.hide(item)
				}
				if (!locked && !item.isInput && !item.isSystemApp) entry(R.string.allapps_uninstall) { leaving[0] = key; actions.uninstall(item) }
			},
			onDismiss = dismiss,
			joined = size,
			scale = LauncherMotion.DockFocusScale,
			corner = LauncherRadius.Button,
		) }
	}

	/** Where an arrow leads from [key]; null: nowhere. */
	fun next(key: String, code: Int): String? {
		val inDock = shown.asReversed().map { it.key }
		val i = inDock.indexOf(key)
		fun nearest(keys: List<String>): String? {
			val me = at[key]?.takeIf { it.isAttached } ?: return keys.firstOrNull()
			return nearest(me.positionInRoot().x + me.size.width / 2f, keys.map { k ->
				at[k]?.takeIf { it.isAttached }?.let { val x = it.positionInRoot().x; x..x + it.size.width } ?: (Float.MAX_VALUE..Float.MAX_VALUE)
			})?.let(keys::get)
		}
		if (i >= 0) return when (code) {
			KeyEvent.KEYCODE_DPAD_LEFT -> inDock.getOrNull(i - 1)
			KeyEvent.KEYCODE_DPAD_RIGHT -> inDock.getOrNull(i + 1)
			KeyEvent.KEYCODE_DPAD_DOWN -> nearest(below.take(COLUMNS).map { it.item.key })
			else -> null
		}
		val n = below.indexOfFirst { it.item.key == key }
		if (n < 0) return null
		if (code == KeyEvent.KEYCODE_DPAD_UP && n < COLUMNS) return nearest(inDock)
		return step(n, below.size, code)?.let { below[it].item.key }
	}

	val page = remember { Latest() }
	page.open = { app -> byKey[app.key]?.let(::start) }
	page.menu = { Menu(it) }
	val dockPage = remember {
		DockPage(
			requester = ::requester,
			onPlaced = { key, where ->
				at[key] = where
				if (key == rising && riseTo == null) riseTo = where.positionInRoot()
			},
			onFocus = { focused[0] = it; topRow = 0 },
			onOpen = { page.open(it) },
			// Not before it's known where it goes up to: it would stand there for one frame.
			seen = { key -> if (key == rising && riseTo == null) 0f else seen(key) },
			away = { key -> riseTo?.takeIf { key == rising }?.let { (riseFrom - it) * rise.value } ?: Offset.Zero },
			menuFor = menuFor,
			menu = { page.menu(it) },
		)
	}

	Box(
		modifier
			.fillMaxSize()
			.background(LauncherColors.Black)
			.onPreviewKeyEvent { e ->
				val n = e.nativeKeyEvent
				if (n.action != KeyEvent.ACTION_DOWN || moving != null) return@onPreviewKeyEvent false
				// Any key brings the page back and does its own job.
				if (opening != null) opening = null
				if (n.keyCode !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) return@onPreviewKeyEvent false
				// Decided here and not by looking around: Home is still composed above, off screen.
				val from = focused[0] ?: return@onPreviewKeyEvent false
				val to = next(from, n.keyCode)
				if (to != null) runCatching { requester(to).requestFocus() }
				else if (n.keyCode == KeyEvent.KEYCODE_DPAD_UP) actions.close()
				true
			},
	) {
		Head(
			hint = when { shown.isEmpty() -> R.string.allapps_first_into_dock; !held -> R.string.allapps_hold_ok_on_an_app; else -> null },
			// Its texts stand below their own box: a layer as big as the box would cut them off.
			Modifier.graphicsLayer { alpha = seen(null); compositingStrategy = CompositingStrategy.ModulateAlpha },
		)
		// Below the dock in order, so an app on its way up is above the names.
		Box(Modifier.offset(y = namesTop - AboveNames).fillMaxWidth().height(540.dp - namesTop + AboveNames).clipToBounds()) {
			Box(Modifier.fillMaxSize().graphicsLayer { translationY = -scrolled.value }) {
				below.forEachIndexed { i, app ->
					key(app.item.key) {
						val name = app.item.key
						AppName(
							app, i,
							from = {
								// From the dock, in what the names stand on.
								comesFrom.remove(name)?.let { it - Offset(0f, with(density) { (namesTop - AboveNames).toPx() } - scrolled.value) }
							},
							seen = { seen(name) },
							menuOpen = menuFor.value == name,
							modifier = Modifier
								.then(if (i == 0 && shown.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier)
								.focusRequester(requester(name))
								.onFocusChanged {
									if (it.isFocused) {
										focused[0] = name
										topRow = topRow(topRow, i / COLUMNS, rows, fit)
									}
								},
							onPlaced = { at[name] = it },
							onOpen = { start(app.item) },
							onMenu = { askMenu(name) },
						) { Menu(name) }
					}
				}
			}
			// There's more: the next row is half seen.
			val more = animateFloatAsState(if (rows - topRow > fit) 1f else 0f, tween(LauncherMotion.ScreenSlide), label = "more")
			val whole = AboveNames + RowStep * (fit - 1) + NameHigh + 2.dp
			Box(Modifier.fillMaxSize().drawBehind {
				if (more.value == 0f) return@drawBehind
				val from = whole.toPx()
				drawRect(
					Brush.verticalGradient(listOf(Color.Transparent, LauncherColors.Black), from, size.height - 4.dp.toPx()),
					Offset(0f, from), androidx.compose.ui.geometry.Size(size.width, size.height - from), alpha = more.value,
				)
			})
		}
		if (shown.isNotEmpty()) {
			Box(Modifier.offset(Edge, LineTop).width(960.dp - Edge * 2).height(2.dp).drawBehind { drawRect(LauncherColors.White, alpha = 1f - dark.value) })
			val last = remember { FocusRequester() }
			DockLine(
				apps = shown, playStationOn = playStationOn, movingKey = moving,
				first = firstFocus, last = last,
				onLongPress = { if (moving == null) askMenu(it) },
				onMoveBy = { by ->
					order = order?.let { list ->
						val i = list.indexOf(moving)
						val to = (i + by).coerceIn(0, list.lastIndex)
						if (i < 0 || i == to) list else list.toMutableList().apply { add(to, removeAt(i)) }
					}
				},
				onMoveEnd = ::setDown,
				onUp = {}, onDown = {},
				modifier = Modifier.offset(y = DockTop).padding(horizontal = Edge),
				page = dockPage,
			)
		}
	}
	BackHandler(enabled = moving != null) { setDown(false) }
}

/** Everything that isn't in the dock, by name. */
private fun below(items: List<LauncherItem>, dock: List<DockApp>): List<Below> {
	val inDock = dock.mapTo(HashSet()) { it.key }
	val rest = items.filter { it.key !in inDock && !it.isInput }
	val names = AppNames.of(
		dock.map { NamedApp(it.key, it.label, it.label, it.icon?.glyph) },
		rest.map { NamedApp(it.key, it.toDockApp().label, it.ownLabel, IconDatabase[it.key]?.glyph) },
	)
	val byName = ByName(L10n.dateLocale)
	return rest.map { Below(it, names.getValue(it.key), IconDatabase[it.key]) }.sortedWith { a, b -> byName.compare(a.shown.text, b.shown.text) }
}

@Composable
private fun Head(hint: Int?, modifier: Modifier) {
	val context = LocalContext.current
	val minute by rememberMinute()
	val day = remember { DateTimeFormatter.ofPattern(if (L10n.serbian) "EEEE, d. MMMM" else "EEEE, d MMMM", L10n.dateLocale) }
	Box(modifier.fillMaxWidth().padding(horizontal = Edge)) {
		BasicText(L10n.tr(R.string.allapps_all_apps), Modifier.offset(y = 35.dp), style = LauncherType.PageTitle, color = { LauncherColors.TextPrimary })
		Row(Modifier.align(Alignment.TopEnd).offset(y = 35.dp)) {
			BasicText(day.format(Instant.ofEpochMilli(minute).atZone(ZoneId.systemDefault())).lowercase(L10n.dateLocale), Modifier.alignByBaseline(), style = LauncherType.Date, color = { LauncherColors.White.copy(alpha = 0.8f) })
			Spacer(Modifier.width(10.dp))
			BasicText(clockText(context, minute), Modifier.alignByBaseline(), style = LauncherType.PageTitle.copy(fontFeatureSettings = "tnum"), color = { LauncherColors.TextPrimary })
		}
		if (hint != null) BasicText(L10n.tr(hint), Modifier.offset(y = 78.dp), style = LauncherType.Date, maxLines = 1, color = { LauncherColors.White.copy(alpha = 0.72f) })
	}
}

/** A name. With the focus it gets the white seat, and its logo joins it; the name itself doesn't move. */
@Composable
private fun AppName(
	app: Below,
	index: Int,
	from: () -> Offset?,
	seen: () -> Float,
	menuOpen: Boolean,
	modifier: Modifier,
	onPlaced: (LayoutCoordinates) -> Unit,
	onOpen: () -> Unit,
	onMenu: () -> Unit,
	menu: @Composable () -> Unit,
) {
	val interaction = remember { MutableInteractionSource() }
	val focused = interaction.collectIsFocusedAsState()
	val lit by animateFocus(interaction, label = "name", held = menuOpen)
	// With the menu open the seat is as dark as the menu, and only the menu's row is white.
	val dark by animateFloatAsState(if (menuOpen) 1f else 0f, tween(LauncherMotion.MenuIn, easing = LauncherMotion.EaseOut), label = "nameMenu")
	val density = LocalDensity.current
	val spot = with(density) { Offset((Edge - NamePad + ColumnStep * (index % COLUMNS)).toPx(), (AboveNames + RowStep * (index / COLUMNS)).toPx()) }
	val stands = remember { Animatable(from() ?: spot, Offset.VectorConverter) }
	LaunchedEffect(spot) { if (stands.value != spot) stands.animateTo(spot, tween(280, easing = LauncherMotion.EaseOut)) }
	Box(
		Modifier
			.zIndex(if (focused.value || menuOpen) 1f else 0f)
			.layout { m, c ->
				val whole = focused.value || menuOpen
				val edge = NamePad.roundToPx()
				// The whole name goes over its neighbour, and never past the margin on the right.
				val right = c.maxWidth - Edge.roundToPx() + edge
				val placed = m.measure(Constraints(maxWidth = if (whole) right - Edge.roundToPx() + edge else (NameMax + NamePad * 2 + 62.dp).roundToPx()))
				layout(c.maxWidth, c.maxHeight) {
					val x = stands.value.x.roundToInt()
					placed.place(if (whole) x.coerceAtMost(right - placed.width) else x, stands.value.y.roundToInt())
				}
			}
			.then(modifier)
			.onGloballyPositioned(onPlaced)
			.graphicsLayer { alpha = seen(); compositingStrategy = CompositingStrategy.ModulateAlpha }
			.onPreviewKeyEvent { e ->
				val n = e.nativeKeyEvent
				if (n.keyCode == KeyEvent.KEYCODE_MENU && n.action == KeyEvent.ACTION_DOWN && n.repeatCount == 0) { onMenu(); true } else false
			}
			.tvClickable(interaction, onLongClick = onMenu, onClick = onOpen)
			.launcherFocus(interaction, cornerRadius = LauncherRadius.Button, scale = LauncherMotion.DockFocusScale, bright = false, held = menuOpen, lit = !menuOpen)
			.drawBehind { if (lit > 0f) drawRoundRect(lerp(LauncherColors.White, LauncherColors.Tile, dark).copy(alpha = lit), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.height(NameHigh)
			.padding(horizontal = NamePad),
		contentAlignment = Alignment.CenterStart,
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			BasicText(
				app.shown.text,
				Modifier.weight(1f, fill = false).layout { m, c ->
					val placed = m.measure(if (focused.value || menuOpen) c else c.copy(maxWidth = minOf(c.maxWidth, NameMax.roundToPx())))
					layout(placed.width, placed.height) { placed.place(0, 0) }
				},
				style = LauncherType.AppName, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
				color = { lerp(LauncherColors.White.copy(alpha = 0.8f + 0.2f * lit), LauncherColors.OnFocus, lit * (1f - dark)) },
			)
			if (app.icon != null) {
				Spacer(Modifier.width(12.dp))
				val always = app.shown.logoAtRest
				AppSign(app.icon, if (always) lit * (1f - dark) else 1f - dark, 21.dp, 48.dp, Modifier.graphicsLayer { alpha = if (always) 0.8f + 0.2f * lit else lit })
			}
		}
		menu()
	}
}
