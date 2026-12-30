package app.thelauncher.account

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A value and when it was set. [v] null: removed, which must be remembered, or an older TV would bring it back. */
@Serializable
data class Entry(val v: String? = null, val at: Long, val by: String)

/**
 * One person's setup as the account keeps it: every setting with its time. Nothing in it is read or
 * written by anyone but their TVs. What this version doesn't know is kept as it is.
 */
@Serializable
data class Setup(val entries: Map<String, Entry> = emptyMap()) {
	operator fun get(key: String): String? = entries[key]?.v

	/**
	 * [now] is this TV's clock, which can be wrong. A change is always later than what it changes, so
	 * a TV that thinks it's 1970 can still change a setting, and one that lives in the future doesn't
	 * have the last word for ever.
	 */
	fun with(key: String, value: String?, now: Long, by: String): Setup =
		copy(entries = entries + (key to Entry(value, maxOf(now, (entries[key]?.at ?: 0L) + 1), by)))

	/** Setting by setting the newest. The order of merging, and merging twice, make no difference. */
	fun merge(other: Setup): Setup {
		if (other.entries.isEmpty()) return this
		val all = HashMap(entries)
		other.entries.forEach { (key, theirs) -> all.merge(key, theirs) { a, b -> if (NEWER.compare(a, b) >= 0) a else b } }
		return Setup(all)
	}

	/** Without what may not travel, and without what was removed more than a year ago. */
	fun tidied(now: Long, travels: (String) -> Boolean): Setup =
		Setup(entries.filter { (key, e) -> travels(key) && (e.v != null || now - e.at < FORGET_MS) })

	/** Always in the same order, so equal setups are equal as text. */
	fun toText(): String = JSON.encodeToString(serializer(), Setup(entries.toSortedMap()))

	companion object {
		private val NEWER = compareBy<Entry>({ it.at }, { it.by }, { it.v != null }, { it.v.orEmpty() })
		private const val FORGET_MS = 365L * 24 * 3_600_000
		private val JSON = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }
		fun fromText(text: String): Setup = JSON.decodeFromString(serializer(), text)
	}
}
