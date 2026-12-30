package app.thelauncher.stream

import app.thelauncher.profile.Profiles
import android.content.Context
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

/**
 * The user's own badge pictures, by link or as a file: the JSON list Fusion and Nuvio use too (a pattern and a
 * picture for each badge). No pack comes with the launcher, and none is suggested.
 *
 * The patterns are made for file names. Here they are only asked about what [Badges] says this TV
 * really plays, so a pack can't promise more than that. What it has no picture for keeps our mark.
 */
object BadgePack {
	@Serializable
	private data class Pack(val filters: List<Filter> = emptyList())
	@Serializable
	private data class Filter(val pattern: String = "", val imageURL: String = "", val isEnabled: Boolean = true)
	@Serializable
	private data class Saved(val source: String, val at: Long, val pictures: Map<String, String>)

	/** How file names say each of our badges, the usual spelling first. */
	private val SPELLINGS = mapOf(
		"4K" to listOf("2160p", "4K", "UHD"), "1080p" to listOf("1080p"), "720p" to listOf("720p"),
		"Dolby Vision" to listOf("DV", "Dolby Vision", "DoVi"), "HDR" to listOf("HDR10", "HDR"),
		"Atmos" to listOf("Dolby Atmos", "Atmos"), "TrueHD" to listOf("TrueHD"), "DTS" to listOf("DTS", "DTS-HD"),
		// Never with a number behind them ("DDP5.1"): that would find the picture for 5.1.
		"Dolby Digital+" to listOf("DDP", "EAC3", "E-AC-3", "DD+", "Dolby Digital Plus"), "Dolby Digital" to listOf("AC3", "DD", "Dolby Digital"),
		"5.1" to listOf("5.1"), "6.1" to listOf("6.1"), "7.1" to listOf("7.1"),
	)
	private const val KEEP_MS = 7 * 86_400_000L

	private val mutex = Mutex()
	private var saved: Saved? = null
	private val _pictures = MutableStateFlow<Map<String, String>>(emptyMap())
	/** Our badge name to the pack's picture. Empty without a pack. */
	val pictures: StateFlow<Map<String, String>> = _pictures.asStateFlow()

	/** Reads the pack when the link is new or a week old; costs nothing without a link. */
	suspend fun load(context: Context) {
		val source = LauncherConfig(context).badges ?: run { _pictures.value = emptyMap(); return }
		withContext(Dispatchers.IO) {
			mutex.withLock {
				val file = Profiles.file(context, "badges.json")
				val known = (saved ?: runCatching { Http.json.decodeFromString(Saved.serializer(), file.readText()) }.getOrNull())?.takeIf { it.source == id(source) }
				saved = known
				_pictures.value = known?.pictures.orEmpty()
				if (known != null && System.currentTimeMillis() - known.at < KEEP_MS) return@withLock
				try {
					keep(file, source, fetch(source))
				} catch (e: CancellationException) {
					throw e
				} catch (e: Exception) {
					Diagnostics.count("badges_fail")
				}
			}
		}
	}

	/** From the phone page ([source]: a link or the pack's text): how many of our badges the pack has a picture for. Throws when it can't be read. */
	suspend fun check(context: Context, source: String): Int = withContext(Dispatchers.IO) {
		val found = fetch(source)
		if (found.isNotEmpty()) mutex.withLock { keep(Profiles.file(context, "badges.json"), source, found) }
		found.size
	}

	private fun keep(file: File, source: String, pictures: Map<String, String>) {
		val new = Saved(id(source), System.currentTimeMillis(), pictures)
		saved = new
		_pictures.value = pictures
		Diagnostics.gauge("badges_pictures", pictures.size.toLong())
		runCatching { file.writeText(Http.json.encodeToString(Saved.serializer(), new)) }
	}

	private suspend fun fetch(source: String): Map<String, String> = read(if (source.startsWith("https://")) Http.get(raw(source)) else source)

	/** A pack given as text is long: enough of it to notice another one. Grows with [SPELLINGS], so a pack read before is read again. */
	private fun id(source: String) = "${SPELLINGS.size} " + if (source.startsWith("https://")) source else "pack ${source.length} ${source.hashCode()}"

	/** The picture itself, for packs that carry their pictures. null: it's an address. */
	fun inside(picture: String): ByteArray? =
		if (picture.startsWith("data:image/")) runCatching { java.util.Base64.getDecoder().decode(picture.substringAfter(";base64,")) }.getOrNull() else null

	/** GitHub and Pastebin show a file on a page of their own: the file is next to it. */
	internal fun raw(url: String): String =
		Regex("^https://github\\.com/([^/]+/[^/]+)/(?:blob|raw)/(.+)$").find(url)?.let { "https://raw.githubusercontent.com/${it.groupValues[1]}/${it.groupValues[2]}" }
			?: Regex("^https://(?:www\\.)?pastebin\\.com/(\\w+)/?$").find(url)?.let { "https://pastebin.com/raw/${it.groupValues[1]}" }
			?: Regex("^https://gist\\.github\\.com/([^/]+/\\w+)/?$").find(url)?.let { "https://gist.githubusercontent.com/${it.groupValues[1]}/raw" }
			?: url

	internal fun read(text: String): Map<String, String> {
		val rules = Http.json.decodeFromString(Pack.serializer(), text.removePrefix("\uFEFF")).filters
			.filter { it.isEnabled && (it.imageURL.startsWith("https://") || inside(it.imageURL) != null) && it.pattern.isNotBlank() }
			// A pattern this Android can't read is left out, not the whole pack.
			.mapNotNull { f -> runCatching { Regex(f.pattern) }.getOrNull()?.let { it to f.imageURL } }
		return SPELLINGS.mapNotNull { (badge, words) ->
			// Between other text, like in a file name: many patterns look at the character before.
			words.firstNotNullOfOrNull { word -> rules.firstOrNull { (rule, _) -> rule.containsMatchIn("Film $word end") } }?.let { badge to it.second }
		}.toMap()
	}
}
