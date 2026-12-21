package app.thelauncher.apps

import android.content.Context
import androidx.core.content.edit

/**
 * Apps hidden from All apps and the dock (All apps → hold OK → Hide; Launcher settings →
 * Hidden apps brings them back). A few keys in SharedPreferences. Launcher settings itself can't
 * be hidden, so there's always a way back. A hidden app's dock place is kept and returns with it.
 */
object HiddenApps {
	private const val PREFS = "hidden_apps"
	private const val KEY = "keys"

	fun keys(context: Context): Set<String> =
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty()

	fun canHide(key: String) = key != AppCatalog.SETTINGS_KEY && key != AppCatalog.QUICK_KEY

	/**
	 * Sensible defaults: system tools nobody opens from a launcher (updaters, factory and test
	 * menus, screen-mirroring sinks, vendor media players) start hidden. Each app is considered
	 * once, so one the user shows again stays shown.
	 */
	fun applyDefaults(context: Context, items: List<LauncherItem>) {
		applyLaterRules(context, items)
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val seen = prefs.getStringSet("defaults_seen", emptySet()).orEmpty()
		val fresh = items.filter { it.isSystemApp && !it.isInput && it.key !in seen }
		if (fresh.isEmpty()) return
		val hide = fresh.filter { SYSTEM_TOOLS.containsMatchIn(it.label) || SYSTEM_PACKAGES.containsMatchIn(it.key) }.map { it.key }
		prefs.edit {
			putStringSet("defaults_seen", seen + fresh.map { it.key })
			if (hide.isNotEmpty()) putStringSet(KEY, keys(context) + hide)
			if (hide.isNotEmpty()) app.thelauncher.diag.Diagnostics.count("apps_hidden_by_default", hide.size.toLong())
		}
	}

	private val SYSTEM_TOOLS = Regex("""system ?update|software ?update|factory|\btest\b|diagnos|wi-?fi display|miracast|screen ?mirror|multimedia ?player|mediacenter|dtv ?test|aging""", RegexOption.IGNORE_CASE)
	private val SYSTEM_PACKAGES = Regex("""systemupdate|\.factory|\.ota\b|otaupdate|wfdsink|wifidisplay|miracast""", RegexOption.IGNORE_CASE)

	/**
	 * Rules added later, checked once against every app (also ones already seen): firmware
	 * tools named like "Airoha_BT_Data_OTA" (Bluetooth chip updater, family TV).
	 */
	private val LATER_TOOLS = Regex("""(^|[_ ])ota($|[_ ])|_ota_|firmware|bt_data""", RegexOption.IGNORE_CASE)

	private fun applyLaterRules(context: Context, items: List<LauncherItem>) {
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		if (!prefs.getBoolean("defaults_v3", false)) {
			// The stock Clock app: no use on a TV (it shows the time itself). Hidden once, can be shown again.
			val clock = items.filter { it.isSystemApp && it.key == "com.android.deskclock" }.map { it.key }
			prefs.edit {
				putBoolean("defaults_v3", true)
				if (clock.isNotEmpty()) putStringSet(KEY, keys(context) + clock)
			}
			if (clock.isNotEmpty()) app.thelauncher.diag.Diagnostics.count("apps_hidden_by_default", clock.size.toLong())
		}
		if (prefs.getBoolean("defaults_v2", false)) return
		val hide = items.filter { it.isSystemApp && !it.isInput && (LATER_TOOLS.containsMatchIn(it.label) || LATER_TOOLS.containsMatchIn(it.key)) }.map { it.key }
		prefs.edit {
			putBoolean("defaults_v2", true)
			if (hide.isNotEmpty()) putStringSet(KEY, keys(context) + hide)
		}
		if (hide.isNotEmpty()) app.thelauncher.diag.Diagnostics.count("apps_hidden_by_default", hide.size.toLong())
	}

	fun hide(context: Context, key: String) {
		if (!canHide(key)) return
		edit(context) { it + key }
	}

	fun show(context: Context, key: String) = edit(context) { it - key }

	private fun edit(context: Context, change: (Set<String>) -> Set<String>) {
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		prefs.edit { putStringSet(KEY, change(keys(context)).toSet()) }
	}

	/** Name to show in Launcher settings for a hidden key (app label, else the key). */
	fun label(context: Context, key: String): String = runCatching {
		val pm = context.packageManager
		app.thelauncher.designsystem.L10n.toLatin(pm.getApplicationLabel(pm.getApplicationInfo(key, 0)).toString())
	}.getOrDefault(key.substringAfterLast('/').substringAfterLast(':'))
}
