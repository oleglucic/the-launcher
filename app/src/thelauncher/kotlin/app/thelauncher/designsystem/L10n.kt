package app.thelauncher.designsystem

import java.util.Locale

/**
 * UI language. English, or Serbian when the TV is set to Serbian (either script). Serbian is shown
 * in Latin script because the launcher's typeface (Instrument Sans/Serif) has no Cyrillic: Cyrillic
 * would fall back to another font and break the look. Dates follow (sr-Latn).
 *
 * UI text lives in res/values/l10n.xml (English) and values-b+sr+Latn/l10n.xml (Serbian).
 */
object L10n {
	/**
	 * The launcher's own language (per-app setting, Android 13+), read straight from LocaleManager:
	 * Locale.getDefault() only switches a moment after the process starts (it can start for the key
	 * remap service or the screensaver), and Home drawn in that moment stayed English.
	 */
	@Volatile private var appLocale: Locale? = null

	/** Call from Activity/Dream onCreate (cheap: one system call). */
	fun init(context: android.content.Context) {
		if (appContext == null) appContext = context.applicationContext
		if (android.os.Build.VERSION.SDK_INT >= 33) {
			appLocale = runCatching {
				context.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales
					?.takeIf { !it.isEmpty }?.get(0)
			}.getOrNull()
		}
	}

	val serbian: Boolean get() = (appLocale ?: Locale.getDefault()).language == "sr"

	/** Only for text that isn't fixed in code (e.g. tables); UI text lives in the l10n.xml resources. */
	fun tr(en: String, sr: String): String = if (serbian) sr else en

	/**
	 * UI text from string resources, in the language [serbian] picked (same rule as before the move,
	 * so nothing changes on screen). Serbian lives in values-b+sr+Latn: Latin script, see above.
	 */
	fun tr(@androidx.annotation.StringRes id: Int, vararg args: Any?): String {
		val res = resources(serbian) ?: return ""
		return if (args.isEmpty()) res.getString(id) else res.getString(id, *args)
	}

	@Volatile private var appContext: android.content.Context? = null
	@Volatile private var english: android.content.res.Resources? = null
	@Volatile private var latinSerbian: android.content.res.Resources? = null

	private fun context(): android.content.Context? = appContext
		?: runCatching { org.koin.core.context.GlobalContext.get().get<android.content.Context>() }.getOrNull()
			?.applicationContext?.also { appContext = it }

	private fun resources(sr: Boolean): android.content.res.Resources? {
		(if (sr) latinSerbian else english)?.let { return it }
		val base = context() ?: return null
		val config = android.content.res.Configuration(base.resources.configuration)
		config.setLocale(if (sr) Locale.forLanguageTag("sr-Latn-RS") else Locale.ENGLISH)
		val res = base.createConfigurationContext(config).resources
		if (sr) latinSerbian = res else english = res
		return res
	}

	/** Locale for day and month names shown in the UI. */
	val dateLocale: Locale get() = if (serbian) Locale.forLanguageTag("sr-Latn-RS") else Locale.getDefault()

	private val cyrillic = mapOf(
		'А' to "A", 'Б' to "B", 'В' to "V", 'Г' to "G", 'Д' to "D", 'Ђ' to "Đ", 'Е' to "E", 'Ж' to "Ž", 'З' to "Z",
		'И' to "I", 'Ј' to "J", 'К' to "K", 'Л' to "L", 'Љ' to "Lj", 'М' to "M", 'Н' to "N", 'Њ' to "Nj", 'О' to "O",
		'П' to "P", 'Р' to "R", 'С' to "S", 'Т' to "T", 'Ћ' to "Ć", 'У' to "U", 'Ф' to "F", 'Х' to "H", 'Ц' to "C",
		'Ч' to "Č", 'Џ' to "Dž", 'Ш' to "Š",
		'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'ђ' to "đ", 'е' to "e", 'ж' to "ž", 'з' to "z",
		'и' to "i", 'ј' to "j", 'к' to "k", 'л' to "l", 'љ' to "lj", 'м' to "m", 'н' to "n", 'њ' to "nj", 'о' to "o",
		'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'ћ' to "ć", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "c",
		'ч' to "č", 'џ' to "dž", 'ш' to "š",
	)

	/** Serbian Cyrillic → Latin (one-to-one), for text from services that only have Cyrillic. */
	fun toLatin(text: String): String =
		if (text.none { it in cyrillic }) text else buildString { text.forEach { append(cyrillic[it] ?: it) } }
}
