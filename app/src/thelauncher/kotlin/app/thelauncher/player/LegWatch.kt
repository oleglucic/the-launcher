package app.thelauncher.player

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import app.thelauncher.diag.Diagnostics
import app.thelauncher.diag.FilmLog
import app.thelauncher.diag.Leg
import app.thelauncher.stream.Release
import java.io.IOException
import kotlin.math.abs

/**
 * Watches how one stream plays, for the reports: Media3 counts stalls, dropped pictures and speed
 * ([PlaybackStatsListener]); this adds what tells why. Only looks: it never changes how a film plays.
 */
@OptIn(UnstableApi::class)
internal class LegWatch(private val context: Context, private val p: ExoPlayer, private val stream: Stream?, private val number: Int, private val of: Int) : AnalyticsListener {
	private val stats = PlaybackStatsListener(false, null)
	private val startedAt = SystemClock.elapsedRealtime()
	private var linkMs = 0L
	/** Mbit/s that really arrived while it loaded. */
	var line: Double? = null
	private var firstMs = 0L
	private var decoder: String? = null
	private var out: String? = null
	private var aheadUs = 0L
	private var aheadOf = 0L

	/** Since when nothing disturbed the clock. */
	private var quietAt = startedAt
	private var lookedAt = 0L
	private var positionThen = -1L
	private var jumps = 0
	private var off = 0L
	private var heldUp = 0L
	private var least = Long.MAX_VALUE
	private var free = Long.MAX_VALUE
	private var heat = 0
	private var hz = 0f

	init {
		p.addAnalyticsListener(stats)
		p.addAnalyticsListener(this)
	}

	fun linked() { linkMs = SystemClock.elapsedRealtime() - startedAt }

	/** About once a second. */
	fun second() {
		val now = SystemClock.elapsedRealtime()
		val passed = now - lookedAt
		if (lookedAt > 0) heldUp = maxOf(heldUp, passed - 1_000)
		lookedAt = now
		if (!p.isPlaying) { positionThen = -1; return }
		val at = p.currentPosition
		if (positionThen >= 0 && now - quietAt > 2_000) {
			val jump = at - positionThen - passed
			if (abs(jump) >= JUMP_MS) {
				jumps++
				off += jump
				FilmLog.note("clock $jump")
			}
		}
		positionThen = at
		// Not at the very end, where there is nothing left to load.
		if (now - quietAt > 30_000 && p.duration - at > 90_000) least = minOf(least, p.totalBufferedDuration)
	}

