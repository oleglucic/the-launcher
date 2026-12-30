package app.thelauncher.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.Repos
import app.thelauncher.stream.FileHash
import app.thelauncher.stream.Lang
import app.thelauncher.stream.OnlineSubtitle
import app.thelauncher.stream.SubtitleFinder
import app.thelauncher.stream.SubtitleSync
import app.thelauncher.stream.Title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.TreeSet

/**
 * Picks subtitles: from the file first, then online, then the same in English. Shown only when they're
 * needed, unless the settings or the user say otherwise. Online ones are drawn by the player
 * screen from [at], which is what makes their timing adjustable.
 * [choice]: what was picked by hand for the episode before.
 */
@OptIn(UnstableApi::class)
class PlayerSubtitles(private val context: Context, private val scope: CoroutineScope, private val title: Title?, choice: String? = null) {
	private val config = LauncherConfig(context)
	private val wanted = Lang.subtitles(config)
	private var mode = if (choice == OFF) "off" else config.subtitleMode
	/** The language picked by hand (or [OFF]); goes on for the next stream and the next episode. */
	var choice: String? = choice
		private set
	/** In the order the user is likely to want them. */
	val languages: List<String> = (Lang.withRelatives(wanted) + "en").distinct()

	/** Found online in every language, the user's own first, best fit first. Looked up for every film once it runs. */
	var online by mutableStateOf<List<OnlineSubtitle>>(emptyList())
		private set
	/** The downloaded one on screen. */
	var shown by mutableStateOf<OnlineSubtitle?>(null)
		private set
	/** Positive: later. */
	var offsetMs by mutableLongStateOf(0L)
		private set
	var scale by mutableFloatStateOf(config.subtitleScale)
		private set
	/** A subtitle in the file is only read for its timing, not shown. */
	var quiet by mutableStateOf(false)
		private set
	private var cues: List<CuesWithTiming> = emptyList()

	/** What stands on the screen now. */
	internal var lines by mutableStateOf<List<Spoken>>(emptyList())
		private set
	/** Pictures (PGS), or more at once than people say: the way the player itself draws them. */
	var asFile by mutableStateOf(false)
		private set
	/** Captions are on in Android's own settings: that look wins. Or ours couldn't be drawn. */
	var tvLook by mutableStateOf(context.getSystemService(android.view.accessibility.CaptioningManager::class.java)?.isEnabled == true)
	/** Every voice looks the way it sounds. Off: every line is an ordinary one. */
	var living by mutableStateOf(config.livingSubtitles)
		private set
	/** The size is being chosen: a line has to be there to see it. */
	var sizing by mutableStateOf(false)
	private var said: List<Heard> = emptyList()
	private var forced = false
	private var habit = Habit()
	/** The last one of [cues] that was put on the screen. */
	private var last: List<Cue>? = null
	/** Everything found, in any language: one of them may have the right timing. */
	private var everything: List<OnlineSubtitle> = emptyList()
	/** Set by [SubtitleSync]: how the downloaded one has to move to fit this file. */
	private var ratio = 1.0
	private var autoMs = 0L
	private val heard = TreeSet<Long>()
	private var aligning: Job? = null
	private var searchedFor: Stream? = null
	private var decidedFor: Stream? = null
	private var search: Deferred<List<OnlineSubtitle>>? = null
	private var working: Job? = null

