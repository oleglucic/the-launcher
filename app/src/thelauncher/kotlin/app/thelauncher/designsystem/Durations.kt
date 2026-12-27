package app.thelauncher.designsystem

/** One way to write durations everywhere: "45 min", "1 h", "1 h 5 min", "2 h 14 min". */
object Durations {
	fun minutes(total: Int): String {
		val m = total.coerceAtLeast(1)
		val h = m / 60
		val rest = m % 60
		return when {
			h == 0 -> "$rest min"
			rest == 0 -> "$h h"
			else -> "$h h $rest min"
		}
	}

	/** Minutes in a text of ours ("2 h 14 min"); null for anything else. */
	fun parse(text: String?): Int? {
		val m = Regex("""^(?:(\d+) h)?\s?(?:(\d+) min)?$""").find(text?.trim().orEmpty()) ?: return null
		return ((m.groupValues[1].toIntOrNull() ?: 0) * 60 + (m.groupValues[2].toIntOrNull() ?: 0)).takeIf { it > 0 }
	}

	/** "30 s", "1 min", "2 min", "1 min 30 s". */
	fun seconds(total: Int): String = when {
		total < 60 -> "$total s"
		total % 60 == 0 -> "${total / 60} min"
		else -> "${total / 60} min ${total % 60} s"
	}

	/** Addon runtimes come as "104 min", "1h 44min", "2h"…; anything else is kept as is. */
	fun normalize(raw: String?): String? {
		val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
		Regex("""^(\d+)\s*min$""", RegexOption.IGNORE_CASE).find(s)?.let { return minutes(it.groupValues[1].toInt()) }
		Regex("""^(\d+)\s*h(?:\s*(\d+)\s*m(?:in)?)?$""", RegexOption.IGNORE_CASE).find(s)?.let {
			return minutes(it.groupValues[1].toInt() * 60 + (it.groupValues[2].toIntOrNull() ?: 0))
		}
		return s
	}
}
