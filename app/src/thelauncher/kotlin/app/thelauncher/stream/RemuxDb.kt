package app.thelauncher.stream

import android.os.SystemClock
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.decodeToSequence
import java.io.InputStream
import java.util.UUID
import kotlin.math.roundToInt

/** What is really inside one video file: read from the file by someone who had it, not guessed from its name. */
class FileFacts(val name: String?, val size: Long?, private val video: RemuxDb.Track?, private val sounds: List<RemuxDb.Track>, private val minutes: Int? = null) {
	/** [r], from the name, with what the file itself says. [wanted]: only sound the user would listen to counts. */
	fun on(r: Release, wanted: List<String>): Release {
		val v = video
		val width = v?.width ?: 0
		// Wide films are cut in height: 1920×800 is still 1080p.
		val tall = maxOf(v?.height ?: 0, width * 9 / 16)
		val dolbyVision = v?.dolbyVision != null
		val wide = v?.transfer in HDR
		// Neither said: older entries leave it out, so the name may still know.
		val colours = v != null && (v.transfer != null || dolbyVision)
		val hdr = if (colours) wide || dolbyVision else r.hdr
		val main = sounds.filter { it.title?.let(ASIDE::containsMatchIn) != true }.ifEmpty { sounds }
		val heard = main.filter { Lang.of(it.language) in wanted }.ifEmpty { main }
		val kinds = heard.mapNotNull { KINDS[it.codec] }.toSet()
		return r.copy(
			height = when { tall == 0 -> r.height; tall >= 1_700 -> 2160; tall >= 1_300 -> 1440; tall >= 900 -> 1080; tall >= 650 -> 720; else -> 480 },
			codec = when (v?.codec) { "hevc" -> "hevc"; "h264" -> "avc"; "av1" -> "av1"; else -> r.codec },
			hdr = hdr,
			dolbyVision = if (colours) dolbyVision else r.dolbyVision,
			dolbyVisionOnly = if (colours) v?.dolbyVision == 5 else r.dolbyVisionOnly,
			tenBit = v?.bits?.let { it >= 10 } ?: (hdr || r.tenBit),
			audio = kinds.ifEmpty { r.audio },
			atmos = if (kinds.isEmpty()) r.atmos else heard.any { it.profile?.contains("Atmos", ignoreCase = true) == true },
			channels = if (kinds.isEmpty()) r.channels else when (heard.maxOf { it.channels ?: 0 }) { 0 -> r.channels; in 7..32 -> "7.1"; 6 -> "5.1"; else -> null },
			languages = main.mapNotNull { Lang.of(it.language) }.toSet().ifEmpty { r.languages },
			known = kinds.isNotEmpty(),
			minutes = minutes ?: r.minutes,
		)
	}

	private companion object {
		val HDR = setOf("smpte2084", "arib-std-b67")
		val KINDS = mapOf("truehd" to "truehd", "dts" to "dts", "eac3" to "eac3", "ac3" to "ac3", "aac" to "aac", "opus" to "opus", "flac" to "flac")
		/** Talked over: not what a version should be chosen for. */
		val ASIDE = Regex("comment|descri(?:pti|be)", RegexOption.IGNORE_CASE)
	}
}

/** Everything known about a title's files, by release. */
class TitleFacts(private val byRelease: Map<String, List<FileFacts>>) {
	val size: Int get() = byRelease.size

	/** null unless it's surely this file: the same name, or the same size, or the release's only one. */
	fun of(hash: String?, fileName: String?, size: Long?): FileFacts? {
		val files = byRelease[hash ?: return null] ?: return null
		val name = fileName?.substringAfterLast('/')
		if (name != null) files.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it }
		if (size != null && size > 0) return files.firstOrNull { f -> f.size != null && kotlin.math.abs(f.size - size) < size / 200 }
		return files.singleOrNull()
	}

	companion object { val NONE = TitleFacts(emptyMap()) }
}

/**
 * RemuxDB: an open catalogue of what's inside the files of a title (https://remuxdb.1632022.xyz). Asked
 * beside the user's sources, by the title's IMDb number and nothing else about the user or this TV.
 */
object RemuxDb {
	const val HOST = "remuxdb.1632022.xyz"

	@Serializable
	internal data class Version(val size: Long? = null, /** Seconds. */ val duration: Double? = null, val sources: List<Source> = emptyList(), val tracks: List<Track> = emptyList())
	@Serializable
	internal data class Source(val filename: String? = null, @SerialName("torrent_info_hash") val hash: String? = null)
	@Serializable
	data class Track(
		val kind: String? = null,
		val codec: String? = null,
		val profile: String? = null,
		val width: Int? = null,
		val height: Int? = null,
		@SerialName("bit_depth") val bits: Int? = null,
		@SerialName("dv_profile") val dolbyVision: Int? = null,
		@SerialName("color_transfer") val transfer: String? = null,
		val channels: Int? = null,
		val language: String? = null,
		val title: String? = null,
	)

	private class Asked(val answer: Deferred<TitleFacts>, val at: Long)

	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val asked = LinkedHashMap<String, Asked>()
	/** The service wants callers told apart: a new number each time the app starts, never the TV's. */
	private val caller = UUID.randomUUID().toString()

	/** [title]: "tt0133093" or "tt0903747:1:5". Fails only when the service couldn't be reached. */
	@OptIn(ExperimentalCoroutinesApi::class)
	fun ask(title: String): Deferred<TitleFacts> = synchronized(asked) {
		val now = SystemClock.elapsedRealtime()
		asked[title]?.takeIf { now - it.at < KEEP_MS && (!it.answer.isCompleted || it.answer.getCompletionExceptionOrNull() == null) }?.let { return it.answer }
		asked.remove(title)
		// A long list takes a megabyte: only the last few.
		while (asked.size >= 4) asked.remove(asked.keys.first())
		scope.async {
			val started = System.nanoTime()
			val facts = Http.read("https://$HOST/api/media/$title/versions", mapOf("x-client-id" to caller), timeoutMs = 10_000, wholeMs = 60_000, max = 16L * 1024 * 1024, block = ::parse) ?: TitleFacts.NONE
			Diagnostics.timing("streams_facts_ms", (System.nanoTime() - started) / 1_000_000)
			facts
		}.also { asked[title] = Asked(it, now) }
	}

	/** One version at a time, so a list of several megabytes never stands in memory as a whole. */
	@OptIn(ExperimentalSerializationApi::class)
	internal fun parse(stream: InputStream): TitleFacts {
		val out = HashMap<String, MutableList<FileFacts>>()
		for (v in Http.json.decodeToSequence<Version>(stream, DecodeSequenceMode.ARRAY_WRAPPED)) {
			val video = v.tracks.firstOrNull { it.kind == "video" }
			val sounds = v.tracks.filter { it.kind == "audio" }
			for (s in v.sources) {
				val hash = s.hash?.lowercase()?.takeIf { TorBox.HASH.matches(it) } ?: continue
				out.getOrPut(hash) { ArrayList(1) } += FileFacts(s.filename?.substringAfterLast('/'), v.size, video, sounds, v.duration?.takeIf { it > 60 }?.let { (it / 60).roundToInt() })
			}
		}
		return TitleFacts(out)
	}

	private const val KEEP_MS = 30 * 60_000L
}
