package app.thelauncher.stream

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/** Short marks for picture and sound: "4K", "Dolby Vision", "Atmos", "5.1". Best first, never more than four. */
object Badges {
	/** What a release promises (details page). */
	fun of(r: Release): List<String> = listOfNotNull(
		picture(r.height ?: 0),
		when { r.dolbyVision -> "Dolby Vision"; r.hdr -> "HDR"; else -> null },
		when { r.atmos -> "Atmos"; "truehd" in r.audio -> "TrueHD"; "dts" in r.audio -> "DTS"; else -> null },
		r.channels,
	)

	/** What is really playing. */
	@OptIn(UnstableApi::class)
	fun of(tracks: Tracks, fileName: String): List<String> {
		fun playing(type: Int): Format? = tracks.groups.firstOrNull { it.type == type && it.isSelected }
			?.let { g -> (0 until g.length).firstOrNull(g::isTrackSelected)?.let(g::getTrackFormat) }
		val video = playing(C.TRACK_TYPE_VIDEO)
		return listOfNotNull(
			// Wide films are cut in height: 1920×800 is still 1080p.
			video?.let { picture(maxOf(it.height, it.width * 9 / 16)) },
			when {
				video == null -> null
				video.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
				video.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 || video.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HDR"
				else -> null
			},
		) + sound(playing(C.TRACK_TYPE_AUDIO), fileName)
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
