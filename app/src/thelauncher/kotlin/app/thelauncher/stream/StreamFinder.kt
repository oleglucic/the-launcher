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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.atomic.AtomicInteger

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
	/** What the usual cut takes; an episode's is only an average, so nothing can be told from it. */
	val usualMinutes: Int? get() = minutes.takeIf { season == null }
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
	internal val wantedFile: String? get() = file?.name ?: fileName
	internal fun pick(files: List<RemoteFile>, title: Title): RemoteFile? = Files.pick(files, title.season, title.episode, wantedFile)
}

/** [ready] best first. [unprepared]: releases TorBox would have to download first, best first. */
class Found(val ready: List<Candidate>, val unprepared: List<Candidate>, val addonsAnswered: Int, val tv: TvAbilities, /** Every source has answered or given up. */ val complete: Boolean = true, /** The line it was sorted for, in Mbit/s. */ val mbit: Double? = null) {
	/** The line is clearly faster or slower than the one this order was made for. */
	internal fun outdated(line: Double): Boolean = mbit == null || line < mbit * 0.8 || line > mbit * 1.25

	/** Something that will really play. [checked]: TorBox could be asked, so a link it knows nothing about isn't sure. */
	internal fun sure(checked: Boolean): Boolean = ready.any { !checked || it.hash != null }
}

/**
 * Finds and ranks the ways to play a title: every stream addon of the user at once → what TorBox
 * has ready → what this TV and connection can handle, best first.
 */
class StreamFinder(context: Context, private val torBox: TorBox) {
	private val appContext = context.applicationContext
	private val config = LauncherConfig(appContext)
	/** Addon requests outlive the search that started them, so one hanging addon can't hold it up. */
	private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

	/** The best so far, better with every source that answers. */
	private class Progress(val found: Found? = null, val done: Boolean = false, val error: Exception? = null)
	private class Search(val at: Long) { val state = MutableStateFlow(Progress()) }
	private val searches = LinkedHashMap<String, Search>()
	/** Mbit/s and when it was measured. */
	@Volatile private var measured: Pair<Double, Long>? = null
	private val prefs = appContext.getSharedPreferences("streams", Context.MODE_PRIVATE)
	private val memory = StreamMemory(app.thelauncher.profile.Profiles.file(appContext, "streams"))
	/** Questions to the sources, still open or just answered: an answer that comes late is kept, not asked for again. */
	private val asked = LinkedHashMap<String, Asked>()
	private class Asked(val reply: Deferred<List<Candidate>>, val at: Long)

	/**
	 * The moment a title is opened, before anything else about it is known: the sources take longest.
	 * Their answers wait for [lookAhead], which knows the running time and language to choose by.
	 */
	fun headStart(title: Title) {
		background.launch {
			if (memory.read(key(title)).size >= ENOUGH) return@launch // Play only needs TorBox's word
			facts(title)
			config.streamAddons.forEach { reply(it, title) }
		}
	}

	/** What's really in the files, unless switched off. */
	private fun facts(title: Title): Deferred<TitleFacts>? =
		if (config.raw("file_facts") == "off" || config.streamAddons.isEmpty() || !title.imdb.startsWith("tt")) null else RemuxDb.ask(title.id)

	/** The number goes up when releases are described better than before: what was remembered is then asked for again. */
	private fun key(title: Title) = "4|" + title.id + "|" + config.raw("file_facts") + "|" + config.raw("film_cut") + "|" + config.raw("show_all_streams") + "|" + config.streamAddons.hashCode()

	/** Started when an info page has loaded or an episode nears its end, so Play has its answer waiting. */
	fun lookAhead(title: Title, measure: Boolean = true) {
		val search = search(title, measure)
		val going = follow(search)
		background.launch {
			var warmed: String? = null
			fit(search, title)
			going.collect { found ->
				val best = found.ready.firstOrNull() ?: return@collect
				if (best.hash == null || best.key == warmed) return@collect
				warmed = best.key
				runCatchingUnlessCancelled { torBox.warm(best.hash, best.wantedFile) { files -> best.pick(files, title) } }
			}
		}
	}

