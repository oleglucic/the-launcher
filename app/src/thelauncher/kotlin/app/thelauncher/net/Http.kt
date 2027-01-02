package app.thelauncher.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/** Tiny HTTPS GET helper (no extra library): JSON in, string out. Never call on the main thread path to Home. */
object Http {
	val USER_AGENT = "TheLauncher/${nl.ndat.tvlauncher.BuildConfig.VERSION_NAME} (Android TV)"

	val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

	suspend fun get(url: String, timeoutMs: Int = 10_000, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
		require(url.startsWith("https://")) { "HTTPS only" }
		(URL(url).openConnection() as HttpURLConnection).answered { connection ->
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.setRequestProperty("Accept", "application/json")
			connection.setRequestProperty("User-Agent", USER_AGENT)
			headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
			val code = runCatching { connection.responseCode }.getOrElse {
				app.thelauncher.diag.Diagnostics.netFail("fail", connection.url.host)
				throw it
			}
			if (code != 200) app.thelauncher.diag.Diagnostics.netFail("http_$code", connection.url.host)
			check(code == 200) { "HTTP $code" }
			readCapped(connection.inputStream)
		}
	}

	/**
	 * Read to the end, a connection goes back to the system's pool: the next call to that server skips
	 * the secure handshake, which costs a slow TV a noticeable part of a second each time.
	 */
	private inline fun <T> HttpURLConnection.answered(block: (HttpURLConnection) -> T): T {
		var whole = false
		val started = System.nanoTime()
		try {
			return block(this).also { whole = true; answeredIn(url.host, started) }
		} finally {
			if (!whole) disconnect()
		}
	}

	/** How long each service takes, answer included. */
	private fun answeredIn(host: String, started: Long) =
		app.thelauncher.diag.Diagnostics.timing("net_ms:" + app.thelauncher.diag.Diagnostics.publicHost(host), (System.nanoTime() - started) / 1_000_000)

	/** Read while it arrives, for answers too big to hold as text. null: the server doesn't know it (404). */
	suspend fun <T> read(url: String, headers: Map<String, String>, timeoutMs: Int, max: Long, block: (java.io.InputStream) -> T): T? = withContext(Dispatchers.IO) {
		require(url.startsWith("https://")) { "HTTPS only" }
		(URL(url).openConnection() as HttpURLConnection).answered { connection ->
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.setRequestProperty("Accept", "application/json")
			connection.setRequestProperty("User-Agent", USER_AGENT)
			headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
			val code = answer(connection)
			if (code == 404) return@answered null
			check(code == 200) { "HTTP $code" }
			connection.inputStream.use { block(Capped(it, max)) }
		}
	}

	private class Capped(stream: java.io.InputStream, private var left: Long) : java.io.FilterInputStream(stream) {
		private fun took(n: Int): Int {
			if (n > 0) left -= n
			check(left >= 0) { "Response too large" }
			return n
		}
		override fun read(): Int = super.read().also { if (it >= 0) took(1) }
		override fun read(b: ByteArray, off: Int, len: Int): Int = took(super.read(b, off, len))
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
		val started = System.nanoTime()
		try {
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.requestMethod = "POST"
			connection.doOutput = true
			connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
			connection.setRequestProperty("Accept", "application/json")
			connection.setRequestProperty("User-Agent", USER_AGENT)
			connection.outputStream.use { it.write(body.toByteArray()) }
			val code = answer(connection)
			val stream = if (code in 200..299) connection.inputStream else connection.errorStream
			(code to (stream?.let(::readCapped) ?: "")).also { answeredIn(connection.url.host, started) }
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
		(URL(url).openConnection() as HttpURLConnection).answered { connection ->
			connection.connectTimeout = timeoutMs
			connection.readTimeout = timeoutMs
			connection.requestMethod = method
			connection.setRequestProperty("Accept", "application/json")
			connection.setRequestProperty("User-Agent", USER_AGENT)
			headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
			if (body != null) {
				connection.doOutput = true
				contentType?.let { connection.setRequestProperty("Content-Type", it) }
				connection.outputStream.use { it.write(body) }
			}
			val code = answer(connection)
			val stream = if (code in 200..299) connection.inputStream else connection.errorStream
			code to (stream?.let(::readCapped) ?: "")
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
