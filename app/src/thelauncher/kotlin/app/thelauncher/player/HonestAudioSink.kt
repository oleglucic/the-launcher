package app.thelauncher.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import app.thelauncher.stream.SoundRefusals

/** Doesn't offer the TV a sound format it has already refused, but the simpler one inside it. */
@OptIn(UnstableApi::class)
private class HonestAudioSink(private val context: Context, sink: AudioSink) : ForwardingAudioSink(sink) {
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
}

@OptIn(UnstableApi::class)
class PlayerRenderers(context: Context) : DefaultRenderersFactory(context) {
	override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? =
		super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)?.let { HonestAudioSink(context, it) }
}
