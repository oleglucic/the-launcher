package app.thelauncher.dock

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.runtime.Immutable
import app.thelauncher.icons.IconDatabase
import app.thelauncher.icons.IconEntry
import app.thelauncher.tvinput.PlayStationInput

@Immutable
data class DockApp(
	/** Package name, or [IconDatabase.PLAYSTATION_INPUT]. */
	val key: String,
	val label: String,
	val icon: IconEntry?,
	val launchIntent: Intent,
	val showsStatusDot: Boolean = false,
)

/**
 * The default dock: Nuvio, Spotify, YouTube (= TizenTube), Live TV (= Move), PlayStation,
 * Settings. Apps that aren't installed are left out. Customising (add/remove/reorder) comes
 * with the All apps screen.
 */
object DockApps {
	fun defaults(context: Context, playStation: PlayStationInput): List<DockApp> {
		val pm = context.packageManager
		fun app(pkg: String, label: String): DockApp? {
			val intent = pm.launchIntentFor(pkg) ?: return null
			return DockApp(pkg, label, IconDatabase[pkg], intent)
		}

		return listOfNotNull(
			app(IconDatabase.NUVIO, "Nuvio"),
			app(IconDatabase.SPOTIFY, "Spotify"),
			app(IconDatabase.TIZENTUBE, "YouTube") ?: app(IconDatabase.STOCK_YOUTUBE, "YouTube"),
			app(IconDatabase.MOVE, "Live TV"),
			playStation.find()?.let { input ->
				DockApp(
					key = IconDatabase.PLAYSTATION_INPUT,
					label = "PlayStation",
					icon = IconDatabase[IconDatabase.PLAYSTATION_INPUT],
					launchIntent = playStation.switchIntent(input),
					showsStatusDot = true,
				)
			},
			DockApp(
				key = IconDatabase.SETTINGS,
				label = "Settings",
				icon = IconDatabase[IconDatabase.SETTINGS],
				launchIntent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
			),
		)
	}

	private fun PackageManager.launchIntentFor(pkg: String): Intent? =
		(getLeanbackLaunchIntentForPackage(pkg) ?: getLaunchIntentForPackage(pkg))
			?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
