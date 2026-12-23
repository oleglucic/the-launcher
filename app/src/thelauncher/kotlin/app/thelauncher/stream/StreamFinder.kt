package app.thelauncher.stream

import android.content.Context
import android.os.SystemClock
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import app.thelauncher.player.Stream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What to play. [imdb] like "tt0133093"; season and episode only for series. */
data class Title(
	val imdb: String,
	val season: Int? = null,
	val episode: Int? = null,
	val minutes: Int? = null,
	/** Two letters; decides which dubs are wrong. */
	val original: String? = null,
) {
	val type: String get() = if (season != null) "series" else "movie"
	val id: String get() = if (season != null) "$imdb:$season:$episode" else imdb
}

/** One way to play a title, as an addon described it. */
data class Candidate(
	val hash: String?,
	val url: String?,
	val name: String,
	val fileName: String?,
	val release: Release,
	val file: RemoteFile? = null,
) {
	/** Tells versions apart without carrying an address around. */
	val key: String get() = hash ?: "link:" + url.hashCode()
	/** The video file's name, for matching subtitles. */
	val videoName: String get() = (file?.name ?: fileName ?: name).substringAfterLast('/')
}

/** [ready] best first. [unprepared]: releases TorBox would have to download first, best first. */
class Found(val ready: List<Candidate>, val unprepared: List<Candidate>, val addonsAnswered: Int)

/**
 * Finds and ranks the ways to play a title: every stream addon of the user at once → what TorBox
 * has ready → what this TV and connection can handle, best first.
 */
class StreamFinder(context: Context, private val torBox: TorBox) {
	private val appContext = context.applicationContext
	private val config = LauncherConfig(appContext)
	/** Addon requests outlive the search that started them, so one hanging addon can't hold it up. */
	private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

	private class Search(val answer: Deferred<Found>, val at: Long)
	private val searches = LinkedHashMap<String, Search>()
	/** Mbit/s and when it was measured. */
	@Volatile private var measured: Pair<Double, Long>? = null

	/** Started when an info page opens or an episode nears its end, so Play has its answer waiting. */
	fun lookAhead(title: Title, measure: Boolean = true) { search(title, measure) }

	suspend fun find(title: Title): Found = search(title, measure = true).await()

	/** TorBox or the addons changed: what was found before says nothing any more. */
	fun forget() = synchronized(searches) { searches.clear() }

	/** Kept for a few minutes, unless it failed or found nothing. */
	@OptIn(ExperimentalCoroutinesApi::class)
	private fun search(title: Title, measure: Boolean): Deferred<Found> = synchronized(searches) {
		val key = title.id + "|" + config.raw("show_all_streams") + "|" + config.streamAddons.hashCode()
		val now = SystemClock.elapsedRealtime()
		searches[key]?.let { old ->
			val useless = old.answer.isCompleted && (old.answer.getCompletionExceptionOrNull() != null || old.answer.getCompleted().ready.isEmpty())
			if (!useless && now - old.at < KEEP_MS) return@synchronized old.answer
		}
		while (searches.size >= 6) searches.remove(searches.keys.first())
		background.async { findNow(title, measure) }.also { searches[key] = Search(it, now) }
	}

	/** Not measured while a film plays: that would take its bandwidth. */
	private suspend fun lineSpeed(measure: Boolean): Double? {
		val last = measured
		if (!measure || last != null && SystemClock.elapsedRealtime() - last.second < SPEED_MS) return last?.first
		return runCatchingUnlessCancelled { torBox.speed() }?.also { measured = it to SystemClock.elapsedRealtime() } ?: last?.first
	}

