package app.thelauncher.title

import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What the hero and the info page share when reading TMDB (with the user's own key). */
internal object Tmdb {
	const val API = "https://api.themoviedb.org/3"
	const val IMG = "https://image.tmdb.org/t/p"

	/** ("movie" or "tv", TMDB id) for an IMDb "tt…" or "tmdb:…" id. Throws when TMDB doesn't have it. */
	suspend fun resolve(key: String, id: String, type: String): Pair<String, String> {
		if (id.startsWith("tmdb:")) return (if (type == "movie") "movie" else "tv") to id.removePrefix("tmdb:").substringBefore(":")
		val found = Http.json.parseToJsonElement(Http.get("$API/find/${id.substringBefore(":")}?api_key=$key&external_source=imdb_id")) as? JsonObject
		fun first(list: String) = found.objects(list).firstOrNull()?.str("id")
		val movie = first("movie_results")
		val tv = first("tv_results")
		return when {
			movie != null && type == "movie" -> "movie" to movie
			tv != null -> "tv" to tv
			movie != null -> "movie" to movie
			else -> error("Not on TMDB")
		}
	}

	class Pictures(val backdrop: String?, val logo: String?)

	fun pictures(images: JsonObject?): Pictures {
		fun best(list: String, wanted: (JsonObject) -> Boolean) = images.objects(list).filter(wanted)
			.maxByOrNull { it.str("vote_average")?.toDoubleOrNull() ?: 0.0 }?.str("file_path")
		fun JsonObject.wide() = (str("width")?.toIntOrNull() ?: 0) >= 1920
		// Textless and full-HD or bigger first (some top-voted backdrops are only 1280 px, soft on 4K).
		val backdrop = best("backdrops") { it.str("iso_639_1") == null && it.wide() } ?: best("backdrops") { it.str("iso_639_1") == null }
			?: best("backdrops") { it.wide() } ?: best("backdrops") { true }
		// English first, then logos without a language; else the addon's logo. Some titles have only a
		// drawing (SVG): it's drawn once, at the size it's shown. A picture is lighter where there is one.
		fun logo(language: String?, kind: String) = best("logos") { it.str("iso_639_1") == language && it.str("file_path").orEmpty().endsWith(kind) }
		val logo = logo("en", ".png") ?: logo("en", ".svg") ?: logo(null, ".png") ?: logo(null, ".svg")
		return Pictures(backdrop?.let { "$IMG/w780$it" }, logo?.let { if (it.endsWith(".svg")) "$IMG/original$it" else "$IMG/w500$it" })
	}
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject?.objects(key: String): List<JsonObject> = (this?.get(key) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
internal fun JsonObject.strings(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
