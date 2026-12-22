package app.thelauncher.diag

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import app.thelauncher.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import nl.ndat.tvlauncher.BuildConfig
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.UUID

/**
 * Opt-in anonymous reports (off by default, Launcher settings → Privacy). Sends, to our own
 * Cloudflare Worker (reports-worker/, address in the REPORTS_URL secret; Sentry is blocked by the
 * home ISP's DNS, so it couldn't be used):
 * - crashes: exception type, message and stack trace (our code's frames), on the next start;
 * - once a day, the previous day's summary from [Diagnostics] (start time, memory, smoothness,
 *   crash and network-failure counts, feature counts);
 * - which features are on (on/off, counts, installed streaming apps: [SetupSnapshot]);
 * - where warnings come from (exception type + our file:line, as counts; no message text);
 * - how films played (quality, sound format, stalls, waiting times; never which film);
 * - app version, device model, Android version and a random install id (no account, no IP use).
 * Never sent: keys, tokens, addon URLs, titles, watch history, location, the log text.
 *
 * One small HTTPS POST per report, only when reports are on; no SDK.
 */
object Reports {
	private const val PREFS = "reports"

	val available: Boolean get() = dsn() != null

	fun enabled(context: Context) = prefs(context).getBoolean("enabled", false)

	fun setEnabled(context: Context, on: Boolean) = prefs(context).edit { putBoolean("enabled", on) }

	/** Crash handler: keep the full trace for the next start (written synchronously). */
	fun storeCrash(context: Context, error: Throwable) = runCatching {
		File(context.filesDir, "diagnostics").mkdirs()
		File(context.filesDir, "diagnostics/pending-crash.txt").writeText(
			error.javaClass.name + "\n" + Diagnostics.withoutAddresses(error.message ?: "").replace('\n', ' ').take(500) + "\n" +
				error.stackTrace.take(40).joinToString("\n") { "${it.className}|${it.methodName}|${it.fileName}|${it.lineNumber}" },
		)
	}

	/** Called when Home resumes: sends a pending crash and, once a day, yesterday's summary. */
	suspend fun sendPending(context: Context) = withContext(Dispatchers.IO) {
		if (!enabled(context)) return@withContext
		val target = dsn() ?: return@withContext
		runCatching {
			val crash = File(context.filesDir, "diagnostics/pending-crash.txt")
			if (crash.exists()) {
				send(target, crashEvent(context, crash.readText()))
				crash.delete()
			}
			// Every finished day not sent yet, up to a week back (Home may not have opened every day).
			val p = prefs(context)
			val today = LocalDate.now()
			val lastSent = p.getString("summary_sent", null)
			for (back in 7 downTo 1) {
				val d = today.minusDays(back.toLong()).toString()
				if (lastSent != null && d <= lastSent) continue
				val day = File(context.filesDir, "diagnostics/day-$d.json")
				if (day.exists()) send(target, summaryEvent(context, d, day.readText()))
				p.edit { putString("summary_sent", d) }
			}
		}.onFailure { Timber.w(it, "Reports not sent; next time") }
	}

	// ---- Reports ------------------------------------------------------------------------

	private fun report(context: Context, kind: String, title: String, body: JsonObject) = buildJsonObject {
		put("kind", kind)
		put("install", installId(context))
		put("app", BuildConfig.VERSION_NAME)
		put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
		put("android", Build.VERSION.SDK_INT)
		put("language", if (app.thelauncher.designsystem.L10n.serbian) "sr" else "en")
		put("title", title)
		put("body", body)
	}

	private fun crashEvent(context: Context, stored: String): JsonObject {
		val lines = stored.lines()
		val frames = lines.drop(2).mapNotNull { l ->
			val parts = l.split('|')
			if (parts.size < 4) null else buildJsonObject {
				put("module", parts[0]); put("function", parts[1]); put("filename", parts[2]); put("lineno", parts[3].toIntOrNull() ?: 0)
			}
		}
		return report(context, "crash", lines.firstOrNull().orEmpty(), buildJsonObject {
			put("message", lines.getOrNull(1).orEmpty())
			put("frames", buildJsonArray { frames.forEach { add(it) } })
		})
	}

	private fun summaryEvent(context: Context, day: String, json: String): JsonObject {
		val stats = runCatching { Http.json.parseToJsonElement(json) as JsonObject }.getOrDefault(JsonObject(emptyMap()))
		// Today's setup next to the day's numbers (features on/off, counts, installed services).
		return report(context, "summary", day, JsonObject(stats + ("setup" to SetupSnapshot.of(context))))
	}

	// ---- Transport ------------------------------------------------------------------------

	private data class Target(val url: String, val key: String)

	private fun dsn(): Target? {
		val url = BuildConfig.REPORTS_URL.trimEnd('/').takeIf { it.startsWith("https://") } ?: return null
		val key = BuildConfig.REPORTS_KEY.takeIf { it.isNotBlank() } ?: return null
		return Target("$url/report", key)
	}

	private fun send(target: Target, report: JsonObject) {
		val c = URL(target.url).openConnection() as HttpURLConnection
		try {
			c.requestMethod = "POST"
			c.doOutput = true
			c.connectTimeout = 10_000
			c.readTimeout = 10_000
			c.setRequestProperty("Content-Type", "application/json")
			c.setRequestProperty("X-Report-Key", target.key)
			c.outputStream.use { it.write(report.toString().toByteArray()) }
			check(c.responseCode in 200..299) { "HTTP ${c.responseCode}" }
		} finally {
			c.disconnect()
		}
	}

	private fun installId(context: Context): String {
		val p = prefs(context)
		return p.getString("install_id", null) ?: UUID.randomUUID().toString().also { id -> p.edit { putString("install_id", id) } }
	}

	private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
