package app.thelauncher.allapps

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thelauncher.apps.Banners
import app.thelauncher.apps.LauncherItem
import app.thelauncher.designsystem.LauncherColors
import androidx.compose.foundation.shape.RoundedCornerShape
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.designsystem.component.aboveOthers
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.dock.DockApp
import app.thelauncher.dock.DockStore
import app.thelauncher.icons.Glyph
import app.thelauncher.icons.IconDatabase
import nl.ndat.tvlauncher.R

/** What the All apps screen can ask Home to do. */
interface AllAppsActions {
	fun open(item: LauncherItem)
	fun addToDock(key: String, replacing: String? = null)
	fun removeFromDock(key: String)
	fun moveInDock(key: String)
	fun appInfo(item: LauncherItem)
	fun uninstall(item: LauncherItem)
	fun hide(item: LauncherItem)
	fun close()
}

private const val COLUMNS = 5
private val TileWidth = 160.dp
private val TileGap = 16.dp

/**
 * All apps: pitch black, serif title, 5 columns of the apps' own TV banners (colourful on
 * purpose, so apps are easy to recognise), name underneath. Dock apps first in dock order,
 * then the rest alphabetically. Hold OK (or Menu) for options. Up from the first row closes.
 */
@Composable
fun AllAppsScreen(
	items: List<LauncherItem>,
	dock: List<DockApp>,
	actions: AllAppsActions,
	firstFocus: FocusRequester,
	modifier: Modifier = Modifier,
) {
	val dockKeys = remember(dock) { dock.map { it.key } }
	val ordered = remember(items, dockKeys) {
		val byKey = items.associateBy { it.key }
		// HDMI inputs live in Quick settings; here only the ones pinned to the dock (Move).
		dockKeys.mapNotNull { byKey[it] } + items.filter { it.key !in dockKeys && !it.isInput }.sortedBy { it.label.lowercase() }
	}
	var menuFor by remember { mutableStateOf<String?>(null) }
	val context = LocalContext.current
	var replaceMode by remember { mutableStateOf(false) }
	var focusedIndex by remember { mutableIntStateOf(0) }

	Column(
		modifier
			.fillMaxSize()
			.background(LauncherColors.Black)
			.padding(horizontal = LauncherSpacing.SafeHorizontal - 8.dp, vertical = LauncherSpacing.SafeVertical)
			.onPreviewKeyEvent { event ->
				// Up from the first row slides Home back down. (Decided by index, not by focus
				// search: Home is still composed above, off screen, during the transition.)
				if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && focusedIndex < COLUMNS) {
					actions.close(); true
				} else {
					false
				}
			},
	) {
		Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.Bottom) {
			BasicText(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_all_apps), style = LauncherType.ScreenTitle, color = { LauncherColors.TextPrimary })
			Spacer(Modifier.weight(1f))
			BasicText(
				app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_hold_ok_on_an_app),
				Modifier.padding(bottom = 6.dp),
				style = LauncherType.Label,
				color = { LauncherColors.TextTertiary },
			)
		}
		Spacer(Modifier.height(LauncherSpacing.Large - 10.dp))

		LazyVerticalGrid(
			columns = GridCells.Fixed(COLUMNS),
			// Room for the light around the first row.
			contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 20.dp, bottom = 10.dp),
			horizontalArrangement = Arrangement.spacedBy(TileGap),
			verticalArrangement = Arrangement.spacedBy(18.dp),
		) {
			itemsIndexed(ordered, key = { _, item -> item.key }, contentType = { _, _ -> "app" }) { index, item ->
				val inDock = item.key in dockKeys
				AppTile(
					item = item,
					inDock = inDock,
					modifier = (if (index == 0) Modifier.focusRequester(firstFocus) else Modifier)
						.onFocusChanged { if (it.hasFocus) focusedIndex = index },
					onOpen = { actions.open(item) },
					onMenu = { replaceMode = false; menuFor = item.key },
				) {
					if (menuFor == item.key) {
						val dismiss = { menuFor = null; replaceMode = false }
						if (replaceMode) {
							AppMenu(
								title = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_dock_is_full_replace),
								entries = dock.map { d -> MenuEntry(d.label) { actions.addToDock(item.key, replacing = d.key); dismiss() } },
								onDismiss = dismiss,
							)
						} else {
							AppMenu(title = null, entries = menuEntries(item, inDock, dock.size, actions, dismiss, app.thelauncher.lock.PinLock.isSet(context)) { replaceMode = true }, onDismiss = dismiss)
						}
					}
				}
			}
		}
	}
}

