package app.thelauncher.settings

import android.content.Intent
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.tvprovider.media.tv.TvContractCompat
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.diag.Diagnostics
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R
import timber.log.Timber

/**
 * Quick settings: the same right-side panel as Launcher settings (shared frame, rows, motion),
 * narrower, for the remote's Settings button (Google TV's own panel belongs to Google's Home,
 * which is off with ours as Home) and the All apps tile. Shortcuts only: each row opens the TV's
 * own screen. (A sleep timer needs a system permission apps don't get.)
 *
 * Diagnostics: quick_open:<from>, quick:<row> per use, quick_fail:<row> when the TV has no such
 * screen (TV Settings opens instead), quick_inputs = HDMI inputs found, frames as "quick".
 */
class QuickPanelActivity : ComponentActivity() {
	private val windowBlur = mutableStateOf(false)
	private val frost = mutableStateOf<ImageBitmap?>(null)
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
		setContent {
			LauncherTheme {
				QuickPanel(
					inputs = inputs.map { it.second },
					windowBlur = windowBlur.value,
					frost = frost.value,
					onInput = { i -> open("input", Intent(Intent.ACTION_VIEW, TvContractCompat.buildChannelUriForPassthroughInput(inputs[i].first.id))) },
					onRow = { row -> open(row.id, row.intent(this@QuickPanelActivity)) },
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

	private fun open(id: String, intent: Intent) {
		Diagnostics.count("quick:$id")
		runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
			.recoverCatching {
				Diagnostics.count("quick_fail:$id")
				Timber.w(it, "Quick settings: no screen for %s, opening TV Settings", id)
				startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
			}
			.onFailure { Timber.w(it, "Quick settings couldn't open %s", id) }
		finish()
		noWindowAnimation(open = false)
	}

	private fun hdmiInputs(): List<Pair<TvInputInfo, String>> = runCatching {
		getSystemService<TvInputManager>()?.tvInputList.orEmpty()
			.filter { it.isPassthroughInput && it.type == TvInputInfo.TYPE_HDMI && !it.isHidden(this) }
			.map { it to ((it.loadCustomLabel(this) ?: it.loadLabel(this)).toString()) }
	}.onFailure { Timber.w(it, "Quick settings: couldn't list inputs") }.getOrDefault(emptyList())

	enum class Row(val id: String, val label: Int) {
		WIFI("wifi", R.string.quick_wifi),
		BLUETOOTH("bluetooth", R.string.quick_bluetooth),
		PICTURE("picture", R.string.quick_picture),
		SOUND("sound", R.string.quick_sound),
		SCREENSAVER("screensaver", R.string.quick_screensaver),
		ALL_SETTINGS("all_settings", R.string.quick_all_settings),
		LAUNCHER_SETTINGS("launcher_settings", R.string.quick_launcher_settings);

		fun intent(activity: ComponentActivity): Intent = when (this) {
			WIFI -> Intent(Settings.ACTION_WIFI_SETTINGS)
			BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
			PICTURE -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
			SOUND -> Intent(Settings.ACTION_SOUND_SETTINGS)
			SCREENSAVER -> Intent().setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
			ALL_SETTINGS -> Intent(Settings.ACTION_SETTINGS)
			LAUNCHER_SETTINGS -> Intent(activity, SettingsActivity::class.java)
		}
	}

	companion object {
		/** Who opened it: "button" (remote's Settings key) or "tile" (All apps / dock). */
		const val EXTRA_FROM = "from"
	}
}

@Composable
private fun QuickPanel(
	inputs: List<String>,
	windowBlur: Boolean,
	frost: ImageBitmap?,
	onInput: (Int) -> Unit,
	onRow: (QuickPanelActivity.Row) -> Unit,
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
	val go = "›"
	SidePanel(shown, scroll, glide, windowBlur, frost, width = 460.dp) {
		BasicText(L10n.tr(R.string.quick_title), style = LauncherType.ScreenTitle, color = { LauncherColors.TextPrimary })
		Spacer(Modifier.height(LauncherSpacing.Large))
		Column(verticalArrangement = Arrangement.spacedBy(LauncherSpacing.Small)) {
			listOf(QuickPanelActivity.Row.WIFI, QuickPanelActivity.Row.BLUETOOTH, QuickPanelActivity.Row.PICTURE, QuickPanelActivity.Row.SOUND)
				.forEachIndexed { i, row ->
					SettingRow(L10n.tr(row.label), go, modifier = if (i == 0) Modifier.focusRequester(first) else Modifier) { onRow(row) }
				}
			if (inputs.isNotEmpty()) {
				Header(L10n.tr(R.string.quick_inputs))
				inputs.forEachIndexed { i, name -> SettingRow(name, go) { onInput(i) } }
			}
			Header(L10n.tr(R.string.quick_more))
			listOf(QuickPanelActivity.Row.SCREENSAVER, QuickPanelActivity.Row.ALL_SETTINGS, QuickPanelActivity.Row.LAUNCHER_SETTINGS)
				.forEach { row -> SettingRow(L10n.tr(row.label), go) { onRow(row) } }
		}
	}
}