	/**
	 * For Play: the best that's ready at this moment. Waits only while there is nothing sure: an addon's own link
	 * is often a short "not ready yet" clip, so with TorBox it counts only when nobody has anything better.
	 */
	suspend fun find(title: Title): Found {
		val search = search(title, measure = true)
		val state = search.state
		withTimeoutOrNull(PATIENCE_MS) { state.first { it.done || it.found?.sure(torBox.signedIn) == true } }
		fit(search, title)
		val now = state.value
		return now.found ?: throw (now.error ?: java.io.IOException("No source has answered"))
	}

	/** The best there is after [patience] or when all have answered, for a badge: the line isn't measured for it. */
	suspend fun peek(title: Title, patience: Long): Found? {
		var last: Found? = null
		withTimeoutOrNull(patience) { follow(search(title, measure = false)).collect { last = it } }
		return last
	}

	/** What's known now, and again each time a source adds to it, until all have answered. */
	fun updates(title: Title): Flow<Found> = flow {
		val search = search(title, measure = true)
		fit(search, title)
		emitAll(follow(search))
	}

	/** A film has shown another speed since this was found: the same versions in the order for the line as it is now. */
	private suspend fun fit(search: Search, title: Title) {
		val now = search.state.value
		val found = now.found ?: return
		val line = knownSpeed() ?: return
		if (!found.outdated(line)) return
		val better = withContext(Dispatchers.Default) { sorted(found, title, line) }
		// If a source answered meanwhile, that was sorted for this line already.
		if (search.state.compareAndSet(now, Progress(better, now.done, now.error))) Diagnostics.count("streams_sorted_again")
	}

	private fun follow(search: Search): Flow<Found> = search.state.transformWhile { p ->
		p.found?.let { emit(it) }
		!p.done
	}

	/** TorBox or the addons changed: what was found before says nothing any more. */
	fun forget() {
		synchronized(searches) { searches.clear() }
		synchronized(asked) { asked.clear() }
		background.launch { memory.clear() }
	}

	/** Kept for a few minutes, unless it failed or found nothing. */
	private fun search(title: Title, measure: Boolean): Search = synchronized(searches) {
		val key = key(title)
		val now = SystemClock.elapsedRealtime()
		searches[key]?.let { old ->
			val p = old.state.value
			if (now - old.at < KEEP_MS && !(p.done && p.found?.ready.isNullOrEmpty())) return@synchronized old
		}
		while (searches.size >= 6) searches.remove(searches.keys.first())
		Search(now).also { s ->
			searches[key] = s
			background.launch {
				try {
					val quick = fromMemory(title, key)
					if (quick != null) {
						s.state.value = Progress(quick)
						// Then everyone is asked again, for what's new; the page has its moment first.
						delay(REFRESH_AFTER_MS)
					}
					listen(s, title, measure && quick == null, key)
				} catch (e: Exception) {
					// What was found until now still plays.
					s.state.value = Progress(s.state.value.found, done = true, error = e)
				}
			}
		}
	}

