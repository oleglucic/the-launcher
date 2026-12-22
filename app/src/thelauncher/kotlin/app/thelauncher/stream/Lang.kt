package app.thelauncher.stream

import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.L10n
import java.util.Locale

/** Languages as two letters ("sr"), whatever a file or service calls them ("srp", "scc", "hbs-srp", "sr-RS"). */
object Lang {
	private val OLD = mapOf(
		"scc" to "sr", "scr" to "hr", "hbs" to "sh", "pob" to "pt", "pb" to "pt", "ger" to "de", "fre" to "fr", "dut" to "nl", "cze" to "cs",
		"gre" to "el", "rum" to "ro", "slo" to "sk", "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "chi" to "zh",
		"geo" to "ka", "ice" to "is", "mac" to "mk", "may" to "ms", "per" to "fa", "wel" to "cy", "iw" to "he", "in" to "id",
	)
	private val THREE: Map<String, String> by lazy {
		Locale.getISOLanguages().mapNotNull { two -> runCatching { Locale.forLanguageTag(two).isO3Language to two }.getOrNull() }
			.filter { it.first.length == 3 }.toMap()
	}
	/** Offered in settings; "auto" comes first there. */
	val CHOICES = listOf("en", "sr", "hr", "bs", "sl", "mk", "de", "fr", "es", "it", "pt", "nl", "pl", "cs", "hu", "ro", "bg", "el", "tr", "ru", "uk", "sv", "da", "no", "fi", "ar", "he", "hi", "ja", "ko", "zh")

	fun of(code: String?): String? {
		val c = code?.trim()?.lowercase(Locale.ROOT)?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
		// Media3 writes Serbian as "hbs-srp".
		val part = if (c.startsWith("hbs-")) c.substringAfter('-') else c.substringBefore('-')
		return OLD[part] ?: if (part.length == 2) part else THREE[part]
	}

	/** Serbian, Croatian and Bosnian speakers follow each other without subtitles. */
	fun same(a: String?, b: String?): Boolean = a != null && b != null && family(a) == family(b)
	private fun family(l: String) = if (l in listOf("sr", "hr", "bs", "sh")) "sh" else l

	/** [first] choice, then the languages its speakers read as well. */
	fun withRelatives(first: String): List<String> = if (family(first) == "sh") (listOf(first) + listOf("sr", "hr", "bs", "sh")).distinct() else listOf(first)

	val ofTv: String get() = if (L10n.serbian) "sr" else of(Locale.getDefault().language) ?: "en"

	fun name(code: String?): String? {
		val display = if (L10n.serbian) Locale.forLanguageTag("sr-Latn") else Locale.ENGLISH
		val l = of(code) ?: return null
		return Locale.forLanguageTag(l).getDisplayLanguage(display).takeIf { it.isNotBlank() && it != l }?.replaceFirstChar { it.titlecase(display) }
	}

	fun audio(config: LauncherConfig, original: String?): List<String> = when (val c = config.raw("audio_language")) {
		null, "auto" -> withRelatives(ofTv) + listOfNotNull(original, "en")
		"original" -> listOfNotNull(original, "en")
		else -> withRelatives(c) + listOfNotNull(original, "en")
	}.distinct()

	fun subtitles(config: LauncherConfig): String = config.raw("subtitle_language")?.takeIf { it != "auto" } ?: ofTv
}
