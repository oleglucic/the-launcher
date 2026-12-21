package app.thelauncher.hero

import android.content.Context
import androidx.core.content.edit
import java.time.LocalTime
import kotlin.math.ln
import kotlin.math.max

/**
 * Time-of-day hero mix, learned on the TV only (never sent anywhere): each play from the hero
 * counts its type (movie / series) and genres for the part of the day (morning, afternoon,
 * evening, night). Picking leans toward what's been played at this hour; it never filters, so
 * anything can still show up. No plays yet = plain random.
 */
object HeroTaste {
	private const val PREFS = "hero_taste"

	private fun bucket(hour: Int = LocalTime.now().hour) = when (hour) {
		in 5..11 -> "morning"
		in 12..17 -> "afternoon"
		in 18..22 -> "evening"
		else -> "night"
	}

	fun record(context: Context, item: HeroItem) {
		val b = bucket()
		app.thelauncher.diag.Diagnostics.count("taste_play:$b")
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		prefs.edit {
			putInt("$b:plays", prefs.getInt("$b:plays", 0) + 1)
			putInt("$b:type:${item.type}", prefs.getInt("$b:type:${item.type}", 0) + 1)
			item.genres.take(2).forEach { g -> val k = "$b:genre:${g.lowercase()}"; putInt(k, prefs.getInt(k, 0) + 1) }
		}
	}

	/** [n] titles from [pool], weighted random without replacement (Efraimidis–Spirakis). */
	fun pick(context: Context, pool: List<HeroItem>, n: Int): List<HeroItem> {
		val b = bucket()
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val plays = prefs.getInt("$b:plays", 0)
		if (plays < 3) return pool.shuffled().take(n)
		fun share(key: String) = prefs.getInt("$b:$key", 0).toDouble() / plays
		val random = java.util.Random()
		return pool.map { item ->
			val genre = item.genres.maxOfOrNull { share("genre:${it.lowercase()}") } ?: 0.0
			val weight = 1.0 + 2.0 * share("type:${item.type}") + 2.0 * genre
			item to -ln(max(random.nextDouble(), 1e-12)) / weight
		}.sortedBy { it.second }.take(n).map { it.first }
	}
}