	/** Asks everyone at once and ranks again with every answer: nobody is waited for, nobody is left out. */
	private suspend fun listen(search: Search, title: Title, measure: Boolean, key: String) = coroutineScope {
		val started = System.nanoTime()
		fun ms() = (System.nanoTime() - started) / 1_000_000
		// On its own, so a slow measurement never holds up an answer.
		val speed = background.async { lineSpeed(measure) }
		val addons = config.streamAddons
		val lists = arrayOfNulls<List<Candidate>>(addons.size)
		var known = TitleFacts.NONE
		val facts = facts(title)
		val open = AtomicInteger(addons.size + if (facts != null) 1 else 0)
		val news = Channel<Unit>(Channel.CONFLATED)
		addons.forEachIndexed { i, manifest ->
			launch {
				val answer = withTimeoutOrNull(LATEST_MS + 5_000L) { runCatchingUnlessCancelled { reply(manifest, title).await() } }
				synchronized(lists) { lists[i] = answer }
				open.decrementAndGet()
				news.trySend(Unit)
			}
		}
		if (facts != null) launch {
			val answer = withTimeoutOrNull(FACTS_MS) { runCatchingUnlessCancelled { facts.await() } }
			synchronized(lists) { if (answer != null) known = answer }
			open.decrementAndGet()
			news.trySend(Unit)
		}
		val checked = Checked()
		var best: String? = null
		var timed = false
		while (true) {
			if (open.get() > 0) {
				news.receive()
				delay(TOGETHER_MS) // answers that come close together are read together
				news.tryReceive()
			}
			val done = open.get() == 0
			val answers = synchronized(lists) { lists.filterNotNull() }
			val all = merge(answers.flatten())
			if (all.isEmpty() && !done) continue
			if (done) Diagnostics.gauge("streams_listed", all.size.toLong())
			val found = try {
				rank(all, answers.size, title, speed, synchronized(lists) { known }, checked, done)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				if (done) throw e
				continue
			}
			// What was remembered stays until something has really been found.
			if (found.ready.isEmpty() && !done && search.state.value.found?.ready?.isNotEmpty() == true) continue
			search.state.value = Progress(found, done)
			val first = found.ready.firstOrNull()?.key
			if (first != null && !timed) { timed = true; Diagnostics.timing("streams_found_ms", ms()) }
			if (best != null && first != best) Diagnostics.count("streams_better_later")
			best = first ?: best
			if (!done) continue
			Diagnostics.timing("streams_all_ms", ms())
			tidyUp()
			if (found.ready.isNotEmpty() && synchronized(searches) { searches[key] === search }) memory.write(key, found.ready + found.unprepared)
			break
		}
	}

	/** The releases the sources named last time, as long as TorBox still has some of them ready. */
	private suspend fun fromMemory(title: Title, key: String): Found? {
		if (!torBox.signedIn) return null
		val known = memory.read(key).ifEmpty { return null }
		return try {
			val started = System.nanoTime()
			val found = coroutineScope { rank(known, 1, title, async { knownSpeed() }, TitleFacts.NONE, Checked(), complete = false) }.takeIf { it.ready.size >= ENOUGH } ?: return null
			Diagnostics.timing("streams_memory_ms", (System.nanoTime() - started) / 1_000_000)
			found
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			null
		}
	}

	/** Not measured while a film plays: that would take its bandwidth. */
	private suspend fun lineSpeed(measure: Boolean): Double? {
		val last = measured
		// A film has shown it not long ago: a test of two seconds knows less.
		if (System.currentTimeMillis() - prefs.getLong(KEY_SEEN_AT, 0) in 0 until SEEN_MS) return knownSpeed()
		if (!measure || last != null && SystemClock.elapsedRealtime() - last.second < SPEED_MS) return last?.first
		return runCatchingUnlessCancelled { torBox.speed() }?.also {
			measured = it to SystemClock.elapsedRealtime()
			prefs.edit().putFloat(KEY_SPEED, it.toFloat()).putLong(KEY_SPEED_AT, System.currentTimeMillis()).apply()
		} ?: last?.first
	}

	/**
	 * What the player saw while a film loaded. Not [sure]: only its best moment, which counts when it's far
	 * above what was seen before, so that one slow evening isn't held against a fast line.
	 */
	fun saw(mbit: Double, sure: Boolean) {
		if (!sure) {
			if (mbit > 3 * (knownSpeed() ?: return)) prefs.edit().remove(KEY_SEEN_AT).apply()
			return
		}
		val now = System.currentTimeMillis()
		measured = mbit to SystemClock.elapsedRealtime()
		prefs.edit().putFloat(KEY_SPEED, mbit.toFloat()).putLong(KEY_SPEED_AT, now).putLong(KEY_SEEN_AT, now).apply()
	}

