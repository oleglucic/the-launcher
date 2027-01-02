package app.thelauncher.net

import app.thelauncher.diag.Diagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.MalformedURLException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * Small HTTPS helper: JSON in, string out. Never call on the main thread path to Home.
 *
 * On OkHttp, because Android's own client tries a server's addresses one after another, each for the whole
 * time limit: where the line has IPv6 that leads nowhere, a request took minutes. OkHttp tries them side by side.
 */
object Http {
	val USER_AGENT = "TheLauncher/${nl.ndat.tvlauncher.BuildConfig.VERSION_NAME} (Android TV)"

	val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

	/** One for the whole app: it keeps connections open, and the next call to that server skips the secure handshake. */
	internal val client: OkHttpClient by lazy {
		OkHttpClient.Builder()
			.fastFallback(true)
			.followSslRedirects(false) // never from https to http
			.dispatcher(Dispatcher().apply { maxRequestsPerHost = maxRequests })
			.eventListener(Roads)
			.build()
	}

	/** For pictures: the same connections, but only a few at once from one server, as before. */
	val pictures: OkHttpClient by lazy { client.newBuilder().dispatcher(Dispatcher()).build() }

	/** For films: a connection of their own, so nothing else shares its speed. */
	val films: OkHttpClient by lazy {
		client.newBuilder().dispatcher(Dispatcher()).protocols(listOf(Protocol.HTTP_1_1))
			.connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
	}

