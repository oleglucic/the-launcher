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
				app.thelauncher.diag.Diagnostics.netFail("fail", connection.url.host)
				throw it
			}
			if (code != 200) app.thelauncher.diag.Diagnostics.netFail("http_$code", connection.url.host)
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

	/** The status, with trouble on the way or on their side counted (a 4xx is an answer). */
	private fun answer(connection: HttpURLConnection): Int {
		val code = try { connection.responseCode } catch (e: java.io.IOException) {
			app.thelauncher.diag.Diagnostics.netFail("fail", connection.url.host)
			throw e
		}
		if (code == 429 || code >= 500) app.thelauncher.diag.Diagnostics.netFail("http_$code", connection.url.host)
		return code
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
			val code = answer(connection)
			val stream = if (code in 200..299) connection.inputStream else connection.errorStream
			code to (stream?.let(::readCapped) ?: "")
		} finally {
			connection.disconnect()
		}
	}

	/** Where an address points to, without going there; null when it points nowhere. */
	suspend fun redirect(url: String, timeoutMs: Int = 7_000): String? = withContext(Dispatchers.IO) {
		require(url.startsWith("https://")) { "HTTPS only" }
		val connection = URL(url).openConnection() as HttpURLConnection
		try {
			connection.instanceFollowRedirects = false
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.setRequestProperty("User-Agent", "TheLauncher/1.0 (Android TV)")
			val code = answer(connection)
			check(code in 300..399 || code == 404) { "HTTP $code" }
			connection.getHeaderField("Location")
		} finally {
			connection.disconnect()
		}
	}

	/** Any method, any status: returns (HTTP status, body). Only network trouble throws. */
	suspend fun request(
		method: String,
		url: String,
		headers: Map<String, String> = emptyMap(),
		body: ByteArray? = null,
		contentType: String? = null,
		timeoutMs: Int = 10_000,
	): Pair<Int, String> = withContext(Dispatchers.IO) {
		require(url.startsWith("https://")) { "HTTPS only" }
		val connection = URL(url).openConnection() as HttpURLConnection
		try {
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.requestMethod = method
			connection.setRequestProperty("Accept", "application/json")
			connection.setRequestProperty("User-Agent", "TheLauncher/1.0 (Android TV)")
			headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
			if (body != null) {
				connection.doOutput = true
				contentType?.let { connection.setRequestProperty("Content-Type", it) }
				connection.outputStream.use { it.write(body) }
			}
			val code = answer(connection)
			val stream = if (code in 200..299) connection.inputStream else connection.errorStream
			code to (stream?.let(::readCapped) ?: "")
		} finally {
			connection.disconnect()
		}
	}

	/** (content type, body) of a multipart form with plain text fields. */
	fun multipart(fields: Map<String, String>): Pair<String, ByteArray> {
		val boundary = "tl" + java.util.UUID.randomUUID().toString().replace("-", "")
		val text = fields.entries.joinToString("") { (k, v) -> "--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n" } + "--$boundary--\r\n"
		return "multipart/form-data; boundary=$boundary" to text.toByteArray()
	}

	/** Download speed in Mbit/s: reads and throws away up to 2 s, not counting the slow first moments. */
	suspend fun speed(url: String): Double? = withContext(Dispatchers.IO) {
		require(url.startsWith("https://")) { "HTTPS only" }
		val connection = URL(url).openConnection() as HttpURLConnection
		try {
			connection.connectTimeout = 3_000
			connection.readTimeout = 2_000
			if (connection.responseCode != 200) return@withContext null
			val buf = ByteArray(64 * 1024)
			val input = connection.inputStream
			val start = System.nanoTime()
			var countFrom = 0L
			var bytes = 0L
			while (true) {
				val n = input.read(buf)
				val now = System.nanoTime()
				if (n < 0) break
				if (countFrom == 0L) { if (now - start > 400_000_000L) countFrom = now } else bytes += n
				if (now - start > 2_000_000_000L) break
			}
			val seconds = (System.nanoTime() - countFrom) / 1e9
			if (countFrom == 0L || seconds < 0.3) null else bytes * 8 / 1_000_000.0 / seconds
		} finally {
			connection.disconnect()
		}
	}
}