	/** Decides once per stream; what the user picked by hand stays. */
	fun tracksChanged(session: PlayerSession, tracks: Tracks) {
		if (tracks.isEmpty || decidedFor === session.stream) return
		decidedFor = session.stream
		// After the start, which needs the connection for itself: the subtitle panel is then complete at once.
		scope.launch { delay(LOOK_AFTER_MS); load(session) }
		if (mode == "off") return file(session, null)
		shown?.let { kept ->
			// Another file: the same words, perhaps at other times.
			stopWork()
			aligning = scope.launch { load(session); align(session, kept) }
			return
		}
		val audio = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
			?.let { g -> (0 until g.length).firstOrNull(g::isTrackSelected)?.let { Lang.of(g.getTrackFormat(it).language) } }
			?: title?.original ?: "en" // a file that doesn't say is nearly always the original
		val chosen = choice
		if (chosen == null && mode == "auto" && Lang.same(audio, wanted)) return file(session, null)
		val mine = if (chosen != null) listOf(chosen) else Lang.withRelatives(wanted)
		inFile(tracks, mine)?.let { return file(session, it) }
		// Meanwhile the file's own subtitles, unseen, show when people speak: see [align].
		listen(session, tracks)
		val english = if (mode == "always" || !Lang.same(audio, "en")) inFile(tracks, listOf("en")) else null
		stopWork()
		working = scope.launch {
			val list = load(session)
			val best = mine.firstNotNullOfOrNull { l -> list.firstOrNull { it.language == l } }
			when {
				best != null && download(session, best) -> Unit
				english != null -> file(session, english)
				Lang.same(audio, "en") || list.firstOrNull { it.language == "en" }?.let { download(session, it) } != true -> { Diagnostics.count("subtitle_none"); file(session, null) }
			}
		}
	}

	/** Fills [online] (the list in the subtitle panel). */
	fun look(session: PlayerSession) { scope.launch { load(session) } }

	fun turnOff(session: PlayerSession) { mode = "off"; choice = OFF; stopWork(); shown = null; file(session, null) }

	/** Only the language matters to people: the file's own first, else the online one that fits best. */
	fun pick(session: PlayerSession, language: String) {
		Diagnostics.count("subtitle_pick:$language")
		chose(language)
		inFile(session.tracks, listOf(language), single = online.none { it.language == language })?.let {
			shown = null
			return file(session, it)
		}
		working = scope.launch { online.filter { it.language == language }.take(3).any { download(session, it) } }
	}

	fun pickInFile(session: PlayerSession, override: TrackSelectionOverride, language: String) { Diagnostics.count("subtitle_pick_version"); chose(language); shown = null; file(session, override) }

	private fun chose(language: String) {
		if (mode == "off") mode = "always"
		choice = language
		stopWork()
	}

	fun pickOnline(session: PlayerSession, subtitle: OnlineSubtitle) {
		Diagnostics.count("subtitle_pick_version")
		chose(subtitle.language)
		working = scope.launch { download(session, subtitle) }
	}

	private fun stopWork() { working?.cancel(); aligning?.cancel() }

	/** By hand: the automatic timing wasn't good enough. */
	fun move(ms: Long) {
		if (offsetMs == 0L) Diagnostics.count("subtitle_moved_by_hand")
		offsetMs += ms
	}

	fun nextSize() {
		val sizes = LauncherConfig.SUBTITLE_SIZES
		config.set("subtitle_size", sizes[(sizes.indexOf(size) + 1) % sizes.size])
		scale = config.subtitleScale
	}
	fun switchLiving() {
		living = !living
		config.set("living_subtitles", if (living) "on" else "off")
		Diagnostics.count("setting:living_subtitles")
		lines = look()
	}

	/** Decides once what each line is. */
	private fun say(now: List<Cue>, forced: Boolean) {
		asFile = now.any { it.text == null && it.bitmap != null } || now.size > TOGETHER
		said = if (asFile || tvLook) emptyList() else now.mapNotNull { it.heard() }
		this.forced = forced
		lines = look()
		lines.forEach { Diagnostics.count("subtitle_kind:" + it.voice.key) }
	}

	private fun look(): List<Spoken> = said.mapNotNull {
		if (living) Voices.read(it, forced, habit.leaningMeansNothing, habit.bracketsMeanNothing) else Voices.calm(it)
	}

	private fun silence() { last = null; if (said.isNotEmpty() || asFile) say(emptyList(), false) }

	/** Shows what belongs to [positionMs] and says how long to wait before asking again. */
	fun follow(positionMs: Long): Long {
		val now = at(positionMs)
		if (now !== last) { last = now; say(now, false) }
		val us = place(positionMs)
		val next = following(us)?.startTimeUs ?: Long.MAX_VALUE
		val end = current(us)?.endTimeUs?.takeIf { it != C.TIME_UNSET && it > us } ?: Long.MAX_VALUE
		return ((minOf(next, end) - us) / 1000).coerceIn(16, 100)
	}

