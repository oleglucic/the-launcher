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
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import nl.ndat.tvlauncher.R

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
	/** The text is only there in English so far, see [TitleRepository.told]. */
	val english: Boolean = false,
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
	/** The series of films this one belongs to: TMDB id and name. */
	val collection: Pair<String, String>? = null,
	/** Fits two lines, for the top of the page; [story] is the longest text there is. */
	val brief: String? = null,
	val story: String? = null,
	val tagline: String? = null,
	/** For About: name (a string resource) and value, most interesting first. */
	val facts: List<Pair<Int, String>> = emptyList(),
) {
	/** Specials (season 0) last. */
	val seasons: List<Int> get() = episodes.map { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }

	/** Every episode out by now, "season:episode", as they aired. Without specials. */
	val order: List<String> get() = episodes.filter { it.season > 0 && (it.aired || it.airedAt == null) }
		.sortedWith(compareBy({ it.season }, { it.number })).map { "${it.season}:${it.number}" }.distinct()

	/** The episode that follows, once it has aired. Specials never follow by themselves. */
	fun after(season: Int, episode: Int): Episode? = episodes
		.filter { it.season > 0 && (it.season == season && it.number > episode || it.season > season) }
		.minWithOrNull(compareBy({ it.season }, { it.number }))
		?.takeIf { it.aired }

	fun episode(season: Int?, number: Int?): Episode? = episodes.firstOrNull { it.season == season && it.number == number }
}

/** Without a text of its own an episode gets the English one, to be translated by [TitleRepository.told]. */
internal fun withEnglish(episode: Episode, text: String?): Episode =
	if (episode.overview != null || text == null) episode else episode.copy(overview = text, english = true)

