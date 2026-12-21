package app.thelauncher.sources

import android.content.Context
import app.thelauncher.config.LauncherConfig
import app.thelauncher.hero.HeroItem
import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber

/**
 * List providers for the hero, beyond Stremio addons and Simkl (groundwork, 2026-12-21: the
 * plumbing is here; connecting accounts comes later). Each provider turns its lists into hero
 * slides with an IMDb or TMDB id, so the rest (TMDB art, "Watch on", seen filter) just works.
 *
 * - MDBList: API key + list ids (e.g. "Netflix Top 10" lists). Config: mdblist_key, mdblist_lists
 *   ("id" or "user/slug", comma-separated). Works today via adb or a setup file.
 * - TMDB: public lists by id with the user's TMDB key. Config: tmdb_lists.
 * - Trakt: public lists ("user/list-slug") need an app client id (CI secret TRAKT_CLIENT_ID,
 *   not set yet); account lists need the device-code sign-in (to do). Config: trakt_lists.
 *
 * A provider without its key or lists does nothing (no requests).
 */
interface ListProvider {
	val id: String
	fun configured(config: LauncherConfig): Boolean
	suspend fun items(config: LauncherConfig): List<List<HeroItem>>
}

object Providers {
	val ALL: List<ListProvider> = listOf(MdbList, TmdbLists, TraktLists)

	/** Every configured provider's lists (one list per source list, for interleaving). */
	suspend fun lists(context: Context): List<List<HeroItem>> {
		val config = LauncherConfig(context)
		return ALL.filter { it.configured(config) }.flatMap { p ->
			runCatching { p.items(config) }
				.onSuccess { lists -> app.thelauncher.diag.Diagnostics.gauge("provider_items:${p.id}", lists.sumOf { it.size }.toLong()) }
				.onFailure { app.thelauncher.diag.Diagnostics.count("provider_fail:${p.id}"); Timber.w(it, "Provider %s failed", p.id) }
				.getOrDefault(emptyList())
		}
	}

	internal fun ids(raw: String?): List<String> = raw.orEmpty().split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.take(10)

	internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

	internal fun item(imdb: String?, tmdb: String?, type: String, title: String?, year: String?, label: String): HeroItem? {
		val id = imdb?.takeIf { it.startsWith("tt") } ?: tmdb?.let { "tmdb:$it" } ?: return null
		return HeroItem(
			id = id,
			type = if (type.startsWith("movie")) "movie" else "series",
			title = title ?: return null,
			year = year,
			backdropUrl = imdb?.let { "https://images.metahub.space/background/medium/$it/img" },
			catalog = label,
		)
	}
}

/** MDBList (mdblist.com): GET /lists/{id}/items?apikey= returns movies and shows with ids. */
private object MdbList : ListProvider {
	override val id = "mdblist"
	override fun configured(config: LauncherConfig) = key(config) != null && Providers.ids(config.raw("mdblist_lists")).isNotEmpty()
	private fun key(config: LauncherConfig) = config.raw("mdblist_key")?.takeIf { it.isNotBlank() }

	override suspend fun items(config: LauncherConfig): List<List<HeroItem>> {
		val key = key(config) ?: return emptyList()
		return Providers.ids(config.raw("mdblist_lists")).map { list ->
			val path = if ('/' in list) "lists/$list" else "lists/$list"
			val root = Http.json.parseToJsonElement(Http.get("https://api.mdblist.com/$path/items?apikey=$key&limit=100"))
			val label = list.substringAfterLast('/').replace('-', ' ').replaceFirstChar { it.uppercase() }
			val entries = when (root) {
				is JsonArray -> root.toList()
				is JsonObject -> ((root["movies"] as? JsonArray).orEmpty() + (root["shows"] as? JsonArray).orEmpty())
				else -> emptyList()
			}
			with(Providers) {
				entries.mapNotNull { e ->
					val o = e as? JsonObject ?: return@mapNotNull null
					val ids = o["ids"] as? JsonObject
					item(o.str("imdb_id") ?: ids?.str("imdb"), o.str("tmdb_id") ?: o.str("id") ?: ids?.str("tmdb"), o.str("mediatype") ?: "movie", o.str("title"), o.str("release_year"), label)
				}
			}
		}
	}
}

/** TMDB public lists (v3 /list/{id}) with the user's own TMDB key. */
private object TmdbLists : ListProvider {
	override val id = "tmdb"
	override fun configured(config: LauncherConfig) = config.tmdbKey != null && Providers.ids(config.raw("tmdb_lists")).isNotEmpty()

	override suspend fun items(config: LauncherConfig): List<List<HeroItem>> {
		val key = config.tmdbKey ?: return emptyList()
		return Providers.ids(config.raw("tmdb_lists")).map { list ->
			val root = Http.json.parseToJsonElement(Http.get("https://api.themoviedb.org/3/list/$list?api_key=$key")) as JsonObject
			with(Providers) {
				val label = root.str("name") ?: "TMDB"
				(root["items"] as? JsonArray).orEmpty().mapNotNull { e ->
					val o = e as? JsonObject ?: return@mapNotNull null
					val movie = o.str("media_type") != "tv"
					item(null, o.str("id"), if (movie) "movie" else "series", o.str("title") ?: o.str("name"), (o.str("release_date") ?: o.str("first_air_date"))?.take(4), label)
				}
			}
		}
	}
}

/**
 * Trakt public lists (/users/{user}/lists/{slug}/items). Needs the app's client id, which isn't
 * set up yet (BuildConfig has no TRAKT_CLIENT_ID): configured() stays false until it is.
 * Next steps when connecting: add the CI secret, the device-code sign-in (like Simkl's PIN),
 * then watchlist / recommendations / history for the seen filter.
 */
private object TraktLists : ListProvider {
	override val id = "trakt"
	private val clientId: String? = null // TODO(trakt): BuildConfig.TRAKT_CLIENT_ID once the secret exists
	override fun configured(config: LauncherConfig) = clientId != null && Providers.ids(config.raw("trakt_lists")).isNotEmpty()

	override suspend fun items(config: LauncherConfig): List<List<HeroItem>> {
		val client = clientId ?: return emptyList()
		val headers = mapOf("trakt-api-version" to "2", "trakt-api-key" to client)
		return Providers.ids(config.raw("trakt_lists")).map { list ->
			val (user, slug) = list.split('/', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
			val root = Http.json.parseToJsonElement(Http.get("https://api.trakt.tv/users/$user/lists/$slug/items", headers = headers)) as? JsonArray
			with(Providers) {
				root.orEmpty().mapNotNull { e ->
					val o = e as? JsonObject ?: return@mapNotNull null
					val type = o.str("type") ?: return@mapNotNull null
					val m = (o[if (type == "movie") "movie" else "show"] as? JsonObject) ?: return@mapNotNull null
					val ids = m["ids"] as? JsonObject
					item(ids?.str("imdb"), ids?.str("tmdb"), type, m.str("title"), m.str("year"), slug.replace('-', ' ').replaceFirstChar { it.uppercase() })
				}
			}
		}
	}
}
