package app.thelauncher.player

/** What a subtitle line turned out to be. The names are what the reports count. */
enum class Voice(val key: String) {
	SAY("say"), TWO("two"), SOUND("sound"),
	/** A sound or a name inside what is said. */
	PART("part"),
	/** From elsewhere, or a thought: leaning letters. */
	AWAY("away"),
	SONG("song"), SIGN("sign"),
	/** Speech the file puts at the top. */
	TOP("top"),
	/** Not sure, or the file has its own idea: nothing is touched. */
	PLAIN("plain"),
}

/** Letters that look the same. */
data class Bit(val text: String, val leaning: Boolean = false, val small: Boolean = false)

/** Where the file itself puts a line: shares of the picture, and which part of the text stands there (0, 0.5 or 1). */
data class Place(val x: Float, val y: Float, val byX: Float, val byY: Float)

/** A line as it is drawn. */
data class Spoken(val voice: Voice, val rows: List<List<Bit>>, val top: Boolean = false, val place: Place? = null) {
	val words: String get() = rows.joinToString("\n") { row -> row.joinToString("") { it.text } }
}

/** A line as the file has it. [leaning]: one for each letter of [text]. */
class Heard(val text: String, val leaning: BooleanArray = BooleanArray(text.length), val top: Boolean = false, val place: Place? = null, val coloured: Boolean = false)

/**
 * Decides what a line is, once, when it comes. When it isn't sure, it's an ordinary line: a wrong
 * guess is worse than none. Words are never changed; only marks may go (a dash at the start,
 * brackets, notes).
 */
object Voices {
	private const val DASHES = "-\u2013\u2014"
	/** The same, inside a pattern. */
	private const val DASH = "\\-\u2013\u2014"
	private const val NOTES = "\u2669\u266A\u266B\u266C"
	private const val UNSEEN = "\u200B\u200E\u200F\uFEFF"
	/** A dash, then somebody speaking: not "--", not a number below zero. */
	private val DASHED = Regex("^[$DASH]\\s*(?=[^\\s\\d$DASH])|^[$DASH]\\s+(?=\\d)")
	/** Somebody else begins in the middle of a row. */
	private val ANOTHER = Regex("[.?!\u2026\"\u201D\u00BB]\\s+[$DASH]\\s*\\S")
	private val NAME = Regex("^\\p{Lu}[\\p{Lu}\\d .'\u2019&#-]{1,24}:(?=\\s+\\S)")
	private val FIRST_SOUND = Regex("^\\[[^\\[\\]]+\\]\\s*(?=\\S)")
	private val LAST_SOUND = Regex("(?<=\\S)\\s*\\[[^\\[\\]]+\\]$")

	/** Letters together with how they lean. */
	private class Row(val text: String, val leaning: BooleanArray) {
		fun cut(from: Int, to: Int = text.length) = Row(text.substring(from, to), leaning.copyOfRange(from, to))
		fun trimmed(): Row {
			val from = text.indexOfFirst { !blank(it) }
			return if (from < 0) cut(0, 0) else cut(from, text.indexOfLast { !blank(it) } + 1)
		}
		fun bits(small: Boolean = false, lean: Boolean = true): List<Bit> {
			if (!lean) return if (text.isEmpty()) emptyList() else listOf(Bit(text, small = small))
			val all = ArrayList<Bit>()
			var from = 0
			for (i in 1..text.length) if (i == text.length || leaning[i] != leaning[from]) { all += Bit(text.substring(from, i), leaning[from], small); from = i }
			return all
		}
		val leans: Boolean get() = text.indices.any { leaning[it] && !blank(text[it]) }
		val allLeans: Boolean get() = text.isNotEmpty() && text.indices.all { leaning[it] || blank(text[it]) }
	}

	private fun blank(c: Char) = c.isWhitespace() || c in UNSEEN

	private fun rows(heard: Heard): List<Row> {
		val rows = ArrayList<Row>()
		var from = 0
		for (i in 0..heard.text.length) if (i == heard.text.length || heard.text[i] == '\n') {
			rows += Row(heard.text.substring(from, i), heard.leaning.copyOfRange(from, i)).trimmed()
			from = i + 1
		}
		return rows.filter { it.text.isNotEmpty() }
	}

	/** The whole line leans, or is in brackets. For [Habit]. */
	fun leans(heard: Heard): Boolean = rows(heard).let { r -> r.isNotEmpty() && r.all { it.allLeans } }
	fun bracketed(heard: Heard): Boolean = sound(rows(heard)) != null

