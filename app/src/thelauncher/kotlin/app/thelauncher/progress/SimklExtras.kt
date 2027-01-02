package app.thelauncher.progress

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import app.thelauncher.player.Playback
import app.thelauncher.profile.Profiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
private fun JsonObject?.part(key: String): JsonObject? = this?.get(key) as? JsonObject

/** What the person chose on Simkl itself. Read again only when Simkl says that it changed. */
class SimklChoices(
	val hidePictures: Boolean = false,
	val hideTitles: Boolean = false,
	val hideTexts: Boolean = false,
	val hideRatings: Boolean = false,
	/** PRO or VIP: Simkl counts a second time of watching only for them. */
	val paid: Boolean = false,
	/** How long something new from "plan to watch" stays; 0: not at all, -1: always. */
	val premiereDays: Int = 14,
) {
	companion object {
		private const val KEY_AT = "choices_at"
		private const val KEY = "choices"

		fun of(prefs: SharedPreferences): SimklChoices = prefs.getString(KEY, null)?.split(',')?.takeIf { it.size == 6 }?.let { c ->
			SimklChoices(c[0] == "1", c[1] == "1", c[2] == "1", c[3] == "1", c[4] == "1", c[5].toIntOrNull() ?: 14)
		} ?: SimklChoices()

		fun of(context: Context): SimklChoices = of(Profiles.prefs(context, "simkl"))

		internal fun read(settings: JsonObject): SimklChoices {
			val preferences = settings.part("preferences")
			val spoilers = preferences.part("spoilers")
			fun hides(key: String) = spoilers?.str("hide_$key") == "true"
			return SimklChoices(
				hides("episode_images"), hides("episode_titles"), hides("episode_descriptions"), hides("ratings"),
				paid = settings.part("account")?.str("type") in setOf("pro", "vip"),
				premiereDays = preferences.part("dashboard").part("my_list")?.str("premieres_days")?.toIntOrNull() ?: 14,
			)
		}

		/** Asks for nothing when everything that needs it is off. */
		internal suspend fun follow(config: LauncherConfig, prefs: SharedPreferences, activities: JsonObject, fetch: suspend (String) -> JsonElement) {
			if (!config.simklSpoilers && !config.premieres && !config.rewatches) return
			val moved = activities.part("settings")?.str("all") ?: "-"
			if (moved == prefs.getString(KEY_AT, null)) return
			try {
				val c = read(fetch("users/settings") as? JsonObject ?: return)
				fun sign(on: Boolean) = if (on) "1" else "0"
				prefs.edit {
					putString(KEY, listOf(sign(c.hidePictures), sign(c.hideTitles), sign(c.hideTexts), sign(c.hideRatings), sign(c.paid), c.premiereDays.toString()).joinToString(","))
					putString(KEY_AT, moved)
				}
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				Diagnostics.count("simkl_choices_fail")
			}
		}

		fun forget(prefs: SharedPreferences) = prefs.edit { remove(KEY); remove(KEY_AT) }
	}
}

/** What must not be given away of something not seen yet: setl's own "spoiler-free" and what the person hides on Simkl. */
class Spoilers(val pictures: Boolean, val titles: Boolean, val texts: Boolean, val ratings: Boolean) {
	companion object {
		fun of(context: Context): Spoilers {
			val config = LauncherConfig(context)
			val own = config.spoilerFree
			val there = if (config.simklSpoilers) SimklChoices.of(context) else SimklChoices()
			return Spoilers(own || there.hidePictures, there.hideTitles, own || there.hideTexts, there.hideRatings)
		}

		/** Ratings are hidden, and nothing of this title has been watched or begun. */
		fun hidesRating(context: Context, id: String): Boolean =
			of(context).ratings && !Playback.marks(context, id).let { it.any || it.film } && Playback.resumePoint(context, id)?.started != true
	}
}

/** Watching something again so that it counts again on Simkl. Only ever asked for by hand. */
object Rewatches {
	fun offered(context: Context): Boolean = LauncherConfig(context).rewatches && SimklChoices.of(context).paid && Marks.canMove(context)
}

/** Dates and endings that aren't in the library: asked for seldom, a few at a time, and kept. */
internal class SimklExtras(private val context: Context, private val fetch: suspend (String) -> JsonElement) {
	/** [finales]: "season:episode" and which kind. [premiere]: of the first episode, or of a film for the home; 0: not known. */
	@Serializable
	internal data class About(val at: Long, val finales: Map<String, Int> = emptyMap(), val premiere: Long = 0)

	private val config = LauncherConfig(context)
	private val file get() = Profiles.file(context, FILE)
	private val format = MapSerializer(String.serializer(), About.serializer())
	private var known: Map<String, About>? = null
	/** What had no answer, and when: not asked again at every round. */
	private val failed = HashMap<String, Long>()
	/** How many may still be asked for in this round. */
	private var left = 0

	/** A new round. */
	fun again() { left = A_ROUND }

	fun clear() { known = null; file.delete() }

	/** Which ending the next episode is, if any. */
	suspend fun finale(entry: LibraryEntry, now: Long): Int? {
		val next = entry.next ?: return null
		// No season ends before its third; Simkl doesn't say it of anime.
		if (!config.finaleLabel || entry.anime || next.substringAfter(':').toInt() < 3) return null
		return about(entry, now) { now - it.at < WEEK_MS }?.finales?.get(next)
	}

