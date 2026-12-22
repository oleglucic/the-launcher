package app.thelauncher.player

import android.app.ActivityManager
import android.content.Context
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
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.thelauncher.diag.Diagnostics
import timber.log.Timber

/** One way to play the title. Links can carry account tokens: never log or report [url]. */
data class Stream(val url: String)

/**
 * Plays the first of [streams] that works. When one can't start, breaks or keeps stalling, the
 * next one takes over at the same position. Survives the screen going away: [stop] frees the
 * decoder and memory, [start] picks up where it was.
 */
@OptIn(UnstableApi::class)
class PlayerSession(private val context: Context, private val streams: List<Stream>, private var positionMs: Long = 0L) {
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
	/** Every stream was tried and none plays. */
	var failed by mutableStateOf(false)
		private set
	var tracks by mutableStateOf(Tracks.EMPTY)
		private set

	private val main = Handler(Looper.getMainLooper())
	private var wantPlay = true
	private var openedAt = 0L
	private var firstFrame = false
	private var bufferingSince = 0L
	private var retried = false
	private var playedMs = 0L
	private var lastTick = 0L
	/** When playback ran dry by itself (not after a seek), for "keeps stalling". */
	private val stalls = ArrayDeque<Long>()
	private var lastSeekAt = 0L

	val position: Long get() = player?.takeIf { it.playbackState != Player.STATE_IDLE }?.currentPosition ?: positionMs
	val duration: Long get() = player?.duration?.takeIf { it != C.TIME_UNSET } ?: 0L
	val buffered: Long get() = player?.bufferedPosition ?: 0L

	fun start() {
		if (player != null || failed) return
		val p = build()
		player = p
		p.addListener(listener)
		p.addAnalyticsListener(analytics)
		open(p)
		lastTick = SystemClock.elapsedRealtime()
		main.post(tick)
	}

	fun stop() {
		val p = player ?: return
		main.removeCallbacks(tick)
		remember(p)
		wantPlay = p.playWhenReady
		player = null
		p.release()
		if (playedMs > 0) Diagnostics.timing("player_minutes", playedMs / 60_000)
		playedMs = 0
		playing = false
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

	private fun build(): ExoPlayer {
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
		return ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
			.setLoadControl(load)
			.setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
			.setAudioAttributes(
				AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
				/* handleAudioFocus = */ true,
			)
			.setHandleAudioBecomingNoisy(true)
			.build()
	}

	private fun open(p: ExoPlayer) {
		val stream = streams.getOrNull(index) ?: return fail()
		openedAt = SystemClock.elapsedRealtime()
		bufferingSince = openedAt
		firstFrame = false
		buffering = true
		ended = false
		stalls.clear()
		p.setSeekParameters(SeekParameters.PREVIOUS_SYNC)
		p.setMediaItem(MediaItem.fromUri(stream.url), positionMs)
		p.playWhenReady = wantPlay
		p.prepare()
		Diagnostics.count("player_open")
	}

	private fun next(reason: String) {
		val p = player ?: return
		remember(p)
		wantPlay = p.playWhenReady
		Diagnostics.count("player_switch:$reason")
		Timber.i("Player: stream %d of %d dropped (%s)", index + 1, streams.size, reason)
		if (index + 1 >= streams.size) return fail()
		index++
		retried = false
		open(p)
	}

	private fun fail() {
		failed = true
		buffering = false
		Diagnostics.count("player_failed")
		stop()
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
			}
			lastTick = now
			if (p.playbackState == Player.STATE_BUFFERING && p.playWhenReady && bufferingSince > 0) {
				val limit = if (firstFrame) STALL_MS else START_MS
				// Only when there's something to switch to: a slow stream beats no stream.
				if (now - bufferingSince > limit && index + 1 < streams.size) next(if (firstFrame) "stalled" else "slow_start")
			}
			main.postDelayed(this, 1_000)
		}
	}

	private val listener = object : Player.Listener {
		override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }

		override fun onTracksChanged(t: Tracks) { tracks = t }

		override fun onPlaybackStateChanged(state: Int) {
			val now = SystemClock.elapsedRealtime()
			buffering = state == Player.STATE_BUFFERING
			ended = state == Player.STATE_ENDED
			if (state == Player.STATE_READY) retried = false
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
			val network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
				error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
			main.post {
				val p = player ?: return@post
				// A Wi-Fi hiccup isn't the stream's fault: same one once more, then the next.
				if (network && !retried) {
					remember(p)
					retried = true
					open(p)
				} else {
					next("error")
				}
			}
		}
	}

	private val analytics = object : AnalyticsListener {
		override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
			if (firstFrame) return
			firstFrame = true
			Diagnostics.timing("player_first_frame_ms", SystemClock.elapsedRealtime() - openedAt)
		}

		override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
			Diagnostics.count("player_dropped_frames", droppedFrames.toLong())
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
	}
}
