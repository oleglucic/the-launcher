package app.thelauncher.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * What a player that waits in the background may use already. A TV has one way out for untouched Dolby
 * or DTS, and a weak one only a single video decoder: those are the film's until the change.
 */
class Gate(@Volatile var sound: Boolean, @Volatile var video: Boolean)

/** A better version of the running film, made ready beside it at the picture where it will take over. */
@OptIn(UnstableApi::class)
internal class Heir(val player: ExoPlayer, val stream: Stream, val address: String, val gate: Gate, val load: FilmLoad, val since: Long) {
	/** The change is asked for at this very place in the film. */
	var message: PlayerMessage? = null
	/** It has opened and fits; from here on only the right moment is missing. */
	var fits = false
	/** The jump to its own full picture is under way until then. */
	var settledAt = 0L
	var tries = 0

	/** It's the film now: no more holding back. */
	fun promote() { load.beside = false }

	fun drop() {
		message?.cancel()
		player.release()
	}
}

/**
 * How much film is kept in store. [beside]: only a few seconds, as long as another player has the memory.
 * Fills up again at half: a line that goes slow for a minute then finds more in store.
 */
@OptIn(UnstableApi::class)
internal class FilmLoad private constructor(private val store: DefaultAllocator, private val bytes: Int, private val besideBytes: Int, maxMs: Int, @Volatile var beside: Boolean) : DefaultLoadControl(
	store, maxMs / 2, maxMs / 2, maxMs, maxMs, FIRST_MS.toInt(), FIRST_MS.toInt(), USUAL_MS.toInt(), USUAL_MS.toInt(), bytes, false, false, 0, false,
) {
	/** On a slow line: this much film, in ms, before it goes on after a stop. 0: the usual. */
	@Volatile var patienceMs = 0L
	/** The same before its first picture, for a version that was changed to because of the line. */
	@Volatile var startMs = 0L

	/** Enough is there, but the loader's light is still on its way: the film stands on its first picture and goes on loading. */
	@Volatile var held = false
		private set
	@Volatile private var onEnough: (() -> Unit)? = null

	/** Nothing plays until [letGo]. [onEnough]: it could begin now; told once, not on the main thread. */
	fun hold(onEnough: () -> Unit) { this.onEnough = onEnough; held = true }

	fun letGo() { held = false; onEnough = null }

	private val enough = bytes / 10 * 8

	/** How much of what it needs before it goes on is there, 0 to 1. [first]: before its first picture. */
	fun share(bufferedMs: Long, first: Boolean): Float {
		val own = if (first) startMs else patienceMs
		val wanted = if (own > 0) own else if (first) FIRST_MS else USUAL_MS
		return maxOf(bufferedMs.toFloat() / wanted, if (own > 0) store.totalBytesAllocated.toFloat() / enough else 0f).coerceIn(0f, 1f)
	}

	override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
		val wanted = if (parameters.rebuffering) patienceMs else startMs
		// Never more than fits: then it would wait for ever.
		if (wanted > 0 && parameters.bufferedDurationUs < wanted * 1_000 && store.totalBytesAllocated < enough) return false
		if (!super.shouldStartPlayback(parameters)) return false
		if (!held) return true
		onEnough?.let { onEnough = null; it() }
		return false
	}

	override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
		if (beside && (parameters.bufferedDurationUs > BESIDE_US || store.totalBytesAllocated >= besideBytes)) return false
		return super.shouldContinueLoading(parameters)
	}

	companion object {
		private const val BESIDE_US = 8_000_000L
		/** Before it goes on after a stop, on a line that is fast enough. */
		const val USUAL_MS = 4_000L
		/** Before the first picture. */
		const val FIRST_MS = 1_500L
		fun of(bytes: Int, maxMs: Int, beside: Boolean) = FilmLoad(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE), bytes, bytes / 3, maxMs, beside)
	}
}

/** Reads and waits, but takes the TV's only decoder no sooner than the gate opens. */
@OptIn(UnstableApi::class)
internal class WaitingVideo(context: Context, private val gate: Gate, selector: MediaCodecSelector, fallback: Boolean, handler: Handler, listener: VideoRendererEventListener, joiningMs: Long) : MediaCodecVideoRenderer(
	MediaCodecVideoRenderer.Builder(context).setMediaCodecSelector(selector).setEnableDecoderFallback(fallback).setEventHandler(handler).setEventListener(listener).setAllowedJoiningTimeMs(joiningMs).setMaxDroppedFramesToNotify(50),
) {
	override fun shouldInitCodec(codecInfo: MediaCodecInfo): Boolean = gate.video && super.shouldInitCodec(codecInfo)
}

@OptIn(UnstableApi::class)
internal object Handover {
	/** Two decoders at once for these files, by the TV's own word. */
	fun twoDecoders(context: Context, now: Tracks, better: Stream): Boolean {
		val playing = selected(now, C.TRACK_TYPE_VIDEO)?.sampleMimeType ?: return false
		// A name that doesn't say it: then the TV has to manage with either of the usual two.
		val next = when (better.release?.codec) { "hevc" -> listOf("video/hevc"); "av1" -> listOf("video/av01"); "avc" -> listOf("video/avc"); else -> listOf("video/avc", "video/hevc") }
		// Pictures in 4K fill the memory of a small TV twice over.
		if (better.height > 1080 && !app.thelauncher.images.Images.highRes(context)) return false
		return (next + playing).distinct().all { type ->
			android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
				.firstOrNull { !it.isEncoder && it.isHardwareAccelerated && type in it.supportedTypes }
				?.let { runCatching { it.getCapabilitiesForType(type).maxSupportedInstances >= 2 }.getOrDefault(false) } == true
		}
	}

	fun selected(tracks: Tracks, type: Int): androidx.media3.common.Format? = tracks.groups.firstOrNull { it.type == type && it.isSelected }
		?.let { g -> (0 until g.length).firstOrNull(g::isTrackSelected)?.let(g::getTrackFormat) }

	/** null when [next] can take over from [now]; else why not. */
	fun mismatch(now: ExoPlayer, next: ExoPlayer): String? {
		val a = now.duration
		val b = next.duration
		if (a == C.TIME_UNSET || b == C.TIME_UNSET || kotlin.math.abs(a - b) > SAME_LENGTH_MS) return "length" // another cut, or another speed
		if (!next.isCurrentMediaItemSeekable) return "no_seek"
		val seen = selected(now.currentTracks, C.TRACK_TYPE_VIDEO)
		val better = selected(next.currentTracks, C.TRACK_TYPE_VIDEO) ?: return "no_picture"
		// The name promised more than the file holds.
		if (seen != null && better.width < seen.width) return "smaller"
		val heard = selected(now.currentTracks, C.TRACK_TYPE_AUDIO) ?: return null
		val sound = selected(next.currentTracks, C.TRACK_TYPE_AUDIO) ?: return "no_sound"
		val from = app.thelauncher.stream.Lang.of(heard.language)
		val to = app.thelauncher.stream.Lang.of(sound.language)
		return if (from != null && to != null && from != to) "language" else null
	}

	private const val SAME_LENGTH_MS = 1_500L
}
