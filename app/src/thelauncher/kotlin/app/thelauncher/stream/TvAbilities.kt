package app.thelauncher.stream

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities

/** What this TV can really play, read from its own decoder list (never from its name). */
class TvAbilities internal constructor(
	/** Tallest picture per codec that a hardware decoder accepts. */
	private val heights: Map<String, Int>,
	private val hevcTenBit: Boolean,
	val hdr: Boolean,
	val dolbyVision: Boolean,
	private val audio: Set<String>,
	/** Formats whose Atmos part really comes out as Atmos: "eac3", "truehd". */
	private val atmos: Set<String> = emptySet(),
) {
	fun canShow(r: Release): Boolean {
		val height = r.height ?: 1080
		// Unknown codec: 4K releases are practically always HEVC, the rest H.264.
		val codec = r.codec ?: if (height > 1080) "hevc" else "avc"
		if ((heights[codec] ?: 0) < height) return false
		if (codec == "hevc" && r.tenBit && !hevcTenBit) return false
		if (codec == "avc" && r.tenBit) return false // no TV chip decodes 10-bit H.264
		return !(r.dolbyVisionOnly && !dolbyVision)
	}

	/** False only when every sound format the name mentions is one this TV can't play. */
	fun canHear(r: Release): Boolean = r.audio.isEmpty() || r.audio.any { it in audio }

	fun plays(format: String): Boolean = format in audio

	/** Streaming Atmos is Dolby Digital Plus, disc Atmos is TrueHD; a name that says neither is the first. */
	fun hearsAtmos(format: String): Boolean = format in atmos

	/** For reports: what this TV can do, e.g. "hevc 2160, avc 1080" and "aac, ac3". */
	val picture: String get() = heights.filter { it.value > 0 }.map { "${it.key} ${it.value}" }.joinToString()
	val sound: String get() = audio.sorted().joinToString()

	companion object {
		private val VIDEO = mapOf("hevc" to "video/hevc", "avc" to "video/avc", "av1" to "video/av01")
		private val SOUND = mapOf(
			"aac" to listOf("audio/mp4a-latm"), "ac3" to listOf("audio/ac3"), "eac3" to listOf("audio/eac3"),
			"opus" to listOf("audio/opus"), "flac" to listOf("audio/flac"),
			"dts" to listOf("audio/vnd.dts", "audio/vnd.dts.hd"), "truehd" to listOf("audio/true-hd"),
		)
		private val PASSED_ON = mapOf("ac3" to C.ENCODING_AC3, "eac3" to C.ENCODING_E_AC3, "dts" to C.ENCODING_DTS, "truehd" to C.ENCODING_DOLBY_TRUEHD)

		/** Read again for every search: a soundbar can be plugged in at any time. */
		@OptIn(UnstableApi::class)
		fun read(context: Context): TvAbilities {
			val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
			val hardware = decoders.filter { it.isHardwareAccelerated }
			fun supports(type: String, height: Int) = hardware.any { info ->
				type in info.supportedTypes && runCatching {
					info.getCapabilitiesForType(type).videoCapabilities?.isSizeSupported(height * 16 / 9, height) == true
				}.getOrDefault(false)
			}
			val heights = VIDEO.mapValues { (_, type) -> listOf(2160, 1080, 720).firstOrNull { supports(type, it) } ?: 0 }
			val tenBit = hardware.any { info ->
				"video/hevc" in info.supportedTypes && info.getCapabilitiesForType("video/hevc").profileLevels.any {
					it.profile == CodecProfileLevel.HEVCProfileMain10 || it.profile == CodecProfileLevel.HEVCProfileMain10HDR10
				}
			}
			val types = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
				?.let { @Suppress("DEPRECATION") it.hdrCapabilities?.supportedHdrTypes }?.toSet().orEmpty()
			val output = runCatching { AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null) }.getOrNull()
			val audio = SOUND.filter { (name, mimes) ->
				decoders.any { d -> mimes.any { it in d.supportedTypes } } ||
					PASSED_ON[name]?.let { output?.supportsEncoding(it) } == true && !SoundRefusals.has(context, mimes.first())
			}.keys
			val atmos = setOfNotNull(
				"eac3".takeIf { decoders.any { d -> "audio/eac3-joc" in d.supportedTypes } || output?.supportsEncoding(C.ENCODING_E_AC3_JOC) == true },
				"truehd".takeIf { output?.supportsEncoding(C.ENCODING_DOLBY_TRUEHD) == true && !SoundRefusals.has(context, "audio/true-hd") },
			)
			return TvAbilities(
				heights = heights,
				hevcTenBit = tenBit,
				hdr = Display.HdrCapabilities.HDR_TYPE_HDR10 in types || Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in types,
				dolbyVision = Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in types && hardware.any { "video/dolby-vision" in it.supportedTypes },
				audio = audio,
				atmos = atmos,
			)
		}
	}
}