	/**
	 * [forced]: from a track with only what isn't in the user's language, such as signs.
	 * [leaningMeansNothing], [bracketsMeanNothing]: most of this file is like that.
	 * null: nothing to show.
	 */
	fun read(heard: Heard, forced: Boolean = false, leaningMeansNothing: Boolean = false, bracketsMeanNothing: Boolean = false): Spoken? {
		val rows = rows(heard)
		if (rows.isEmpty()) return null
		fun plain(voice: Voice = Voice.PLAIN) = Spoken(voice, rows.map { it.bits(lean = false) }, heard.top, heard.place)
		if (heard.place != null || heard.coloured) return plain()
		if (heard.top) return plain(if (forced) Voice.SIGN else Voice.TOP)
		if (rows.size > 2) return plain()

		val lean = !leaningMeansNothing && rows.any { it.leans }
		val whole = lean && rows.all { it.allLeans }
		sound(rows)?.let { inner -> return if (bracketsMeanNothing) plain() else Spoken(Voice.SOUND, inner.map { it.bits(lean = false) }) }
		song(rows)?.let { inner ->
			if (inner.any { marked(it.text) } || lean && !whole) return plain()
			return Spoken(Voice.SONG, inner.map { listOf(Bit(it.text, leaning = true)) })
		}
		if (rows.any { r -> r.text.any { it in NOTES } } || rows.sumOf { r -> r.text.count { it == '[' } } > 1) return plain()

		val dashes = rows.map { DASHED.find(it.text)?.value?.length ?: 0 }
		val said = rows.mapIndexed { i, r -> r.cut(dashes[i]) }
		if (said.any { ANOTHER.containsMatchIn(it.text) }) return plain()
		val two = rows.size == 2 && dashes[1] > 0
		if (two) return if (lean || said.any { parts(it, true, true) != null }) plain() else Spoken(Voice.TWO, said.map { it.bits(lean = false) })

		if (!bracketsMeanNothing) {
			val split = said.mapIndexed { i, r -> parts(r, first = i == 0, last = i == said.lastIndex) }
			if (split.any { it != null }) {
				// A name in the second row is somebody else; and leaning letters are a second kind.
				if (lean || said.size == 2 && NAME.containsMatchIn(said[1].text) || split.sumOf { s -> s?.count { it.small } ?: 0 } > 1) return plain()
				return Spoken(Voice.PART, said.mapIndexed { i, r -> split[i] ?: r.bits(lean = false) })
			}
		}
		// Brackets left over in the middle: they belong to what is said.
		return if (lean) Spoken(Voice.AWAY, said.map { it.bits() }) else Spoken(Voice.SAY, said.map { it.bits(lean = false) })
	}

	/** The calm look: every line is an ordinary one, just as the file has it. */
	fun calm(heard: Heard): Spoken? = rows(heard).takeIf { it.isNotEmpty() }?.let { rows -> Spoken(Voice.PLAIN, rows.map { it.bits() }, heard.top, heard.place) }

	/** What is inside, when all of it is in brackets: around everything, or around each row. */
	private fun sound(rows: List<Row>): List<Row>? {
		if (rows.isEmpty() || rows.size > 2) return null
		for ((open, close) in listOf('[' to ']', '(' to ')')) {
			fun around(text: String) = text.length > 2 && text.first() == open && text.last() == close
			fun clean(row: Row) = row.text.isNotEmpty() && row.text.none { it == '[' || it == ']' || it == '(' || it == ')' || it in NOTES }
			val inner = when {
				rows.all { around(it.text) } -> rows.map { it.cut(1, it.text.length - 1).trimmed() }
				rows.size == 2 && rows[0].text.first() == open && rows[1].text.last() == close -> listOf(rows[0].cut(1).trimmed(), rows[1].cut(0, rows[1].text.length - 1).trimmed())
				else -> continue
			}
			if (inner.all(::clean)) return inner
		}
		return null
	}

	/** The words, when the line starts or ends with a note or a # that stands alone. */
	private fun song(rows: List<Row>): List<Row>? {
		if (rows.size > 2) return null
		fun note(c: Char) = c in NOTES
		val first = rows.first().text
		val last = rows.last().text
		val notes = note(first.first()) || note(last.last())
		val hash = first.startsWith("# ") || last.endsWith(" #")
		if (!notes && !hash) return null
		fun mark(c: Char) = note(c) || c == '#' && hash
		val inner = rows.map { r ->
			val from = r.text.indexOfFirst { !mark(it) && !blank(it) }
			if (from < 0) return null
			r.cut(from, r.text.indexOfLast { !mark(it) && !blank(it) } + 1)
		}
		// Notes in the middle: more than one thing is going on.
		return inner.takeIf { all -> all.none { r -> r.text.any(::note) } }
	}

	/** Something in a sung line that says it is more than a song. */
	private fun marked(text: String) = text.first() in DASHES || text.first() in "[(" || text.last() in "])" || NAME.containsMatchIn(text)

	/** null: only words. */
	private fun parts(row: Row, first: Boolean, last: Boolean): List<Bit>? {
		val text = row.text
		if (first) {
			NAME.find(text)?.value?.let { name ->
				val rest = text.substring(name.length)
				// A file in capitals only: then this is no name, or nobody can tell.
				if (name.count { it.isLetter() } < 2 || rest.none { it.isLowerCase() }) return null
				return listOf(Bit(name, small = true), Bit(rest))
			}
			FIRST_SOUND.find(text)?.value?.let { sound -> return listOf(Bit(inside(sound) + " ", small = true), Bit(text.substring(sound.length))) }
		}
		if (last) LAST_SOUND.find(text)?.value?.let { sound -> return listOf(Bit(text.dropLast(sound.length)), Bit(" " + inside(sound), small = true)) }
		return null
	}
	private fun inside(sound: String) = sound.trim().removeSurrounding("[", "]").trim()
}

/** How a file is used to write: when most of it leans or is in brackets, that means nothing there. */
class Habit(private val enough: Int = 8) {
	private var lines = 0
	private var leaning = 0
	private var bracketed = 0
	fun add(heard: Heard) {
		lines++
		if (Voices.leans(heard)) leaning++
		if (Voices.bracketed(heard)) bracketed++
	}
	val leaningMeansNothing: Boolean get() = lines >= enough && leaning * 2 > lines
	val bracketsMeanNothing: Boolean get() = lines >= enough && bracketed * 2 > lines
}
