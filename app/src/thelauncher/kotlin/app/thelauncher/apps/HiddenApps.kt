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

	fun canHide(key: String) = key != AppCatalog.SETTINGS_KEY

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
