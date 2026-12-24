package app.thelauncher.player

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.VideoRendererEventListener
import app.thelauncher.diag.Diagnostics
import app.thelauncher.stream.SoundRefusals
import java.nio.ByteBuffer

/**
 * Doesn't offer the TV a sound format it has already refused, but the simpler one inside it.
 *
 * And keeps sound and picture together after a stutter. Sound that goes to the TV as it is in the file
 * (Dolby, DTS) has only a small store there. When that runs dry, Android starts the same channel again
 * and the TV may no longer play what its clock says; the count of such moments stays at 0, so the
 * player can't know. A new channel starts with a right clock, as when the user picks another track.
 */
@OptIn(UnstableApi::class)
private class HonestAudioSink(private val context: Context, sink: AudioSink, private val gate: Gate?) : ForwardingAudioSink(sink) {
	/** The sound goes to the TV untouched. */
	private var untouched = false
	private var playing = false
	/** When the TV was last offered sound; 0: not since it began to play. */
	private var fedAt = 0L
	private var ranDry = false
	/** Part of the last piece is already with the TV. */
	private var halfway = false
	private var renewedAt = 0L

	private fun checkDry() {
		if (untouched && playing && fedAt > 0 && SystemClock.elapsedRealtime() - fedAt >= DRY_MS) ranDry = true
	}

	private fun forget() {
		ranDry = false
		halfway = false
		fedAt = 0L
	}

	private val waiting: Boolean get() = gate?.sound == false

	/** While it waits, sound must not keep the player from being ready. */
	override fun hasPendingData(): Boolean = waiting || super.hasPendingData()

	override fun play() {
		playing = true
		fedAt = 0L
		super.play()
	}

	override fun pause() {
		// Waiting for the network ends here: the store is empty by now.
		checkDry()
		playing = false
		super.pause()
	}

	override fun flush() {
		forget()
		super.flush()
	}

	override fun reset() {
		forget()
		playing = false
		super.reset()
	}

	override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
		// Another player still has the TV's sound.
		if (waiting) return false
		checkDry()
		val now = SystemClock.elapsedRealtime()
		if (ranDry && (renewedAt == 0L || now - renewedAt >= REST_MS)) {
			val broken = halfway
			renewedAt = now
			Diagnostics.count("sound_renewed")
			flush()
			// A new channel can't begin in the middle of a piece: on with the next one.
			if (broken) return true
		}
		fedAt = now
		return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount).also { done -> halfway = !done && buffer.position() > 0 }
	}

	private fun simpler(format: Format): Format {
		val inside = SoundRefusals.SIMPLER[format.sampleMimeType] ?: return format
		return if (SoundRefusals.has(context, format.sampleMimeType)) format.buildUpon().setSampleMimeType(inside).build() else format
	}

	override fun supportsFormat(format: Format): Boolean = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

	override fun getFormatSupport(format: Format): Int {
		val real = simpler(format)
		return if (SoundRefusals.has(context, real.sampleMimeType)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(real)
	}

	override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
		val real = simpler(audioSinkConfig.format)
		untouched = real.sampleMimeType != MimeTypes.AUDIO_RAW
		if (real === audioSinkConfig.format) return super.configure(audioSinkConfig)
		// Everything else stays as it was; the builder can't change only the format.
		@Suppress("DEPRECATION")
		super.configure(
			AudioSink.AudioSinkConfig.Builder(real)
				.setPreferredBufferSizeOverride(audioSinkConfig.preferredBufferSizeOverride)
				.setOutputChannelMapping(audioSinkConfig.outputChannelMapping)
				.setTimeline(audioSinkConfig.timeline)
				.setMediaPeriodId(audioSinkConfig.mediaPeriodId)
				.build(),
		)
	}

	private companion object {
		/** The store measured on the VOX holds about 170 ms; the player fills it up every 10 ms. */
		const val DRY_MS = 200L
		/** A TV that can't keep up isn't interrupted all the time. */
		const val REST_MS = 5_000L
	}
}

/** [gate]: for a player that waits beside another one. */
@OptIn(UnstableApi::class)
class PlayerRenderers(context: Context, private val gate: Gate? = null) : DefaultRenderersFactory(context) {
	override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? =
		super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)?.let { HonestAudioSink(context, it, gate) }

	override fun buildVideoRenderers(
		context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
		eventHandler: Handler, eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
	) {
		if (gate == null || gate.video) super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
		else out += WaitingVideo(context, gate, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, allowedVideoJoiningTimeMs)
	}
}