private fun menuEntries(
	item: LauncherItem,
	inDock: Boolean,
	dockSize: Int,
	actions: AllAppsActions,
	dismiss: () -> Unit,
	locked: Boolean,
	askReplace: () -> Unit,
): List<MenuEntry> = buildList {
	if (inDock) {
		add(MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_remove_from_dock)) { actions.removeFromDock(item.key); dismiss() })
		add(MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_move_in_dock)) { dismiss(); actions.moveInDock(item.key) })
	} else {
		add(MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_add_to_dock)) { if (dockSize >= DockStore.MAX_APPS) askReplace() else { actions.addToDock(item.key); dismiss() } })
	}
	if (item.packageName != null) add(MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_app_info)) { dismiss(); actions.appInfo(item) })
	if (!locked && app.thelauncher.apps.HiddenApps.canHide(item.key)) add(MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_hide)) { dismiss(); actions.hide(item) })
	if (!locked && !item.isInput && !item.isSystemApp) add(MenuEntry(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_uninstall)) { dismiss(); actions.uninstall(item) })
}

private sealed interface Art {
	data object Loading : Art
	data class Banner(val bitmap: ImageBitmap) : Art
	data class Fallback(val monochrome: ImageBitmap?) : Art
}

@Composable
private fun AppTile(
	item: LauncherItem,
	inDock: Boolean,
	modifier: Modifier,
	onOpen: () -> Unit,
	onMenu: () -> Unit,
	menu: @Composable () -> Unit,
) {
	val context = LocalContext.current
	val density = LocalDensity.current
	val interaction = remember { MutableInteractionSource() }
	val progress by animateFocus(interaction, label = "tile")
	val art by produceState<Art>(Art.Loading, item.key) {
		val w = with(density) { TileWidth.roundToPx() }
		val h = w * 9 / 16
		val banner = if (item.isInput || item.packageName == null) null else Banners.banner(context, item, w, h)
		value = banner?.let { Art.Banner(it) }
			?: Art.Fallback(if (IconDatabase[item.key] == null) Banners.monochromeIcon(context, item, h / 2) else null)
	}

	Column(modifier.aboveOthers(interaction)) {
		Box(
			Modifier
				.onPreviewKeyEvent { e ->
					val n = e.nativeKeyEvent
					if (n.keyCode == android.view.KeyEvent.KEYCODE_MENU && n.action == android.view.KeyEvent.ACTION_DOWN && n.repeatCount == 0) { onMenu(); true } else false
				}
				.tvClickable(interactionSource = interaction, onLongClick = onMenu, onClick = onOpen)
				.launcherFocus(interaction, cornerRadius = LauncherRadius.Card)
				.fillMaxWidth()
				.aspectRatio(16f / 9f),
		) {
			when (val a = art) {
				is Art.Banner -> Image(
					bitmap = a.bitmap,
					contentDescription = item.label,
					contentScale = ContentScale.Crop,
					modifier = Modifier.fillMaxSize().clip(LauncherShapes.Card),
				)
				is Art.Fallback -> FallbackArt(item, a.monochrome)
				Art.Loading -> Tile(Modifier.fillMaxSize()) {}
			}
			if (inDock) InDockBadge(Modifier.align(Alignment.TopEnd).padding(6.dp))
			menu()
		}
		BasicText(
			text = item.label,
			modifier = Modifier.padding(top = 8.dp, start = 2.dp),
			style = LauncherType.CardTitle.copy(fontWeight = FontWeight.Medium),
			color = { lerp(LauncherColors.TextSecondary, LauncherColors.TextPrimary, progress) },
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

/** Neutral dark tile with a monochrome glyph: our icon database first, then the app's themed icon. */
@Composable
private fun FallbackArt(item: LauncherItem, monochrome: ImageBitmap?) {
	val tint = ColorFilter.tint(LauncherColors.TextPrimary.copy(alpha = 0.85f))
	val entry = IconDatabase[item.key]
	if (item.key == IconDatabase.MOVE_INPUT) { app.thelauncher.dock.BrandOrGlyphTile(item.key); return }
	Tile(Modifier.fillMaxSize()) {
		val center = Modifier.align(Alignment.Center).size(30.dp)
		when {
			entry?.glyph is Glyph.Drawable -> Image(painterResource((entry.glyph as Glyph.Drawable).resId), null, center, contentScale = ContentScale.Fit, colorFilter = tint)
			entry?.glyph is Glyph.Vector -> Image((entry.glyph as Glyph.Vector).image, null, center, contentScale = ContentScale.Fit, colorFilter = tint)
			monochrome != null -> Image(monochrome, null, center, contentScale = ContentScale.Fit, colorFilter = tint)
			item.isInput -> Image(painterResource(R.drawable.ic_hdmi), null, center, contentScale = ContentScale.Fit, colorFilter = tint)
			else -> BasicText(item.label.take(1).uppercase(), Modifier.align(Alignment.Center), style = LauncherType.ScreenTitle, color = { LauncherColors.TextSecondary })
		}
	}
}

@Composable
private fun InDockBadge(modifier: Modifier) {
	BasicText(
		app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.allapps_in_dock),
		modifier
			.background(LauncherColors.Scrim, RoundedCornerShape(3.dp))
			.padding(horizontal = 7.dp, vertical = 2.dp),
		style = LauncherType.Label.copy(fontSize = 8.sp, fontWeight = FontWeight.Medium),
		color = { LauncherColors.TextPrimary },
	)
}
