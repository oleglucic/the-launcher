package app.thelauncher.settings

import android.content.Intent
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.tvprovider.media.tv.TvContractCompat
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.GlassPanel
import app.thelauncher.designsystem.component.PillButton
import nl.ndat.tvlauncher.R
import timber.log.Timber

/**
 * Quick settings: our own frosted sidebar for the remote's Settings button (Google TV's belongs
 * to Google's Home, which is off with ours as Home) and the All apps tile. Shortcuts only, each
 * one opens the TV's own screen: Wi-Fi, Bluetooth, picture, sound, inputs, screensaver now,
 * all settings, Launcher settings. (A sleep timer needs a system permission apps don't get.)
 */
class QuickPanelActivity : ComponentActivity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		L10n.init(this)
		super.onCreate(savedInstanceState)
		app.thelauncher.diag.Diagnostics.init(applicationContext)
		app.thelauncher.diag.Diagnostics.count("quick_panel")
		val inputs = hdmiInputs()
		setContent {
			LauncherTheme {
				QuickPanel(
					inputs = inputs.map { it.second },
					onInput = { i -> open(Intent(Intent.ACTION_VIEW, TvContractCompat.buildChannelUriForPassthroughInput(inputs[i].first.id))) },
					onAction = { action ->
						when (action) {
							Action.WIFI -> open(Intent(Settings.ACTION_WIFI_SETTINGS))
							Action.BLUETOOTH -> open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
							Action.PICTURE -> open(Intent(Settings.ACTION_DISPLAY_SETTINGS))
							Action.SOUND -> open(Intent(Settings.ACTION_SOUND_SETTINGS))
							Action.SCREENSAVER -> open(Intent().setClassName("com.android.systemui", "com.android.systemui.Somnambulator"))
							Action.ALL_SETTINGS -> open(Intent(Settings.ACTION_SETTINGS))
							Action.LAUNCHER_SETTINGS -> open(Intent(this, SettingsActivity::class.java))
						}
					},
					onClose = { finish() },
				)
			}
		}
	}

	private fun open(intent: Intent) {
		runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
			.recoverCatching { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
			.onFailure { Timber.w(it, "Quick settings couldn't open %s", intent) }
		finish()
	}

	private fun hdmiInputs(): List<Pair<TvInputInfo, String>> = runCatching {
		getSystemService<TvInputManager>()?.tvInputList.orEmpty()
			.filter { it.isPassthroughInput && it.type == TvInputInfo.TYPE_HDMI && !it.isHidden(this) }
			.map { it to ((it.loadCustomLabel(this) ?: it.loadLabel(this)).toString()) }
	}.getOrDefault(emptyList())

	enum class Action { WIFI, BLUETOOTH, PICTURE, SOUND, SCREENSAVER, ALL_SETTINGS, LAUNCHER_SETTINGS }
}

@Composable
private fun QuickPanel(inputs: List<String>, onInput: (Int) -> Unit, onAction: (QuickPanelActivity.Action) -> Unit, onClose: () -> Unit) {
	val first = remember { FocusRequester() }
	LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
	androidx.activity.compose.BackHandler(onBack = onClose)
	Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))) {
		GlassPanel(
			Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(340.dp).padding(20.dp),
			strong = true,
		) {
			Column(
				Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),
				verticalArrangement = Arrangement.spacedBy(10.dp),
			) {
				BasicText(L10n.tr(R.string.quick_title), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
				Spacer(Modifier.height(4.dp))
				val rows = listOf(
					QuickPanelActivity.Action.WIFI to R.string.quick_wifi,
					QuickPanelActivity.Action.BLUETOOTH to R.string.quick_bluetooth,
					QuickPanelActivity.Action.PICTURE to R.string.quick_picture,
					QuickPanelActivity.Action.SOUND to R.string.quick_sound,
				)
				rows.forEachIndexed { i, (action, label) ->
					PillButton(
						text = L10n.tr(label),
						onClick = { onAction(action) },
						onImagery = false,
						modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier),
					)
				}
				if (inputs.isNotEmpty()) {
					Spacer(Modifier.height(4.dp))
					BasicText(L10n.tr(R.string.quick_inputs), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
					inputs.forEachIndexed { i, name ->
						PillButton(text = name, onClick = { onInput(i) }, onImagery = false, modifier = Modifier.fillMaxWidth())
					}
				}
				Spacer(Modifier.height(4.dp))
				PillButton(text = L10n.tr(R.string.quick_screensaver), onClick = { onAction(QuickPanelActivity.Action.SCREENSAVER) }, onImagery = false, modifier = Modifier.fillMaxWidth())
				PillButton(text = L10n.tr(R.string.quick_all_settings), onClick = { onAction(QuickPanelActivity.Action.ALL_SETTINGS) }, onImagery = false, modifier = Modifier.fillMaxWidth())
				PillButton(text = L10n.tr(R.string.quick_launcher_settings), onClick = { onAction(QuickPanelActivity.Action.LAUNCHER_SETTINGS) }, onImagery = false, modifier = Modifier.fillMaxWidth())
			}
		}
	}
}
