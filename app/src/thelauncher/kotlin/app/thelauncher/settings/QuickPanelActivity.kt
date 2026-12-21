package app.thelauncher.settings

import android.content.ComponentName
import android.content.Intent
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.tvprovider.media.tv.TvContractCompat
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.diag.Diagnostics
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R
import timber.log.Timber

/**
 * Quick settings, laid out like Google TV's quick settings and Apple TV's Control Center: a grid
 * of tiles (icon, name, state: which Wi-Fi, which Bluetooth device), the HDMI inputs as tiles,
 * then TV settings and Launcher settings. Same side panel and motion as Launcher settings.
 * Opened by the remote's Settings button and the "Settings" tile in All apps. Each tile opens the
 * TV's own screen. (Sleep timer and screen off need system permissions apps don't get.)
 *
 * Diagnostics: quick_open:<from>, quick:<tile> per use, quick_fail:<tile> when the TV has no such
 * screen (the next fallback opens instead), quick_inputs, quick_names (names allowed), frames as "quick".
 */
class QuickPanelActivity : ComponentActivity() {
	private val windowBlur = mutableStateOf(false)
	private val frost = mutableStateOf<ImageBitmap?>(null)
	private val audioDevice = mutableStateOf<String?>(null)
	private var jankStats: androidx.metrics.performance.JankStats? = null

	override fun onCreate(savedInstanceState: Bundle?) {
		L10n.init(this)
		super.onCreate(savedInstanceState)
		noWindowAnimation(open = true)
		Diagnostics.init(applicationContext)
		Diagnostics.count("quick_open:" + (intent.getStringExtra(EXTRA_FROM) ?: "tile"))
		jankStats = runCatching { androidx.metrics.performance.JankStats.createAndTrack(window) { Diagnostics.frame(it.isJank) } }.getOrNull()
		panelWindow(windowBlur, frost)
		val inputs = hdmiInputs()
		Diagnostics.gauge("quick_inputs", inputs.size.toLong())
		if (QuickStatus.namesAllowed(this)) Diagnostics.count("quick_names")
		val (net, ssid) = QuickStatus.network(this)
		val bt = QuickStatus.bluetooth(this) { name -> runOnUiThread { audioDevice.value = name } }
		setContent {
			LauncherTheme {
				val on = L10n.tr(R.string.settings_on)
				val tiles = buildList {
					add(Tile("wifi", if (net == QuickStatus.Net.NONE) LauncherIcons.WifiOff else if (net == QuickStatus.Net.ETHERNET) LauncherIcons.Ethernet else LauncherIcons.Wifi,
						L10n.tr(if (net == QuickStatus.Net.ETHERNET) R.string.quick_ethernet else R.string.quick_wifi),
						when (net) {
							QuickStatus.Net.NONE -> L10n.tr(R.string.quick_not_connected)
							QuickStatus.Net.ETHERNET -> L10n.tr(R.string.quick_connected)
							else -> ssid ?: L10n.tr(R.string.quick_connected)
						}) { open("wifi", listOf(Intent(Settings.ACTION_WIFI_SETTINGS))) })
					if (bt != null) add(Tile("bluetooth", LauncherIcons.Bluetooth, L10n.tr(R.string.quick_bluetooth),
						if (!bt.on) L10n.tr(R.string.settings_off) else audioDevice.value ?: bt.device ?: on) {
						open("bluetooth", listOf(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)))
					})
					add(Tile("picture", LauncherIcons.Picture, L10n.tr(R.string.quick_picture), null) { open("picture", DISPLAY_SOUND) })
					add(Tile("sound", LauncherIcons.Sound, L10n.tr(R.string.quick_sound), null) { open("sound", listOf(Intent(Settings.ACTION_SOUND_SETTINGS)) + DISPLAY_SOUND) })
					add(Tile("screensaver", LauncherIcons.Moon, L10n.tr(R.string.quick_screensaver), null) {
						open("screensaver", listOf(Intent().setClassName("com.android.systemui", "com.android.systemui.Somnambulator")))
					})
					add(Tile("accessibility", LauncherIcons.Accessibility, L10n.tr(R.string.quick_accessibility), null) {
						open("accessibility", listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
					})
				}
				QuickPanel(
					tiles = tiles,
					inputs = inputs.map { (info, name) ->
						Tile("input", LauncherIcons.Input, name, null) {
							open("input", listOf(Intent(Intent.ACTION_VIEW, TvContractCompat.buildChannelUriForPassthroughInput(info.id))))
						}
					},
					rows = listOf(
						Tile("all_settings", LauncherIcons.Settings, L10n.tr(R.string.apps_tv_settings), null) { open("all_settings", emptyList()) },
						Tile("launcher_settings", LauncherIcons.Home, L10n.tr(R.string.apps_launcher_settings), null) {
							open("launcher_settings", listOf(Intent(this@QuickPanelActivity, SettingsActivity::class.java)))
						},
					),
					windowBlur = windowBlur.value,
					frost = frost.value,
					onClose = { finish(); noWindowAnimation(open = false) },
				)
			}
		}
	}

