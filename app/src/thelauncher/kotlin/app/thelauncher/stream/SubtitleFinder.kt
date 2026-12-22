package app.thelauncher.stream

import android.content.Context
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A subtitle file somewhere online. [release] is the video it was made for. */
data class OnlineSubtitle(
	val url: String,
	val language: String,
	val release: String,
	/** Made for exactly the playing file: its timing is right. */
	val exact: Boolean = false,
)

/** Subtitles from Stremio's public OpenSubtitles service and the user's own subtitle addons. */
class SubtitleFinder(context: Context) {
	private val config = LauncherConfig(context)

	/** [file]: the playing video, so services can say which subtitles were made for it. */
	suspend fun find(title: Title, file: FileHash? = null): List<OnlineSubtitle> = coroutineScope {
		val bases = buildList {
			if (config.raw("online_subtitles") != "off") add(SERVICE)
			addAll(config.subtitleAddons.map { it.substringBefore("/manifest.json").trimEnd('/') })
		}
		bases.map { base -> async { withTimeoutOrNull(10_000) { runCatching { ask(base, title, file) }.onFailure { Diagnostics.count("subtitle_source_fail") }.getOrNull() }.orEmpty() } }
			.awaitAll().flatten().distinctBy { it.url }
	}

	suspend fun load(subtitle: OnlineSubtitle): String = Http.get(subtitle.url, timeoutMs = 12_000)

	private suspend fun ask(base: String, title: Title, file: FileHash?): List<OnlineSubtitle> {
		val extra = file?.let { "/videoHash=${it.hash}&videoSize=${it.size}" }.orEmpty()
		val root = Http.json.parseToJsonElement(Http.get("$base/subtitles/${title.type}/${title.id.replace(":", "%3A")}$extra.json")) as? JsonObject
		return (root?.get("subtitles") as? JsonArray).orEmpty().mapNotNull { e ->
			val o = e as? JsonObject ?: return@mapNotNull null
			fun str(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
			OnlineSubtitle(
				url = str("url")?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null,
				language = Lang.of(str("lang")) ?: return@mapNotNull null,
				release = str("subtitleFileName") ?: str("movieReleaseName") ?: str("id").orEmpty(),
				exact = file != null && str("m") == "h", // matched by the file, not just the title
			)
		}
	}

	companion object {
		private const val SERVICE = "https://opensubtitles-v3.strem.io"
		private val SPLIT = Regex("[^a-z0-9]+")
		private fun words(name: String) = name.lowercase().split(SPLIT).filter { it.length > 1 }.toSet()

		/** Best fit for the playing file first: subtitles made for the same release have the right timing. */
		fun sort(list: List<OnlineSubtitle>, fileName: String?): List<OnlineSubtitle> {
			val mine = words(fileName.orEmpty())
			return list.sortedWith(compareByDescending<OnlineSubtitle> { it.exact }.thenByDescending { words(it.release).count { w -> w in mine } })
		}

		/** Surely in time with the playing file: made for it, or for the very same release. */
		fun trusted(subtitle: OnlineSubtitle, fileName: String?): Boolean {
			fun plain(name: String) = name.lowercase().replace(ENDING, "").split(SPLIT).filter { it.isNotEmpty() }
			val file = plain(fileName.orEmpty())
			// A bare "Film.2021" fits every copy of it: only a full release name says something.
			return subtitle.exact || file.size >= 6 && plain(subtitle.release).let { it.size >= file.size && it.take(file.size) == file }
		}
		private val ENDING = Regex("\\.(?:mkv|mp4|avi|srt|vtt|ass|sub)$")
	}
}
