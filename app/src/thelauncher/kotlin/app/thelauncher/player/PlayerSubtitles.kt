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
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.subrip.SubripParser
import androidx.media3.extractor.text.webvtt.WebvttParser
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.Repos
import app.thelauncher.stream.Lang
import app.thelauncher.stream.OnlineSubtitle
import app.thelauncher.stream.SubtitleFinder
import app.thelauncher.stream.Title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
	private var cues: List<CuesWithTiming> = emptyList()
	private var decidedFor = -1
	private var search: Deferred<List<OnlineSubtitle>>? = null
	private var working: Job? = null

	/** Decides once per stream; what the user picked by hand stays. */
	fun tracksChanged(session: PlayerSession, tracks: Tracks) {
		if (tracks.isEmpty || decidedFor == session.index) return
		decidedFor = session.index
		if (shown != null || mode == "off") return file(session, null)
		val audio = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
			?.let { g -> (0 until g.length).firstOrNull(g::isTrackSelected)?.let { Lang.of(g.getTrackFormat(it).language) } }
			?: title?.original ?: "en" // a file that doesn't say is nearly always the original
		if (mode == "auto" && Lang.same(audio, wanted)) return file(session, null)
		val mine = Lang.withRelatives(wanted)
		inFile(tracks, mine)?.let { return file(session, it) }
		file(session, null)
		val english = if (mode == "always" || !Lang.same(audio, "en")) inFile(tracks, listOf("en")) else null
		working?.cancel()
		working = scope.launch {
			val list = load(session)
			val best = mine.firstNotNullOfOrNull { l -> list.firstOrNull { it.language == l } }
			when {
				best != null && download(session, best) -> Unit
				english != null -> file(session, english)
				!Lang.same(audio, "en") -> list.firstOrNull { it.language == "en" }?.let { download(session, it) }
			}
		}
	}

	/** Fills [online] (the list in the subtitle panel). */
	fun look(session: PlayerSession) { scope.launch { load(session) } }

	fun turnOff(session: PlayerSession) { mode = "off"; working?.cancel(); shown = null; file(session, null) }

	fun pickInFile(session: PlayerSession, override: TrackSelectionOverride) { working?.cancel(); shown = null; file(session, override) }

	fun pickOnline(session: PlayerSession, subtitle: OnlineSubtitle) {
		working?.cancel()
		working = scope.launch { if (download(session, subtitle)) file(session, null) }
	}

	fun nextSize() {
		val sizes = LauncherConfig.SUBTITLE_SIZES
		config.set("subtitle_size", sizes[(sizes.indexOf(size) + 1) % sizes.size])
		scale = config.subtitleScale
	}
	val size: String get() = config.raw("subtitle_size")?.takeIf { it in LauncherConfig.SUBTITLE_SIZES } ?: "normal"

	/** What to draw at [positionMs]. */
	fun at(positionMs: Long): List<Cue> {
		val us = (positionMs - offsetMs) * 1000
		val list = cues
		val found = list.binarySearch { if (it.startTimeUs <= us) -1 else 1 }
		val cue = list.getOrNull(-found - 2) ?: return emptyList()
		return if (cue.endTimeUs == C.TIME_UNSET || us < cue.endTimeUs) cue.cues else emptyList()
	}

	private fun inFile(tracks: Tracks, languages: List<String>): TrackSelectionOverride? = languages.firstNotNullOfOrNull { l ->
		tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.firstNotNullOfOrNull { g ->
			(0 until g.length).firstOrNull { i ->
				val f = g.getTrackFormat(i)
				g.isTrackSupported(i) && Lang.of(f.language) == l && f.selectionFlags and C.SELECTION_FLAG_FORCED == 0
			}?.let { TrackSelectionOverride(g.mediaTrackGroup, it) }
		}
	}

	/** null: nothing from the file, except "forced" lines (a foreign sentence in the film) when subtitles aren't off. */
	private fun file(session: PlayerSession, override: TrackSelectionOverride?) {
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
		val asked = search ?: scope.async(Dispatchers.IO) {
			try { Repos.subtitles(context).find(title) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
		}.also { search = it }
		val languages = Lang.withRelatives(wanted) + "en"
		val all = asked.await()
		if (all.isEmpty()) search = null // ask again next time
		val list = SubtitleFinder.sort(all.filter { it.language in languages }, session.streamName)
			.sortedBy { languages.indexOf(it.language) }
		online = list
		return list
	}

	private suspend fun download(session: PlayerSession, subtitle: OnlineSubtitle): Boolean = try {
		val parsed = withContext(Dispatchers.IO) {
			val text = Repos.subtitles(context).load(subtitle).removePrefix("\uFEFF")
			val parser: SubtitleParser = if (text.startsWith("WEBVTT")) WebvttParser() else SubripParser()
			buildList<CuesWithTiming> { parser.parse(text.toByteArray(), SubtitleParser.OutputOptions.allCues()) { add(it) } }.sortedBy { it.startTimeUs }
		}
		if (parsed.isEmpty()) error("empty")
		cues = parsed
		offsetMs = 0
		shown = subtitle
		file(session, null)
		Diagnostics.count("subtitle_online")
		true
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		Diagnostics.count("subtitle_download_fail")
		false
	}
}
