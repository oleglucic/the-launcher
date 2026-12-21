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
	/** Where to take the banner from, when not the item's own launch activity. */
	val bannerIntent: Intent? = null,
)

/**
 * Reads installed TV apps and HDMI inputs. Cheap (a few PackageManager/TvInputManager calls),
 * so it simply runs again on resume and when LauncherApps reports a package change.
 */
object AppCatalog {
	fun load(context: Context, playStation: PlayStationInput): List<LauncherItem> {
		val camouflage = app.thelauncher.config.LauncherConfig(context).tizenTubeAsYouTube
		if (IconDatabase.tizenTubeAsYouTube != camouflage) {
			IconDatabase.tizenTubeAsYouTube = camouflage
			Banners.forget(IconDatabase.TIZENTUBE)
		}
		val apps = apps(context).let { if (camouflage) foldYouTubeShortcut(it) else it }
		val tvSettings = tvSettings(context, apps)
		return (apps + listOfNotNull(tvSettings)).sortedBy { it.label.lowercase() } + inputs(context, playStation) + quick(context) + settings(context)
	}

	/**
	 * The TV's own Settings, when it has no app-list entry (e.g. the family Tesla TV: Google's Home
	 * reached it through its gear icon, so with that Home disabled it had vanished). Null when the
	 * Settings app already shows up as a normal app.
	 */
	private fun tvSettings(context: Context, apps: List<LauncherItem>): LauncherItem? {
		val intent = Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		val pkg = runCatching { intent.resolveActivity(context.packageManager)?.packageName }.getOrNull() ?: return null
		if (apps.any { it.packageName == pkg }) return null
		return LauncherItem(
			key = pkg,
			label = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.apps_tv_settings),
			launchIntent = intent,
			packageName = pkg,
			isSystemApp = true,
		)
	}

	const val SETTINGS_KEY = "launcher:settings"
	const val QUICK_KEY = "launcher:quick"

	/** "Quick settings" (Wi-Fi, inputs, picture…) as a tile in All apps. */
	private fun quick(context: Context) = LauncherItem(
		key = QUICK_KEY,
		label = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.quick_title),
		launchIntent = Intent(context, app.thelauncher.settings.QuickPanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
		isSystemApp = true,
	)

	/** "Launcher settings" as a tile in All apps (can be added to the dock too). */
	private fun settings(context: Context) = LauncherItem(
		key = SETTINGS_KEY,
		label = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.apps_launcher_settings),
		launchIntent = Intent(context, app.thelauncher.settings.SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
		isSystemApp = true,
	)

	/** Shortcut-maker apps ("ATV Launcher" shortcuts) installed only to open another app. */
	private const val SHORTCUT_MAKER_PREFIX = "de.eye_interactive.atvl."

	/**
	 * TizenTube camouflaged as YouTube (setting, on by default; the banner comes from [Banners]).
	 * Oleg's YouTube is TizenTube. A "YouTube" shortcut app exists only so the stock launcher
	 * shows a YouTube tile that opens TizenTube; here it's folded into one "YouTube" tile that
	 * opens TizenTube directly and borrows the shortcut's YouTube banner.
	 */
	private fun foldYouTubeShortcut(apps: List<LauncherItem>): List<LauncherItem> {
		val tizenTube = apps.firstOrNull { it.key == IconDatabase.TIZENTUBE } ?: return apps
		val shortcut = apps.firstOrNull { it.key.startsWith(SHORTCUT_MAKER_PREFIX) && it.label.equals("YouTube", ignoreCase = true) }
		val merged = tizenTube.copy(label = "YouTube", bannerIntent = shortcut?.launchIntent)
		return apps.mapNotNull { item ->
			when (item) {
				shortcut -> null
				tizenTube -> merged
				else -> item
			}
		}
	}

	private fun apps(context: Context): List<LauncherItem> {
		val pm = context.packageManager
		return listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
			.flatMap { category ->
				Intent(Intent.ACTION_MAIN).addCategory(category).let { intent ->
					if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
					else @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
				}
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
					label = app.thelauncher.designsystem.L10n.toLatin(info.activityInfo.loadLabel(pm).toString()),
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
		// An input set as "move_input" (adb / settings) shows as the Move set-top box.
		val moveInput = app.thelauncher.config.LauncherConfig(context).moveInput
		fun label(info: TvInputInfo) = runCatching {
			app.thelauncher.designsystem.L10n.toLatin((info.loadCustomLabel(context) ?: info.loadLabel(context)).toString())
		}.getOrDefault("HDMI")

		return hdmi
			.filter { it.id !in parentsWithDevice }
			.map { info ->
				val parent = info.parentId?.let { id -> hdmi.firstOrNull { it.id == id } }
				LauncherItem(
					key = when {
						info.id == playStationId -> IconDatabase.PLAYSTATION_INPUT
						moveInput != null && info.id == moveInput -> IconDatabase.MOVE_INPUT
						else -> "input:${info.id}"
					},
					label = if (moveInput != null && info.id == moveInput) "MOVE" else parent?.let { "${label(info)} (${label(it)})" } ?: label(info),
					launchIntent = playStation.switchIntent(info),
					isInput = true,
				)
			}
			.sortedBy { it.label }
	}
}
