package app.thelauncher.safety

import app.thelauncher.diag.Diagnostics
import app.thelauncher.diag.Reports
import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import android.util.Log
import kotlin.system.exitProcess

/**
 * Crash safety net. The stock launcher is gone, so if Home crashes in a loop the TV has no Home.
 * Every crash is recorded; [LIMIT] crashes within [WINDOW_MS] switch Home to safe mode
 * ([SafeHome]: a plain list of apps, no network, no Compose). Safe mode lasts until the user picks
 * "Try normal Home again" or a new version is installed (the self-updater keeps running).
 */
object CrashGuard {
	private const val PREFS = "crash_guard"
	private const val LIMIT = 2
	private const val WINDOW_MS = 5 * 60 * 1000L

	fun install(context: Context) {
		val app = context.applicationContext
		val previous = Thread.getDefaultUncaughtExceptionHandler()
		if (previous is Recorder) return
		Thread.setDefaultUncaughtExceptionHandler(Recorder(app, previous))
	}

	/** True while Home should show the safe list instead of the normal Home. */
	fun inSafeMode(context: Context): Boolean {
		val p = prefs(context)
		if (!p.getBoolean(KEY_SAFE, false)) return false
		// A new version (e.g. the fix arriving through the self-updater) gets a fresh start.
		if (p.getLong(KEY_INSTALLED, -1) != installedAt(context)) {
			reset(context)
			return false
		}
		return true
	}

	/** First lines of the last crash, for the safe-mode screen. */
	fun lastError(context: Context): String? = prefs(context).getString(KEY_LAST, null)

	fun reset(context: Context) {
		prefs(context).edit().clear().commit()
	}

	private class Recorder(
		private val app: Context,
		private val previous: Thread.UncaughtExceptionHandler?,
	) : Thread.UncaughtExceptionHandler {
		override fun uncaughtException(thread: Thread, error: Throwable) {
			runCatching { record(app, error) }
			Diagnostics.crash(error.javaClass.simpleName)
			Reports.storeCrash(this.app, error)
			if (previous != null) previous.uncaughtException(thread, error)
			else {
				Process.killProcess(Process.myPid())
				exitProcess(10)
			}
		}
	}

	private fun record(context: Context, error: Throwable) {
		val p = prefs(context)
		val now = System.currentTimeMillis()
		val installed = installedAt(context)
		val earlier = if (p.getLong(KEY_INSTALLED, -1) == installed) times(p) else emptyList()
		val recent = (earlier.filter { now - it < WINDOW_MS } + now).takeLast(10)
		val safe = p.getBoolean(KEY_SAFE, false) || recent.size >= LIMIT
		Log.e("CrashGuard", "Crash ${recent.size} in ${WINDOW_MS / 60000} min, safe mode: $safe", error)
		// commit(), not apply(): the process dies right after this.
		p.edit()
			.putString(KEY_TIMES, recent.joinToString(","))
			.putString(KEY_LAST, Log.getStackTraceString(error).lineSequence().take(4).joinToString("\n").take(600))
			.putLong(KEY_INSTALLED, installed)
			.putBoolean(KEY_SAFE, safe)
			.commit()
	}

	private fun times(p: SharedPreferences) =
		p.getString(KEY_TIMES, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

	private fun installedAt(context: Context): Long = runCatching {
		context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
	}.getOrDefault(0L)

	private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

	private const val KEY_TIMES = "times"
	private const val KEY_LAST = "last"
	private const val KEY_INSTALLED = "installed"
	private const val KEY_SAFE = "safe"
}
