package app.thelauncher.hero

/** Short words with a dot that don't end a sentence. */
private val NOT_AN_END = setOf("mr", "mrs", "ms", "dr", "st", "jr", "sr", "lt", "col", "gen", "sgt", "capt", "prof", "vs", "no", "br", "tzv", "npr", "sv", "god")

/** Where each sentence ends (after its mark and closing quotes). */
internal fun sentenceEnds(text: String): List<Int> = Regex("""[.!?…]+["”’»)]*(?=\s|$)""").findAll(text).filter { end ->
	val word = text.substring(0, end.range.first).takeLastWhile { it.isLetterOrDigit() }
	// "Dr. King", "J. Edgar", "24. decembra": a letter alone or a number isn't an end, unless the text ends there.
	end.range.last == text.lastIndex || end.value.first() != '.' || !(word.lowercase() in NOT_AN_END || word.length == 1 && word[0].isLetter() || word.isNotEmpty() && word.all(Char::isDigit) && word.length < 3)
}.map { it.range.last + 1 }.toList()

/** Whole sentences, as many as [fits]; only a first one that is already too long is cut, after a whole word. */
internal fun wholeSentences(text: String, fits: (String) -> Boolean): String {
	val all = text.trim().replace(Regex("""\s+"""), " ")
	if (all.isEmpty() || fits(all)) return all
	val ends = sentenceEnds(all)
	ends.asReversed().firstOrNull { it < all.length && fits(all.substring(0, it)) }?.let { return all.substring(0, it) }
	val first = all.substring(0, ends.firstOrNull() ?: all.length)
	val words = first.split(' ')
	var low = 1
	var high = words.size - 1
	// The most words that still fit with the dots.
	while (low < high) {
		val middle = (low + high + 1) / 2
		if (fits(cut(words, middle))) low = middle else high = middle - 1
	}
	return cut(words, low)
}

private fun cut(words: List<String>, count: Int) = words.take(count).joinToString(" ").trimEnd { !it.isLetterOrDigit() && it !in "\"”’»)" } + "…"
