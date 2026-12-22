package app.thelauncher.search

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.L10n
import nl.ndat.tvlauncher.R

/**
 * Speaking instead of typing: the TV's own "speak now" screen (Google's, on most TVs) listens
 * through the remote and hands back the words. We never touch the microphone, so no permission.
 */
object VoiceInput {
	/** False on TVs without a speech service (or where it was removed): the key isn't shown. */
	fun available(context: Context): Boolean = intent().resolveActivity(context.packageManager) != null

	fun on(context: Context): Boolean = LauncherConfig(context).voiceSearch && available(context)

	fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
		.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
		.putExtra(RecognizerIntent.EXTRA_PROMPT, L10n.tr(R.string.search_speak_prompt))
		.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
		.apply { if (L10n.serbian) putExtra(RecognizerIntent.EXTRA_LANGUAGE, "sr-RS") }

	fun words(result: Intent?): String? = result?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(L10n::toLatin)
}
