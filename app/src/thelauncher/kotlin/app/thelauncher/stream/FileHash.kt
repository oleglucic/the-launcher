package app.thelauncher.stream

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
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

		private fun part(url: String, range: String): Pair<ByteArray, Long>? {
			val connection = URL(url).openConnection() as? HttpURLConnection ?: return null
			try {
				connection.connectTimeout = 4_000
				connection.readTimeout = 4_000
				connection.setRequestProperty("Range", range)
				connection.setRequestProperty("User-Agent", "TheLauncher/1.0 (Android TV)")
				// Anything else would send the whole film.
				if (connection.responseCode != 206) return null
				val size = connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: return null
				val bytes = ByteArray(PART)
				java.io.DataInputStream(connection.inputStream).readFully(bytes)
				return bytes to size
			} finally {
				connection.disconnect()
			}
		}
	}
}