	override fun onResume() {
		super.onResume()
		Diagnostics.panel = "quick"
		jankStats?.isTrackingEnabled = true
	}

	override fun onPause() {
		jankStats?.isTrackingEnabled = false
		Diagnostics.panel = null
		super.onPause()
	}

	/** Tries each screen in turn (TVs differ), then TV Settings. */
	private fun open(id: String, candidates: List<Intent>) {
		Diagnostics.count("quick:$id")
		val opened = candidates.withIndex().any { (i, intent) ->
			runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
				.onFailure { if (i == 0) Diagnostics.count("quick_fail:$id") }
				.isSuccess
		}
		if (!opened) {
			runCatching { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
				.onFailure { Timber.w(it, "Quick settings couldn't open %s", id) }
		}
		finish()
		noWindowAnimation(open = false)
	}

	/**
	 * One entry per HDMI port: a port with an HDMI-CEC device under it shows the device input
	 * (what Android switches to), named after the port's own name if the TV has one (family TV:
	 * "Кабловска", not the box's CEC name "UCA-BI60R"); the Move box's port says MOVE.
	 */
	private fun hdmiInputs(): List<Pair<TvInputInfo, String>> = runCatching {
		val hdmi = getSystemService<TvInputManager>()?.tvInputList.orEmpty()
			.filter { it.isPassthroughInput && it.type == TvInputInfo.TYPE_HDMI && !it.isHidden(this) }
		val parentsWithDevice = hdmi.mapNotNull { it.parentId }.toSet()
		val move = app.thelauncher.config.LauncherConfig(this).moveInput
		fun custom(info: TvInputInfo) = info.loadCustomLabel(this)?.toString()?.takeIf { it.isNotBlank() }
		hdmi.filter { it.id !in parentsWithDevice }.map { info ->
			val parent = info.parentId?.let { id -> hdmi.firstOrNull { it.id == id } }
			val name = when {
				move != null && (info.id == move || info.parentId == move) -> "MOVE"
				else -> parent?.let(::custom) ?: custom(info) ?: info.loadLabel(this).toString()
			}
			info to app.thelauncher.designsystem.L10n.toLatin(name)
		}
	}.onFailure { Timber.w(it, "Quick settings: couldn't list inputs") }.getOrDefault(emptyList())

	class Tile(val id: String, val icon: ImageVector, val title: String, val status: String?, val onClick: () -> Unit)

	companion object {
		/** Who opened it: "button" (remote's Settings key) or "tile" (All apps / dock). */
		const val EXTRA_FROM = "from"

		/** Picture: Android's display screen, else Android TV's "Display & sound" (family TV has only that). */
		private val DISPLAY_SOUND = listOf(
			Intent(Settings.ACTION_DISPLAY_SETTINGS),
			Intent().setComponent(ComponentName("com.android.tv.settings", "com.android.tv.settings.device.displaysound.DisplaySoundActivity")),
		)
	}
}

@Composable
private fun QuickPanel(
	tiles: List<QuickPanelActivity.Tile>,
	inputs: List<QuickPanelActivity.Tile>,
	rows: List<QuickPanelActivity.Tile>,
	windowBlur: Boolean,
	frost: ImageBitmap?,
	onClose: () -> Unit,
) {
	val first = remember { FocusRequester() }
	val scroll = rememberScrollState()
	val glide = rememberGlide(scroll)
	val scope = rememberCoroutineScope()
	// Slides in from the right edge like Launcher settings; Back slides it out first.
	val shown = remember { androidx.compose.animation.core.Animatable(0f) }
	var closing by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) {
		runCatching { first.requestFocus() }
		shown.animateTo(1f, androidx.compose.animation.core.tween(SIDE_PANEL_IN_MS, easing = LauncherMotion.EaseOut))
	}
	androidx.activity.compose.BackHandler(enabled = !closing) {
		closing = true
		scope.launch {
			shown.animateTo(0f, androidx.compose.animation.core.tween(SIDE_PANEL_OUT_MS, easing = LauncherMotion.EaseInOut))
			onClose()
		}
	}
	SidePanel(shown, scroll, glide, windowBlur, frost, width = 480.dp) {
		BasicText(L10n.tr(R.string.quick_title), style = LauncherType.ScreenTitle, color = { LauncherColors.TextPrimary })
		Spacer(Modifier.height(LauncherSpacing.Large))
		TileGrid(tiles, first)
		if (inputs.isNotEmpty()) {
			Header(L10n.tr(R.string.quick_inputs))
			Spacer(Modifier.height(LauncherSpacing.Small))
			TileGrid(inputs, null, compact = true)
		}
		Header(L10n.tr(R.string.quick_more))
		Spacer(Modifier.height(LauncherSpacing.Small))
		Column(verticalArrangement = Arrangement.spacedBy(LauncherSpacing.Small)) {
			rows.forEach { QuickTile(it, Modifier.fillMaxWidth(), wide = true) }
		}
	}
}

