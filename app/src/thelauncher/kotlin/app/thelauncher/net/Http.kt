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
			val code = connection.responseCode
			check(code == 200) { "HTTP $code" }
			connection.inputStream.bufferedReader().use { it.readText() }
		} finally {
			connection.disconnect()
		}
	}
}
