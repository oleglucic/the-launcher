package app.thelauncher.title

import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import nl.ndat.tvlauncher.R

/** One thing to know before watching, e.g. strong violence. [level]: 1 mild, 2 moderate, 3 severe. */
data class Warning(val text: Int, val level: Int)

/**
 * "Violence, nudity…": what IMDb's visitors voted, from Tiffara's free public API (no key). Only
 * the title's id is sent. A setting turns it off.
 */
object Advisory {
	private const val API = "https://api.tiffara.com"
	private val KINDS = listOf(
		"SEXUAL_CONTENT" to R.string.warning_nudity,
		"VIOLENCE" to R.string.warning_violence,
		"PROFANITY" to R.string.warning_language,
		"ALCOHOL_DRUGS" to R.string.warning_drugs,
		"FRIGHTENING_INTENSE_SCENES" to R.string.warning_fear,
	)
	private val known = android.util.LruCache<String, List<Warning>>(30)

	/** Strongest first; empty when nobody knows. */
	suspend fun of(imdb: String): List<Warning> = known.get(imdb) ?: withContext(Dispatchers.IO) {
		if (!Regex("tt\\d{5,10}").matches(imdb)) return@withContext emptyList()
		try {
			read(Http.json.parseToJsonElement(Http.get("$API/titles/$imdb/parentsGuide", timeoutMs = 6_000)) as? JsonObject).also { known.put(imdb, it) }
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Diagnostics.count("advisory_fail")
			emptyList()
		}
	}

	internal fun read(root: JsonObject?): List<Warning> {
		val all = root.objects("parentsGuide").mapNotNull { c ->
			val text = KINDS.firstOrNull { it.first == c.str("category") }?.second ?: return@mapNotNull null
			val winner = c.objects("severityBreakdowns").maxByOrNull { it.str("voteCount")?.toIntOrNull() ?: 0 }
			val level = when (winner?.str("severityLevel")?.lowercase()) { "severe" -> 3; "moderate" -> 2; "mild" -> 1; else -> 0 }
			if (level > 0) Warning(text, level) else null
		}.sortedByDescending { it.level }
		// Mild things only when there's nothing stronger to say.
		return (all.filter { it.level > 1 }.ifEmpty { all }).take(4)
	}
}
