package app.thelauncher.diag

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.core.content.edit

/**
 * Why the app stopped the last times, from Android itself: also what no crash handler sees (killed for
 * memory, frozen, a crash in a decoder's own code). Counted by reason, and whether it was on the screen.
 */
internal object Exits {
	fun count(context: Context) {
		runCatching {
			val prefs = context.getSharedPreferences("reports", Context.MODE_PRIVATE)
			val seen = prefs.getLong(KEY, System.currentTimeMillis() - 86_400_000L)
			val fresh = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 16).filter { it.timestamp > seen }
			if (fresh.isEmpty()) return
			prefs.edit { putLong(KEY, fresh.maxOf { it.timestamp }) }
			for (e in fresh) {
				val seenByUser = e.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
				Diagnostics.count("exit:" + name(e.reason) + if (seenByUser) ":on_screen" else ":behind")
				if (e.reason == ApplicationExitInfo.REASON_LOW_MEMORY && e.pss > 0) Diagnostics.gauge("exit_memory_pss_kb", e.pss)
				if (e.reason == ApplicationExitInfo.REASON_ANR) {
					val trace = runCatching { e.traceInputStream?.bufferedReader()?.use { r -> r.lineSequence().take(4_000).joinToString("\n") } }.getOrNull()
					trace?.let(::stuckAt)?.let { Diagnostics.count("frozen_at:$it") }
				}
			}
		}
	}

	private fun name(reason: Int) = when (reason) {
		ApplicationExitInfo.REASON_ANR -> "frozen"
		ApplicationExitInfo.REASON_CRASH -> "crash"
		ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash_native"
		ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
		ApplicationExitInfo.REASON_SIGNALED -> "signal"
		ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "too_much"
		ApplicationExitInfo.REASON_USER_REQUESTED -> "user_or_update"
		ApplicationExitInfo.REASON_USER_STOPPED -> "user_stopped"
		ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency"
		ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission"
		ApplicationExitInfo.REASON_EXIT_SELF -> "self"
		else -> "other_$reason"
	}

	/** Where the main thread hung: our own code if any is in there, else what it was waiting in. */
	internal fun stuckAt(trace: String): String? {
		val calls = trace.lineSequence().dropWhile { !it.startsWith("\"main\"") }.drop(1).takeWhile { it.isNotBlank() }
			.map { it.trim() }.filter { it.startsWith("at ") }.map { it.removePrefix("at ") }.toList()
		val call = calls.firstOrNull { it.startsWith(Diagnostics.OURS) } ?: calls.firstOrNull() ?: return null
		val line = call.substringAfterLast(':', "").removeSuffix(")").toIntOrNull()
		return call.substringBefore('(').removePrefix(Diagnostics.OURS) + (line?.let { ":$it" } ?: "")
	}

	private const val KEY = "exits_seen"
}
