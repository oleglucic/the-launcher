package app.thelauncher.dock

import android.content.Context
import androidx.core.content.edit

/**
 * Dock contents and order: an ordered list of item keys in SharedPreferences (a few bytes;
 * no DataStore dependency needed). Survives app updates. Null until first saved.
 */
class DockStore(context: Context) {
	private val prefs = context.getSharedPreferences("dock", Context.MODE_PRIVATE)

	/** Docks that had the old Launcher settings tile get the Settings (Quick settings) tile. */
	fun load(): List<String>? = prefs.getString(KEY, null)?.split(SEPARATOR)?.filter { it.isNotBlank() }
		?.map { if (it == app.thelauncher.apps.AppCatalog.SETTINGS_KEY) app.thelauncher.apps.AppCatalog.QUICK_KEY else it }?.distinct()

	fun save(keys: List<String>) = prefs.edit { putString(KEY, keys.joinToString(SEPARATOR)) }

	companion object {
		const val MAX_APPS = 8
		private const val KEY = "keys"
		private const val SEPARATOR = "\n"
	}
}
