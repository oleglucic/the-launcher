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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.thelauncher.diag.Diagnostics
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
	private val streams: List<Stream>,
	private var positionMs: Long = 0L,
	/** Where to start as a share of the length, when only that is known (Simkl). */
	private var fraction: Float = 0f,
	private val audioLanguages: List<String> = emptyList(),
	/** The screen follows the film's frame rate, even with a short black screen (a setting). */
	val forceFrameRate: Boolean = false,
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
	val streamName: String get() = streams.getOrNull(index)?.name.orEmpty()

	/** False while another app covers us: a decoder lost then says nothing about the stream. */
	var inFront = true

	private val main = Handler(Looper.getMainLooper())
	private val scope = MainScope()
	/** What this TV can show, for honest badges. Read beside the film: it takes a slow TV a moment. */
	val abilities = scope.async(Dispatchers.Default) { runCatching { TvAbilities.read(context) }.getOrNull() }
	private var opening: Job? = null
	private var offlineSince = 0L
	/** A film played while Android said "no internet" (its check is blocked on some networks): don't believe it. */
	private var worksUnchecked = false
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
	private var lastSeekAt = 0L
	/** Chosen tracks, kept while the player itself is rebuilt. */
	private var selection: TrackSelectionParameters? = null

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

	fun setPlay(play: Boolean) {
		val p = player ?: return
		if (play && p.playbackState == Player.STATE_ENDED) p.seekTo(0)
		p.playWhenReady = play
	}

	/** Lands on a picture the decoder can start from at once, always in the direction asked for. */
	fun seekTo(ms: Long) {
		val p = player ?: return
		p.setSeekParameters(if (ms >= p.currentPosition) SeekParameters.NEXT_SYNC else SeekParameters.PREVIOUS_SYNC)
		lastSeekAt = SystemClock.elapsedRealtime()
		p.seekTo(ms)
	}

	/** Exactly there: nothing of what comes after a skipped part is lost. */
	fun skipTo(ms: Long) {
		val p = player ?: return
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

	private fun build(): ExoPlayer {
		scrubbing = false
		// Buffers live in the app's Java heap, which is small on these TVs (128 MB on the VOX).
		val heapMb = context.getSystemService(ActivityManager::class.java).memoryClass
		val load = DefaultLoadControl.Builder()
			.setBufferDurationsMs(20_000, 60_000, 1_500, 4_000)
			.setTargetBufferBytes((heapMb / 3).coerceIn(24, 80) * 1024 * 1024)
			.setPrioritizeTimeOverSizeThresholds(false)
			.build()
		val http = DefaultHttpDataSource.Factory()
			.setUserAgent("TheLauncher/1.0 (Android TV)")
			.setConnectTimeoutMs(8_000)
			.setReadTimeoutMs(10_000)
		return ExoPlayer.Builder(context, PlayerRenderers(context).setEnableDecoderFallback(true))
			.setLoadControl(load)
			.setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
			.setAudioAttributes(
				AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
				/* handleAudioFocus = */ true,
			)
			.setHandleAudioBecomingNoisy(true)
			.build()
			.apply {
				trackSelectionParameters = selection ?: trackSelectionParameters.buildUpon()
					.setPreferredAudioLanguages(*audioLanguages.toTypedArray())
					.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
					.build()
				if (forceFrameRate) videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
			}
	}

	private fun open(p: ExoPlayer) {
		val stream = streams.getOrNull(index) ?: return fail()
		openedAt = SystemClock.elapsedRealtime()
		bufferingSince = openedAt
		firstFrame = false
		droppedFrames = 0
		buffering = true
		ended = false
		stalls.clear()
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
				return@launch trouble("no_link", network = e is java.io.IOException)
			}
			if (player !== p) return@launch
			address = url
			bufferingSince = SystemClock.elapsedRealtime()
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
			bufferingSince = 0
			return
		}
		// A hiccup or an expired link: the same stream once more with a fresh link, then the next.
		if (network && !retried) {
			retried = true
			open(p)
		} else {
			next(reason)
		}
	}

	private fun online(): Boolean {
		val cm = context.getSystemService(ConnectivityManager::class.java)
		val network = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
		return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) || worksUnchecked
	}

	private fun connected(): Boolean = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null

	/** Moves to the next stream, or to the next one no taller than [maxHeight]. */
	private fun next(reason: String, maxHeight: Int = Int.MAX_VALUE) {
		val p = player ?: return
		val target = (index + 1 until streams.size).firstOrNull { streams[it].height <= maxHeight }
		if (target == null && maxHeight != Int.MAX_VALUE) return // nothing lighter: keep playing this one
		remember(p)
		Diagnostics.count("player_switch:$reason")
		Timber.i("Player: stream %d of %d dropped (%s)", index + 1, streams.size, reason)
		if (target == null) return fail()
		index = target
		retried = false
		open(p)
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
		watching = p != null && firstFrame && p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
	}

	private fun remember(p: ExoPlayer) {
		// Before the first picture the player's own position can still be 0: keep the one we asked for.
		if (firstFrame) positionMs = p.currentPosition
	}

	private val tick = object : Runnable {
		override fun run() {
			val p = player ?: return
			val now = SystemClock.elapsedRealtime()
			if (p.isPlaying) {
				playedMs += now - lastTick
				remember(p)
				if (now > sampleAt) {
					if (sampleAt > 0) Diagnostics.sample(context, "player_memory_pss_kb")
					sampleAt = now + SAMPLE_MS
				}
			}
			lastTick = now
			if (reconnecting) {
				if (online()) {
					reconnecting = false
					offlineSince = 0
					open(p)
				} else if (now - offlineSince > OFFLINE_MS) {
					return fail()
				} else if (connected() && now - openedAt > 10_000) {
					open(p) // Android's check can be wrong: see for ourselves
				}
			}
			if (p.playbackState == Player.STATE_BUFFERING && p.playWhenReady && bufferingSince > 0) {
				val limit = if (firstFrame) STALL_MS else START_MS
				// Only when there's something to switch to: a slow stream beats no stream.
				if (now - bufferingSince > limit) {
					if (!online()) trouble("offline", network = true)
					else if (index + 1 < streams.size) next(if (firstFrame) "stalled" else "slow_start")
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
				player?.seekTo(at)
				positionMs = at
				return
			}
			if (state == Player.STATE_READY) {
				retried = false
				// Only a jump that had to load; one inside the buffer is there at once.
				if (jumpedAt > 0 && bufferingSince > 0 && bufferingSince - jumpedAt < 1_000) Diagnostics.timing("player_jump_ms", now - jumpedAt)
				jumpedAt = 0
			}
			if (state != Player.STATE_BUFFERING) {
				bufferingSince = 0
				return
			}
			bufferingSince = now
			if (!firstFrame || now - lastSeekAt < 3_000) return
			Diagnostics.count("player_rebuffer")
			stalls += now
			while (stalls.isNotEmpty() && now - stalls.first() > STALL_WINDOW_MS) stalls.removeFirst()
			// Posted: the player must not be re-prepared from inside its own callback.
			if (stalls.size >= MAX_STALLS && index + 1 < streams.size) main.post { next("keeps_stalling") }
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
			if (firstFrame) return
			firstFrame = true
			opened = true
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
		const val STALL_MS = 12_000L
		const val STALL_WINDOW_MS = 180_000L
		const val MAX_STALLS = 4
		/** A link can need TorBox to add the release first. */
		const val LINK_MS = 15_000L
		const val OFFLINE_MS = 120_000L
		const val SAMPLE_MS = 300_000L
		/** About 2 s of a 24 fps film. */
		const val MAX_DROPPED = 48
	}
}
