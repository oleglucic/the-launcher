package app.thelauncher.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Tiny HTTP server for setting up the launcher from a phone on the same Wi-Fi (like Nuvio's
 * QR setup). Runs only while the Launcher settings screen is open.
 *
 * Security: every request must carry `k=<one-time random key>` (it's in the QR code), compared
 * in constant time. A new one every time the screen opens, but for someone who was just here: their
 * page goes on where it was. Bodies are capped at 256 KB.
 * Plain HTTP on the local network only; nothing is exposed to the internet.
 */
class SetupServer(private val handler: suspend (Request) -> Response) {
	data class Request(val method: String, val path: String, val query: Map<String, String>, val body: String)
	class Response(val status: Int, val contentType: String, val bytes: ByteArray) {
		constructor(status: Int, contentType: String, body: String) : this(status, contentType, body.toByteArray())
	}

	val key: String = kept?.takeIf { (_, until) -> android.os.SystemClock.elapsedRealtime() < until }?.first
		?: ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
	private var socket: ServerSocket? = null
	private val slots = java.util.concurrent.Semaphore(MAX_CLIENTS)
	private var job: Job? = null

	/** Starts listening; returns the port, or null if no port could be opened. */
	fun start(scope: CoroutineScope): Int? {
		val server = PORTS.firstNotNullOfOrNull { port ->
			runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port)) } }.getOrNull()
		} ?: return null
		socket = server
		job = scope.launch(Dispatchers.IO) {
			while (isActive) {
				val client = runCatching { server.accept() }.getOrNull() ?: break
				// Each request on its own coroutine (a slow addon fetch never blocks the page), at most
				// MAX_CLIENTS at once so a misbehaving device on the Wi-Fi can't overload the TV.
				if (!slots.tryAcquire()) { runCatching { client.close() }; continue }
				launch {
					try { runCatching { serve(client) }.onFailure { Timber.w(it, "Setup request failed") } }
					finally { slots.release() }
				}
			}
		}
		return server.localPort
	}

	fun stop() {
		if (socket != null) kept = key to android.os.SystemClock.elapsedRealtime() + KEEP_MS
		job?.cancel()
		runCatching { socket?.close() }
		socket = null
	}

	private suspend fun serve(client: Socket): Unit = client.use { serveOn(client) }

	private suspend fun serveOn(client: Socket) {
		client.soTimeout = 15_000
		client.tcpNoDelay = true
		val input = BufferedInputStream(client.getInputStream())
		val requestLine = readLine(input) ?: return
		val parts = requestLine.split(" ")
		if (parts.size < 2) return
		val headers = generateSequence { readLine(input)?.takeIf { it.isNotEmpty() } }
			.associate { it.substringBefore(":").trim().lowercase() to it.substringAfter(":").trim() }
		val length = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY) ?: 0
		val body = ByteArray(length).also { buf -> var read = 0; while (read < length) { val n = input.read(buf, read, length - read); if (n < 0) break; read += n } }
		val path = parts[1].substringBefore("?")
		val query = parts[1].substringAfter("?", "").split("&").filter { "=" in it }
			.associate { java.net.URLDecoder.decode(it.substringBefore("="), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter("="), "UTF-8") }

		val response = when {
			path == "/favicon.ico" -> Response(204, "text/plain", "")
			!MessageDigest.isEqual(query["k"].orEmpty().toByteArray(), key.toByteArray()) ->
				Response(403, "text/plain; charset=utf-8", "Open the link from the QR code on the TV.")
			else -> handler(Request(parts[0], path, query, String(body)))
		}
		val bytes = response.bytes
		val out = client.getOutputStream()
		out.write(
			("HTTP/1.1 ${response.status} ${if (response.status in 200..299) "OK" else "Error"}\r\n" +
				"Content-Type: ${response.contentType}\r\nContent-Length: ${bytes.size}\r\n" +
				"Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(),
		)
		out.write(bytes)
		out.flush()
		// Close cleanly: half-close and drain, so the browser never gets a reset (which makes
		// phone browsers stall and retry).
		runCatching {
			client.shutdownOutput()
			client.soTimeout = 300
			while (input.read() >= 0) Unit
		}
	}

	private fun readLine(input: BufferedInputStream): String? {
		val buf = ByteArrayOutputStream()
		while (true) {
			val b = input.read()
			if (b < 0) return if (buf.size() == 0) null else buf.toString("UTF-8")
			if (b == '\n'.code) return buf.toString("UTF-8").trimEnd('\r')
			if (buf.size() > 8192) return null
			buf.write(b)
		}
	}

	companion object {
		private val PORTS = listOf(8090, 8091, 8092, 0)
		private const val MAX_BODY = 256 * 1024
		private const val MAX_CLIENTS = 6
		private const val KEEP_MS = 10 * 60 * 1000L

		/** The last key and until when it still counts. Someone else's turn ends the app, and this with it. */
		@Volatile private var kept: Pair<String, Long>? = null

		/** The TV's address on the local network (Wi-Fi or Ethernet). */
		fun localAddress(): String? = runCatching {
			NetworkInterface.getNetworkInterfaces().toList()
				.filter { it.isUp && !it.isLoopback }
				.flatMap { it.inetAddresses.toList() }
				.filterIsInstance<Inet4Address>()
				.firstOrNull { it.isSiteLocalAddress }?.hostAddress
		}.getOrNull()
	}
}
