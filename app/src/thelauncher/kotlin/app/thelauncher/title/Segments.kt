package app.thelauncher.title

import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import app.thelauncher.stream.Title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import nl.ndat.tvlauncher.R

/** A part most people skip. [endMs] is [Long.MAX_VALUE] when it runs to the end. */
data class Segment(val kind: Kind, val startMs: Long, val endMs: Long, /** A scene is known to come after it. */ val more: Boolean = false) {
	enum class Kind(val key: String, val text: Int) {
		Recap("recap", R.string.player_skip_recap),
		Intro("intro", R.string.player_skip_intro),
		Credits("outro", R.string.player_skip_credits),
	}

	/** Nothing worth mentioning comes after it. */
	fun last(durationMs: Long) = !more && endMs > durationMs - AFTER_MS

	/** Worth a "Skip" button at [positionMs]: not for the last seconds, nor for credits that nothing follows. */
	fun skippable(positionMs: Long, durationMs: Long) = positionMs >= startMs && positionMs < endMs - 3_000 && !last(durationMs)

	private companion object { const val AFTER_MS = 45_000L }
}

/**
 * Where intros, recaps and credits are, as timed by people for IntroDB (introdb.app: free to read,
 * meant for players). Only the title's IMDb id is sent.
 */
object Segments {
	private const val API = "https://api.introdb.app/segments"
	private val known = android.util.LruCache<String, List<Segment>>(30)

	/** Empty when nobody timed it. */
	suspend fun of(title: Title): List<Segment> = known.get(title.id) ?: withContext(Dispatchers.IO) {
		if (!Regex("tt\\d{5,10}").matches(title.imdb)) return@withContext emptyList()
		val which = if (title.season != null) "season=${title.season}&episode=${title.episode}" else "is_movie=true"
		try {
			read(Http.json.parseToJsonElement(Http.get("$API?imdb_id=${title.imdb}&$which", timeoutMs = 6_000)) as? JsonObject).also { known.put(title.id, it) }
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Diagnostics.count("segments_fail")
			emptyList()
		}
	}

	internal fun read(root: JsonObject?): List<Segment> = Segment.Kind.entries.mapNotNull { kind ->
		val o = root?.get(kind.key) as? JsonObject ?: return@mapNotNull null
		fun time(key: String) = o.str(key)?.toDoubleOrNull()?.toLong()
		val end = time("end_ms") ?: if (kind == Segment.Kind.Credits) Long.MAX_VALUE else return@mapNotNull null
		val start = time("start_ms") ?: if (kind == Segment.Kind.Credits) return@mapNotNull null else 0L
		Segment(kind, start, end, more = kind == Segment.Kind.Credits && root["post_credits"] is JsonObject)
	}

	/** Without what can't be right for a file this long (timed on another cut, or by mistake). */
	fun plausible(all: List<Segment>, durationMs: Long): List<Segment> = all.filter { s ->
		if (s.kind == Segment.Kind.Credits) s.startMs > durationMs / 2 && s.startMs < durationMs - 5_000 && s.endMs > s.startMs
		else s.endMs < durationMs / 2 && s.endMs - s.startMs in 5_000L..480_000L
	}
}
