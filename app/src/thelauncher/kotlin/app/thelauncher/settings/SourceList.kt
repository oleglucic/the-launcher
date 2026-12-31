package app.thelauncher.settings

import app.thelauncher.config.SettingsTable

/** One source of someone's: an address, what it's asked for, and which of its lists ([names]; empty: all). */
internal data class Source(val address: String, val gives: Set<String>, val names: List<String> = emptyList(), val resting: Boolean = false) {
	/** Enough to say which one is meant; the address can't be read from it. */
	val id: String get() = PhoneApi.idOf(address)
}

/**
 * Someone's sources as one list. They are kept by what they are for, and one that has films and lists stands
 * in two places; here it is one. Every change gives a new list, or null when there is no room.
 */
internal data class SourceList(
	val films: List<String> = emptyList(),
	val lists: List<Pair<String, List<String>>> = emptyList(),
	val subtitles: List<String> = emptyList(),
	val resting: List<Source> = emptyList(),
) {
	val all: List<Source> get() {
		val used = (films + lists.map { it.first } + subtitles).distinct().map { a ->
			Source(a, setOfNotNull(FILMS.takeIf { a in films }, LISTS.takeIf { lists.any { it.first == a } }, SUBTITLES.takeIf { a in subtitles }), lists.firstOrNull { it.first == a }?.second.orEmpty())
		}
		return used + resting.filter { r -> used.none { it.address == r.address } }
	}

	fun find(id: String): Source? = all.firstOrNull { it.id == id }

	fun add(source: Source): SourceList? {
		val new = without(source.address).let {
			it.copy(
				films = if (FILMS in source.gives) it.films + source.address else it.films,
				lists = if (LISTS in source.gives) it.lists + (source.address to source.names) else it.lists,
				subtitles = if (SUBTITLES in source.gives) it.subtitles + source.address else it.subtitles,
			)
		}
		return new.takeIf { it.fits() }
	}

	fun remove(id: String): SourceList = find(id)?.let { without(it.address) } ?: this

	fun rest(id: String): SourceList? = find(id)?.let { s -> without(s.address).let { it.copy(resting = it.resting + s.copy(resting = true)) } }?.takeIf { it.fits() }

	fun use(id: String): SourceList? = find(id)?.let(::add)

	/** One place further up, wherever it stands. */
	fun earlier(id: String): SourceList {
		val address = find(id)?.address ?: return this
		return copy(films = films.up { it == address }, lists = lists.up { it.first == address }, subtitles = subtitles.up { it == address })
	}

	fun choose(id: String, names: List<String>): SourceList = find(id)?.let { s ->
		copy(lists = lists.map { if (it.first == s.address) it.first to names else it }, resting = resting.map { if (it.address == s.address) it.copy(names = names) else it })
	} ?: this

	/** What has to be written, only what is different from [before]: whoever changes a subtitle source keeps Home as it is. */
	fun changes(before: SourceList): Map<String, String?> = buildMap {
		if (films != before.films) put("stream_addons", text(films))
		if (subtitles != before.subtitles) put("subtitle_addons", text(subtitles))
		if (lists != before.lists) {
			// The first one takes the place of Cinemeta, the others are mixed in.
			put("catalog_url", lists.firstOrNull()?.first)
			put("catalog_name", lists.firstOrNull()?.second?.joinToString("|")?.ifEmpty { null })
			put("extra_addons", text(lists.drop(1).map { (address, names) -> address + ending(names) }))
		}
		if (resting != before.resting) put("resting_addons", text(resting.map { it.address + "|" + it.gives.joinToString(",") + ending(it.names) }))
	}

	private fun without(address: String) = copy(films = films - address, lists = lists.filter { it.first != address }, subtitles = subtitles - address, resting = resting.filter { it.address != address })

	private fun fits() = films.size <= MAX && lists.size <= MAX + 1 && subtitles.size <= MAX && resting.size <= MAX

	companion object {
		const val FILMS = "films"
		const val LISTS = "lists"
		const val SUBTITLES = "subtitles"
		private const val MAX = SettingsTable.MAX_ADDONS
		private val KINDS = setOf(FILMS, LISTS, SUBTITLES)
		/** Where they are kept: they are changed here, never as a setting. */
		val KEYS = setOf("stream_addons", "subtitle_addons", "catalog_url", "catalog_name", "extra_addons", "resting_addons")

		fun read(stored: (String) -> String?): SourceList {
			fun lines(key: String) = stored(key).orEmpty().lines().map { it.trim() }.filter { it.startsWith("https://") }
			val main = stored("catalog_url")?.trim()?.takeIf { it.startsWith("https://") }?.let { it to stored("catalog_name").orEmpty().split('|').tidy() }
			return SourceList(
				films = lines("stream_addons").distinct(),
				lists = (listOfNotNull(main) + lines("extra_addons").map { it.substringBefore('|').trim() to names(it.substringAfter('|', "")) }).distinctBy { it.first },
				subtitles = lines("subtitle_addons").distinct(),
				resting = lines("resting_addons").map { line ->
					val rest = line.substringAfter('|', "")
					Source(line.substringBefore('|').trim(), rest.substringBefore('|').split(',').map { it.trim() }.filter { it in KINDS }.toSet(), names(rest.substringAfter('|', "")), resting = true)
				}.filter { it.gives.isNotEmpty() }.distinctBy { it.address },
			)
		}

		/** "A|B|" as the phone page writes it, since a name can have a comma; "A,B" as it was written by hand. */
		fun names(text: String): List<String> = text.split(if ('|' in text) '|' else ',').tidy()

		private fun ending(names: List<String>) = if (names.isEmpty()) "" else names.joinToString("|", prefix = "|", postfix = "|")
		private fun List<String>.tidy() = map { it.trim() }.filter { it.isNotEmpty() }
		private fun text(lines: List<String>): String? = lines.joinToString("\n").ifEmpty { null }

		private fun <T> List<T>.up(which: (T) -> Boolean): List<T> {
			val i = indexOfFirst(which)
			return if (i < 1) this else toMutableList().apply { add(i - 1, removeAt(i)) }
		}
	}
}
