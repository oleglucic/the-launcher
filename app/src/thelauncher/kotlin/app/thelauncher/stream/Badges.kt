package app.thelauncher.stream

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/** Short marks for picture and sound: "4K", "Dolby Vision", "Atmos", "5.1". Best first, never more than four. */
object Badges {
	/**
	 * What [tv] makes of a release (details page): never what's only in the file. Dolby Vision with an
	 * HDR10 layer is HDR on a TV without Dolby Vision; a disc's TrueHD or DTS falls back to its 5.1 track.
	 */
	fun of(r: Release, tv: TvAbilities): List<String> {
		val best = setOf("truehd", "dts").filter { it in r.audio }
		val lost = best.isNotEmpty() && best.none(tv::plays)
		val carrier = if ("truehd" in r.audio) "truehd" else "eac3"
		return listOfNotNull(
			picture(r.height ?: 0),
			when { r.dolbyVision && tv.dolbyVision -> "Dolby Vision"; r.hdr && !r.dolbyVisionOnly && tv.hdr -> "HDR"; else -> null },
			when {
				r.atmos && tv.hearsAtmos(carrier) -> "Atmos"
				"truehd" in r.audio && tv.plays("truehd") -> "TrueHD"
				"dts" in r.audio && tv.plays("dts") -> "DTS"
				else -> null
			},
			r.channels?.let { if (lost) "5.1" else it }?.takeIf { tv.canHear(r) },
		)
	}

	/** What is really playing on [tv]. */
	@OptIn(UnstableApi::class)
	fun of(tracks: Tracks, fileName: String, tv: TvAbilities): List<String> {
		fun playing(type: Int): Format? = tracks.groups.firstOrNull { it.type == type && it.isSelected }
			?.let { g -> (0 until g.length).firstOrNull(g::isTrackSelected)?.let(g::getTrackFormat) }
		val video = playing(C.TRACK_TYPE_VIDEO)
		return listOfNotNull(
			// Wide films are cut in height: 1920×800 is still 1080p.
			video?.let { picture(maxOf(it.height, it.width * 9 / 16)) },
			when {
				video == null -> null
				video.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION && tv.dolbyVision -> "Dolby Vision"
				!tv.hdr -> null
				video.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 || video.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HDR"
				else -> null
			},
		) + sound(playing(C.TRACK_TYPE_AUDIO), fileName).let { all -> if (tv.hearsAtmos("eac3") || tv.hearsAtmos("truehd")) all else all - "Atmos" }
	}

	/** Also beside each audio track in the list. */
	@OptIn(UnstableApi::class)
	fun sound(audio: Format?, fileName: String = ""): List<String> {
		val mime = audio?.sampleMimeType ?: return emptyList()
		val kind = when {
			mime == MimeTypes.AUDIO_E_AC3_JOC -> "Atmos"
			mime == MimeTypes.AUDIO_TRUEHD -> if (fileName.contains("atmos", ignoreCase = true)) "Atmos" else "TrueHD"
			mime.startsWith("audio/vnd.dts") -> "DTS"
			else -> null
		}
		return listOfNotNull(kind, channels(audio.channelCount))
	}

	private fun picture(height: Int) = when { height >= 2000 -> "4K"; height >= 1000 -> "1080p"; height >= 700 -> "720p"; else -> null }
	private fun channels(count: Int) = when (count) { 6 -> "5.1"; 7 -> "6.1"; 8 -> "7.1"; else -> null }
}