	/** The same versions, best first for a line this fast. */
	fun sorted(found: Found, title: Title, mbit: Double): Found {
		val all = Ranking.sort(found.ready, found.tv, mbit, title, Lang.audio(config, title.original), config.raw("film_cut") == "extended")
		return Found(if (torBox.signedIn) all.sortedBy { if (it.url != null) 1 else 0 } else all, found.unprepared, found.addonsAnswered, found.tv, found.complete, mbit)
	}

	/** What is known about the line by now, in Mbit/s. */
	val line: Double? get() = knownSpeed()

	/** The last reading, also from before a restart: good enough to choose by, so nobody waits for a new one. */
	private fun knownSpeed(): Double? = measured?.first
		?: prefs.getFloat(KEY_SPEED, 0f).toDouble().takeIf { it > 0 && System.currentTimeMillis() - prefs.getLong(KEY_SPEED_AT, 0) < SPEED_KEEP_MS }

	/** What TorBox has said during one search, so no release is asked about twice. */
	private class Checked {
		val asked = HashSet<String>()
		val files = HashMap<String, List<RemoteFile>>()
	}

	private suspend fun rank(all: List<Candidate>, answered: Int, title: Title, speed: Deferred<Double?>, facts: TitleFacts, checked: Checked, complete: Boolean): Found = coroutineScope {
		val tv = withContext(Dispatchers.Default) { TvAbilities.read(appContext) }
		val showAll = config.raw("show_all_streams") == "on"
		val languages = Lang.audio(config, title.original)
		val described = if (facts.size == 0) all else all.map { c -> facts.of(c.hash, c.fileName, null)?.let { c.copy(release = it.on(c.release, languages)) } ?: c }
		val longCut = config.raw("film_cut") == "extended"
		val wanted = described.filter { showAll || !it.release.junk && tv.canShow(it.release) }
		// More than can be asked about: the most promising first.
		val promising = if (wanted.size > MAX_HASHES) Ranking.sort(wanted, tv, knownSpeed(), title, languages, longCut) else wanted
		val hashes = promising.mapNotNull { it.hash }.distinct().take(MAX_HASHES).filter { it !in checked.asked }
		// In parts at the same time: TorBox takes longer the more it's asked at once.
		val asking = System.nanoTime()
		if (torBox.signedIn && hashes.isNotEmpty()) {
			hashes.chunked(100).map { part -> async { torBox.ready(part) } }.awaitAll().forEach { checked.files += it }
			checked.asked += hashes
			Diagnostics.timing("streams_check_ms", (System.nanoTime() - asking) / 1_000_000)
		}
		val files = checked.files
		val sorting = System.nanoTime()
		val ready = wanted.mapNotNull { c ->
			when {
				c.url != null -> c
				else -> files[c.hash]?.let { list -> Files.pick(list, title.season, title.episode, c.fileName) }?.let { f ->
					// The file's own size, not the whole season's.
					val sized = c.release.copy(size = f.size.takeIf { it > 0 } ?: c.release.size)
					c.copy(file = f, release = facts.of(c.hash, f.name, f.size)?.on(sized, languages) ?: fromFileName(sized, f.name))
				}
			}
		}
			// Only now it's certain which file it is, and what's in it.
			.filter { showAll || !it.release.junk && tv.canShow(it.release) }
		if (ready.isNotEmpty()) Diagnostics.gauge("streams_known_percent", ready.count { it.release.known } * 100L / ready.size)
		val sorted = System.nanoTime() - sorting
		val mbit = knownSpeed() ?: withTimeoutOrNull(SPEED_WAIT_MS) { speed.await() }
		val again = System.nanoTime()
		mbit?.let { Diagnostics.timing("streams_speed_mbit", it.toLong()) }
		// Links nobody can check come after everything TorBox has confirmed.
		val unchecked = if (torBox.signedIn) ready.count { it.url != null } else 0
		Diagnostics.gauge("streams_unchecked", unchecked.toLong())
		Found(
			ready = Ranking.sort(ready, tv, mbit, title, languages, longCut).let { all -> if (unchecked > 0) all.sortedBy { if (it.url != null) 1 else 0 } else all },
			unprepared = Ranking.sort(wanted.filter { it.hash != null && it.hash !in files && (it.release.seeders ?: 0) >= 5 }, tv, mbit, title, languages, longCut),
			addonsAnswered = answered,
			tv = tv,
			complete = complete,
			mbit = mbit,
		).also { Diagnostics.timing("streams_sort_ms", (sorted + System.nanoTime() - again) / 1_000_000) }
	}

