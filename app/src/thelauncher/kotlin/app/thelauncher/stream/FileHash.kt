package app.thelauncher.stream

import app.thelauncher.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** OpenSubtitles' fingerprint of a video: finds subtitles made for exactly this file. */
data class FileHash(val hash: String, val size: Long) {
	companion object {
		private const val PART = 65_536

		/** Reads only the first and last 64 KB. Never log [url]: it carries the user's access. */
		suspend fun of(url: String): FileHash? = withContext(Dispatchers.IO) {
			val (start, size) = part(url, "bytes=0-${PART - 1}") ?: return@withContext null
			if (size < 2 * PART) return@withContext null
			val (end, _) = part(url, "bytes=${size - PART}-${size - 1}") ?: return@withContext null
			FileHash(hash(start, end, size), size)
		}

		internal fun hash(start: ByteArray, end: ByteArray, size: Long): String {
			var sum = size
			for (bytes in listOf(start, end)) {
				val words = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
				while (words.hasRemaining()) sum += words.get()
			}
			return java.lang.Long.toHexString(sum).padStart(16, '0')
		}

		private suspend fun part(url: String, range: String): Pair<ByteArray, Long>? {
			val request = Request.Builder().url(Http.address(url)).header("Range", range).header("User-Agent", Http.USER_AGENT).build()
			return Http.ask(request, timeoutMs = 4_000, with = Http.films) { response ->
				// Anything else would send the whole film.
				if (response.code != 206) return@ask null
				val size = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: return@ask null
				val bytes = ByteArray(PART)
				java.io.DataInputStream(response.body.byteStream()).readFully(bytes)
				bytes to size
			}
		}
	}
}
