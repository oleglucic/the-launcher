package app.thelauncher.net

import app.thelauncher.profile.Profiles
import android.content.Context
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.L10n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL

/**
 * English → Serbian (Latin) for text the services only have in English: hero descriptions TMDB
 * hasn't translated, screensaver photo captions. Each text is translated once and kept on the TV
 * (up to [MAX_ENTRIES]), so it costs a handful of requests a day.
 *
 * Engines, best first:
 * 1. Microsoft Translator with the user's own key (official, free tier 2 M characters/month,
 *    outputs Serbian Latin directly), set on the phone page;
 * 2. Google Translate's free web endpoint (no key, unofficial; Cyrillic → Latin here).
 * Any failure returns null and the English text is shown.
 */
class Translator(context: Context) {
	private val config = LauncherConfig(context)
	private val file = Profiles.file(context, "translations.json")
	private val mutex = Mutex()
	private var cache: MutableMap<String, String>? = null
	private val serializer = MapSerializer(String.serializer(), String.serializer())

	/** Short photo captions: names protected, see [CaptionTranslation]. */
	suspend fun captionToSerbian(english: String): String? {
		val (masked, names) = CaptionTranslation.protect(english.trim())
		val translated = toSerbian(masked, keyPrefix = "c2:") ?: return null
		return CaptionTranslation.restore(translated, names, english)
	}

	suspend fun toSerbian(english: String, keyPrefix: String = ""): String? {
		val text = english.trim().take(1500).ifEmpty { return null }
		val key = keyPrefix + text
		mutex.withLock {
			val map = cache ?: load().also { cache = it }
			map[key]?.let { return it }
		}
		val translated = (guarded("microsoft") { microsoft(text) } ?: guarded("google") { google(text) })?.let(L10n::toLatin) ?: return null
		mutex.withLock {
			val map = cache ?: load().also { cache = it }
			map[key] = translated
			while (map.size > MAX_ENTRIES) map.remove(map.keys.first())
			runCatching { file.writeText(Http.json.encodeToString(serializer, map)) }
		}
		return translated
	}

	/**
	 * After an engine fails it rests (15 min, doubling up to 6 h; reset on success) instead of
	 * being asked again for every caption. Meanwhile the English text shows.
	 */
	private suspend fun guarded(engine: String, call: suspend () -> String?): String? {
		val now = android.os.SystemClock.elapsedRealtime()
		val rest = rests[engine]
		if (rest != null && now < rest.until) return null
		val result = call()
		if (result != null) rests.remove(engine)
		else if (engine != "microsoft" || config.translatorKey != null) {
			val pause = ((rest?.pause ?: (FIRST_REST_MS / 2)) * 2).coerceAtMost(MAX_REST_MS)
			rests[engine] = Rest(now + pause, pause)
		}
		return result
	}

	private fun load(): MutableMap<String, String> =
		runCatching { LinkedHashMap(Http.json.decodeFromString(serializer, file.readText())) }.getOrDefault(LinkedHashMap())

	private suspend fun microsoft(text: String): String? {
		val key = config.translatorKey ?: return null
		return runCatching {
			withContext(Dispatchers.IO) {
				val c = URL("https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&from=en&to=sr-Latn").openConnection() as HttpURLConnection
				try {
					c.requestMethod = "POST"
					c.doOutput = true
					c.connectTimeout = 6_000
					c.readTimeout = 6_000
					c.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
					c.setRequestProperty("Ocp-Apim-Subscription-Key", key)
					config.translatorRegion?.let { c.setRequestProperty("Ocp-Apim-Subscription-Region", it) }
					val body = buildJsonArray { add(buildJsonObject { put("Text", text) }) }.toString()
					c.outputStream.use { it.write(body.toByteArray()) }
					check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
					val root = Http.json.parseToJsonElement(c.inputStream.bufferedReader().use { it.readText() }) as JsonArray
					(((root.firstOrNull() as? JsonObject)?.get("translations") as? JsonArray)?.firstOrNull() as? JsonObject)
						?.get("text")?.let { (it as? JsonPrimitive)?.contentOrNull }
				} finally {
					c.disconnect()
				}
			}
		}.onFailure { Timber.w(it, "Microsoft Translator failed") }.getOrNull()
	}

	private suspend fun google(text: String): String? = runCatching {
		val q = java.net.URLEncoder.encode(text, "UTF-8")
		val root = Http.json.parseToJsonElement(
			Http.get("https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=sr&dt=t&q=$q", timeoutMs = 6_000),
		) as JsonArray
		(root.firstOrNull() as? JsonArray).orEmpty()
			.mapNotNull { ((it as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull }
			.joinToString("")
			.takeIf { it.isNotBlank() }
	}.onFailure { Timber.w(it, "Google translate failed") }.getOrNull()

	private companion object {
		const val MAX_ENTRIES = 3000
		const val FIRST_REST_MS = 15 * 60_000L
		const val MAX_REST_MS = 6 * 60 * 60_000L
		/** Shared by every Translator (Home and the screensaver each make one). */
		val rests = java.util.concurrent.ConcurrentHashMap<String, Rest>()

		class Rest(val until: Long, val pause: Long)
	}
}