/** What the pause screen tells: of an episode only its own text. The series' would look like the episode's. */
internal fun pauseText(details: TitleDetails?, series: Boolean, episode: Episode?): String? =
	(if (series) episode?.overview else details?.item?.description)?.takeIf { it.isNotBlank() }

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

	private val logos = android.util.LruCache<String, String>(100)
	private val seasonCache = android.util.LruCache<String, List<Episode>>(12)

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
		// Every text there is in the user's language.
		val texts = (listOfNotNull(description) + extra?.texts.orEmpty() + listOfNotNull(meta?.str("description")?.takeIf { !L10n.serbian })).map(::whole)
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
			collection = extra?.collection,
			brief = brief(texts),
			story = texts.maxByOrNull { it.length },
			tagline = extra?.tagline?.let(L10n::toLatin),
			facts = facts(item, extra, meta),
		)
	}

	private fun facts(item: HeroItem, extra: Extra?, meta: JsonObject?): List<Pair<Int, String>> {
		val film = item.type == "movie"
		val d = extra?.raw
		val crew = (d?.get("credits") as? JsonObject).objects("crew")
		fun crew(vararg jobs: String) = crew.filter { it.str("job") in jobs }.mapNotNull(::called)
		fun names(list: List<String>, max: Int = 3) = list.distinct().take(max).takeIf { it.isNotEmpty() }?.joinToString(", ")
		fun day(text: String?) = date(text)?.let { DateTimeFormatter.ofPattern(if (L10n.serbian) "d. MMMM yyyy." else "d MMMM yyyy", L10n.dateLocale).format(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC)) }
		fun money(key: String) = d?.str(key)?.toLongOrNull()?.takeIf { it >= 100_000 }
			?.let { "$" + android.icu.text.CompactDecimalFormat.getInstance(L10n.dateLocale, android.icu.text.CompactDecimalFormat.CompactStyle.LONG).format(it) }
		val makers = extra?.makers.orEmpty().ifEmpty { meta?.strings("director").orEmpty() }
		val from = (d?.str("first_air_date") ?: meta?.str("released"))?.take(4)
		val to = if (d?.str("status") in ENDED) d?.str("last_air_date")?.take(4) else ""
		return listOf(
			(if (film) R.string.fact_director else R.string.fact_creator) to names(makers),
			R.string.fact_rating to (meta?.str("imdbRating") ?: item.rating)?.let { L10n.tr(R.string.rating_source, it) },
			R.string.fact_writers to names(crew("Screenplay", "Writer", "Story").ifEmpty { meta?.strings("writer").orEmpty() } - makers.toSet()),
			R.string.fact_music to names(crew("Original Music Composer")),
			(if (film) R.string.fact_released else R.string.fact_aired) to if (film) day(d?.str("release_date") ?: meta?.str("released")) else from?.let { if (to == it) it else "$it – ${to.orEmpty()}".trim() },
			R.string.fact_seasons to d?.str("number_of_seasons").takeIf { !film },
			R.string.fact_episodes to d?.str("number_of_episodes").takeIf { !film },
			R.string.fact_genres to names(extra?.genres.orEmpty().ifEmpty { meta?.strings("genres").orEmpty() }, 5),
			R.string.fact_awards to meta?.str("awards")?.takeIf { !L10n.serbian && it != "N/A" },
			R.string.fact_network to names(d.objects("networks").mapNotNull { it.str("name")?.let(L10n::toLatin) }, 2),
			R.string.fact_studio to names(d.objects("production_companies").mapNotNull { it.str("name")?.let(L10n::toLatin) }),
			R.string.fact_country to (names(extra?.countries.orEmpty().map { java.util.Locale("", it).getDisplayCountry(L10n.dateLocale) }.filter { it.isNotBlank() }) ?: meta?.str("country")),
			R.string.fact_language to app.thelauncher.stream.Lang.name(extra?.original),
			R.string.fact_original_title to (d?.str("original_title") ?: d?.str("original_name"))?.takeIf { it != (d?.str("title") ?: d?.str("name")) }?.let(L10n::toLatin)?.takeIf(::latin),
			R.string.fact_budget to money("budget"),
			R.string.fact_box_office to money("revenue"),
		).mapNotNull { (name, value) -> value?.takeIf { it.isNotBlank() }?.let { name to it } }.take(12)
	}

	/** Everyone who played in a series, not only in its last season. Empty: nothing more is known. */
	suspend fun everyone(details: TitleDetails): List<Person> = withContext(Dispatchers.Default) {
		val key = config.tmdbKey ?: return@withContext emptyList()
		val id = details.tmdb?.takeIf { details.item.type != "movie" } ?: return@withContext emptyList()
		quietly("tmdb") { get("${Tmdb.API}/tv/$id/aggregate_credits?api_key=$key&language=${language()}") }.objects("cast").take(MAX_CAST).mapNotNull(::person)
	}

	private fun person(p: JsonObject) = called(p)?.let { name ->
		Person(name, (p.str("character") ?: p.objects("roles").firstNotNullOfOrNull { it.str("character") })?.let { role(it, L10n.serbian) }, p.str("profile_path")?.let { "${Tmdb.IMG}/w185$it" })
	}

	/** Lists come without logos: this asks for one title's. Empty: it has none. */
	suspend fun logo(item: HeroItem): String = withContext(Dispatchers.Default) {
		item.logoUrl?.let { return@withContext it }
		val cacheKey = item.type + item.id
		logos.get(cacheKey)?.let { return@withContext it }
		val fallback = if (item.id.startsWith("tt")) "https://images.metahub.space/logo/medium/${item.id}/img" else ""
		val key = config.tmdbKey ?: return@withContext fallback
		val images = quietly("tmdb") {
			val (kind, id) = Tmdb.resolve(key, item.id, item.type)
			get("${Tmdb.API}/$kind/$id/images?api_key=$key&include_image_language=en,null")
		} ?: return@withContext fallback
		(Tmdb.pictures(images).logo ?: fallback).also { logos.put(cacheKey, it) }
	}

	/** TMDB's picture of one episode; null without the user's key. */
	suspend fun still(series: HeroItem, season: Int, episode: Int): String? {
		if (config.tmdbKey == null) return null
		return season(details(series) ?: return null, season).firstOrNull { it.number == episode }?.picture?.takeIf { it.startsWith(Tmdb.IMG) }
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

	/** Other scores, only with the user's MDBList key: "Rotten Tomatoes 83 %". */
	suspend fun scores(details: TitleDetails): List<String> = withContext(Dispatchers.Default) {
		details.item.id.takeIf { it.startsWith("tt") }?.let { mdblist(details.item.type, it) }.orEmpty()
	}

	private suspend fun mdblist(type: String, imdb: String): List<String> {
		val key = config.raw("mdblist_key") ?: return emptyList()
		val ratings = quietly("mdblist") { get("https://api.mdblist.com/imdb/${if (type == "movie") "movie" else "show"}/$imdb?apikey=${URLEncoder.encode(key, "UTF-8")}") }.objects("ratings")
		fun value(source: String) = ratings.firstOrNull { it.str("source") == source }?.str("value")?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
		return listOfNotNull(value("tomatoes")?.let { "Rotten Tomatoes $it %" }, value("metacritic")?.let { "Metacritic $it" })
	}

	/** An episode's text in the user's language: translated when nobody wrote one. */
	suspend fun told(episode: Episode): String? {
		val text = episode.overview?.takeIf { it.isNotBlank() } ?: return null
		return if (episode.english && L10n.serbian) withContext(Dispatchers.Default) { translator.toSerbian(text) } ?: text else text
	}

	/** A season with TMDB's names, texts and pictures where it has better ones. */
	suspend fun season(details: TitleDetails, season: Int): List<Episode> = withContext(Dispatchers.Default) {
		val known = details.episodes.filter { it.season == season }.sortedBy { it.number }
		val key = config.tmdbKey
		val id = details.tmdb
		if (key == null || id == null) return@withContext known
		val cacheKey = "$id:$season:${L10n.serbian}"
		seasonCache.get(cacheKey)?.let { return@withContext it }
		suspend fun asked(language: String) = quietly("tmdb") { get("${Tmdb.API}/tv/$id/season/$season?api_key=$key&language=$language") }.objects("episodes")
		val more = asked(language()).mapNotNull { e ->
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
				english = other.overview == null && mine.english,
				picture = other.picture ?: mine.picture,
				airedAt = mine.airedAt ?: other.airedAt,
				minutes = other.minutes,
			)
		}
		val all = merged + more.values.filter { m -> known.none { it.number == m.number } }.sortedBy { it.number }
		// Hardly any episode has a Serbian text, and for many series Cinemeta has none at all: then TMDB's English one.
		val english = if (L10n.serbian && more.isNotEmpty() && all.any { it.overview == null }) asked("en-US").mapNotNull { e ->
			(e.str("episode_number")?.toIntOrNull() ?: return@mapNotNull null) to (e.str("overview") ?: return@mapNotNull null)
		}.toMap() else emptyMap()
		all.map { withEnglish(it, english[it.number]) }
			.also { if (more.isNotEmpty()) seasonCache.put(cacheKey, it) }
	}

	/** Most watched films and series right now, mixed. */
	suspend fun popular(): List<HeroItem> = withContext(Dispatchers.Default) {
		coroutineScope {
			val films = async { quietly("cinemeta") { list("movie") }.orEmpty() }
			val series = async { quietly("cinemeta") { list("series") }.orEmpty() }
			mix(films.await(), series.await()).distinctBy { it.type + it.id }.take(60)
		}
	}

	/** When a film came out for the home, by its TMDB number: the first of all countries. null: nobody knows, or no TMDB key. */
	suspend fun digital(tmdb: String): Long? = withContext(Dispatchers.Default) {
		val key = config.tmdbKey ?: return@withContext null
		get("${Tmdb.API}/movie/$tmdb/release_dates?api_key=$key").objects("results").flatMap { it.objects("release_dates") }
			.filter { it.str("type") == "4" }.mapNotNull { date(it.str("release_date")) }.minOrNull()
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
		english = true,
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
		val countries: List<String>,
		val collection: Pair<String, String>?,
		/** Descriptions in the user's language, one for each country that wrote its own. */
		val texts: List<String>,
		val tagline: String?,
		val raw: JsonObject,
	)

	private suspend fun tmdb(key: String, item: HeroItem): Extra {
		val (kind, id) = Tmdb.resolve(key, item.id, item.type)
		// One request for everything.
		val d = get(
			"${Tmdb.API}/$kind/$id?api_key=$key&language=${language()}&append_to_response=images,external_ids,credits,recommendations,videos,translations,${if (kind == "movie") "release_dates" else "content_ratings"}" +
				"&include_image_language=en,null&include_video_language=en,null",
		)
		val told = (d["translations"] as? JsonObject).objects("translations")
		/** What TMDB has in English only; every translation is already in this answer. */
		fun english(field: String) = if (!L10n.serbian) null else told.filter { it.str("iso_639_1") == "en" }.sortedBy { if (it.str("iso_3166_1") == "US") 0 else 1 }
			.firstNotNullOfOrNull { (it["data"] as? JsonObject)?.str(field) }
		val pictures = Tmdb.pictures(d["images"] as? JsonObject)
		val credits = d["credits"] as? JsonObject
		val videos = (d["videos"] as? JsonObject).objects("results").filter { it.str("site") == "YouTube" && it.str("type") == "Trailer" }
		return Extra(
			id = id,
			imdb = (d["external_ids"] as? JsonObject)?.str("imdb_id") ?: d.str("imdb_id"),
			title = (d.str("title") ?: d.str("name"))?.let(L10n::toLatin),
			overview = (d.str("overview") ?: english("overview")?.let { translator.toSerbian(it) ?: it })?.let(L10n::toLatin),
			year = (d.str("release_date") ?: d.str("first_air_date"))?.take(4),
			genres = d.objects("genres").mapNotNull { it.str("name")?.let(L10n::toLatin) },
			minutes = (d.str("runtime") ?: d.strings("episode_run_time").firstOrNull())?.toIntOrNull()?.takeIf { it > 0 },
			original = d.str("original_language"),
			backdrop = pictures.backdrop,
			logo = pictures.logo,
			poster = d.str("poster_path")?.let { "${Tmdb.IMG}/w342$it" },
			makers = (d.objects("created_by") + credits.objects("crew").filter { it.str("job") == "Director" }).mapNotNull(::called).distinct(),
			cast = credits.objects("cast").take(MAX_CAST).mapNotNull(::person),
			trailer = (videos.firstOrNull { it.str("official") == "true" } ?: videos.firstOrNull())?.str("key"),
			episodes = d.objects("seasons").flatMap { s ->
				val season = s.str("season_number")?.toIntOrNull() ?: return@flatMap emptyList()
				val aired = date(s.str("air_date"))
				(1..(s.str("episode_count")?.toIntOrNull() ?: 0)).map { Episode(season, it, airedAt = aired) }
			},
			similar = (d["recommendations"] as? JsonObject).objects("results").mapNotNull { tmdbItem(it, kind) },
			certificate = certificate(d),
			countries = d.objects("production_countries").mapNotNull { it.str("iso_3166_1") }.take(2),
			collection = (d["belongs_to_collection"] as? JsonObject)?.let { c -> c.str("id")?.let { it to (c.str("name")?.let { name -> collection(name, L10n.serbian) } ?: return@let null) } },
			texts = told.filter { it.str("iso_639_1") == if (L10n.serbian) "sr" else "en" }
				.mapNotNull { (it["data"] as? JsonObject)?.str("overview")?.let(L10n::toLatin) },
			tagline = d.str("tagline") ?: english("tagline")?.let { translator.toSerbian(it) ?: it },
			raw = d,
		)
	}

	/** The rating of the user's country, else a neighbour that uses plain ages, else the American one. */
	private fun certificate(d: JsonObject): String? {
		val byCountry = ((d["release_dates"] ?: d["content_ratings"]) as? JsonObject).objects("results").mapNotNull { r ->
			val rating = r.str("rating") ?: r.objects("release_dates").firstNotNullOfOrNull { it.str("certification") } ?: return@mapNotNull null
			(r.str("iso_3166_1") ?: return@mapNotNull null) to rating
		}.toMap()
		val order = if (L10n.serbian) listOf("RS", "HR", "DE", "US") else listOf(java.util.Locale.getDefault().country, "US", "GB", "DE")
		return order.firstNotNullOfOrNull { byCountry[it] }?.let { age(it, american = !L10n.serbian && order.first() == "US") }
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
			// In search, a title without a poster is mostly noise; elsewhere the wide picture will do.
			posterUrl = o.str("poster_path")?.let { "${Tmdb.IMG}/w342$it" } ?: if (kind == null || o.str("backdrop_path") == null) return null else null,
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
		private const val MAX_CAST = 40
		private val ENDED = setOf("Ended", "Canceled")

		/** As people write their own name when that's in our letters: in Serbian, TMDB has some in Cyrillic ("Дени Вилнев"). */
		internal fun called(person: JsonObject): String? {
			val name = person.str("name") ?: return null
			return if (latin(name)) name else person.str("original_name")?.takeIf(::latin) ?: L10n.toLatin(name)
		}

		/** Every letter is one of ours. */
		private fun latin(text: String) = text.none { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }

		/** What fits in two lines of the details page. */
		private const val BRIEF = 140
		private val SENTENCE = Regex("(?<=[.!?])\\s+(?=[\\p{Lu}\"“„])")
		private val ABBREVIATION = Regex("(?:\\b(?:Mr|Mrs|Ms|Dr|St|Jr|Sr|vs|No)|\\b\\p{Lu})\\.$")

		/** Some texts come cut off ("he must…"): without the broken sentence, if anything is left. */
		internal fun whole(text: String): String {
			val t = text.trim()
			if (!t.endsWith("...") && !t.endsWith("…")) return t
			return t.split(SENTENCE).dropLast(1).joinToString(" ").trim().takeIf { it.isNotEmpty() && !it.endsWith("...") && !it.endsWith("…") } ?: t
		}

		/** The fullest text that fits, else the whole sentences that do, else the shortest one. */
		internal fun brief(texts: List<String>): String? {
			val all = texts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
			all.filter { it.length in 50..BRIEF }.maxByOrNull { it.length }?.let { return it }
			return all.mapNotNull { text ->
				val parts = text.split(SENTENCE)
				(parts.size - 1 downTo 1).map { parts.take(it).joinToString(" ") }.firstOrNull { it.length in 50..BRIEF && !ABBREVIATION.containsMatchIn(it) }
			}.maxByOrNull { it.length } ?: all.minByOrNull { it.length }
		}

		/** As Netflix shows it: plain ages ("14+"), and the American names only in America. */
		internal fun age(rating: String, american: Boolean): String? = when {
			rating == "NR" || rating == "0" || rating.isBlank() -> null
			rating.all(Char::isDigit) -> "$rating+"
			american -> rating
			else -> when (rating) {
				"12A" -> "12+"
				"PG-13" -> "13+"
				"TV-14" -> "14+"
				"R", "TV-MA" -> "17+"
				"NC-17" -> "18+"
				"TV-Y7" -> "7+"
				else -> rating
			}
		}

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
			return tidy((first + rest).distinctBy { it.type + it.id })
		}

		/** The same picture twice is the same title to whoever looks; what has no picture comes last. */
		internal fun tidy(found: List<HeroItem>): List<HeroItem> {
			val (seen, plain) = found.partition { it.posterUrl != null }
			val shown = seen.distinctBy { it.posterUrl }
			return shown + plain.filter { p -> shown.none { sameTitle(it, p) } }
		}

		/** Roles come in English when nobody wrote them in Serbian: the few words that aren't names. */
		internal fun role(text: String, serbian: Boolean): String? {
			val role = text.replace(UNCREDITED, "").trim()
			if (!serbian) return role.ifEmpty { null }
			return ROLES.entries.fold(L10n.toLatin(role)) { t, (en, sr) -> t.replace(en, sr) }.ifEmpty { null }
		}

		private val UNCREDITED = Regex("\\s*\\(uncredited\\)", RegexOption.IGNORE_CASE)
		private val ROLES = mapOf(
			Regex("\\((?:voice|glas)\\)", RegexOption.IGNORE_CASE) to "(glas)",
			Regex("^(?:Self|Himself|Herself|Themselves)\\b") to "Lično",
			Regex("^Narrator\\b") to "Narator",
			Regex("(?<=^Lično - )(?:Host|Presenter)\\b") to "voditelj",
			Regex("(?<=^Lično - )Guest\\b") to "gost",
			Regex("\\(archive footage\\)", RegexOption.IGNORE_CASE) to "(arhivski snimak)",
		)

		/** "Dune Collection": TMDB has few of these in Serbian. */
		internal fun collection(name: String, serbian: Boolean): String =
			if (serbian) L10n.toLatin(name).replace(Regex("\\s+Collection$"), " – kolekcija") else name
	}
}
