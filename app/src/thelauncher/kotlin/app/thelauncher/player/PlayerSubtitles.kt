package app.thelauncher.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.TreeSet

/**
 * Picks subtitles: from the file first, then online, then the same in English. Only when they're
 * needed, unless the settings or the user say otherwise. Online ones are drawn by the player
 * screen from [at], which is what makes their timing adjustable.
 */
@OptIn(UnstableApi::class)
class PlayerSubtitles(private val context: Context, private val scope: CoroutineScope, private val title: Title?) {
	private val config = LauncherConfig(context)
	private val wanted = Lang.subtitles(config)
	private var mode = config.subtitleMode

	/** Found online, best fit first; empty until asked for. */
	var online by mutableStateOf<List<OnlineSubtitle>>(emptyList())
		private set
	/** The downloaded one on screen. */
	var shown by mutableStateOf<OnlineSubtitle?>(null)
		private set
	/** Positive: later. */
	var offsetMs by mutableLongStateOf(0L)
	var scale by mutableFloatStateOf(config.subtitleScale)
		private set
	/** A subtitle in the file is only read for its timing, not shown. */
	var quiet by mutableStateOf(false)
		private set
	private var cues: List<CuesWithTiming> = emptyList()
	/** Everything found, in any language: one of them may have the right timing. */
	private var everything: List<OnlineSubtitle> = emptyList()
	/** Set by [SubtitleSync]: how the downloaded one has to move to fit this file. */
	private var ratio = 1.0
	private var autoMs = 0L
	private val heard = TreeSet<Long>()
	private var aligning: Job? = null
	private var searchedFor = -1
	private var decidedFor = -1
	private var search: Deferred<List<OnlineSubtitle>>? = null
	private var working: Job? = null

	/** Decides once per stream; what the user picked by hand stays. */
	fun tracksChanged(session: PlayerSession, tracks: Tracks) {
		if (tracks.isEmpty || decidedFor == session.index) return
		decidedFor = session.index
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
		if (mode == "auto" && Lang.same(audio, wanted)) return file(session, null)
		val mine = Lang.withRelatives(wanted)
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
				Lang.same(audio, "en") || list.firstOrNull { it.language == "en" }?.let { download(session, it) } != true -> file(session, null)
			}
		}
	}

	/** Fills [online] (the list in the subtitle panel). */
	fun look(session: PlayerSession) { scope.launch { load(session) } }

	fun turnOff(session: PlayerSession) { mode = "off"; stopWork(); shown = null; file(session, null) }

	fun pickInFile(session: PlayerSession, override: TrackSelectionOverride) { stopWork(); shown = null; file(session, override) }

	fun pickOnline(session: PlayerSession, subtitle: OnlineSubtitle) {
		stopWork()
		working = scope.launch { download(session, subtitle) }
	}

	private fun stopWork() { working?.cancel(); aligning?.cancel() }

	fun nextSize() {
		val sizes = LauncherConfig.SUBTITLE_SIZES
		config.set("subtitle_size", sizes[(sizes.indexOf(size) + 1) % sizes.size])
		scale = config.subtitleScale
	}
	val size: String get() = config.raw("subtitle_size")?.takeIf { it in LauncherConfig.SUBTITLE_SIZES } ?: "normal"

	/** What to draw at [positionMs]. */
	fun at(positionMs: Long): List<Cue> {
		val us = ((positionMs - offsetMs - autoMs) / ratio * 1000).toLong()
		val list = cues
		val found = list.binarySearch { if (it.startTimeUs <= us) -1 else 1 }
		val cue = list.getOrNull(-found - 2) ?: return emptyList()
		return if (cue.endTimeUs == C.TIME_UNSET || us < cue.endTimeUs) cue.cues else emptyList()
	}

	private fun inFile(tracks: Tracks, languages: List<String>): TrackSelectionOverride? = languages.firstNotNullOfOrNull { l ->
		tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.firstNotNullOfOrNull { g ->
			(0 until g.length).firstOrNull { i ->
				val f = g.getTrackFormat(i)
				g.isTrackSupported(i) && Lang.of(f.language) == l && !TrackNames.forced(f)
			}?.let { TrackSelectionOverride(g.mediaTrackGroup, it) }
		}
	}

	/** null: nothing from the file, except "forced" lines (a foreign sentence in the film) when subtitles aren't off. */
	private fun file(session: PlayerSession, override: TrackSelectionOverride?, unseen: Boolean = false) {
		quiet = unseen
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
		if (searchedFor != session.index) { search = null; searchedFor = session.index }
		val asked = search ?: scope.async(Dispatchers.IO) {
			try {
				// Two short reads; services then know which subtitles were made for this very file.
				val file = session.address?.let { withTimeoutOrNull(5_000) { runCatching { FileHash.of(it) }.getOrNull() } }
				Repos.subtitles(context).find(title, file)
			} catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
		}.also { search = it }
		val languages = Lang.withRelatives(wanted) + "en"
		val all = asked.await()
		if (all.isEmpty()) search = null // ask again next time
		everything = all
		val list = SubtitleFinder.sort(all.filter { it.language in languages }, session.streamName)
			.sortedBy { languages.indexOf(it.language) }
		online = list
		return list
	}

	private suspend fun download(session: PlayerSession, subtitle: OnlineSubtitle): Boolean = try {
		val parsed = read(subtitle)
		if (parsed.isEmpty()) error("empty")
		cues = parsed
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
		val track = if (!syncOn) null else tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.firstNotNullOfOrNull { g ->
			(0 until g.length).firstOrNull { g.isTrackSupported(it) && !TrackNames.forced(g.getTrackFormat(it)) }?.let { TrackSelectionOverride(g.mediaTrackGroup, it) }
		}
		file(session, track, unseen = track != null)
	}

	/** Lines of the file's own subtitles, at the moment they appear. */
	fun heard(session: PlayerSession, group: CueGroup) {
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

	private companion object { const val HEARD_ENOUGH = 60 }
}
