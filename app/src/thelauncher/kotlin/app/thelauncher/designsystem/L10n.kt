package app.thelauncher.designsystem

import java.util.Locale

/**
 * UI language. English, or Serbian when the TV is set to Serbian (either script). Serbian is shown
 * in Latin script because the launcher's typeface (Instrument Sans/Serif) has no Cyrillic: Cyrillic
 * would fall back to another font and break the look. Dates follow (sr-Latn).
 *
 * To add a language later: move these pairs to string resources (values-xx/strings.xml).
 */
object L10n {
	val serbian: Boolean get() = Locale.getDefault().language == "sr"

	fun tr(en: String, sr: String): String = if (serbian) sr else en

	/** Locale for day and month names shown in the UI. */
	val dateLocale: Locale get() = if (serbian) Locale.forLanguageTag("sr-Latn-RS") else Locale.getDefault()
}
