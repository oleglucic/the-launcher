package app.thelauncher.stream

import android.content.Context
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi

/**
 * Sound formats this TV says it takes and then refuses (the VOX does that with DTS-HD). Known only
 * after trying; forgotten when the app restarts or something else is plugged in.
 */
@OptIn(UnstableApi::class)
object SoundRefusals {
	/** Formats that carry a simpler one inside, for outputs that only take that. */
	val SIMPLER = mapOf(MimeTypes.AUDIO_DTS_HD to MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_E_AC3_JOC to MimeTypes.AUDIO_E_AC3)
	/** Passed on to the TV as they are; anything else is decoded first, and a failure means something else. */
	private val PASSED_ON = SIMPLER.keys + SIMPLER.values + MimeTypes.AUDIO_AC3 + MimeTypes.AUDIO_TRUEHD

	private val refused = mutableSetOf<String>()
	private var outputs = emptySet<Int>()

	/** False when that says nothing new, so trying again won't help. */
	@Synchronized
	fun add(context: Context, mime: String?): Boolean {
		if (mime !in PASSED_ON || mime == null) return false
		forgetIfChanged(context)
		return refused.add(mime)
	}

	@Synchronized
	fun has(context: Context, mime: String?): Boolean {
		if (refused.isEmpty()) return false
		forgetIfChanged(context)
		return mime in refused
	}

	private fun forgetIfChanged(context: Context) {
		val now = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }.toSet()
		if (now != outputs) refused.clear()
		outputs = now
	}
}
