package app.thelauncher.apps

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import androidx.compose.runtime.Immutable
import androidx.core.content.getSystemService
import app.thelauncher.icons.IconDatabase
import app.thelauncher.tvinput.PlayStationInput

/** Anything the launcher can open: an app, or an HDMI input. */
@Immutable
data class LauncherItem(
	/** Package name, "input:<tv input id>", or [IconDatabase.PLAYSTATION_INPUT]. */
	val key: String,
	val label: String,
	val launchIntent: Intent,
	val packageName: String? = null,
	val isSystemApp: Boolean = false,
	val isInput: Boolean = false,
)

/**
 * Reads installed TV apps and HDMI inputs. Cheap (a few PackageManager/TvInputManager calls),
 * so it simply runs again on resume and when LauncherApps reports a package change.
 */
object AppCatalog {
	fun load(context: Context, playStation: PlayStationInput): List<LauncherItem> =
		apps(context).sortedBy { it.label.lowercase() } + inputs(context, playStation)

	private fun apps(context: Context): List<LauncherItem> {
		val pm = context.packageManager
		return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
			.flatMap { category ->
				pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), PackageManager.ResolveInfoFlags.of(0L))
			}
			.distinctBy { it.activityInfo.packageName }
			.filter { it.activityInfo.packageName != context.packageName }
			// This ROM still returns user-disabled apps (e.g. stock YouTube); hide them.
			.filter { it.activityInfo.applicationInfo.enabled && pm.isEnabled(it.activityInfo.packageName) }
			.mapNotNull { info ->
				val pkg = info.activityInfo.packageName
				val intent = (pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg))
					?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return@mapNotNull null
				LauncherItem(
					key = pkg,
					label = info.activityInfo.loadLabel(pm).toString(),
					launchIntent = intent,
					packageName = pkg,
					isSystemApp = info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
				)
			}
	}

	private fun PackageManager.isEnabled(pkg: String): Boolean = runCatching {
		getApplicationEnabledSetting(pkg) !in setOf(
			PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
			PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
			PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,
		)
	}.getOrDefault(true)

	/**
	 * HDMI inputs. A console announced over HDMI-CEC gets its own input whose parent is the
	 * port; then only the console tile is shown, labelled "PlayStation 4 (HDMI 1)".
	 */
	private fun inputs(context: Context, playStation: PlayStationInput): List<LauncherItem> {
		val manager = context.getSystemService<TvInputManager>() ?: return emptyList()
		val hdmi = manager.tvInputList.filter { it.isPassthroughInput && it.type == TvInputInfo.TYPE_HDMI }
		val parentsWithDevice = hdmi.mapNotNull { it.parentId }.toSet()
		val playStationId = playStation.find()?.id
		fun label(info: TvInputInfo) = runCatching {
			(info.loadCustomLabel(context) ?: info.loadLabel(context)).toString()
		}.getOrDefault("HDMI")

		return hdmi
			.filter { it.id !in parentsWithDevice }
			.map { info ->
				val parent = info.parentId?.let { id -> hdmi.firstOrNull { it.id == id } }
				LauncherItem(
					key = if (info.id == playStationId) IconDatabase.PLAYSTATION_INPUT else "input:${info.id}",
					label = parent?.let { "${label(info)} (${label(it)})" } ?: label(info),
					launchIntent = playStation.switchIntent(info),
					isInput = true,
				)
			}
			.sortedBy { it.label }
	}
}