	private suspend fun findNow(title: Title, measure: Boolean): Found = coroutineScope {
		val started = System.nanoTime()
		val speed = async { lineSpeed(measure) }
		val tv = withContext(Dispatchers.Default) { TvAbilities.read(appContext) }
		val (all, answered) = askAddons(title)
		val showAll = config.raw("show_all_streams") == "on"
		val wanted = all.filter { showAll || !it.release.junk && tv.canShow(it.release) }
		// More than can be asked about: the most promising first.
		val promising = if (wanted.size > MAX_HASHES) Ranking.sort(wanted, tv, measured?.first, title, wanted = Lang.audio(config, title.original)) else wanted
		val hashes = promising.mapNotNull { it.hash }.distinct().take(MAX_HASHES)
		// In parts at the same time: TorBox takes longer the more it's asked at once.
		val files = if (torBox.signedIn) hashes.chunked(100).map { part -> async { torBox.ready(part) } }.awaitAll().fold(emptyMap<String, List<RemoteFile>>()) { a, b -> a + b } else emptyMap()
		Diagnostics.gauge("streams_listed", all.size.toLong())
		val ready = wanted.mapNotNull { c ->
			when {
				c.url != null -> c
				else -> files[c.hash]?.let { list -> Files.pick(list, title.season, title.episode, c.fileName) }?.let { f ->
					// The file's own size, not the whole season's.
					c.copy(file = f, release = c.release.copy(size = f.size.takeIf { it > 0 } ?: c.release.size))
				}
			}
		}
		val mbit = speed.await()
		val languages = Lang.audio(config, title.original)
		Diagnostics.timing("streams_found_ms", (System.nanoTime() - started) / 1_000_000)
		tidyUp()
		mbit?.let { Diagnostics.timing("streams_speed_mbit", it.toLong()) }
		// Links nobody can check come after everything TorBox has confirmed.
		val unchecked = if (torBox.signedIn) ready.count { it.url != null } else 0
		Diagnostics.gauge("streams_unchecked", unchecked.toLong())
		Found(
			ready = Ranking.sort(ready, tv, mbit, title, wanted = languages).let { all -> if (unchecked > 0) all.sortedBy { if (it.url != null) 1 else 0 } else all },
			unprepared = Ranking.sort(wanted.filter { it.hash != null && it.hash !in files && (it.release.seeders ?: 0) >= 5 }, tv, mbit, title, wanted = languages),
			addonsAnswered = answered,
		)
	}

	/** For the player: links are made only when a stream's turn comes. [first]: the version the user picked. */
	fun streams(found: Found, title: Title, first: String? = null): List<Stream> = found.ready.sortedBy { if (it.key == first) 0 else 1 }.take(MAX_TRIES).map { c ->
		Stream(height = c.release.height ?: 0, name = c.videoName, shortestMs = if (c.url != null) shortest(title.minutes) else 0) {
			c.url ?: torBox.link(c.hash!!) { files -> Files.pick(files, title.season, title.episode, c.file?.name ?: c.fileName) }
		}
	}

	/** Setting "Tidy up TorBox": at most once a day, long after the search is done. */
	private fun tidyUp() {
		if (config.raw("torbox_cleanup") != "on") return
		val last = config.raw("torbox_cleaned_at")?.toLongOrNull() ?: 0L
		if (System.currentTimeMillis() - last < 86_400_000L) return
		config.set("torbox_cleaned_at", System.currentTimeMillis().toString())
		background.launch {
			kotlinx.coroutines.delay(60_000)
			runCatching { torBox.cleanUp() }
		}
	}

	private suspend fun askAddons(title: Title): Pair<List<Candidate>, Int> {
		val addons = config.streamAddons
		if (addons.isEmpty()) return emptyList<Candidate>() to 0
		val replies = Channel<List<Candidate>?>(addons.size)
		addons.forEach { manifest ->
			background.launch { replies.send(runCatching { ask(manifest, title) }.onFailure { Diagnostics.count("stream_addon_fail") }.getOrNull()) }
		}
		val out = ArrayList<Candidate>()
		var answered = 0
		val start = System.nanoTime()
		repeat(addons.size) {
			val spent = (System.nanoTime() - start) / 1_000_000
			val wait = (if (out.isEmpty()) PATIENCE_MS else GRACE_MS) - spent
			if (wait <= 0) return@repeat
			withTimeoutOrNull(wait) { replies.receive() }?.let { out += it; answered++ }
		}
		// The same release from several sources: one entry, with what each of them knows about it.
		return out.groupBy { it.hash ?: it.url }.values.map { same ->
			val best = same.firstOrNull { it.fileName != null } ?: same.first()
			if (same.size == 1) best else best.copy(release = best.release.copy(seeders = same.mapNotNull { it.release.seeders }.maxOrNull(), size = best.release.size ?: same.firstNotNullOfOrNull { it.release.size }))
		} to answered
	}

	private suspend fun ask(manifest: String, title: Title): List<Candidate> {
		if (Torznab.isAddress(manifest)) return Torznab.read(Http.get(Torznab.address(manifest, title), timeoutMs = PATIENCE_MS.toInt()), title.imdb)
		val base = manifest.substringBefore("/manifest.json").trimEnd('/')
		val text = Http.get("$base/stream/${title.type}/${title.id.replace(":", "%3A")}.json", timeoutMs = PATIENCE_MS.toInt())
		val streams = (Http.json.parseToJsonElement(text) as? JsonObject)?.get("streams") as? JsonArray ?: return emptyList()
		return streams.mapNotNull { element ->
			val s = element as? JsonObject ?: return@mapNotNull null
			val hints = s["behaviorHints"] as? JsonObject
			// Links that need special headers can't be played by a plain player; skip them.
			val url = s.str("url")?.takeIf { it.startsWith("https://") && hints?.get("proxyHeaders") == null }
			// A link that names its release: TorBox itself says whether that is ready, not the addon.
			val hash = s.str("infoHash")?.lowercase()?.takeIf { TorBox.HASH.matches(it) }
				?: url?.takeIf { torBox.signedIn }?.let { releaseId(it, manifest) }
			if (hash == null && url == null) return@mapNotNull null
			val details = listOfNotNull(s.str("name"), s.str("title"), s.str("description")).joinToString("\n")
			// A direct link to something the debrid service still has to download only plays a "please wait" clip.
			if (hash == null && NOT_READY.containsMatchIn(details)) return@mapNotNull null
			val fileName = hints?.str("filename")
			val name = fileName ?: (s.str("title") ?: s.str("description"))?.lineSequence()?.firstOrNull().orEmpty()
			Candidate(hash, url.takeIf { hash == null }, name, fileName, Release.parse(name, details, hints?.str("videoSize")?.toLongOrNull()))
		}
	}

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