/** Two tiles per row; [first] gets the initial focus. */
@Composable
private fun TileGrid(tiles: List<QuickPanelActivity.Tile>, first: FocusRequester?, compact: Boolean = false) {
	Column(verticalArrangement = Arrangement.spacedBy(LauncherSpacing.Small)) {
		tiles.chunked(2).forEachIndexed { r, pair ->
			Row(horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Small)) {
				pair.forEachIndexed { c, tile ->
					val m = Modifier.weight(1f).then(if (first != null && r == 0 && c == 0) Modifier.focusRequester(first) else Modifier)
					QuickTile(tile, m, compact = compact)
				}
				if (pair.size == 1) Spacer(Modifier.weight(1f))
			}
		}
	}
}

/**
 * A tile: icon, name and state; focused = white with dark text and a touch larger, eased like the
 * Launcher settings rows. Wide tiles lay out in one line (icon, name).
 */
@Composable
private fun QuickTile(tile: QuickPanelActivity.Tile, modifier: Modifier, compact: Boolean = false, wide: Boolean = false) {
	val interaction = remember { MutableInteractionSource() }
	val focused by interaction.collectIsFocusedAsState()
	val glide = LocalGlide.current
	var coords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
	LaunchedEffect(focused) { if (focused) glide?.reveal(coords) }
	val spec = androidx.compose.animation.core.tween<androidx.compose.ui.graphics.Color>(200, easing = LauncherMotion.EaseOut)
	val bg by androidx.compose.animation.animateColorAsState(if (focused) LauncherColors.White else LauncherColors.Tile, spec, label = "tileBg")
	val fg by androidx.compose.animation.animateColorAsState(if (focused) LauncherColors.OnFocus else LauncherColors.TextPrimary, spec, label = "tileFg")
	val sub by androidx.compose.animation.animateColorAsState(if (focused) LauncherColors.OnFocus.copy(alpha = 0.7f) else LauncherColors.TextSecondary, spec, label = "tileSub")
	val scale by androidx.compose.animation.core.animateFloatAsState(if (focused) 1.03f else 1f, androidx.compose.animation.core.tween(200, easing = LauncherMotion.EaseOut), label = "tileScale")
	val base = modifier
		.onGloballyPositioned { coords = it }
		.graphicsLayer { scaleX = scale; scaleY = scale }
		.background(bg, LauncherShapes.Button)
		.tvClickable(interaction, onClick = tile.onClick)
	if (wide || compact) {
		Row(base.padding(horizontal = 14.dp, vertical = if (compact) 10.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
			Image(tile.icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(fg))
			Spacer(Modifier.width(12.dp))
			BasicText(tile.title, Modifier.weight(1f), style = LauncherType.Body, color = { fg }, maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
	} else {
		Column(base.height(96.dp).padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
			Image(tile.icon, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(fg))
			Column {
				BasicText(tile.title, style = LauncherType.Body, color = { fg }, maxLines = 1, overflow = TextOverflow.Ellipsis)
				tile.status?.let { BasicText(it, style = LauncherType.Label, color = { sub }, maxLines = 1, overflow = TextOverflow.Ellipsis) }
			}
		}
	}
}
