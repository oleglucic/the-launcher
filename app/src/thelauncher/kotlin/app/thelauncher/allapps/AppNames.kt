package app.thelauncher.allapps

import java.text.Collator
import java.util.Locale

/** An app as All apps names it. [own]: what the app calls itself; [logo]: anything that tells its logo from another. */
internal class NamedApp(val key: String, val name: String, val own: String, val logo: Any?)

/** [logoAtRest]: only the logo tells it from another with the same name. */
internal data class ShownName(val text: String, val logoAtRest: Boolean = false)

internal object AppNames {
	/** Names for the apps [below] the line, none of them there twice. The [dock]'s keep theirs. */
	fun of(dock: List<NamedApp>, below: List<NamedApp>): Map<String, ShownName> {
		val all = dock + below
		val under = below.mapTo(HashSet()) { it.key }
		val text = all.associateTo(HashMap()) { it.key to it.name }
		fun twice() = all.groupBy { text.getValue(it.key).lowercase() }.values.filter { it.size > 1 }
		// The app's own name instead of ours.
		twice().flatten().forEach { if (it.key in under) text[it.key] = it.own }
		val byLogo = HashSet<String>()
		twice().forEach { same ->
			val logos = same.map { it.logo }
			if (null !in logos && logos.distinct().size == logos.size) same.mapTo(byLogo) { it.key }
			else {
				val taken = text.values.mapTo(HashSet()) { it.lowercase() }
				var n = 2
				same.drop(1).forEach { app ->
					if (app.key !in under) return@forEach
					while ("${text[app.key]} $n".lowercase() in taken) n++
					text[app.key] = "${text[app.key]} $n".also { taken += it.lowercase() }
				}
			}
		}
		return below.associate { it.key to ShownName(text.getValue(it.key), it.key in byLogo) }
	}
}

/** By the alphabet of [locale], and "2" before "10". */
internal class ByName(locale: Locale) : Comparator<String> {
	private val letters = Collator.getInstance(locale)

	override fun compare(a: String, b: String): Int {
		val x = PART.findAll(a).map { it.value }.toList()
		val y = PART.findAll(b).map { it.value }.toList()
		for (i in 0 until minOf(x.size, y.size)) {
			val numbers = x[i][0].isDigit() && y[i][0].isDigit()
			val c = if (numbers) x[i].trimStart('0').let { m -> y[i].trimStart('0').let { n -> if (m.length != n.length) m.length - n.length else m.compareTo(n) } }
			else letters.compare(x[i], y[i])
			if (c != 0) return c
		}
		return x.size - y.size
	}

	private companion object { val PART = Regex("[0-9]+|[^0-9]+") }
}
