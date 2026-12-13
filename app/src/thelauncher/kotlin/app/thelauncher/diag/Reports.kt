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
 * Opt-in anonymous reports (off by default, Launcher settings → Privacy). Sends, to the Sentry
 * project set at build time (SENTRY_DSN secret):
 * - crashes: exception type, message and stack trace (our code's frames), on the next start;
 * - once a day, the previous day's summary from [Diagnostics] (start time, memory, smoothness,
 *   crash and network-failure counts, feature counts);
 * - app version, device model, Android version and a random install id (no account, no IP use).
 * Never sent: keys, tokens, addon URLs, titles, watch history, location, the log text.
 *
 * No Sentry SDK (≈1 MB and work at every start): one small HTTPS POST in Sentry's envelope format,
 * only when reports are on.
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
			error.javaClass.name + "\n" + (error.message ?: "").take(500) + "\n" +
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
			val yesterday = LocalDate.now().minusDays(1).toString()
			val p = prefs(context)
			if (p.getString("summary_sent", null) != yesterday) {
				val day = File(context.filesDir, "diagnostics/day-$yesterday.json")
				if (day.exists()) send(target, summaryEvent(context, yesterday, day.readText()))
				p.edit { putString("summary_sent", yesterday) }
			}
		}.onFailure { Timber.w(it, "Reports not sent; next time") }
	}

	// ---- Events ---------------------------------------------------------------------------

	private fun base(context: Context, level: String) = buildJsonObject {
		put("event_id", UUID.randomUUID().toString().replace("-", ""))
		put("timestamp", System.currentTimeMillis() / 1000.0)
		put("platform", "java")
		put("level", level)
		put("release", "the-launcher@${BuildConfig.VERSION_NAME}")
		put("environment", if (BuildConfig.DEBUG) "debug" else "tv")
		putJsonObject("user") { put("id", installId(context)) }
		putJsonObject("contexts") {
			putJsonObject("device") { put("model", Build.MODEL); put("manufacturer", Build.MANUFACTURER) }
			putJsonObject("os") { put("name", "Android"); put("version", Build.VERSION.RELEASE); put("api_level", Build.VERSION.SDK_INT) }
		}
		putJsonObject("tags") { put("language", if (app.thelauncher.designsystem.L10n.serbian) "sr" else "en") }
	}

	private fun crashEvent(context: Context, stored: String): JsonObject {
		val lines = stored.lines()
		val frames = lines.drop(2).mapNotNull { l ->
			val parts = l.split('|')
			if (parts.size < 4) null else buildJsonObject {
				put("module", parts[0]); put("function", parts[1]); put("filename", parts[2]); put("lineno", parts[3].toIntOrNull() ?: 0)
				put("in_app", parts[0].startsWith("app.thelauncher") || parts[0].startsWith("nl.ndat"))
			}
		}.reversed() // Sentry wants the innermost frame last
		return JsonObject(base(context, "fatal") + buildJsonObject {
			putJsonObject("exception") {
				put("values", buildJsonArray {
					add(buildJsonObject {
						put("type", lines.firstOrNull().orEmpty())
						put("value", lines.getOrNull(1).orEmpty())
						putJsonObject("stacktrace") { put("frames", buildJsonArray { frames.forEach { add(it) } }) }
					})
				})
			}
		})
	}

	private fun summaryEvent(context: Context, day: String, json: String) = JsonObject(base(context, "info") + buildJsonObject {
		put("message", "Daily summary $day")
		put("extra", runCatching { Http.json.parseToJsonElement(json) }.getOrDefault(JsonPrimitive("unreadable")))
	})

	// ---- Transport (Sentry envelope API) --------------------------------------------------

	private data class Dsn(val host: String, val key: String, val project: String)

	private fun dsn(): Dsn? {
		val raw = BuildConfig.SENTRY_DSN.takeIf { it.startsWith("https://") } ?: return null
		val u = runCatching { URL(raw) }.getOrNull() ?: return null
		val key = u.userInfo?.substringBefore(':')?.takeIf { it.isNotBlank() } ?: return null
		val project = u.path.trim('/').substringAfterLast('/').takeIf { it.isNotBlank() } ?: return null
		return Dsn(u.host, key, project)
	}

	private fun send(dsn: Dsn, event: JsonObject) {
		val id = (event["event_id"] as? JsonPrimitive)?.content.orEmpty()
		val body = buildString {
			append("""{"event_id":"$id"}""").append('\n')
			append("""{"type":"event","content_type":"application/json"}""").append('\n')
			append(event.toString()).append('\n')
		}
		val c = URL("https://${dsn.host}/api/${dsn.project}/envelope/").openConnection() as HttpURLConnection
		try {
			c.requestMethod = "POST"
			c.doOutput = true
			c.connectTimeout = 10_000
			c.readTimeout = 10_000
			c.setRequestProperty("Content-Type", "application/x-sentry-envelope")
			c.setRequestProperty("X-Sentry-Auth", "Sentry sentry_version=7, sentry_key=${dsn.key}, sentry_client=the-launcher/${BuildConfig.VERSION_NAME}")
			c.outputStream.use { it.write(body.toByteArray()) }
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
