package app.thelauncher.stream

import app.thelauncher.net.Http
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.MessageDigest

/**
 * Which releases exist of the titles looked at lately, so the next Play only has to ask TorBox which
 * are ready. Release ids and names only: never an address, a key or whether something worked.
 */
internal class StreamMemory(private val dir: File) {
	@Serializable
	private data class Kept(val hash: String, val name: String, val fileName: String? = null, val release: Release)

	private val format = ListSerializer(Kept.serializer())

	@Synchronized
	fun read(key: String): List<Candidate> = runCatching {
		val file = file(key)
		if (System.currentTimeMillis() - file.lastModified() > KEEP_MS) return emptyList()
		Http.json.decodeFromString(format, file.readText()).map { Candidate(it.hash, null, it.name, it.fileName, it.release) }
	}.getOrDefault(emptyList())

	@Synchronized
	fun write(key: String, list: List<Candidate>) {
		runCatching {
			dir.mkdirs()
			val kept = list.mapNotNull { c -> c.hash?.let { Kept(it, c.name, c.fileName, c.release) } }.take(MAX_RELEASES)
			if (kept.isEmpty()) return
			val temp = File(dir, "new")
			temp.writeText(Http.json.encodeToString(format, kept))
			temp.renameTo(file(key))
			dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(MAX_TITLES).forEach { it.delete() }
		}
	}

	@Synchronized
	fun clear() { dir.deleteRecursively() }

	/** The key names the user's sources: only its fingerprint becomes a file name. */
	private fun file(key: String) = File(dir, MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(12).joinToString("") { "%02x".format(it) })

	private companion object {
		const val KEEP_MS = 14 * 86_400_000L
		const val MAX_TITLES = 60
		const val MAX_RELEASES = 150
	}
}
