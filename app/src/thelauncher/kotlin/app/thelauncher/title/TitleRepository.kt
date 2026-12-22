package app.thelauncher.title

import android.content.Context
import androidx.compose.runtime.Immutable
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.Durations
import app.thelauncher.designsystem.L10n
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.net.Http
import app.thelauncher.net.Translator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Immutable
data class Episode(
	val season: Int,
	val number: Int,
	val name: String? = null,
	val overview: String? = null,
	val picture: String? = null,
	/** When it first aired; null when nobody knows. */
	val airedAt: Long? = null,
	val minutes: Int? = null,
) {
	val aired: Boolean get() = airedAt != null && airedAt <= System.currentTimeMillis()
}

@Immutable
data class Person(val name: String, val role: String? = null, val photo: String? = null)

/** Everything the info page and the player know about a title. */
@Immutable
data class TitleDetails(
	val item: HeroItem,
	val tmdb: String? = null,
	/** Length of the film, or of a usual episode. */
	val minutes: Int? = null,
	/** Language it was made in, two letters (TMDB only). */
	val original: String? = null,
	val makers: List<String> = emptyList(),
	val cast: List<Person> = emptyList(),
	/** YouTube id. */
	val trailer: String? = null,
	val episodes: List<Episode> = emptyList(),
	val similar: List<HeroItem> = emptyList(),
	/** Age rating as printed where the user lives: "16+", "PG-13" (TMDB only, like the rest below). */
	val certificate: String? = null,
	val studios: List<String> = emptyList(),
	/** Two letters each. */
	val countries: List<String> = emptyList(),
	/** The series of films this one belongs to: TMDB id and name. */
	val collection: Pair<String, String>? = null,
) {
	/** Specials (season 0) last. */
	val seasons: List<Int> get() = episodes.map { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }

	/** The episode that follows, once it has aired. Specials never follow by themselves. */
	fun after(season: Int, episode: Int): Episode? = episodes
		.filter { it.season > 0 && (it.season == season && it.number > episode || it.season > season) }
		.minWithOrNull(compareBy({ it.season }, { it.number }))
		?.takeIf { it.aired }

	fun episode(season: Int?, number: Int?): Episode? = episodes.firstOrNull { it.season == season && it.number == number }
}

/**
 * Films and series: Cinemeta (Stremio's public catalogue, no key) is the base; with the user's TMDB
 * key, TMDB fills in what Cinemeta doesn't have: cast photos and roles, textless pictures, Serbian
 * text, similar titles, the original language, episode pictures and texts.
 */
