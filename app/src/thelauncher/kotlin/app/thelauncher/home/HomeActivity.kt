package app.thelauncher.home

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.lifecycle.lifecycleScope
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.dock.DockApp
import app.thelauncher.dock.DockApps
import app.thelauncher.icons.IconDatabase
import app.thelauncher.tvinput.PlayStationInput
import app.thelauncher.weather.WeatherRepository
import kotlinx.coroutines.launch

/** The Launcher's Home (replaces upstream's LauncherActivity, see our AndroidManifest). */
class HomeActivity : ComponentActivity() {
	private val weatherRepository by lazy { WeatherRepository(applicationContext) }
	private val playStation by lazy { PlayStationInput(applicationContext) }

	private val dockApps = mutableStateOf<List<DockApp>>(emptyList())
	private val focusRequestKey = mutableIntStateOf(0)

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)

		// Back on Home does nothing (there is nowhere to go back to).
		onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
			override fun handleOnBackPressed() = Unit
		})

		setContent {
			val weather by weatherRepository.weather.collectAsState()
			val playStationOn by remember { playStation.isOn() }.collectAsState(initial = false)
			val heroFocus = remember { FocusRequester() }
			LauncherTheme {
				HomeScreen(
					apps = dockApps.value,
					playStationOn = playStationOn,
					weather = weather,
					heroFocus = heroFocus,
					focusRequestKey = focusRequestKey.intValue,
					onOpenNuvio = { launch(IconDatabase.NUVIO) },
				)
			}
		}
	}

	override fun onResume() {
		super.onResume()
		// Cheap, local: re-read which dock apps are installed. Weather only refetches when stale.
		dockApps.value = DockApps.defaults(this, playStation)
		lifecycleScope.launch { weatherRepository.refreshIfStale() }
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		// Home pressed while already home: back to the hero's main button.
		focusRequestKey.intValue++
	}

	private fun launch(packageName: String) {
		dockApps.value.firstOrNull { it.key == packageName }?.let { runCatching { startActivity(it.launchIntent) } }
	}
}
