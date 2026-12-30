package app.thelauncher.dock

import android.content.Intent
import androidx.compose.runtime.Immutable
import app.thelauncher.apps.LauncherItem
import app.thelauncher.icons.IconDatabase
import app.thelauncher.icons.IconEntry

@Immutable
data class DockApp(
	val key: String,
	val label: String,
	val icon: IconEntry?,
	val launchIntent: Intent,
	val showsStatusDot: Boolean = false,
)

fun LauncherItem.toDockApp(): DockApp {
	val icon = IconDatabase[key]
	return DockApp(
		key = key,
		label = icon?.dockLabel ?: label,
		icon = icon,
		launchIntent = launchIntent,
		showsStatusDot = key == IconDatabase.PLAYSTATION_INPUT,
	)
}

object DockDefaults {
	/** First-run dock: Nuvio, Spotify, YouTube (TizenTube), Live TV (Move), PlayStation, Settings. */
	fun keys(installed: Set<String>): List<String> = listOfNotNull(
		IconDatabase.NUVIO,
		IconDatabase.SPOTIFY,
		if (IconDatabase.TIZENTUBE in installed) IconDatabase.TIZENTUBE else IconDatabase.STOCK_YOUTUBE,
		IconDatabase.MOVE,
		IconDatabase.PLAYSTATION_INPUT,
		// Ours, with Android's settings inside.
		app.thelauncher.apps.AppCatalog.QUICK_KEY,
	).filter { it in installed }
}