	/** From "plan to watch", what came out in the last [days], newest first. */
	suspend fun premieres(entries: List<LibraryEntry>, days: Int, now: Long): List<Pair<LibraryEntry, Long>> {
		if (!config.premieres || days == 0) return emptyList()
		val window = (if (days < 0) LONGEST else days.coerceAtMost(LONGEST)) * DAY_MS
		val year = LocalDate.now().year
		return entries.filter { it.status == Library.PLANNED && !it.anime && (it.year?.take(4)?.toIntOrNull() ?: 0) >= year - 1 }.take(40)
			.mapNotNull { e -> about(e, now) { fresh(it, now) }?.let { e to it.premiere } }
			.filter { (_, at) -> at > 0 && now - at in 0..window }
			.sortedByDescending { it.second }.take(3)
	}

	private suspend fun about(entry: LibraryEntry, now: Long, fresh: (About) -> Boolean): About? {
		val all = known ?: runCatching { Http.json.decodeFromString(format, file.readText()) }.getOrDefault(emptyMap()).also { known = it }
		val old = all[entry.simkl]
		if (old != null && fresh(old) || left <= 0 || now - (failed[entry.simkl] ?: 0L) < HOUR_MS) return old
		left--
		val new = try {
			if (entry.type == "movie") About(now, premiere = entry.tmdb?.let { Repos.titles(context).digital(it) } ?: 0L)
			else episodes(fetch("tv/episodes/${entry.simkl}"), now)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Diagnostics.count("simkl_about_fail")
			failed[entry.simkl] = now
			return old
		}
		Diagnostics.count("simkl_about_read")
		val kept = (all + (entry.simkl to new)).entries.sortedByDescending { it.value.at }.take(MAX).associate { it.key to it.value }
		known = kept
		runCatching {
			val half = File(file.path + ".new")
			half.writeText(Http.json.encodeToString(format, kept))
			half.renameTo(file)
		}
		return new
	}

	companion object {
		const val FILE = "simkl_extras.json"
		const val MID_SEASON = 1
		const val SEASON = 2
		const val SERIES = 3
		private const val A_ROUND = 4
		private const val MAX = 150
		private const val HOUR_MS = 60 * 60 * 1000L
		private const val DAY_MS = 24 * HOUR_MS
		private const val WEEK_MS = 7 * DAY_MS
		private const val LONGEST = 90

		/** A date that isn't known can come any day; one that has passed won't move. */
		internal fun fresh(a: About, now: Long): Boolean = now - a.at < when {
			a.premiere == 0L -> DAY_MS
			a.premiere > now -> minOf(3 * DAY_MS, a.premiere - a.at)
			else -> 4 * WEEK_MS
		}

		internal fun episodes(answer: JsonElement, now: Long): About {
			val list = (answer as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { it.str("type") != "special" }
			fun key(o: JsonObject) = (o.str("season") ?: "1") + ":" + o.str("episode")
			return About(
				now,
				finales = list.mapNotNull { o -> o.str("finale_type")?.toIntOrNull()?.takeIf { it in MID_SEASON..SERIES }?.let { key(o) to it } }.toMap(),
				premiere = list.firstOrNull { key(it) == "1:1" }?.str("date")?.let(::time) ?: 0L,
			)
		}

		private fun time(text: String): Long? = runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
			?: runCatching { LocalDate.parse(text.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
	}
}

/** What most people on Simkl are watching this week. Needs no sign-in; read when someone opens it. */
object SimklTrending {
	private const val KEEP_MS = 3 * 60 * 60 * 1000L
	private var list: List<HeroItem> = emptyList()
	private var at = 0L

	/** Empty: it couldn't be read. */
	suspend fun load(context: Context): List<HeroItem> = withContext(Dispatchers.Default) {
		val now = android.os.SystemClock.elapsedRealtime()
		if (list.isNotEmpty() && now - at < KEEP_MS) return@withContext list
		val client = LauncherConfig(context).simklClientId ?: return@withContext emptyList()
		suspend fun read(kind: String) = try {
			items(Http.json.parseToJsonElement(Http.get("https://data.simkl.in/discover/trending/$kind/week_100.json?client_id=$client&${SimklAccount.APP}", timeoutMs = 15_000)), if (kind == "tv") "series" else "movie")
		} catch (e: CancellationException) {
			throw e
		} catch (e: Exception) {
			Diagnostics.count("simkl_trending_fail")
			emptyList()
		}
		coroutineScope {
			val films = async { read("movies") }
			val series = async { read("tv") }
			app.thelauncher.title.TitleRepository.mix(films.await(), series.await())
		}.distinctBy { it.type + it.id }.take(100).also { if (it.isNotEmpty()) { list = it; at = now } }
	}

	internal fun items(answer: JsonElement, type: String): List<HeroItem> = (answer as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
		val ids = o.part("ids")
		val id = ids?.str("imdb") ?: ids?.str("tmdb")?.let { "tmdb:$it" } ?: return@mapNotNull null
		HeroItem(
			id = id, type = type, title = o.str("title") ?: return@mapNotNull null,
			year = o.str("release_date")?.let { Regex("\\d{4}").find(it)?.value },
			posterUrl = o.str("poster")?.let { "https://simkl.in/posters/${it}_m.webp" },
		)
	}
}