	private suspend fun <T> runCatchingUnlessCancelled(block: suspend () -> T): T? = try {
		block()
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		null
	}

	internal companion object {
		private val ID_IN_LINK = Regex("(?<![0-9a-zA-Z])[0-9a-fA-F]{40}(?![0-9a-zA-Z])")

		/** The release a link stands for, when it says. What's also in the addon's own address is the user's setup, not a release. */
		fun releaseId(link: String, manifest: String): String? =
			ID_IN_LINK.findAll(link).map { it.value }.lastOrNull { !manifest.contains(it, ignoreCase = true) }?.lowercase()

		/** Anything shorter is a "please wait" clip, not the film. */
		fun shortest(minutes: Int?): Long = if (minutes != null && minutes > 0) minutes * 60_000L * 2 / 5 else 120_000L

		/** How addons mark a link that isn't ready: "⏳", "⬇️", "[TB download]", "uncached". */
		val NOT_READY = Regex("\\u23F3|\\u2B07|\\[\\w{2} download]|\\b(?:uncached|not cached)\\b", RegexOption.IGNORE_CASE)
		const val GRACE_MS = 3_000L
		const val PATIENCE_MS = 12_000L
		const val MAX_HASHES = 300
		const val MAX_TRIES = 8
		const val KEEP_MS = 600_000L
		const val SPEED_MS = 300_000L
	}
}

/** Fast and steady first: what the connection can't carry comfortably goes behind everything it can. */
object Ranking {
	/** Without a measurement: enough for ordinary 1080p, not for 4K. */
	private const val UNKNOWN_SPEED = 20.0

	/** [wanted]: languages the sound may be in, when a name says which it is. */
	fun sort(list: List<Candidate>, tv: TvAbilities, mbit: Double?, title: Title, wanted: List<String> = emptyList()): List<Candidate> =
		list.sortedWith(
			compareBy<Candidate> { if (tv.canHear(it.release)) 0 else 1 }
				.thenBy { if (it.release.junk || !tv.canShow(it.release)) 1 else 0 }
				.thenBy { c -> if (wanted.isEmpty() || c.release.languages.isEmpty() || c.release.languages.any { it in wanted }) 0 else 1 }
				.thenByDescending { score(it.release, tv, mbit ?: UNKNOWN_SPEED, title) },
		)

	internal fun score(r: Release, tv: TvAbilities, mbit: Double, title: Title): Double {
		val height = r.height ?: 480
		val minutes = title.minutes?.takeIf { it > 0 } ?: if (title.season != null) 45 else 110
		// No size given: assume a big one, so an unknown never beats a known good fit.
		val need = r.size?.let { it * 8.0 / 1_000_000 / (minutes * 60) } ?: when { height > 1080 -> 60.0; height > 720 -> 12.0; else -> 5.0 }
		val allowed = mbit * if (height > 1080) 0.5 else 0.6
		// Doesn't fit: below everything that does, the lightest first.
		if (need > allowed) return -need
		val picture = when { height > 1080 -> 400.0; height > 720 -> 300.0; height > 480 -> 200.0; else -> 100.0 }
		// Same height: more data looks better, with quickly shrinking returns; tiny files look bad.
		val good = when { height > 1080 -> 25.0; height > 720 -> 8.0; else -> 4.0 } * if (r.codec == "hevc" || r.codec == "av1") 0.7 else 1.0
		val quality = 40.0 * (need / good).coerceAtMost(1.0)
		val hdr = when { !r.hdr -> 0.0; tv.hdr || tv.dolbyVision -> 15.0; else -> -60.0 } // washed-out colours on a non-HDR TV
		// An ordinary 720p copy is a better evening than a scratched 1080p cinema print.
		val odd = if (r.unusual) -220.0 else 0.0
		return 1_000.0 + picture + quality + hdr + odd + r.source * 4.0
	}
}