	/** About once a minute: these cost a little. */
	fun minute() {
		runCatching {
			val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
			free = minOf(free, memory.availMem / (1024 * 1024))
			heat = maxOf(heat, context.getSystemService(PowerManager::class.java).currentThermalStatus)
			hz = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).refreshRate
		}
	}

	fun close(why: String): Leg {
		val leg = look(why)
		p.removeAnalyticsListener(stats)
		p.removeAnalyticsListener(this)
		return leg
	}

	fun look(why: String): Leg {
		val s = stats.combinedPlaybackStats
		val length = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }
		val size = stream?.release?.size
		return Leg(
			n = number, of = of, end = why,
			promised = stream?.release?.let(::promise),
			picture = p.videoFormat?.let(::picture),
			sound = p.audioFormat?.let { listOfNotNull(it.sampleMimeType?.substringAfter('/'), "${it.channelCount}ch".takeIf { _ -> it.channelCount > 0 }).joinToString(" ") },
			out = out, decoder = decoder, linkMs = linkMs, firstPictureMs = firstMs,
			playedS = s.totalPlayTimeMs / 1000,
			far = if (length != null) (p.currentPosition * 100 / length).toInt().coerceIn(0, 100) else 0,
			stalls = s.totalRebufferCount, stallMs = s.totalRebufferTimeMs.coerceAtLeast(0), worstStallMs = s.maxRebufferTimeMs.coerceAtLeast(0),
			leastStoreMs = least.takeIf { it != Long.MAX_VALUE },
			dropped = s.totalDroppedFrames,
			aheadMs = if (aheadOf > 0) aheadUs / aheadOf / 1000 else null,
			soundDry = s.totalAudioUnderruns, clockJumps = jumps, clockOffMs = off, heldUpMs = heldUp,
			fileMbit = if (size != null && length != null) tenths(size * 8.0 / 1000 / length) else 0f,
			netMbit = tenths(line ?: (s.meanBandwidth.coerceAtLeast(0) / 1e6)),
			freeMemoryMb = free.takeIf { it != Long.MAX_VALUE } ?: 0,
			heat = heat, screenHz = tenths(hz.toDouble()),
		)
	}

	override fun onIsPlayingChanged(eventTime: AnalyticsListener.EventTime, isPlaying: Boolean) { quietAt = SystemClock.elapsedRealtime(); positionThen = -1 }

	override fun onPositionDiscontinuity(eventTime: AnalyticsListener.EventTime, oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
		quietAt = SystemClock.elapsedRealtime()
		positionThen = -1
		if (reason == Player.DISCONTINUITY_REASON_INTERNAL) Diagnostics.count("player_moved_by_itself")
	}

	override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
		if (firstMs == 0L) firstMs = SystemClock.elapsedRealtime() - startedAt
	}

	override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) { decoder = decoderName }

	override fun onVideoFrameProcessingOffset(eventTime: AnalyticsListener.EventTime, totalProcessingOffsetUs: Long, frameCount: Int) {
		aheadUs += totalProcessingOffsetUs
		aheadOf += frameCount
	}

	override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
		out = encoding(audioTrackConfig.encoding) + " ${audioTrackConfig.sampleRate} store ${audioTrackConfig.bufferSize}" +
			(if (audioTrackConfig.tunneling) " tunnel" else "") + if (audioTrackConfig.offload) " offload" else ""
	}

	override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) = Diagnostics.count("player_sound_dry")

	override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
		val gap = audioSinkError as? AudioSink.UnexpectedDiscontinuityException
		if (gap != null) Diagnostics.timing("player_sound_gap_ms", abs(gap.actualPresentationTimeUs - gap.expectedPresentationTimeUs) / 1000)
		else Diagnostics.count("player_sound_error:" + audioSinkError.javaClass.simpleName)
	}

	override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) = Diagnostics.count("player_codec_error:video")

	override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) = Diagnostics.count("player_codec_error:audio")

	override fun onLoadError(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData, error: IOException, wasCanceled: Boolean) {
		// The kind only: these errors quote the link.
		if (!wasCanceled) Diagnostics.count("player_load_error:" + ((error as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: error.javaClass.simpleName))
	}

	internal companion object {
		/** Smaller steps are the clock settling. */
		private const val JUMP_MS = 120L

		private fun tenths(v: Double): Float = Math.round(v * 10) / 10f

		/** Quality only; the name itself says which film it is. */
		fun promise(r: Release): String = listOfNotNull(
			r.height?.let { "${it}p" }, r.codec, "hdr".takeIf { r.hdr }, "dv".takeIf { r.dolbyVision }, "atmos".takeIf { r.atmos },
			r.channels, r.audio.sorted().joinToString("+").ifEmpty { null }, "source${r.source}", "long".takeIf { r.cut != null }, "read".takeIf { r.known },
		).joinToString(" ")

		@OptIn(UnstableApi::class)
		private fun picture(f: Format): String = listOfNotNull(
			"${f.width}x${f.height}", f.sampleMimeType?.substringAfter('/'),
			when (f.colorInfo?.colorTransfer) { C.COLOR_TRANSFER_ST2084 -> "hdr10"; C.COLOR_TRANSFER_HLG -> "hlg"; else -> null },
			f.frameRate.takeIf { it > 0 }?.let { "${tenths(it.toDouble())}fps" },
		).joinToString(" ")

		@OptIn(UnstableApi::class)
		private fun encoding(e: Int): String = when (e) {
			C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> "pcm"
			C.ENCODING_AC3 -> "ac3"
			C.ENCODING_E_AC3 -> "eac3"
			C.ENCODING_E_AC3_JOC -> "eac3_atmos"
			C.ENCODING_DTS -> "dts"
			C.ENCODING_DTS_HD -> "dts_hd"
			C.ENCODING_DOLBY_TRUEHD -> "truehd"
			else -> "encoding_$e"
		}
	}
}