	/** A source often says less than the file's own name. Read only when something that matters is missing. */
	private fun fromFileName(r: Release, name: String): Release =
		if (r.known || r.height != null && r.audio.isNotEmpty()) r else r.with(Release.parse(name.substringAfterLast('/')))

	/**
	 * For the player: links are made only when a stream's turn comes. [first]: the version the user picked.
	 * [length]: of the version watched last time, in minutes; going on in another cut would land in another scene.
	 */
	fun streams(found: Found, title: Title, first: String? = null, length: Int? = null): List<Stream> {
		fun long(c: Candidate) = c.release.longer(title.usualMinutes)
		fun good(c: Candidate) = found.tv.canHear(c.release) && found.tv.canShow(c.release) && !c.release.junk
		val before = title.usualMinutes?.let { usual -> length?.let { Release.isLonger(it, usual) } }
		val lead = found.ready.firstOrNull { it.key == first }
			?: before?.let { b -> found.ready.firstOrNull { long(it) == b && good(it) } }
			?: found.ready.firstOrNull() ?: return emptyList()
		// When it fails, the next one goes on at the same place: the same cut first.
		return found.ready.sortedBy { if (it === lead) 0 else if (long(it) == long(lead) && good(it)) 1 else 2 }.take(MAX_TRIES).map { c ->
			Stream(height = c.release.height ?: 0, name = c.videoName, shortestMs = if (c.url != null) shortest(title.minutes) else 0, key = c.key, release = c.release, long = long(c)) {
				c.url ?: torBox.link(c.hash!!, c.wantedFile) { files -> c.pick(files, title) }
			}
		}
	}

	/** Setting "Tidy up TorBox": at most once a day, long after the search is done. */
	private fun tidyUp() {
		if (config.raw("torbox_cleanup") != "on") return
		val last = config.raw("torbox_cleaned_at")?.toLongOrNull() ?: 0L
		if (System.currentTimeMillis() - last < 86_400_000L) return
		config.set("torbox_cleaned_at", System.currentTimeMillis().toString())
		background.launch {
			delay(60_000)
			runCatching { torBox.cleanUp() }
		}
	}

	/** The same release from several sources: one entry, with what each of them knows about it. */
	private fun merge(all: List<Candidate>): List<Candidate> = all.groupBy { it.hash ?: it.url }.values.map { same ->
		val best = same.firstOrNull { it.fileName != null } ?: same.first()
		if (same.size == 1) best else best.copy(release = same.filter { it !== best }.fold(best.release) { r, c -> r.with(c.release) })
	}

	@OptIn(ExperimentalCoroutinesApi::class)
	private fun reply(manifest: String, title: Title): Deferred<List<Candidate>> = synchronized(asked) {
		val key = manifest + "|" + title.id
		val now = SystemClock.elapsedRealtime()
		asked[key]?.takeIf { now - it.at < KEEP_MS && (!it.reply.isCompleted || it.reply.getCompletionExceptionOrNull() == null && it.reply.getCompleted().isNotEmpty()) }?.let { return it.reply }
		asked.values.removeAll { now - it.at >= KEEP_MS }
		while (asked.size >= 12) asked.remove(asked.keys.first())
		background.async {
			val started = System.nanoTime()
			try {
				ask(manifest, title).also { Diagnostics.timing("streams_source_ms", (System.nanoTime() - started) / 1_000_000) }
			} catch (e: Exception) {
				Diagnostics.count("stream_addon_fail")
				throw e
			}
		}.also { asked[key] = Asked(it, now) }
	}

