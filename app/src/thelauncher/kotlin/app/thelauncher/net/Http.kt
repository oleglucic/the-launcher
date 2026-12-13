package app.thelauncher.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/** Tiny HTTPS GET helper (no extra library): JSON in, string out. Never call on the main thread path to Home. */
object Http {
	val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

	suspend fun get(url: String, timeoutMs: Int = 10_000, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
		require(url.startsWith("https://")) { "HTTPS only" }
		val connection = URL(url).openConnection() as HttpURLConnection
		try {
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.setRequestProperty("Accept", "application/json")
			connection.setRequestProperty("User-Agent", "TheLauncher/1.0 (Android TV)")
			headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
			val code = runCatching { connection.responseCode }.getOrElse {
				app.thelauncher.diag.Diagnostics.count("net_fail:" + connection.url.host)
				throw it
			}
			if (code != 200) app.thelauncher.diag.Diagnostics.count("net_http_$code:" + connection.url.host)
			check(code == 200) { "HTTP $code" }
			readCapped(connection.inputStream)
		} finally {
			connection.disconnect()
		}
	}

	/** Largest response we accept (the Bing archive year file is ~0.5 MB). */
	private const val MAX_RESPONSE = 4 * 1024 * 1024

	private fun readCapped(stream: java.io.InputStream): String = stream.use { input ->
		val out = java.io.ByteArrayOutputStream()
		val buf = ByteArray(16 * 1024)
		while (true) {
			val n = input.read(buf)
			if (n < 0) break
			out.write(buf, 0, n)
			check(out.size() <= MAX_RESPONSE) { "Response too large" }
		}
		out.toString("UTF-8")
	}

	/** application/x-www-form-urlencoded POST; returns (HTTP status, body) without throwing on 4xx. */
	suspend fun postForm(url: String, form: Map<String, String>, timeoutMs: Int = 10_000): Pair<Int, String> = withContext(Dispatchers.IO) {
		require(url.startsWith("https://")) { "HTTPS only" }
		val body = form.entries.joinToString("&") { (k, v) ->
			java.net.URLEncoder.encode(k, "UTF-8") + "=" + java.net.URLEncoder.encode(v, "UTF-8")
		}
		val connection = URL(url).openConnection() as HttpURLConnection
		try {
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.requestMethod = "POST"
			connection.doOutput = true
			connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
			connection.setRequestProperty("Accept", "application/json")
			connection.setRequestProperty("User-Agent", "TheLauncher/1.0 (Android TV)")
			connection.outputStream.use { it.write(body.toByteArray()) }
			val code = connection.responseCode
			val stream = if (code in 200..299) connection.inputStream else connection.errorStream
			code to (stream?.let(::readCapped) ?: "")
		} finally {
			connection.disconnect()
		}
	}
}
