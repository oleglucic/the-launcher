package app.thelauncher.stream

import app.thelauncher.net.Http
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.security.MessageDigest

/**
 * Which releases exist of the titles looked at lately, so the next Play only has to ask TorBox which
 * are ready. Never whether something worked. Sources that name no release only give links: those are
 * kept for a day, in the app's own folder that no backup reads, and go when an account or source changes.
 */
internal class StreamMemory(private val dir: File) {
	@Serializable
	private data class Kept(val hash: String? = null, val name: String, val fileName: String? = null, val release: Release, val url: String? = null)

	private val format = ListSerializer(Kept.serializer())

	@Synchronized
	fun read(key: String): List<Candidate> = runCatching {
		val file = file(key)
		val age = System.currentTimeMillis() - file.lastModified()
		if (age > KEEP_MS) return emptyList()
		Http.json.decodeFromString(format, file.readText()).filter { it.hash != null || it.url != null && age < LINKS_MS }.map { Candidate(it.hash, it.url, it.name, it.fileName, it.release) }
	}.getOrDefault(emptyList())

	@Synchronized
	fun write(key: String, list: List<Candidate>) {
		runCatching {
			dir.mkdirs()
			val kept = list.filter { it.hash != null || it.url != null }.take(MAX_RELEASES).map { Kept(it.hash, it.name, it.fileName, it.release, it.url) }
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
		const val LINKS_MS = 86_400_000L
		const val MAX_TITLES = 60
		const val MAX_RELEASES = 150
	}
}