	private suspend fun ask(manifest: String, title: Title): List<Candidate> {
		if (Torznab.isAddress(manifest)) return Torznab.read(Http.get(Torznab.address(manifest, title), timeoutMs = LATEST_MS), title.imdb)
		val base = manifest.substringBefore("/manifest.json").trimEnd('/')
		val text = Http.get("$base/stream/${title.type}/${title.id.replace(":", "%3A")}.json", timeoutMs = LATEST_MS)
		val streams = (Http.json.parseToJsonElement(text) as? JsonObject)?.get("streams") as? JsonArray ?: return emptyList()
		// Reading hundreds of names takes a slow TV a while: on all its cores.
		return coroutineScope { streams.chunked(50).map { part -> async(Dispatchers.Default) { part.mapNotNull { candidate(it, manifest) } } }.awaitAll().flatten() }
	}

	private fun candidate(element: kotlinx.serialization.json.JsonElement, manifest: String): Candidate? {
		val s = element as? JsonObject ?: return null
		val hints = s["behaviorHints"] as? JsonObject
		// Links that need special headers can't be played by a plain player; skip them.
		val url = s.str("url")?.takeIf { it.startsWith("https://") && hints?.get("proxyHeaders") == null }
		// A link that names its release: TorBox itself says whether that is ready, not the addon.
		val hash = s.str("infoHash")?.lowercase()?.takeIf { TorBox.HASH.matches(it) }
			?: url?.takeIf { torBox.signedIn }?.let { releaseId(it, manifest) }
		if (hash == null && url == null) return null
		val details = listOfNotNull(s.str("name"), s.str("title"), s.str("description")).joinToString("\n")
		// A direct link to something the debrid service still has to download only plays a "please wait" clip.
		if (hash == null && NOT_READY.containsMatchIn(details)) return null
		val fileName = hints?.str("filename")
		val name = fileName ?: (s.str("title") ?: s.str("description"))?.lineSequence()?.firstOrNull().orEmpty()
		return Candidate(hash, url.takeIf { hash == null }, name, fileName, Release.parse(name, details, hints?.str("videoSize")?.toLongOrNull()))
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
		/** Answers this close together are one step. */
		const val TOGETHER_MS = 300L
		const val FACTS_MS = 12_000L
		const val SPEED_WAIT_MS = 4_000L
		/** How long a film waits when nobody has answered yet. */
		const val PATIENCE_MS = 20_000L
		/** A source that searches the web itself can need this long for a title it hasn't seen before. */
		const val LATEST_MS = 60_000
		/** Fewer ready releases than this in the memory: ask the sources first. */
		const val ENOUGH = 3
		const val REFRESH_AFTER_MS = 2_000L
		const val SPEED_KEEP_MS = 7 * 86_400_000L
		const val KEY_SPEED = "speed"
		const val KEY_SPEED_AT = "speed_at"
		/** When a film itself showed the speed. */
		const val KEY_SEEN_AT = "speed_seen_at"
		const val SEEN_MS = 3 * 3_600_000L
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
	private const val OTHER_CUT = -500.0

	/** Worth a change while the film runs: a sharper picture, living colours, or real sound instead of stereo. Not a bigger file. */
	fun worthSwitching(now: Release, better: Release, tv: TvAbilities): Boolean {
		val a = now.height ?: return false
		val b = better.height ?: return false
		val gain = sound(better, tv) - sound(now, tv)
		// Colours never at the price of the sound.
		return b > a || b == a && (gain >= 20 || gain > -20 && inColour(better, tv) && !inColour(now, tv))
	}

	/** HDR that this TV really shows as HDR. */
	private fun inColour(r: Release, tv: TvAbilities) = r.hdr && (r.dolbyVision && tv.dolbyVision || tv.hdr && !r.dolbyVisionOnly)

	/** [wanted]: languages the sound may be in, when a name says which it is. */
	fun sort(list: List<Candidate>, tv: TvAbilities, mbit: Double?, title: Title, wanted: List<String> = emptyList(), longCut: Boolean = false): List<Candidate> =
		// Each one is judged once, not again for every comparison.
		list.map { c ->
			val r = c.release
			val behind = (if (tv.canHear(r)) 0 else 4) + (if (r.junk || !tv.canShow(r)) 2 else 0) +
				(if (wanted.isEmpty() || r.languages.isEmpty() || r.languages.any { it in wanted }) 0 else 1)
			// The other cut only when it's much sharper: nobody should get an hour more of a film without asking.
			val cut = if (r.longer(title.usualMinutes) == longCut) 0.0 else OTHER_CUT
			Triple(c, behind, score(r, tv, mbit ?: UNKNOWN_SPEED, title) + cut)
		}.sortedWith(compareBy<Triple<Candidate, Int, Double>> { it.second }.thenByDescending { it.third }).map { it.first }

	internal fun score(r: Release, tv: TvAbilities, mbit: Double, title: Title): Double {
		val height = r.height ?: 480
		val minutes = title.minutes?.takeIf { it > 0 } ?: if (title.season != null) 45 else 110
		// No size given: assume a big one, so an unknown never beats a known good fit.
		val need = r.size?.let { it * 8.0 / 1_000_000 / (minutes * 60) } ?: when { height > 1080 -> 60.0; height > 720 -> 12.0; else -> 5.0 }
		val allowed = mbit * if (height > 1080) 0.5 else 0.6
		// Doesn't fit: below everything that does, the lightest first.
		if (need > allowed) return -need
		// Everything below together stays under one step of this: none of it costs a step in sharpness.
		val picture = when { height > 1080 -> 1_000.0; height > 720 -> 750.0; height > 480 -> 500.0; else -> 250.0 }
		// Same height: more data looks better, with quickly shrinking returns; tiny files look bad.
		val good = when { height > 1080 -> 25.0; height > 720 -> 8.0; else -> 4.0 } * if (r.codec == "hevc" || r.codec == "av1") 0.7 else 1.0
		val quality = 40.0 * (need / good).coerceAtMost(1.0)
		// Living colours are worth more than a bigger file, but HDR needs data: in viewing tests (LIVE, University of
		// Texas, arXiv 2304.13162 and 2505.21831) starved HDR lost to ordinary colours, about here.
		val (starved, enough) = when { height > 1080 -> 6.0 to 14.0; height > 720 -> 3.0 to 6.0; else -> 2.0 to 4.0 }
		val fed = ((need - starved) / (enough - starved)).coerceIn(0.0, 1.0)
		val hdr = when { !r.hdr -> 0.0; r.dolbyVision && tv.dolbyVision -> 50.0 * fed; tv.hdr || tv.dolbyVision -> 45.0 * fed; else -> -60.0 } // washed-out colours on a non-HDR TV
		// An ordinary 720p copy is a better evening than a scratched 1080p cinema print.
		val odd = if (r.unusual) -500.0 else 0.0
		// 4K surely without HDR on a TV that has it: collectors rather take 1080p in full colour, and so do we. It stays above plain 1080p.
		val flat = if (height > 1080 && r.known && !r.hdr && tv.hdr) -220.0 else 0.0
		val repute = when { r.repute > 0 -> 20.0; r.repute < 0 -> -60.0; else -> 0.0 }
		return 1_000.0 + picture + quality + hdr + sound(r, tv) + odd + flat + repute + r.source * 4.0
	}

	/** What comes out of this TV or its speakers, not what's in the file. */
	internal fun sound(r: Release, tv: TvAbilities): Double {
		if (!tv.canHear(r)) return 0.0
		val best = listOf("truehd", "dts").filter { it in r.audio }
		return when {
			r.atmos && tv.hearsAtmos(if ("truehd" in r.audio) "truehd" else "eac3") -> 45.0
			best.any(tv::plays) -> 35.0
			r.channels != null -> 30.0
			// Dolby Digital in a name without a number is nearly always 5.1.
			!r.known && ("eac3" in r.audio || "ac3" in r.audio) -> 22.0
			// Nothing said: probably stereo, or someone forgot to write it.
			!r.known && r.audio.isEmpty() -> 8.0
			else -> 0.0
		}
	}
}