	/** For the reports: which kind of address answers, and which leads nowhere. Never the address. */
	private object Roads : EventListener() {
		private fun kind(to: InetSocketAddress) = if (to.address is Inet6Address) "v6" else "v4"
		override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) = Diagnostics.count("ip_used:" + kind(inetSocketAddress))
		override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?, ioe: IOException) {
			Diagnostics.count("ip_lost:" + kind(inetSocketAddress))
		}
	}

	/**
	 * Every request goes through here. After [wholeMs] it is over, whatever it was waiting for, and a caller that
	 * stops waiting ends it too. [timeoutMs]: the longest silence. [block] reads the answer on a background thread.
	 */
	internal suspend fun <T> ask(request: Request, timeoutMs: Int, wholeMs: Int = timeoutMs, with: OkHttpClient = client, block: (Response) -> T): T {
		val one = with.newBuilder()
			.connectTimeout(timeoutMs.coerceAtMost(CONNECT_MS).toLong(), TimeUnit.MILLISECONDS)
			.readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
			.writeTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
			.build()
		val answer = withTimeoutOrNull(wholeMs.toLong()) { Answer(one.newCall(request).answer(block)) }
		if (answer == null) {
			// Connections that died while the TV slept look open: the next request starts with a new one.
			with.connectionPool.evictAll()
			throw SocketTimeoutException("No answer in time")
		}
		return answer.value
	}

	private class Answer<T>(val value: T)

	private suspend fun <T> Call.answer(block: (Response) -> T): T = suspendCancellableCoroutine { waiting ->
		waiting.invokeOnCancellation { cancel() }
		enqueue(object : Callback {
			override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)
			override fun onResponse(call: Call, response: Response) = waiting.resumeWith(runCatching { response.use(block) })
		})
	}

	/** [ask] with what the reports want to know: how long each service takes, answer included, and who doesn't answer. */
	private suspend fun <T> answered(request: Request, timeoutMs: Int, wholeMs: Int = timeoutMs, block: (Response) -> T): T = withContext(Dispatchers.IO) {
		val started = System.nanoTime()
		try {
			ask(request, timeoutMs, wholeMs) { response ->
				block(response).also { Diagnostics.timing("net_ms:" + Diagnostics.publicHost(response.request.url.host), (System.nanoTime() - started) / 1_000_000) }
			}
		} catch (e: IOException) {
			Diagnostics.netFail(if (e is SocketTimeoutException) "late" else "fail", request.url.host)
			throw e
		}
	}

	internal fun address(url: String): HttpUrl {
		require(url.startsWith("https://")) { "HTTPS only" }
		return url.toHttpUrlOrNull() ?: throw MalformedURLException("Not an address")
	}

	private fun to(url: String, headers: Map<String, String> = emptyMap()): Request.Builder =
		Request.Builder().url(address(url)).header("Accept", "application/json").header("User-Agent", USER_AGENT)
			.apply { headers.forEach { (k, v) -> header(k, v) } }

	suspend fun get(url: String, timeoutMs: Int = 10_000, headers: Map<String, String> = emptyMap()): String =
		answered(to(url, headers).build(), timeoutMs) { response ->
			val code = response.code
			if (code != 200) Diagnostics.netFail("http_$code", response.request.url.host)
			check(code == 200) { "HTTP $code" }
			readCapped(response.body.byteStream())
		}

	/**
	 * Read while it arrives, for answers too big to hold as text. null: the server doesn't know it (404).
	 * [timeoutMs] is the longest silence, [wholeMs] the limit for all of it.
	 */
	suspend fun <T> read(url: String, headers: Map<String, String>, timeoutMs: Int, wholeMs: Int, max: Long, block: (java.io.InputStream) -> T): T? =
		answered(to(url, headers).build(), timeoutMs, wholeMs) { response ->
			val code = status(response)
			if (code == 404) return@answered null
			check(code == 200) { "HTTP $code" }
			Capped(response.body.byteStream(), max).use(block)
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

	/** The status, with trouble on their side counted (a 4xx is an answer). */
	private fun status(response: Response): Int = response.code.also { code ->
		if (code == 429 || code >= 500) Diagnostics.netFail("http_$code", response.request.url.host)
	}

	/** application/x-www-form-urlencoded POST; returns (HTTP status, body) without throwing on 4xx. */
	suspend fun postForm(url: String, form: Map<String, String>, timeoutMs: Int = 10_000): Pair<Int, String> {
		val body = form.entries.joinToString("&") { (k, v) ->
			java.net.URLEncoder.encode(k, "UTF-8") + "=" + java.net.URLEncoder.encode(v, "UTF-8")
		}
		return request("POST", url, body = body.toByteArray(), contentType = "application/x-www-form-urlencoded", timeoutMs = timeoutMs)
	}

	/** Any method, any status: returns (HTTP status, body). Only network trouble throws. */
	suspend fun request(
		method: String,
		url: String,
		headers: Map<String, String> = emptyMap(),
		body: ByteArray? = null,
		contentType: String? = null,
		timeoutMs: Int = 10_000,
		wholeMs: Int = timeoutMs,
	): Pair<Int, String> {
		val sent = body ?: if (method == "POST" || method == "PUT" || method == "PATCH") ByteArray(0) else null
		val request = to(url, headers).apply { contentType?.let { header("Content-Type", it) } }.method(method, sent?.toRequestBody()).build()
		return answered(request, timeoutMs, wholeMs) { response -> status(response) to readCapped(response.body.byteStream()) }
	}

	/** (content type, body) of a multipart form with plain text fields. */
	fun multipart(fields: Map<String, String>): Pair<String, ByteArray> {
		val boundary = "tl" + java.util.UUID.randomUUID().toString().replace("-", "")
		val text = fields.entries.joinToString("") { (k, v) -> "--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n" } + "--$boundary--\r\n"
		return "multipart/form-data; boundary=$boundary" to text.toByteArray()
	}

	/** Download speed in Mbit/s: reads and throws away up to 2 s, not counting the slow first moments. */
	suspend fun speed(url: String): Double? = withContext(Dispatchers.IO) {
		ask(Request.Builder().url(address(url)).build(), timeoutMs = 3_000, wholeMs = 9_000, with = films) { response ->
			if (response.code != 200) return@ask null
			val buf = ByteArray(64 * 1024)
			val input = response.body.byteStream()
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
		}
	}

	/** Until one address takes the call. Longer only makes sense for the answer. */
	private const val CONNECT_MS = 6_000
}