	/** For tests over adb: these lines, over whatever plays. */
	fun test(session: PlayerSession, text: String) {
		cues = SubripParser().let { p -> buildList<CuesWithTiming> { p.parse(text.toByteArray(), SubtitleParser.OutputOptions.allCues()) { add(it) } }.sortedBy { it.startTimeUs } }
		learn()
		shown = OnlineSubtitle("", "en", "test", exact = true)
		file(session, null)
	}

	/** The whole file is there: how it is used to write is known before the first line. */
	private fun learn() { habit = Habit().also { h -> cues.forEach { c -> c.cues.forEach { it.heard()?.let(h::add) } } } }

	/** Follows [scale], so the row that says it changes with it. */
	val size: String get() = scale.let { config.raw("subtitle_size") }?.takeIf { it in LauncherConfig.SUBTITLE_SIZES } ?: "normal"

	/** What to draw at [positionMs]. */
	fun at(positionMs: Long): List<Cue> {
		val us = place(positionMs)
		val cue = current(us) ?: return emptyList()
		return if (cue.endTimeUs == C.TIME_UNSET || us < cue.endTimeUs) cue.cues else emptyList()
	}

	private fun place(positionMs: Long) = ((positionMs - offsetMs - autoMs) / ratio * 1000).toLong()
	/** The first one that starts after [us] is at this place or behind it. */
	private fun after(us: Long) = -cues.binarySearch { if (it.startTimeUs <= us) -1 else 1 } - 1
	private fun current(us: Long) = cues.getOrNull(after(us) - 1)
	private fun following(us: Long) = cues.getOrNull(after(us))

	/** The best of the file's own in the first of [languages] it has. [single]: also lines only for foreign parts. */
	private fun inFile(tracks: Tracks, languages: List<String>, single: Boolean = false): TrackSelectionOverride? = languages.firstNotNullOfOrNull { l ->
		best(tracks) { f -> Lang.of(f.language).orEmpty() == l && (single || TrackNames.rank(f) < TrackNames.FORCED_RANK) }
	}

