package app.thelauncher.player

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.thelauncher.diag.Diagnostics
import app.thelauncher.diag.FilmLog
import app.thelauncher.stream.Badges
import app.thelauncher.stream.SoundRefusals
import app.thelauncher.stream.TvAbilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import timber.log.Timber

/**
 * One way to play the title. [link] makes the address when this stream's turn comes (debrid links
 * expire). Addresses can carry account tokens: never log or report them.
 */
class Stream(
	val height: Int = 0,
	val name: String = "",
	/** Shorter than this isn't the film (a "please wait" clip); 0: no need to check. */
	val shortestMs: Long = 0,
	/** Tells versions apart without an address. */
	val key: String = "",
	/** What is known about it, for telling whether another one is really better. */
	val release: app.thelauncher.stream.Release? = null,
	/** Not the usual cut: positions in the two don't mean the same. */
	val long: Boolean = false,
	val link: suspend () -> String,
)

/**
 * Plays the first of [streams] that works. When one can't start, breaks or keeps stalling, the
 * next one takes over at the same position. Survives the screen going away: [stop] frees the
 * decoder and memory, [start] picks up where it was. Nothing is remembered about streams that
 * failed once the film is closed.
 */
@OptIn(UnstableApi::class)
class PlayerSession(
	private val context: Context,
	private var streams: List<Stream>,
	private var positionMs: Long = 0L,
	/** Where to start as a share of the length, when only that is known (Simkl). */
	private var fraction: Float = 0f,
	private val audioLanguages: List<String> = emptyList(),
	/** The screen follows the film's frame rate, even with a short black screen (a setting). */
	val forceFrameRate: Boolean = false,
	/** The usual length, until the file says it. */
	private val usualMs: Long = 0L,
	/** All versions again, best first for a line this fast (Mbit/s). Off the main thread. */
	private val resort: ((Double) -> List<Stream>)? = null,
	/** How fast films really arrive here (Mbit/s), and true when watched long enough to rely on. */
	private val onSpeed: ((Double, Boolean) -> Unit)? = null,
	/** How long the loader's light takes from the bottom to the top. The film waits for it, once; 0: it doesn't. */
	private val riseMs: Int = 0,
) {
	var player by mutableStateOf<ExoPlayer?>(null)
		private set
	var index by mutableIntStateOf(0)
		private set
	var playing by mutableStateOf(false)
		private set
	var buffering by mutableStateOf(true)
		private set
	var ended by mutableStateOf(false)
		private set
	/** The internet is gone: waiting for it to come back. */
	var reconnecting by mutableStateOf(false)
		private set
	/** Every stream was tried and none plays. */
	var failed by mutableStateOf(false)
		private set
	var tracks by mutableStateOf(Tracks.EMPTY)
		private set

	/** Meant to play: true through short loading, false when paused, ended or not started yet. */
	var watching by mutableStateOf(false)
		private set
	/** Stopped by the user (loading, or changing to another stream, is not a pause). */
	var paused by mutableStateOf(false)
		private set
	/** Pictures a second; 0 when the file doesn't say. */
	var frameRate by mutableStateOf(0f)
		private set
	/** The first picture has been on screen (stays true when another stream takes over). */
	var opened by mutableStateOf(false)
		private set
	var onTracks: ((Tracks) -> Unit)? = null
	var onCues: ((CueGroup) -> Unit)? = null
	/** What plays now. Carries the user's access: never log or show it. */
	internal var address: String? = null
		private set
	private var scrubbing = false
	private var scrubbedTo = -1L
	/** Time since the last jump, in ms. */
	val sinceSeek: Long get() = SystemClock.elapsedRealtime() - lastSeekAt
	/** The one that plays; another object as soon as another version takes over. */
	val stream: Stream? get() = streams.getOrNull(index)
	val streamName: String get() = stream?.name.orEmpty()
	/** Puts a player on the screen at once, without waiting for the next drawing. */
	var show: ((ExoPlayer) -> Unit)? = null

	/** The film waits because the line is too slow for it, not because of the version. */
	var slowLine by mutableStateOf(false)
		private set
	/** While it waits: how much of what it needs to go on is there, 0 to 1. */
	var loaded by mutableStateOf(0f)
		private set
	/** The film could begin: the light rises to the top first, and the film goes on loading. See [letGo]. */
	var finishing by mutableStateOf(false)
		private set
	/** The film comes in a moment: what lies over it can be built, unseen. */
	var near by mutableStateOf(false)
	/** Height of a lighter version that took over because of the line, once its picture is there; 0: none. */
	var lighter by mutableIntStateOf(0)
		private set

	/** The link is on its way: nothing of this version can play yet. */
	var linking by mutableStateOf(false)
		private set
	/** It waits, and there has been no internet for two seconds. */
	var offline by mutableStateOf(false)
		private set

	/** False while another app covers us: a decoder lost then says nothing about the stream. */
	var inFront = true

	private val main = Handler(Looper.getMainLooper())
	private val scope = MainScope()
	/** What this TV can show, for honest badges. Read beside the film: it takes a slow TV a moment. */
	val abilities = scope.async(Dispatchers.Default) { runCatching { TvAbilities.read(context) }.getOrNull() }
	private var opening: Job? = null
	private var offlineSince = 0L
	private var goneSince = 0L
	/** How often it looked in vain whether the internet is back: each time it waits longer. */
	private var looks = 0
	/** Tries of the same version on a line that hardly carries anything. */
	private var again = 0
	/** A film played while Android said "no internet" (its check is blocked on some networks): don't believe it. */
	private var worksUnchecked = false
	/** Not even the link's server could be reached, in the middle of a film: as good as no internet, whatever Android says. */
	private var lost = false
	private var doubtedAt = 0L
	private var droppedFrames = 0
	private var wantPlay = true
	private var openedAt = 0L
	private var firstFrame = false
	private var bufferingSince = 0L
	private var retried = false
	private var playedMs = 0L
	private var lastTick = 0L
	/** Until when the next memory reading waits. */
	private var sampleAt = 0L
	/** A jump whose picture isn't there yet. */
	private var jumpedAt = 0L
	/** When playback ran dry by itself (not after a seek), for "keeps stalling". */
	private val stalls = ArrayDeque<Long>()
	private val meter = LineMeter()
	private var load: FilmLoad? = null
	/** Stops of this version since it began, on a line that is too slow for it. */
	private var slowStops = 0
	private var easing = false
	/** Before this version's film goes on for the first time; its first picture can be there already. */
	private val starting: Boolean get() = !firstFrame || rises || (load?.startMs ?: 0L) > 0
	/** The light hasn't been to the top yet. */
	private var rises = riseMs > 0
	private var finishingAt = 0L
	private var weighing: Job? = null
	private var lengthMs = 0L
	private var lastSeekAt = 0L
	/** Chosen tracks, kept while the player itself is rebuilt. */
	private var selection: TrackSelectionParameters? = null

	/** A better version, found after the film began; null when there is none worth a change. */
	private var better: Stream? = null
	private var heir: Heir? = null
	private var making: Job? = null
	/** Two decoders side by side; false once this TV has shown that it can't. */
	private var together = true
	private var heirsTried = 0
	private var tookOverAt = 0L
	private var awaitingPicture = false
	private var firstOpenedAt = 0L
	/** Notes how the stream that plays now is doing, for the reports. */
	private var watch: LegWatch? = null
	private var keepAt = 0L

	val position: Long get() = player?.takeIf { it.playbackState != Player.STATE_IDLE }?.currentPosition ?: positionMs
	val duration: Long get() = player?.duration?.takeIf { it != C.TIME_UNSET } ?: 0L
	val buffered: Long get() = player?.bufferedPosition ?: 0L

	fun start() {
		if (player != null || failed) return
		val p = build()
		player = p
		p.addListener(listener)
		p.addAnalyticsListener(analytics)
		p.playWhenReady = wantPlay
		open(p)
		lastTick = SystemClock.elapsedRealtime()
		main.post(tick)
	}

	fun stop() {
		val p = player ?: return
		dropHeir()
		weighing?.cancel()
		notFinishing()
		linking = false
		tellSpeed()
		closeWatch("left")
		main.removeCallbacks(tick)
		opening?.cancel()
		remember(p)
		wantPlay = p.playWhenReady
		selection = p.trackSelectionParameters
		watching = false
		player = null
		p.release()
		if (playedMs > 0) Diagnostics.timing("player_minutes", (playedMs + 30_000) / 60_000)
		Diagnostics.save()
		playedMs = 0
		playing = false
	}

	/** For good: the screen is closing. */
	fun release() {
		stop()
		scope.cancel()
	}

	/** "Try again" after everything failed: from the best stream, at the same position. */
	fun retry() {
		if (!failed) return
		Diagnostics.count("player_retry")
		failed = false
		index = 0
		retried = false
		wantPlay = true
		start()
	}

	fun togglePlay() = setPlay(!(player?.playWhenReady ?: false))

	/**
	 * What is known by now, best first: more sources have answered. What was tried stays behind us, what
	 * comes next gets better. Before the first picture the best one simply takes over; after it only
	 * [whilePlaying], when the difference can be seen or heard.
	 */
	fun offer(list: List<Stream>, whilePlaying: Boolean) {
		val now = stream ?: return
		if (failed) return
		val tried = streams.take(index + 1)
		val fresh = list.filter { s -> tried.none { it.key == s.key } }
		streams = tried + fresh
		val best = list.firstOrNull()?.takeIf { it === fresh.firstOrNull() && it.long == now.long } ?: return
		val from = now.release ?: return
		val to = best.release ?: return
		scope.launch {
			val tv = abilities.await() ?: return@launch
			if (stream !== now || !app.thelauncher.stream.Ranking.worthSwitching(from, to, tv)) return@launch
			when {
				// Only just asked for: nobody sees it. Later the first picture is too near to start all over.
				!opened && player != null && opening?.isActive == true && SystemClock.elapsedRealtime() - openedAt < 1_500 -> {
					Diagnostics.count("player_better_at_start")
					streams = streams.take(index) + best + streams.drop(index).filter { it.key != best.key }
					retried = false
					closeWatch("better_at_start")
					player?.let(::open)
				}
				whilePlaying -> better = best
			}
		}
	}

	private fun closeWatch(why: String) {
		// Whatever goes wrong with the notes, the film goes on.
		runCatching { watch?.let { FilmLog.leg(it.close(why)) } }
		watch = null
	}

	private fun dropHeir(reason: String? = null) {
		making?.cancel()
		making = null
		main.removeCallbacks(raise)
		heir?.let {
			heir = null
			it.drop()
			Diagnostics.count("player_handover_dropped:" + (reason ?: "stopped"))
		}
	}

	/** Every second: is this a good moment to make the better version ready? */
	private fun considerHeir(p: ExoPlayer, now: Long) {
		val next = better ?: return
		// More would not arrive in time: what plays now is the better evening.
		val line = meter.mbit
		val wants = need(next)
		if (line != null && wants != null && wants > line * 0.6) {
			Diagnostics.count("player_better_too_heavy")
			better = null
			return dropHeir("line")
		}
		if (heir != null || making?.isActive == true) return
		// Later on a change would only disturb; and what the user chose by hand stays.
		if (now - firstOpenedAt > HEIR_UNTIL_MS || heirsTried >= 3 || p.trackSelectionParameters.overrides.keys.any { it.type == C.TRACK_TYPE_AUDIO }) {
			better = null
			return
		}
		val left = p.duration - p.currentPosition
		if (!inFront || !p.isPlaying || scrubbing || now - openedAt < 5_000 || now - lastSeekAt < 8_000 || left < 120_000) return
		// The film itself comes first: only when it has enough in store.
		if (p.totalBufferedDuration < 15_000 && p.isLoading) return
		if (ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.lowMemory) return
		heirsTried++
		making = scope.launch {
			val now = p.currentTracks // only from this thread
			val two = together && kotlinx.coroutines.withContext(Dispatchers.Default) { runCatching { Handover.twoDecoders(context, now, next) }.getOrDefault(false) }
			val url = try {
				withTimeout(LINK_MS) { next.link() }
			} catch (e: TimeoutCancellationException) {
				better = null
				return@launch
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				better = null
				return@launch
			}
			if (player !== p || !p.isPlaying) return@launch
			val gate = Gate(sound = false, video = two)
			val load = FilmLoad.of(storeBytes, storeMs, beside = true)
			val made = build(gate, load)
			made.setMediaItem(MediaItem.fromUri(url), p.currentPosition + LEAD_MS)
			made.prepare()
			heir = Heir(made, next, url, gate, load, SystemClock.elapsedRealtime())
			Diagnostics.count(if (two) "player_handover:two_decoders" else "player_handover:one_decoder")
			main.postDelayed(raise, 100)
		}
	}

	/** Brings the waiting version to a full picture of its own ahead of the film, then sets the moment. */
	private val raise = object : Runnable {
		override fun run() {
			val h = heir ?: return
			val p = player ?: return
			val now = SystemClock.elapsedRealtime()
			val next = h.player
			if (next.playerError != null) {
				// Perhaps only the second decoder was too much: once more without it.
				if (h.gate.video && !h.fits) together = false else better = null
				return dropHeir("error")
			}
			val message = h.message
			if (message != null) {
				// Jumped over, or gone back: that moment isn't coming soon.
				if (kotlin.math.abs(message.positionMs - p.currentPosition) > 45_000 || p.currentPosition > message.positionMs + 1_000) return dropHeir("moved")
			} else if (now - h.since > HEIR_MS) {
				better = null
				return dropHeir("slow")
			} else if (next.playbackState == Player.STATE_READY) {
				if (!h.fits) {
					Handover.mismatch(p, next)?.let { better = null; return dropHeir(it) }
					h.fits = true
					aim(h, maxOf(next.currentPosition, p.currentPosition + LEAD_MS / 2), now)
				} else if (now >= h.settledAt && (next.totalBufferedDuration >= 4_000 || !next.isLoading)) {
					val at = next.currentPosition
					if (at - p.currentPosition < 700) {
						if (++h.tries > 2) { better = null; return dropHeir("slow") }
						aim(h, p.currentPosition + LEAD_MS * (h.tries + 1), now)
					} else {
						h.message = p.createMessage { _, _ -> if (heir === h && player === p) takeOver(p, h) }.setPosition(at).setLooper(Looper.getMainLooper()).send()
					}
				}
			}
			main.postDelayed(this, 100)
		}
	}

	private fun aim(h: Heir, ms: Long, now: Long) {
		// A picture that needs none before it: there it can begin without a moment's work.
		h.player.setSeekParameters(SeekParameters.NEXT_SYNC)
		h.player.seekTo(ms)
		h.settledAt = now + 400
	}

	/** The change itself. The old picture stays on the screen until the new one, the same moment of the film, is there. */
	private fun takeOver(old: ExoPlayer, h: Heir) {
		// Paused in this very moment, or something on its way: another time.
		if (!old.isPlaying || scrubbing || !inFront) return dropHeir("moved")
		main.removeCallbacks(raise)
		heir = null
		better = null
		val was = stream ?: return
		val next = h.player
		val started = SystemClock.elapsedRealtime()
		closeWatch("better")
		old.removeListener(listener)
		old.removeAnalyticsListener(analytics)
		if (h.gate.video) show?.invoke(next)
		// Free the way out for sound, and the only decoder.
		old.release()
		h.gate.video = true
		h.gate.sound = true
		h.promote()
		next.setAudioAttributes(sound, true)
		next.playWhenReady = true
		player = next
		load = h.load
		linking = false
		slowStops = 0
		slowLine = false
		show?.invoke(next)
		// If it ever breaks, the one that worked is the next in line.
		streams = streams.take(index) + h.stream + was + streams.drop(index + 1).filter { it.key != h.stream.key }
		address = h.address
		tookOverAt = started
		awaitingPicture = true
		openedAt = started
		droppedFrames = 0
		bufferingSince = 0
		retried = false
		stalls.clear()
		next.addListener(listener)
		next.addAnalyticsListener(analytics)
		watch = LegWatch(context, next, h.stream, index + 1, streams.size)
		listener.onTracksChanged(next.currentTracks)
		updateWatching()
		Diagnostics.count("player_handover_done")
		Timber.i("Player: a better version took over at %d s", next.currentPosition / 1000)
	}

	fun setPlay(play: Boolean) {
		val p = player ?: return
		if (play && p.playbackState == Player.STATE_ENDED) p.seekTo(0)
		if (play != p.playWhenReady) FilmLog.note(if (play) "go_on" else "pause")
		p.playWhenReady = play
	}

	private fun waitForLight() {
		val l = load ?: return
		if (rises) l.hold { main.post { if (l === load && l.held) finish() } } else l.letGo()
	}

	/** Enough of the film is there. */
	private fun finish() {
		val p = player ?: return
		// A clip that says "not ready" is no film: it is dropped as soon as the player gets to it.
		if (duration in 1 until (stream?.shortestMs ?: 0)) { load?.letGo(); return }
		finishingAt = SystemClock.elapsedRealtime()
		FilmLog.fact("store_ready_ms", p.totalBufferedDuration)
		loaded = 1f
		slowLine = false
		finishing = true
		main.postDelayed(longEnough, Sunrise.LONGEST_MS)
	}

	private val longEnough = Runnable { Diagnostics.count("player_loader_too_long"); letGo() }

	private fun notFinishing() {
		main.removeCallbacks(longEnough)
		finishing = false
	}

	/** How long the light still needs from where it is. */
	fun riseLeft(light: Float): Int = Sunrise.left(light, riseMs)

	/** The light is at the top, or nobody wants to wait for it: the film begins as soon as it can. */
	fun letGo() {
		if (!rises) return
		rises = false
		if (finishing) {
			val held = SystemClock.elapsedRealtime() - finishingAt
			Diagnostics.timing("player_loader_held_ms", held)
			FilmLog.fact("held_ms", held)
		}
		notFinishing()
		load?.letGo()
	}

	/** Lands on a picture the decoder can start from at once, always in the direction asked for. */
	fun seekTo(ms: Long) {
		val p = player ?: return
		letGo()
		p.setSeekParameters(if (ms >= p.currentPosition) SeekParameters.NEXT_SYNC else SeekParameters.PREVIOUS_SYNC)
		lastSeekAt = SystemClock.elapsedRealtime()
		p.seekTo(ms)
	}

	/** Exactly there: nothing of what comes after a skipped part is lost. */
	fun skipTo(ms: Long) {
		val p = player ?: return
		letGo()
		p.setSeekParameters(SeekParameters.EXACT)
		lastSeekAt = SystemClock.elapsedRealtime()
		jumpedAt = lastSeekAt
		p.seekTo(ms)
	}

	/**
	 * The film's own picture follows while the user looks for a place (Media3's scrubbing mode):
	 * no sound, and places passed before their picture was ready are skipped.
	 */
	fun scrubTo(ms: Long) {
		val p = player ?: return
		if (!scrubbing) {
			scrubbing = true
			p.setScrubbingModeEnabled(true)
		}
		scrubbedTo = ms
		seekTo(ms)
	}

	/** Carries on from [ms], as before the scrubbing: playing or paused. */
	fun endScrub(ms: Long) {
		val p = player ?: return
		// Already there: asking again could land on another picture.
		if (!scrubbing || scrubbedTo != ms) seekTo(ms)
		Diagnostics.count("player_seek")
		jumpedAt = SystemClock.elapsedRealtime()
		if (scrubbing) {
			scrubbing = false
			p.setScrubbingModeEnabled(false)
		}
	}

	/** Buffers live in the app's Java heap: small on a weak TV (128 MB on the VOX), several times that on a strong one. */
	private val heapMb = context.getSystemService(ActivityManager::class.java).memoryClass
	private val storeBytes = (heapMb / 3).coerceIn(24, 160) * 1024 * 1024
	private val storeMs = if (heapMb >= 256) 120_000 else 60_000
	private val sound = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

	/** [gate], [beside]: for a version that gets ready while another one plays. */
	private fun build(gate: Gate? = null, beside: FilmLoad? = null): ExoPlayer {
		if (gate == null) scrubbing = false
		val store = beside ?: FilmLoad.of(storeBytes, storeMs, beside = false).also { load = it }
		val http = DefaultHttpDataSource.Factory()
			.setUserAgent("TheLauncher/1.0 (Android TV)")
			.setConnectTimeoutMs(8_000)
			.setReadTimeoutMs(10_000)
			.setTransferListener(meter)
		return ExoPlayer.Builder(context, PlayerRenderers(context, gate).setEnableDecoderFallback(true))
			// Steady small steps: sleeping between them leaves the TV's small store of Dolby sound too close to empty.
			.experimentalSetDynamicSchedulingEnabled(false)
			.setLoadControl(store)
			.setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
			.setAudioAttributes(sound, /* handleAudioFocus = */ gate == null)
			.setHandleAudioBecomingNoisy(true)
			.build()
			.apply {
				// Tracks chosen by hand belong to the other file.
				trackSelectionParameters = selection.takeIf { gate == null } ?: trackSelectionParameters.buildUpon()
					.setPreferredAudioLanguages(*audioLanguages.toTypedArray())
					.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
					.build()
				if (forceFrameRate) videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
			}
	}

	private fun open(p: ExoPlayer) {
		val stream = streams.getOrNull(index) ?: return fail()
		dropHeir()
		weighing?.cancel()
		notFinishing()
		near = false
		linking = true
		// The one before must not go on loading, or show a picture that counts as this one's.
		p.stop()
		meter.fresh()
		slowStops = 0
		loaded = 0f
		load?.let { it.patienceMs = 0; it.startMs = if (easing) SlowLine.patience(1) else 0L }
		// A place known only as a share is looked up first: the player has to be ready for that.
		if (fraction == 0f) waitForLight() else load?.letGo()
		openedAt = SystemClock.elapsedRealtime()
		bufferingSince = openedAt
		firstFrame = false
		droppedFrames = 0
		buffering = true
		ended = false
		stalls.clear()
		if (watch == null) watch = LegWatch(context, p, stream, index + 1, streams.size)
		Diagnostics.count("player_open")
		opening?.cancel()
		opening = scope.launch {
			val url = try {
				withTimeout(LINK_MS) { stream.link() }
			} catch (e: TimeoutCancellationException) {
				return@launch trouble("link_timeout", network = true)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				val unreachable = e is java.io.IOException
				if (unreachable) {
					doubt()
					if (opened && !lost) { lost = true; Diagnostics.count("player_lost") }
				}
				return@launch trouble("no_link", network = unreachable)
			}
			lost = false
			if (player !== p) return@launch
			watch?.linked()
			address = url
			bufferingSince = SystemClock.elapsedRealtime()
			linking = false
			p.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
			p.setMediaItem(MediaItem.fromUri(url), positionMs)
			p.prepare()
		}
	}

	/** What to do when the current stream stops working. */
	private fun trouble(reason: String, network: Boolean) {
		val p = player ?: return
		remember(p)
		if (network && !online()) {
			// Not the stream's fault: wait for the internet, then carry on with the same one.
			if (offlineSince == 0L) {
				offlineSince = SystemClock.elapsedRealtime()
				Diagnostics.count("player_offline")
			}
			reconnecting = true
			lost = false
			bufferingSince = 0
			return
		}
		// A hiccup or an expired link: the same stream once more with a fresh link, then the next.
		if (network && !retried) {
			retried = true
			open(p)
		} else if (network && ((slowLine || opened && index + 1 >= streams.size) && again < AGAIN || lost && again < LOST_AGAIN)) {
			// The screen has said that the film goes on by itself: no giving up because of the line.
			again++
			Diagnostics.count("player_again")
			buffering = true
			linking = true
			bufferingSince = 0
			opening?.cancel()
			opening = scope.launch {
				kotlinx.coroutines.delay((again * 5_000L).coerceAtMost(LOOK_MS))
				if (player === p) open(p)
			}
		} else {
			next(reason)
		}
	}

	/** Android notices a dead line late: let it check now, at most twice a minute. */
	private fun doubt() {
		val now = SystemClock.elapsedRealtime()
		if (doubtedAt > 0 && now - doubtedAt < 30_000) return
		doubtedAt = now
		Diagnostics.count("player_line_silent")
		Line.doubt(context)
	}

	private fun online(): Boolean {
		val cm = context.getSystemService(ConnectivityManager::class.java)
		val network = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
		return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) || worksUnchecked
	}

	private fun connected(): Boolean = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null

	/** Mbit/s this version needs; null when its size isn't known. */
	private fun need(s: Stream?): Double? {
		val ms = duration.takeIf { it > 0 } ?: lengthMs.takeIf { it > 0 } ?: usualMs
		return s?.release?.size?.takeIf { it > 0 && ms > 0 }?.let { it * 8 / 1_000.0 / ms }
	}

	/**
	 * It waits too long or too often. When nothing is wrong with the line the next version may do better.
	 * When the line is slow another one of the same weight would only start from nothing again: then one
	 * that is clearly lighter, or none, and more in store before it goes on.
	 */
	private fun waits(reason: String) {
		if (meter.silent) {
			// Nothing comes at all. A fresh link for the same version shows whether it's the line or the server.
			slowLine = false
			return trouble("silent", network = true)
		}
		val line = meter.mbit
		val now = need(stream)
		if (line == null || now == null || line < SlowLine.DEAD || !SlowLine.tooSlow(now, line)) {
			// Only when there's something to switch to: a slow stream beats no stream.
			if (index + 1 < streams.size) next(reason)
			return
		}
		if (weighing?.isActive == true) return
		slowLine = true
		bufferingSince = SystemClock.elapsedRealtime()
		val from = stream
		weighing = scope.launch {
			val all = resort?.let { kotlinx.coroutines.withContext(Dispatchers.Default) { runCatching { it(line) }.getOrNull() } } ?: streams.drop(index + 1)
			if (player == null || stream !== from || from == null) return@launch
			val tried = streams.take(index + 1)
			// Another cut would go on in another scene.
			val others = all.filter { s -> s.long == from.long && tried.none { it.key == s.key } }
			val to = SlowLine.pick(now, others.map(::need), line)
			if (to == null) {
				Diagnostics.count("player_slow_line:stays")
				load?.patienceMs = maxOf(load?.patienceMs ?: 0L, SlowLine.patience(slowStops.coerceAtLeast(1)))
				stalls.clear()
			} else {
				Diagnostics.count("player_slow_line:lighter")
				streams = tried + others[to] + others.filterIndexed { i, _ -> i != to }
				easing = true
				next(reason)
			}
		}
	}

	/** Moves to the next stream, or to the next one no taller than [maxHeight]. */
	private fun next(reason: String, maxHeight: Int = Int.MAX_VALUE) {
		val p = player ?: return
		dropHeir()
		better = null
		val target = (index + 1 until streams.size).firstOrNull { streams[it].height <= maxHeight }
		if (target == null && maxHeight != Int.MAX_VALUE) return // nothing lighter: keep playing this one
		remember(p)
		closeWatch(reason)
		Diagnostics.count("player_switch:$reason")
		Timber.i("Player: stream %d of %d dropped (%s)", index + 1, streams.size, reason)
		if (target == null) return fail()
		tellSpeed()
		index = target
		retried = false
		lost = false
		// Failed right at the start: back to the loading screen, not an empty player. Because of the line the film just goes on waiting.
		if (playedMs < JUST_OPENED_MS && !easing) opened = false
		open(p)
	}

	/** What the film itself has shown about the line is worth more than any short test. */
	private fun tellSpeed() {
		if (heir != null || meter.silent) return
		meter.sure?.let { onSpeed?.invoke(it, true); Diagnostics.timing("player_line_kbit", (it * 1000).toLong()) }
			?: meter.best.takeIf { it > 0 }?.let { onSpeed?.invoke(it, false) }
	}

	private fun fail() {
		failed = true
		buffering = false
		reconnecting = false
		offlineSince = 0
		Diagnostics.count("player_failed")
		stop()
	}

	private fun updateWatching() {
		val p = player
		paused = p != null && !p.playWhenReady && p.playbackState != Player.STATE_ENDED
		// Through a change of version it's still the same evening with the same film.
		watching = p != null && (firstFrame && !rises || opened) && p.playWhenReady && p.playbackState != Player.STATE_ENDED && (linking || p.playbackState != Player.STATE_IDLE)
	}

	/** The film itself is on the screen now. */
	private fun shown() {
		opened = true
		if (firstOpenedAt == 0L) {
			firstOpenedAt = SystemClock.elapsedRealtime()
			val store = player?.totalBufferedDuration ?: 0L
			Diagnostics.timing("player_start_store_ms", store)
			FilmLog.fact("store_start_ms", store)
		}
		updateWatching()
	}

	private fun remember(p: ExoPlayer) {
		// Before the first picture the player's own position can still be 0: keep the one we asked for.
		if (firstFrame) positionMs = p.currentPosition
	}

	private val tick = object : Runnable {
		override fun run() {
			val p = player ?: return
			val now = SystemClock.elapsedRealtime()
			duration.takeIf { it > 0 && it >= (stream?.shortestMs ?: 0L) }?.let { lengthMs = it }
			meter.second(now - lastTick, p.isLoading && !linking)
			if (meter.silent && online()) doubt()
			if (p.isPlaying) {
				playedMs += now - lastTick
				remember(p)
				if (now > sampleAt) {
					if (sampleAt > 0) Diagnostics.sample(context, "player_memory_pss_kb")
					sampleAt = now + SAMPLE_MS
				}
			}
			lastTick = now
			runCatching {
				meter.mbit?.let { watch?.line = it }
				watch?.second()
				if (now > keepAt) {
					keepAt = now + 60_000
					watch?.minute()
					FilmLog.keep(watch?.look("cut_off"))
					tellSpeed()
				}
			}
			considerHeir(p, now)
			val gone = (buffering || reconnecting) && (lost || !online())
			if (!gone) goneSince = 0 else if (goneSince == 0L) goneSince = now
			offline = gone && now - goneSince >= 2_000
			if (reconnecting) {
				if (online()) {
					reconnecting = false
					offlineSince = 0
					looks = 0
					open(p)
				} else if (connected() && now - openedAt > ((looks + 1) * 10_000L).coerceAtMost(LOOK_MS)) {
					looks++
					open(p) // Android's check can be wrong: see for ourselves
				}
			}
			if (p.playbackState == Player.STATE_BUFFERING && !linking && !finishing) {
				loaded = load?.share(p.totalBufferedDuration, first = starting) ?: 0f
				if (now - bufferingSince > 2_000 && !meter.silent && SlowLine.tooSlow(need(stream), meter.mbit)) slowLine = true
			}
			if (p.playbackState == Player.STATE_BUFFERING && p.playWhenReady && bufferingSince > 0 && !linking) {
				val limit = if (starting) START_MS else STALL_MS
				if (now - bufferingSince > limit) {
					if (!online()) trouble("offline", network = true)
					// Half of it is there already: going on with this one is quicker than any other.
					else if (loaded < 0.5f || now - bufferingSince > limit * if (slowLine) 4 else 2) waits(if (firstFrame) "stalled" else "slow_start")
				}
			}
			main.postDelayed(this, 1_000)
		}
	}

	private val listener = object : Player.Listener {
		override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }

		override fun onCues(cueGroup: CueGroup) { onCues?.invoke(cueGroup) }

		override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { updateWatching() }

		override fun onTracksChanged(t: Tracks) {
			tracks = t
			frameRate = t.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
				?.let { g -> (0 until g.length).firstOrNull(g::isTrackSelected)?.let { g.getTrackFormat(it).frameRate } }?.takeIf { it > 0 } ?: 0f
			onTracks?.invoke(t)
			// Names don't always say it: a film without any sound this TV can play is not worth showing.
			val sound = t.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
			val stream = streams.getOrNull(index)
			if (sound.isNotEmpty() && sound.none { it.isSupported } && index + 1 < streams.size) {
				main.post { if (streams.getOrNull(index) === stream) next("no_sound") }
			}
		}

		override fun onPlaybackStateChanged(state: Int) {
			val stream = streams.getOrNull(index)
			if ((state == Player.STATE_READY || state == Player.STATE_ENDED) && stream != null && duration in 1 until stream.shortestMs) {
				// Posted: the player must not be re-prepared from inside its own callback.
				main.post {
					if (player == null || streams.getOrNull(index) !== stream) return@post
					firstFrame = false // the clip's position says nothing about the film
					player?.stop()
					next("too_short")
				}
				return
			}
			val now = SystemClock.elapsedRealtime()
			buffering = state == Player.STATE_BUFFERING
			ended = state == Player.STATE_ENDED
			updateWatching()
			if (state == Player.STATE_READY && fraction > 0f && duration > 0) {
				val at = (duration * fraction).toLong()
				fraction = 0f
				lastSeekAt = now
				waitForLight()
				player?.seekTo(at)
				positionMs = at
				return
			}
			if (state == Player.STATE_READY) {
				retried = false
				letGo() // it goes on now, whatever it waited for
				// Only a jump that had to load; one inside the buffer is there at once.
				if (jumpedAt > 0 && bufferingSince > 0 && bufferingSince - jumpedAt < 1_000) Diagnostics.timing("player_jump_ms", now - jumpedAt)
				jumpedAt = 0
				slowLine = false
				load?.startMs = 0
				loaded = 1f
				if (firstFrame) shown()
			}
			if (state != Player.STATE_BUFFERING) {
				bufferingSince = 0
				return
			}
			bufferingSince = now
			loaded = 0f
			if (!firstFrame || now - lastSeekAt < 3_000 || tookOverAt > 0 && now - tookOverAt < 3_000) return
			Diagnostics.count("player_rebuffer")
			stalls += now
			while (stalls.isNotEmpty() && now - stalls.first() > STALL_WINDOW_MS) stalls.removeFirst()
			if (!meter.silent && SlowLine.tooSlow(need(stream), meter.mbit)) {
				// A short stop every few seconds is worse than one longer one.
				slowLine = true
				load?.patienceMs = SlowLine.patience(++slowStops)
			}
			// Posted: the player must not be re-prepared from inside its own callback.
			if (stalls.size >= MAX_STALLS) main.post { waits("keeps_stalling") }
		}

		override fun onPlayerError(error: PlaybackException) {
			// Code names only: the message can contain the link.
			Diagnostics.count("player_error:" + error.errorCodeName)
			Timber.w("Player: %s", error.errorCodeName)
			// Bad status after it played: usually an expired link, so a fresh one deserves a try.
			val network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
				error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
				error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && firstFrame
			val sound = (error.cause as? AudioSink.InitializationException)?.format?.sampleMimeType
			main.post {
				val p = player ?: return@post
				if (inFront && !network && (heir != null || sound != null && tookOverAt > 0 && SystemClock.elapsedRealtime() - tookOverAt < 3_000)) {
					// Two at once were too much for this TV, or the way out for sound wasn't free yet: says nothing about the film.
					Diagnostics.count("player_handover_clash")
					together = false
					dropHeir("clash")
					remember(p)
					p.prepare()
					return@post
				}
				if (inFront && SoundRefusals.add(context, sound)) {
					// The TV refused this kind of sound: the same film again, without offering it.
					Diagnostics.count("player_sound_refused:$sound")
					remember(p)
					p.prepare()
					return@post
				}
				// Live TV (or anything else) took the decoder: come back to this stream when we're in front.
				if (!inFront) stop() else trouble("error", network)
			}
		}
	}

	private val analytics = object : AnalyticsListener {
		override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
			if (awaitingPicture) { awaitingPicture = false; Diagnostics.timing("player_handover_ms", SystemClock.elapsedRealtime() - tookOverAt) }
			if (firstFrame || linking) return
			// A clip that says "not ready", not the film: the loading screen stays until the film is there.
			if (duration in 1 until (streams.getOrNull(index)?.shortestMs ?: 0)) return
			firstFrame = true
			again = 0
			looks = 0
			// The picture came while it was still loading: from here on the time for a stop counts, not the time since the start.
			if (bufferingSince > 0) bufferingSince = SystemClock.elapsedRealtime()
			// Who hasn't seen the better picture doesn't miss it.
			if (easing) { easing = false; if (opened) lighter = stream?.height ?: 0 }
			// On a slow line the picture is there long before the film can go on: the loading screen stays until then.
			if (!starting) shown()
			if (!online()) worksUnchecked = true
			reconnecting = false
			offlineSince = 0
			updateWatching()
			Diagnostics.timing("player_first_frame_ms", SystemClock.elapsedRealtime() - openedAt)
			// What people really see and hear; and was it the first choice?
			scope.launch { abilities.await()?.let { tv -> Badges.of(tracks, streamName, tv).forEach { Diagnostics.count("player_shows:$it") } } }
			Diagnostics.count("player_choice:${index + 1}")
		}

		override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
			if (scrubbing) return
			Diagnostics.count("player_dropped_frames", droppedFrames.toLong())
			// 4K safety net: too heavy for this TV in the first minute of playing → 1080p, for this film only.
			this@PlayerSession.droppedFrames += droppedFrames
			val stream = streams.getOrNull(index) ?: return
			if (stream.height > 1080 && this@PlayerSession.droppedFrames > MAX_DROPPED && SystemClock.elapsedRealtime() - openedAt < 70_000) {
				main.post { if (streams.getOrNull(index) === stream) next("too_heavy", maxHeight = 1080) }
			}
		}

		override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
			Diagnostics.count("player_decoder:$decoderName")
			Timber.i("Player: video decoder %s", decoderName)
		}
	}

	private companion object {
		const val START_MS = 20_000L
		const val JUST_OPENED_MS = 5_000L
		/** So far ahead of the film a better version gets ready. */
		const val LEAD_MS = 12_000L
		/** Not ready by then: the connection has enough to do with one film. */
		const val HEIR_MS = 60_000L
		/** All sources have answered long before; after this the film is left alone. */
		const val HEIR_UNTIL_MS = 180_000L
		const val STALL_MS = 12_000L
		const val STALL_WINDOW_MS = 180_000L
		const val MAX_STALLS = 4
		/** A link can need TorBox to add the release first. */
		const val LINK_MS = 15_000L
		/** It looks for the internet less and less often, at least this often, and never gives up while the player is open. */
		const val LOOK_MS = 60_000L
		const val AGAIN = 20
		/** By then Android has checked the line several times: if it still says all is well, it's the service. */
		const val LOST_AGAIN = 6
		const val SAMPLE_MS = 300_000L
		/** About 2 s of a 24 fps film. */
		const val MAX_DROPPED = 48
	}
}