class TitleRepository(context: Context) {
	private val config = LauncherConfig(context)
	private val translator by lazy { Translator(context.applicationContext) }
	private val cache = object : LinkedHashMap<String, TitleDetails>(16, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TitleDetails>?) = size > 12
	}

	/** null only when neither service could be reached (or knows the title). */
	suspend fun details(item: HeroItem): TitleDetails? = withContext(Dispatchers.Default) {
		val cacheKey = item.id + L10n.serbian
		synchronized(cache) { cache[cacheKey] }?.let { return@withContext it }
		coroutineScope {
			val started = System.nanoTime()
			val key = config.tmdbKey
			val fromTmdb = async { key?.let { quietly("tmdb") { tmdb(it, item) } } }
			val imdb = item.id.substringBefore(":").takeIf { it.startsWith("tt") } ?: fromTmdb.await()?.imdb ?: quietly("cinemeta") { byName(item) }
			val meta = imdb?.let { quietly("cinemeta") { cinemeta(item.type, it) } }
			val extra = fromTmdb.await()
			if (meta == null && extra == null) return@coroutineScope null
			val merged = merge(item, imdb, meta, extra)
			Diagnostics.timing("title_details_ms", (System.nanoTime() - started) / 1_000_000)
			// Half an answer is shown but not kept: the next visit asks again.
			if (meta != null && (key == null || extra != null)) synchronized(cache) { cache[cacheKey] = merged }
			merged
		}
	}

	private suspend fun merge(item: HeroItem, imdb: String?, meta: JsonObject?, extra: Extra?): TitleDetails {
		val genres = extra?.genres.orEmpty().ifEmpty { meta?.strings("genres").orEmpty() }
		val minutes = extra?.minutes ?: meta?.str("runtime")?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }
		val description = extra?.overview ?: meta?.str("description")?.let { english -> if (L10n.serbian) translator.toSerbian(english) ?: english else english }
		val episodes = meta.objects("videos").mapNotNull(::episode).distinctBy { it.season to it.number }
		return TitleDetails(
			item = item.copy(
				id = imdb ?: item.id,
				title = extra?.title ?: item.title.ifBlank { meta?.str("name").orEmpty() },
				year = if (item.type == "movie") extra?.year ?: meta?.str("releaseInfo") ?: item.year else meta?.str("releaseInfo")?.trimEnd('–', '-') ?: extra?.year ?: item.year,
				genres = genres.ifEmpty { item.genres }.take(3),
				runtime = minutes?.let(Durations::minutes) ?: item.runtime,
				rating = meta?.str("imdbRating") ?: item.rating,
				ratingSource = "imdb",
				description = description ?: item.description,
				backdropUrl = extra?.backdrop ?: item.backdropUrl ?: meta?.str("background"),
				logoUrl = extra?.logo ?: item.logoUrl ?: meta?.str("logo"),
				posterUrl = extra?.poster ?: item.posterUrl ?: meta?.str("poster"),
			),
			tmdb = extra?.id ?: meta?.str("moviedb_id"),
			minutes = minutes,
			original = extra?.original,
			makers = extra?.makers.orEmpty().ifEmpty { meta?.strings("director").orEmpty() }.take(2),
			cast = extra?.cast.orEmpty().ifEmpty { meta?.strings("cast").orEmpty().map { Person(it) } },
			trailer = extra?.trailer ?: meta.objects("trailers").firstNotNullOfOrNull { it.str("source") } ?: meta.objects("trailerStreams").firstNotNullOfOrNull { it.str("ytId") },
			// Without Cinemeta's list: the seasons TMDB counts, filled in when one is opened.
			episodes = episodes.ifEmpty { extra?.episodes.orEmpty() },
			similar = extra?.similar.orEmpty().ifEmpty { meta?.strings("genres")?.firstOrNull()?.let { quietly("cinemeta") { list(item.type, "genre", it) } }.orEmpty().filter { it.id != imdb }.take(20) }.distinctBy { it.id },
			certificate = extra?.certificate,
			studios = extra?.studios.orEmpty(),
			countries = extra?.countries.orEmpty(),
			collection = extra?.collection,
		)
	}

	/** The other films of the same series, oldest first. */
	suspend fun collection(details: TitleDetails): List<HeroItem> = withContext(Dispatchers.Default) {
		films(details).filter { it.str("id") != details.tmdb }.mapNotNull { tmdbItem(it, "movie") }
	}

	/** The film that continues this one, once it's out. */
	suspend fun nextFilm(details: TitleDetails): HeroItem? = withContext(Dispatchers.Default) {
		val all = films(details)
		val mine = all.indexOfFirst { it.str("id") == details.tmdb }
		if (mine < 0) return@withContext null
		all.drop(mine + 1).firstOrNull { f -> date(f.str("release_date"))?.let { it <= System.currentTimeMillis() } == true }?.let { tmdbItem(it, "movie") }
	}

	private suspend fun films(details: TitleDetails): List<JsonObject> {
		val key = config.tmdbKey ?: return emptyList()
		val id = details.collection?.first ?: return emptyList()
		return quietly("tmdb") { get("${Tmdb.API}/collection/$id?api_key=$key&language=${language()}") }.objects("parts")
			.sortedBy { it.str("release_date") ?: "9999" }
	}

	/** Other scores: Simkl's, and with the user's MDBList key "Rotten Tomatoes 83 %". */
	suspend fun scores(details: TitleDetails): List<String> = withContext(Dispatchers.Default) {
		val imdb = details.item.id.takeIf { it.startsWith("tt") } ?: return@withContext emptyList()
		coroutineScope {
			val simkl = async { simklScore(imdb) }
			val others = async { mdblist(details.item.type, imdb) }
			listOfNotNull(simkl.await()?.let { "Simkl $it" }) + others.await()
		}
	}

	/** What Simkl's members give it, out of 10. Works without signing in. */
	private suspend fun simklScore(imdb: String): String? {
		simkl.get(imdb)?.let { return it.ifEmpty { null } }
		val client = config.simklClientId ?: return null
		val app = "client_id=$client&app-name=the-launcher&app-version=1.0"
		suspend fun ask(path: String) = Http.json.parseToJsonElement(Http.get("https://api.simkl.com/$path$app", timeoutMs = 7_000, headers = mapOf("simkl-api-key" to client)))
		return quietly("simkl") {
			// Details are only given by Simkl's own number.
			val found = (ask("search/id?imdb=$imdb&") as? JsonArray)?.firstOrNull() as? JsonObject
			val id = (found?.get("ids") as? JsonObject)?.str("simkl")
			val kind = when (found?.str("type")) { "movie" -> "movies"; "anime" -> "anime"; else -> "tv" }
			val rating = id?.let { ((ask("$kind/$it?") as? JsonObject)?.get("ratings") as? JsonObject)?.get("simkl") as? JsonObject }
			val score = rating?.str("rating")?.toDoubleOrNull()?.takeIf { it > 0 && (rating.str("votes")?.toIntOrNull() ?: 0) >= 10 }
			score?.let { String.format(java.util.Locale.ROOT, "%.1f", it) }.also { simkl.put(imdb, it.orEmpty()) }
		}
	}
	private val simkl = android.util.LruCache<String, String>(60)

	private suspend fun mdblist(type: String, imdb: String): List<String> {
		val key = config.raw("mdblist_key") ?: return emptyList()
		val ratings = quietly("mdblist") { get("https://api.mdblist.com/imdb/${if (type == "movie") "movie" else "show"}/$imdb?apikey=${URLEncoder.encode(key, "UTF-8")}") }.objects("ratings")
		fun value(source: String) = ratings.firstOrNull { it.str("source") == source }?.str("value")?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
		return listOfNotNull(value("tomatoes")?.let { "Rotten Tomatoes $it %" }, value("metacritic")?.let { "Metacritic $it" })
	}

	/** A season with TMDB's names, texts and pictures where it has better ones. */
	suspend fun season(details: TitleDetails, season: Int): List<Episode> = withContext(Dispatchers.Default) {
		val known = details.episodes.filter { it.season == season }.sortedBy { it.number }
		val key = config.tmdbKey
		val id = details.tmdb
		if (key == null || id == null) return@withContext known
		val more = quietly("tmdb") { get("${Tmdb.API}/tv/$id/season/$season?api_key=$key&language=${language()}") }.objects("episodes").mapNotNull { e ->
			Episode(
				season = season,
				number = e.str("episode_number")?.toIntOrNull() ?: return@mapNotNull null,
				name = e.str("name")?.let(L10n::toLatin)?.takeIf { !NUMBERED.matches(it) },
				overview = e.str("overview")?.let(L10n::toLatin),
				picture = e.str("still_path")?.let { "${Tmdb.IMG}/w300$it" },
				airedAt = date(e.str("air_date")),
				minutes = e.str("runtime")?.toIntOrNull(),
			)
		}.associateBy { it.number }
		val merged = known.map { mine ->
			val other = more[mine.number] ?: return@map mine
			mine.copy(
				name = other.name ?: mine.name,
				overview = other.overview ?: mine.overview,
				picture = other.picture ?: mine.picture,
				airedAt = mine.airedAt ?: other.airedAt,
				minutes = other.minutes,
			)
		}
		merged + more.values.filter { m -> known.none { it.number == m.number } }.sortedBy { it.number }
	}

	/** Most watched films and series right now, mixed. */
	suspend fun popular(): List<HeroItem> = withContext(Dispatchers.Default) {
		coroutineScope {
			val films = async { quietly("cinemeta") { list("movie") }.orEmpty() }
			val series = async { quietly("cinemeta") { list("series") }.orEmpty() }
			mix(films.await(), series.await()).distinctBy { it.type + it.id }.take(60)
		}
	}

	/** null: nothing could be reached (as opposed to nothing found). */
	suspend fun search(text: String): List<HeroItem>? = withContext(Dispatchers.Default) {
		coroutineScope {
			val films = async { quietly("cinemeta") { list("movie", "search", text) } }
			val series = async { quietly("cinemeta") { list("series", "search", text) } }
			val tmdb = async { config.tmdbKey?.let { quietly("tmdb") { tmdbSearch(it, text) } } }
			val a = films.await()
			val b = series.await()
			val c = tmdb.await()
			if (a == null && b == null && c == null) return@coroutineScope null
			combine(c.orEmpty(), mix(a.orEmpty(), b.orEmpty())).take(60)
		}
	}

	// --- Cinemeta

	private suspend fun cinemeta(type: String, imdb: String): JsonObject? = get("$CINEMETA/meta/${kind(type)}/$imdb.json")["meta"] as? JsonObject

	private suspend fun list(type: String, extra: String? = null, value: String? = null): List<HeroItem> {
		val part = if (extra != null && value != null) "/$extra=" + URLEncoder.encode(value, "UTF-8").replace("+", "%20") else ""
		return get("$CINEMETA/catalog/${kind(type)}/top$part.json").objects("metas").mapNotNull { m ->
			HeroItem(
				id = m.str("imdb_id") ?: m.str("id")?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null,
				type = kind(type),
				title = m.str("name") ?: return@mapNotNull null,
				year = m.str("releaseInfo") ?: m.str("year"),
				genres = m.strings("genres").take(3),
				rating = m.str("imdbRating"),
				backdropUrl = m.str("background"),
				posterUrl = m.str("poster"),
			)
		}
	}

	/** A title known only by its TMDB id, without a TMDB key: found by exact name and year. */
	private suspend fun byName(item: HeroItem): String? = item.title.takeIf { it.isNotBlank() }?.let { list(item.type, "search", it) }
		?.firstOrNull { sameTitle(it, item) }?.id

	private fun episode(v: JsonObject): Episode? = Episode(
		season = v.str("season")?.toIntOrNull() ?: return null,
		number = (v.str("episode") ?: v.str("number"))?.toIntOrNull() ?: return null,
		name = (v.str("name") ?: v.str("title"))?.takeIf { !NUMBERED.matches(it) },
		overview = v.str("overview") ?: v.str("description"),
		picture = v.str("thumbnail"),
		airedAt = date(v.str("released") ?: v.str("firstAired")),
	)

	// --- TMDB

	private class Extra(
		val id: String,
		val imdb: String?,
		val title: String?,
		val overview: String?,
		val year: String?,
		val genres: List<String>,
		val minutes: Int?,
		val original: String?,
		val backdrop: String?,
		val logo: String?,
		val poster: String?,
		val makers: List<String>,
		val cast: List<Person>,
		val trailer: String?,
		val episodes: List<Episode>,
		val similar: List<HeroItem>,
		val certificate: String?,
		val studios: List<String>,
		val countries: List<String>,
		val collection: Pair<String, String>?,
	)

	private suspend fun tmdb(key: String, item: HeroItem): Extra {
		val (kind, id) = Tmdb.resolve(key, item.id, item.type)
		// One request for everything.
		val d = get(
			"${Tmdb.API}/$kind/$id?api_key=$key&language=${language()}&append_to_response=images,external_ids,credits,recommendations,videos,${if (kind == "movie") "release_dates" else "content_ratings"}" +
				"&include_image_language=en,null&include_video_language=en,null",
		)
		val english = if (L10n.serbian && d.str("overview") == null) quietly("tmdb") { get("${Tmdb.API}/$kind/$id?api_key=$key&language=en-US") }?.str("overview") else null
		val pictures = Tmdb.pictures(d["images"] as? JsonObject)
		val credits = d["credits"] as? JsonObject
		val videos = (d["videos"] as? JsonObject).objects("results").filter { it.str("site") == "YouTube" && it.str("type") == "Trailer" }
		return Extra(
			id = id,
			imdb = (d["external_ids"] as? JsonObject)?.str("imdb_id") ?: d.str("imdb_id"),
			title = (d.str("title") ?: d.str("name"))?.let(L10n::toLatin),
			overview = (d.str("overview") ?: english?.let { translator.toSerbian(it) ?: it })?.let(L10n::toLatin),
			year = (d.str("release_date") ?: d.str("first_air_date"))?.take(4),
			genres = d.objects("genres").mapNotNull { it.str("name")?.let(L10n::toLatin) },
			minutes = (d.str("runtime") ?: d.strings("episode_run_time").firstOrNull())?.toIntOrNull()?.takeIf { it > 0 },
			original = d.str("original_language"),
			backdrop = pictures.backdrop,
			logo = pictures.logo,
			poster = d.str("poster_path")?.let { "${Tmdb.IMG}/w342$it" },
			makers = (d.objects("created_by") + credits.objects("crew").filter { it.str("job") == "Director" }).mapNotNull { it.str("name") }.distinct(),
			cast = credits.objects("cast").take(16).mapNotNull { p ->
				Person(p.str("name") ?: return@mapNotNull null, p.str("character")?.let(L10n::toLatin), p.str("profile_path")?.let { "${Tmdb.IMG}/w185$it" })
			},
			trailer = (videos.firstOrNull { it.str("official") == "true" } ?: videos.firstOrNull())?.str("key"),
			episodes = d.objects("seasons").flatMap { s ->
				val season = s.str("season_number")?.toIntOrNull() ?: return@flatMap emptyList()
				val aired = date(s.str("air_date"))
				(1..(s.str("episode_count")?.toIntOrNull() ?: 0)).map { Episode(season, it, airedAt = aired) }
			},
			similar = (d["recommendations"] as? JsonObject).objects("results").mapNotNull { tmdbItem(it, kind) },
			certificate = certificate(d),
			studios = d.objects("networks").ifEmpty { d.objects("production_companies") }.mapNotNull { it.str("name") }.take(2),
			countries = d.objects("production_countries").mapNotNull { it.str("iso_3166_1") }.take(2),
			collection = (d["belongs_to_collection"] as? JsonObject)?.let { c -> c.str("id")?.let { it to (c.str("name")?.let(L10n::toLatin) ?: return@let null) } },

		)
	}

	/** The rating of the user's country, else a neighbour that uses plain ages, else the American one. */
	private fun certificate(d: JsonObject): String? {
		val byCountry = ((d["release_dates"] ?: d["content_ratings"]) as? JsonObject).objects("results").mapNotNull { r ->
			val rating = r.str("rating") ?: r.objects("release_dates").firstNotNullOfOrNull { it.str("certification") } ?: return@mapNotNull null
			(r.str("iso_3166_1") ?: return@mapNotNull null) to rating
		}.toMap()
		val order = if (L10n.serbian) listOf("RS", "HR", "DE", "US") else listOf(java.util.Locale.getDefault().country, "US", "GB", "DE")
		val found = order.firstNotNullOfOrNull { byCountry[it] }?.takeIf { it != "NR" && it != "0" } ?: return null
		return if (found.all(Char::isDigit)) "$found+" else found
	}

	private suspend fun tmdbSearch(key: String, text: String): List<HeroItem> =
		get("${Tmdb.API}/search/multi?api_key=$key&language=${language()}&query=${URLEncoder.encode(text, "UTF-8")}").objects("results").mapNotNull { tmdbItem(it, null) }

	private fun tmdbItem(o: JsonObject, kind: String?): HeroItem? {
		val type = when (o.str("media_type") ?: kind) { "movie" -> "movie"; "tv" -> "series"; else -> return null } // people come later
		return HeroItem(
			id = "tmdb:" + (o.str("id") ?: return null),
			type = type,
			title = (o.str("title") ?: o.str("name"))?.let(L10n::toLatin) ?: return null,
			year = (o.str("release_date") ?: o.str("first_air_date"))?.take(4),
			description = o.str("overview")?.let(L10n::toLatin),
			backdropUrl = o.str("backdrop_path")?.let { "${Tmdb.IMG}/w780$it" },
			posterUrl = (o.str("poster_path") ?: return null).let { "${Tmdb.IMG}/w342$it" },
		)
	}

	private fun language() = if (L10n.serbian) "sr-RS" else "en-US"

	// --- shared

	private fun kind(type: String) = if (type == "movie") "movie" else "series"

	private suspend fun get(url: String): JsonObject = Http.json.parseToJsonElement(Http.get(url, timeoutMs = 7_000)) as? JsonObject ?: JsonObject(emptyMap())

	private suspend fun <T> quietly(source: String, block: suspend () -> T): T? = try {
		block()
	} catch (e: CancellationException) {
		throw e
	} catch (e: Exception) {
		// Never the message: addresses carry the user's key.
		Diagnostics.count("title_source_fail:$source")
		null
	}

	companion object {
		private const val CINEMETA = "https://v3-cinemeta.strem.io"
		/** "Episode 5" says nothing the number doesn't. */
		private val NUMBERED = Regex("(?:Episode|Epizoda|Епизода)\\s*#?\\d+(?:\\.\\d+)?\\.?", RegexOption.IGNORE_CASE)

		private fun date(text: String?): Long? = text?.let {
			runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
				?: runCatching { LocalDate.parse(it.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
		}

		internal fun mix(a: List<HeroItem>, b: List<HeroItem>): List<HeroItem> =
			(0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }

		private fun plain(title: String) = java.text.Normalizer.normalize(title.lowercase(), java.text.Normalizer.Form.NFD).filter { it.isLetterOrDigit() }
		private fun sameTitle(a: HeroItem, b: HeroItem) = a.type == b.type && plain(a.title) == plain(b.title) &&
			(a.year == null || b.year == null || a.year.take(4) == b.year.take(4))

		/** TMDB's order (it ranks better), with Cinemeta's entry where both have the title. */
		internal fun combine(tmdb: List<HeroItem>, cinemeta: List<HeroItem>): List<HeroItem> {
			val rest = cinemeta.toMutableList()
			val first = tmdb.map { t ->
				val same = rest.firstOrNull { sameTitle(it, t) } ?: return@map t
				rest.remove(same)
				same.copy(posterUrl = t.posterUrl ?: same.posterUrl, description = t.description)
			}
			return (first + rest).distinctBy { it.type + it.id }
		}
	}
}