	private fun best(tracks: Tracks, fits: (Format) -> Boolean): TrackSelectionOverride? =
		tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
			.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) && fits(g.getTrackFormat(it)) }.map { g to it } }
			.minByOrNull { (g, i) -> TrackNames.rank(g.getTrackFormat(i)) }
			?.let { (g, i) -> TrackSelectionOverride(g.mediaTrackGroup, i) }

	/** null: nothing from the file, except "forced" lines (a foreign sentence in the film) when subtitles aren't off. */
	private fun file(session: PlayerSession, override: TrackSelectionOverride?, unseen: Boolean = false) {
		quiet = unseen
		if (shown == null) { habit = Habit(); silence() }
		val p = session.player ?: return
		p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
			.clearOverridesOfType(C.TRACK_TYPE_TEXT)
			.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, override == null && (mode == "off" || shown != null))
			.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
			.apply { override?.let { setOverrideForType(it) } }
			.build()
	}

	private suspend fun load(session: PlayerSession): List<OnlineSubtitle> {
		val title = title ?: return emptyList()
		if (searchedFor !== session.stream) { search = null; searchedFor = session.stream }
		val asked = search ?: scope.async(Dispatchers.IO) {
			try {
				// Two short reads; services then know which subtitles were made for this very file.
				val file = session.address?.let { withTimeoutOrNull(5_000) { runCatching { FileHash.of(it) }.getOrNull() } }
				Repos.subtitles(context).find(title, file)
			} catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
		}.also { search = it }
		val all = asked.await()
		if (all.isEmpty()) search = null // ask again next time
		everything = all
		val list = SubtitleFinder.sort(all, session.streamName)
			.sortedBy { s -> languages.indexOf(s.language).let { if (it < 0) languages.size else it } }
		online = list
		return list
	}

	private suspend fun download(session: PlayerSession, subtitle: OnlineSubtitle): Boolean = try {
		val parsed = read(subtitle)
		if (parsed.isEmpty()) error("empty")
		cues = parsed
		learn()
		silence()
		offsetMs = 0
		autoMs = 0
		ratio = 1.0
		shown = subtitle
		aligning?.cancel()
		aligning = scope.launch { align(session, subtitle) }
		Diagnostics.count("subtitle_online")
		true
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		Diagnostics.count("subtitle_download_fail")
		false
	}

	private suspend fun read(subtitle: OnlineSubtitle): List<CuesWithTiming> = withContext(Dispatchers.IO) {
		val text = Repos.subtitles(context).load(subtitle).removePrefix("\uFEFF")
		val parser: SubtitleParser = if (text.startsWith("WEBVTT")) WebvttParser() else SubripParser()
		buildList<CuesWithTiming> { parser.parse(text.toByteArray(), SubtitleParser.OutputOptions.allCues()) { add(it) } }.sortedBy { it.startTimeUs }
	}

	// --- Automatic timing

	private val syncOn: Boolean get() = config.raw("subtitle_sync") != "off"

	/**
	 * Moves the downloaded subtitle into place. Best measure: another one made for this very file,
	 * whatever its language. Otherwise the file's own subtitles, as they go by.
	 */
	private suspend fun align(session: PlayerSession, subtitle: OnlineSubtitle) {
		val name = session.streamName
		if (!syncOn || SubtitleFinder.trusted(subtitle, name)) {
			ratio = 1.0
			autoMs = 0
			return file(session, null)
		}
		val reference = everything.firstOrNull { SubtitleFinder.trusted(it, name) }
		if (reference != null) {
			val right = try { read(reference) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
			if (fit(starts(right), wholeFilm = true)) return file(session, null)
		}
		if (!quiet) listen(session, session.tracks)
	}

	/** Reads along with any subtitle in the file, without showing it. */
	private fun listen(session: PlayerSession, tracks: Tracks) {
		heard.clear()
		val track = if (!syncOn) null else best(tracks) { TrackNames.rank(it) < 2 }
		file(session, track, unseen = track != null)
	}

	/** Lines of the file's own subtitles, at the moment they appear. */
	fun heard(session: PlayerSession, group: CueGroup) {
		if (!quiet && shown == null) {
			group.cues.forEach { c -> c.heard()?.let(habit::add) }
			say(group.cues, session.tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }?.let { g -> (0 until g.length).firstOrNull(g::isTrackSelected)?.let { TrackNames.forced(g.getTrackFormat(it)) } } == true)
		}
		// Right after a jump a line appears in the middle: that's not when it started.
		if (!quiet || group.cues.isEmpty() || session.sinceSeek < 1_500) return
		heard += group.presentationTimeUs / 1000
		if (shown == null || heard.size < SubtitleSync.ENOUGH || heard.size % 5 != 0) return
		val reference = heard.toLongArray()
		aligning?.cancel()
		aligning = scope.launch {
			fit(reference, wholeFilm = false)
			if (reference.size >= HEARD_ENOUGH) file(session, null)
		}
	}

	private suspend fun fit(reference: LongArray, wholeFilm: Boolean): Boolean {
		val lines = starts(cues)
		val found = withContext(Dispatchers.Default) { SubtitleSync.fit(lines, reference, wholeFilm) } ?: return false
		// Less than people notice: leave it still.
		if (found.ratio != ratio || kotlin.math.abs(found.offsetMs - autoMs) > 150) {
			ratio = found.ratio
			autoMs = found.offsetMs
			Diagnostics.count("subtitle_synced")
		}
		return true
	}

	private fun starts(list: List<CuesWithTiming>) = list.filter { it.cues.isNotEmpty() }.map { it.startTimeUs / 1000 }.distinct().toLongArray()

	private companion object {
		const val LOOK_AFTER_MS = 4_000L
		/** More lines than this at once are drawn letters and signs of a file with its own design. */
		const val TOGETHER = 4
		const val HEARD_ENOUGH = 60
		const val OFF = "off"
	}
}
