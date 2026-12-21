package app.thelauncher.hero

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.io.File
import java.net.URLEncoder

/** One hero carousel slide. */
@Immutable
@Serializable
data class HeroItem(
	val id: String, // IMDb "tt…" or "tmdb:…"
	val type: String, // "movie" | "series"
	val title: String,
	val year: String? = null,
	val genres: List<String> = emptyList(),
	val runtime: String? = null,
	val rating: String? = null,
	val description: String? = null,
	/** Textless TMDB backdrop (w780) when known, else the addon's background. */
	val backdropUrl: String? = null,
	/** TMDB title logo (PNG, transparent) when known. */
	val logoUrl: String? = null,
	/** "imdb" (addon) or "tmdb" (TMDB vote average). */
	val ratingSource: String = "imdb",
	/** Name of the catalog this title came from (shown next to the carousel dots). */
	val catalog: String? = null,
	/** Package of an installed streaming app that has this title ("Watch on Netflix"). */
	val watchOn: String? = null,
) {
	/** Opens the title's page in Nuvio (see Nuvio's DeepLinkParser: nuvio://meta?type=&id=). */
	val nuvioUri: String
		get() = "nuvio://meta?type=${if (type == "movie") "movie" else "series"}&id=${URLEncoder.encode(id, "UTF-8")}"
}

/**
 * "Top picks for you": a catalog from Oleg's Stremio addon, enriched with TMDB artwork.
 *
 * Home never waits: [items] starts from the disk cache. [refreshIfStale] (on resume) refetches
 * the catalog only when it's older than 6 h, then fills in TMDB artwork for new titles; TMDB
 * results are cached for 30 days. All network work is off the main thread.
 */
class HeroRepository(context: Context) {
	private val appContext = context.applicationContext
	private val config = LauncherConfig(context)
	private val prefs = context.getSharedPreferences("hero", Context.MODE_PRIVATE)
	private val catalogFile = File(context.filesDir, "hero_catalog.json")
	private val tmdbFile = File(context.filesDir, "tmdb_cache.json")
	private val mutex = Mutex()
	private val tmdbMutex = Mutex() // guards tmdb_cache.json read-modify-write

	// Addon, catalogs, TMDB or translator key changed (TV settings, phone page or adb): fetch
	// again right away, so new artwork and text show without restarting the launcher. Several
	// keys saved together trigger one refresh (debounced).
	private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
	private var pendingRefresh: kotlinx.coroutines.Job? = null
	private val configListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
		if (key != null && key in LauncherConfig.HERO_KEYS) {
			pendingRefresh?.cancel()
			pendingRefresh = scope.launch {
				kotlinx.coroutines.delay(400)
				runCatching { refreshNow() }.onFailure { Timber.w(it, "Hero refresh after a settings change failed") }
			}
		}
	}

	init {
		// Held in a field: SharedPreferences keeps listeners only weakly.
		context.getSharedPreferences("config", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(configListener)
	}

	// Shuffled: every Home start (and every catalog refresh) opens on a different title.
	// The saved pool holds up to POOL_MAX titles; Home shows a random SHOWN of them, picked again
	// at most once an hour, so the carousel isn't always the catalogs' same top 10.
	// Starts empty: the saved pool (hundreds of titles) is read in the background by the first
	// refresh, so building Home never waits on it.
	private val _items = MutableStateFlow<List<HeroItem>>(emptyList())
	@Volatile private var pickedAt = System.currentTimeMillis()
	val items: StateFlow<List<HeroItem>> = _items.asStateFlow()

	val catalogLabel: String get() = prefs.getString(KEY_LABEL, null) ?: config.catalogNames.firstOrNull().orEmpty()

	/** Settings changed (addon, catalogs, TMDB key): refetch now, ignoring the cache age. */
	suspend fun refreshNow() {
		prefs.edit { remove(KEY_FETCHED_AT) }
		refreshIfStale()
	}

	// Network, JSON parsing and file writes run on a background thread (callers are on Main).
	suspend fun refreshIfStale(now: Long = System.currentTimeMillis()) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { refreshIfStaleImpl(now) }

	private suspend fun refreshIfStaleImpl(now: Long) = mutex.withLock {
		val manifest = config.heroManifestUrl
		val fetchedAt = prefs.getLong(KEY_FETCHED_AT, 0L)
		// "#pool2": lists saved before the whole-catalog pool (10 titles) are refetched once.
		val installed = if (config.serviceSlides || config.watchOn) app.thelauncher.sources.StreamingServices.installed(appContext).map { it.second } else emptyList()
		val source = listOf(
			manifest, config.catalogNames.joinToString("|"), config.extraAddons.joinToString(" "),
			"services=${config.serviceSlides}:${installed.joinToString(",")}", "watchlist=${config.watchlistInHero}",
			config.raw("mdblist_lists").orEmpty(), config.raw("tmdb_lists").orEmpty(), config.raw("trakt_lists").orEmpty(), "pool3",
		).joinToString("#")
		val sameSource = prefs.getString(KEY_SOURCE, null) == source
		// Items saved by an older version (no source catalog recorded) are refetched once.
		val upToDate = _items.value.all { it.catalog != null }
		if (_items.value.isEmpty()) _items.value = pick(readCatalog())
		if (sameSource && upToDate && now - fetchedAt < CATALOG_TTL_MS && _items.value.isNotEmpty()) {
			if (now - pickedAt > REPICK_MS) {
				_items.value = pick(readCatalog())
				pickedAt = now
			}
			enrich() // artwork/text for the titles on screen (cached ones apply at once)
			return@withLock
		}
		runCatching {
			val items = fetchAll(manifest, installed)
			catalogFile.writeText(Http.json.encodeToString(ListSerializer(HeroItem.serializer()), items))
			prefs.edit {
				putLong(KEY_FETCHED_AT, now)
				putString(KEY_SOURCE, source)
			}
			_items.value = pick(items)
			pickedAt = now
		}.onFailure { Timber.w(it, "Catalog refresh failed; keeping the last good one") }
		enrich()
	}

	/** Simkl's lists changed (watchlist, watched): rebuild the pool. */
	fun simklChanged() {
		pendingRefresh?.cancel()
		pendingRefresh = scope.launch { kotlinx.coroutines.delay(400); runCatching { refreshNow() } }
	}

	/**
	 * The slides Home shows from the pool: titles already watched on Simkl left out (setting),
	 * then a random pick that leans toward what's played at this time of day (setting).
	 */
	private fun pick(pool: List<HeroItem>): List<HeroItem> {
		val seen = if (config.hideSeen) app.thelauncher.progress.SimklLists.seen(appContext) else emptySet()
		val fresh = pool.filter { it.id !in seen }.ifEmpty { pool }
		if (seen.isNotEmpty()) app.thelauncher.diag.Diagnostics.gauge("hero_seen_left_out", (pool.size - fresh.size).toLong())
		return if (config.timeOfDay) HeroTaste.pick(appContext, fresh, SHOWN) else fresh.shuffled().take(SHOWN)
	}

	/**
	 * Every source mixed: the main addon, more addons, "Popular on <service>" for streaming apps
	 * installed here, the Simkl watchlist and provider lists (MDBList, TMDB, Trakt). Titles are
	 * interleaved (one from each list in turn), deduplicated, and marked "Watch on <app>" when a
	 * service list on this TV has them.
	 */
	private suspend fun fetchAll(manifest: String, installed: List<String>): List<HeroItem> = coroutineScope {
		val started = android.os.SystemClock.elapsedRealtime()
		val main = async { runCatching { fetchCatalogs(manifest, config.catalogNames, primary = true) }.onFailure { app.thelauncher.diag.Diagnostics.count("hero_src_fail:main"); Timber.w(it, "Main addon failed") }.getOrDefault(emptyList()) }
		val extra = config.extraAddons.map { line ->
			async {
				val url = line.substringBefore('|').trim()
				val names = line.substringAfter('|', "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
				runCatching { fetchCatalogs(url, names, primary = false) }.onFailure { app.thelauncher.diag.Diagnostics.count("hero_src_fail:addon"); Timber.w(it, "Extra addon failed") }.getOrDefault(emptyList())
			}
		}
		// Streaming Catalogs (public): trending per installed service, also used for "Watch on".
		val serviceTargets = app.thelauncher.sources.StreamingServices.ALL
			.mapNotNull { s -> s.catalog?.let { code -> s.packages.firstOrNull { it in installed }?.let { pkg -> Triple(s, code, pkg) } } }
		val services = serviceTargets
			.map { (s, code, pkg) ->
				async {
					val label = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.hero_popular_on, s.name)
					listOf("movie", "series").flatMap { type ->
						runCatching {
							fetchCatalog(app.thelauncher.sources.StreamingServices.CATALOGS_ADDON, kotlinx.serialization.json.buildJsonObject {
								put("id", JsonPrimitive(code)); put("type", JsonPrimitive(type)); put("name", JsonPrimitive(label))
							})
						}.onFailure { app.thelauncher.diag.Diagnostics.count("hero_src_fail:service:${s.name}"); Timber.w(it, "Service list %s %s failed", s.name, type) }
							.getOrDefault(emptyList()).take(20)
					}.map { it.copy(watchOn = pkg) }
				}
			}
		val providers = async { app.thelauncher.sources.Providers.lists(appContext) }
		val serviceLists = services.map { it.await() }
		val watchOn = serviceLists.flatten().associate { it.id to it.watchOn }
		val lists = buildList {
			add(main.await())
			extra.forEach { add(it.await()) }
			if (config.serviceSlides) addAll(serviceLists)
			if (config.watchlistInHero) add(app.thelauncher.progress.SimklLists.watchlist(appContext).shuffled().take(30))
			addAll(providers.await())
		}.filter { it.isNotEmpty() }
		// Per source: how many titles it gave (average over the day's refreshes); a 0 = it failed.
		app.thelauncher.diag.Diagnostics.gauge("hero_src:main", main.await().size.toLong())
		extra.forEach { app.thelauncher.diag.Diagnostics.gauge("hero_src:addon", it.await().size.toLong()) }
		serviceLists.forEachIndexed { i, list -> app.thelauncher.diag.Diagnostics.gauge("hero_src:service:" + serviceTargets[i].first.name, list.size.toLong()) }
		if (config.watchlistInHero) app.thelauncher.diag.Diagnostics.gauge("hero_src:watchlist", app.thelauncher.progress.SimklLists.watchlist(appContext).size.toLong())
		check(lists.isNotEmpty()) { "No hero source returned titles" }
		val mixed = LinkedHashMap<String, HeroItem>()
		for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
			for (list in lists) list.getOrNull(i)?.let { mixed.putIfAbsent(it.id, it) }
		}
		mixed.values.map { if (it.watchOn == null && config.watchOn) it.copy(watchOn = watchOn[it.id]) else it }.take(POOL_MAX).also { pool ->
			app.thelauncher.diag.Diagnostics.gauge("hero_pool", pool.size.toLong())
			app.thelauncher.diag.Diagnostics.gauge("hero_pool_watch_on", pool.count { it.watchOn != null }.toLong())
			app.thelauncher.diag.Diagnostics.timing("hero_fetch_ms", android.os.SystemClock.elapsedRealtime() - started)
		}
	}

	private fun readCatalog(): List<HeroItem> = runCatching {
		if (!catalogFile.exists()) emptyList()
		else Http.json.decodeFromString(ListSerializer(HeroItem.serializer()), catalogFile.readText())
	}.getOrDefault(emptyList())

	// --- Stremio addon protocol: manifest.json → catalogs[], then /catalog/{type}/{id}.json

	/** Several catalogs mixed: their titles interleaved (1st of each, 2nd of each…), no duplicates. */
	private suspend fun fetchCatalogs(manifestUrl: String, wantedNames: List<String>, primary: Boolean): List<HeroItem> {
		val base = manifestUrl.substringBeforeLast("/manifest.json").trimEnd('/')
		val manifest = Http.json.parseToJsonElement(Http.get(manifestUrl)).jsonObject
		// Catalogs that need a search term (or another required extra) can't be listed: skip them.
		val catalogs = manifest["catalogs"]?.jsonArray.orEmpty().map { it.jsonObject }.filter { !it.needsExtra() }
		Timber.i("Addon catalogs: %s", catalogs.joinToString { "${it.str("name")} (${it.str("type")})" })
		val chosen = if (wantedNames.isEmpty()) {
			catalogs // none named: mix them all
		} else {
			wantedNames.mapNotNull { wanted ->
				catalogs.firstOrNull { it.str("name").equals(wanted, ignoreCase = true) }
					?: catalogs.firstOrNull { it.str("name")?.contains(wanted, ignoreCase = true) == true }
			}.distinct().ifEmpty { catalogs }
		}
		check(chosen.isNotEmpty()) { "Addon has no listable catalogs" }
		// Without a TMDB key, a missing addon background falls back to Cinemeta's by IMDb id below.
		val names = chosen.mapNotNull { it.str("name") }.distinct()
		if (primary) prefs.edit { putString(KEY_LABEL, if (names.size == 1) names[0] else wantedNames.singleOrNull().orEmpty()) }

		val lists = chosen.map { catalog -> runCatching { fetchCatalog(base, catalog) }.getOrDefault(emptyList()) }
		val mixed = LinkedHashMap<String, HeroItem>()
		for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
			for (list in lists) list.getOrNull(i)?.let { mixed.putIfAbsent(it.id, it) }
		}
		return mixed.values.take(POOL_MAX)
	}

	private suspend fun fetchCatalog(base: String, catalog: JsonObject): List<HeroItem> {
		val type = catalog.str("type") ?: "movie"
		val id = catalog.str("id") ?: error("Catalog without id")
		Timber.i("Hero catalog: %s (%s/%s)", catalog.str("name"), type, id)

		// The whole catalog (cheap: ids and a few fields), up to MAX_PAGES pages of ~100.
		val metas = mutableListOf<kotlinx.serialization.json.JsonElement>()
		for (page in 0 until MAX_PAGES) {
			val extra = if (page == 0) "" else "/skip=${metas.size}"
			val pageItems = runCatching {
				Http.json.parseToJsonElement(Http.get("$base/catalog/$type/${URLEncoder.encode(id, "UTF-8")}$extra.json")).jsonObject["metas"]?.jsonArray.orEmpty()
			}.getOrDefault(emptyList())
			metas += pageItems
			if (pageItems.size < 50 || page == 0 && !catalog.supportsSkip()) break // last page, or no paging
		}
		return metas
			.mapNotNull { it as? JsonObject }
			.mapNotNull { meta ->
				val metaId = meta.str("imdb_id") ?: meta.str("id") ?: return@mapNotNull null
				HeroItem(
					catalog = catalog.str("name"),
					id = metaId,
					type = meta.str("type") ?: type,
					title = meta.str("name") ?: return@mapNotNull null,
					year = meta.str("releaseInfo") ?: meta.str("year"),
					genres = (meta["genres"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty().take(2),
					runtime = app.thelauncher.designsystem.Durations.normalize(meta.str("runtime")),
					rating = meta.str("imdbRating"),
					description = meta.str("description"),
					backdropUrl = meta.str("background"),
					logoUrl = meta.str("logo"),
				)
			}
	}

	// --- TMDB (with the user's key): the catalog only supplies IDs; title, overview, year,
	// genres, runtime, rating, textless backdrop and title logo come from TMDB. One request per
	// title (details + images appended), cached 30 days. Without a key: the addon's own data.

	@Serializable
	private data class Art(
		val backdrop: String? = null,
		val logo: String? = null,
		val title: String? = null,
		val overview: String? = null,
		val year: String? = null,
		val genres: List<String> = emptyList(),
		val runtime: String? = null,
		/** IMDb rating (from Cinemeta, Stremio's public metadata service; TMDB has none). */
		val rating: String? = null,
		/** TMDB watch providers (flat-rate) in this TV's country. */
		val providers: List<Int> = emptyList(),
		val at: Long = 0,
		/** Cache format; older entries (with TMDB scores) are refetched. */
		val v: Int = 0,
	)

	/** Textless TMDB backdrop for any title (also used by Continue watching), cached 30 days. */
	suspend fun backdropFor(id: String, type: String): String? {
		val key = config.tmdbKey ?: return null
		return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { tmdbMutex.withLock {
			val cache = readTmdbCache().toMutableMap()
			val now = System.currentTimeMillis()
			cache[artKey(id)]?.takeIf { it.v >= ART_VERSION && now - it.at < TMDB_TTL_MS }?.let { return@withLock it.backdrop }
			val art = runCatching { fetchArt(key, HeroItem(id = id, type = type, title = "")) }
				.onFailure { Timber.w(it, "TMDB failed for %s", id) }.getOrNull() ?: return@withLock null
			cache[artKey(id)] = art.copy(at = now, v = ART_VERSION)
			writeTmdbCache(cache)
			art.backdrop
		} }
	}

	private suspend fun enrich() = tmdbMutex.withLock {
		val key = config.tmdbKey ?: return@withLock
		val cache = readTmdbCache().toMutableMap()
		val now = System.currentTimeMillis()
		var changed = false
		for (item in _items.value) {
			val cached = cache[artKey(item.id)]
			if (cached != null && cached.v >= ART_VERSION && now - cached.at < TMDB_TTL_MS) continue
			val art = runCatching { fetchArt(key, item) }.onFailure { Timber.w(it, "TMDB failed for %s", item.id) }.getOrNull() ?: continue
			cache[artKey(item.id)] = art.copy(at = now, v = ART_VERSION)
			changed = true
		}
		if (changed) writeTmdbCache(cache)
		_items.value = _items.value.map { item ->
			val art = cache[artKey(item.id)] ?: return@map item
			item.copy(
				title = art.title ?: item.title,
				description = art.overview ?: item.description,
				year = art.year ?: item.year,
				genres = art.genres.ifEmpty { item.genres },
				runtime = app.thelauncher.designsystem.Durations.normalize(art.runtime ?: item.runtime),
				rating = art.rating ?: item.rating,
				ratingSource = "imdb",
				backdropUrl = art.backdrop ?: item.backdropUrl,
				logoUrl = art.logo ?: item.logoUrl,
				watchOn = item.watchOn ?: if (config.watchOn) watchOnFor(art.providers) else null,
			)
		}
	}

	/** Expired entries dropped and at most MAX_TMDB_ENTRIES (newest) kept, so the file can't grow forever. */
	private fun writeTmdbCache(cache: Map<String, Art>) {
		val now = System.currentTimeMillis()
		val kept = cache.filterValues { now - it.at < TMDB_TTL_MS }.entries
			.sortedByDescending { it.value.at }.take(MAX_TMDB_ENTRIES).associate { it.key to it.value }
		tmdbFile.writeText(Http.json.encodeToString(MapSerializer(String.serializer(), Art.serializer()), kept))
	}

	private fun readTmdbCache(): Map<String, Art> = runCatching {
		if (!tmdbFile.exists()) emptyMap()
		else Http.json.decodeFromString(MapSerializer(String.serializer(), Art.serializer()), tmdbFile.readText())
	}.getOrDefault(emptyMap())

	private suspend fun fetchArt(key: String, item: HeroItem): Art {
		val (tmdbType, tmdbId) = if (item.id.startsWith("tmdb:")) {
			(if (item.type == "movie") "movie" else "tv") to item.id.removePrefix("tmdb:").substringBefore(":")
		} else {
			val imdb = item.id.substringBefore(":")
			val found = Http.json.parseToJsonElement(Http.get("$TMDB/find/$imdb?api_key=$key&external_source=imdb_id")).jsonObject
			val movie = found["movie_results"]?.jsonArray?.firstOrNull()?.jsonObject
			val tv = found["tv_results"]?.jsonArray?.firstOrNull()?.jsonObject
			when {
				movie != null && item.type == "movie" -> "movie" to (movie.str("id") ?: error("no id"))
				tv != null -> "tv" to (tv.str("id") ?: error("no id"))
				movie != null -> "movie" to (movie.str("id") ?: error("no id"))
				else -> error("Not on TMDB: ${item.id}")
			}
		}
		// Serbian TV: Serbian metadata (TMDB has it in Cyrillic; shown in Latin, see L10n), English where
		// a Serbian description is missing. Logos stay English (title artwork).
		val serbian = app.thelauncher.designsystem.L10n.serbian
		val details = Http.json.parseToJsonElement(
			Http.get("$TMDB/$tmdbType/$tmdbId?api_key=$key&language=${if (serbian) "sr-RS" else "en-US"}&append_to_response=images,external_ids,watch/providers&include_image_language=en,null"),
		).jsonObject
		val english = if (serbian && details.str("overview") == null) runCatching {
			Http.json.parseToJsonElement(Http.get("$TMDB/$tmdbType/$tmdbId?api_key=$key&language=en-US")).jsonObject
		}.getOrNull() else null
		val images = details["images"] as? JsonObject ?: JsonObject(emptyMap())
		fun best(list: String, minWidth: Int = 0, language: (String?) -> Boolean) = images[list]?.jsonArray.orEmpty()
			.map { it.jsonObject }
			.filter { language(it.str("iso_639_1")) && (it.str("width")?.toIntOrNull() ?: 0) >= minWidth }
			.maxByOrNull { it.str("vote_average")?.toDoubleOrNull() ?: 0.0 }
			?.str("file_path")
		// Textless and full-HD or bigger first (some top-voted backdrops are only 1280 px, soft on 4K).
		val backdrop = best("backdrops", 1920) { it == null } ?: best("backdrops") { it == null }
			?: best("backdrops", 1920) { true } ?: best("backdrops") { true }
		// PNG only: some titles' top logos are SVG, which the TV can't draw (American Horror Story
		// showed plain text). English first, then logos without a language; else the addon's logo.
		fun bestPng(language: (String?) -> Boolean) = images["logos"]?.jsonArray.orEmpty()
			.map { it.jsonObject }
			.filter { language(it.str("iso_639_1")) && it.str("file_path").orEmpty().endsWith(".png") }
			.maxByOrNull { it.str("vote_average")?.toDoubleOrNull() ?: 0.0 }
			?.str("file_path")
		val logo = bestPng { it == "en" } ?: bestPng { it == null }
		val minutes = details.str("runtime")?.toIntOrNull()
			?: (details["episode_run_time"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }
		// IMDb rating by IMDb id from Cinemeta (public, no key). TMDB's own score isn't used.
		val imdbId = item.id.takeIf { it.startsWith("tt") }?.substringBefore(":")
			?: (details["external_ids"] as? JsonObject)?.str("imdb_id")
		val imdbRating = imdbId?.let { id ->
			runCatching {
				val type = if (tmdbType == "movie") "movie" else "series"
				(Http.json.parseToJsonElement(Http.get("https://v3-cinemeta.strem.io/meta/$type/$id.json")).jsonObject["meta"] as? JsonObject)
					?.str("imdbRating")
			}.getOrNull()
		}
		// Where it streams in this country (TMDB × JustWatch): flat-rate provider ids.
		val providers = ((((details["watch/providers"] as? JsonObject)?.get("results") as? JsonObject)
			?.get(app.thelauncher.sources.StreamingServices.region()) as? JsonObject)?.get("flatrate") as? JsonArray).orEmpty()
			.mapNotNull { ((it as? JsonObject)?.get("provider_id") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }
		return Art(
			providers = providers,
			backdrop = backdrop?.let { "$IMG/w780$it" },
			logo = logo?.let { "$IMG/w500$it" },
			title = (details.str("title") ?: details.str("name"))?.let(::latin),
			overview = (details.str("overview") ?: english?.str("overview")?.let { translator.toSerbian(it) ?: it })?.let(::latin),
			year = (details.str("release_date") ?: details.str("first_air_date"))?.take(4),
			genres = (details["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name")?.let(::latin) }.take(2),
			runtime = minutes?.let { app.thelauncher.designsystem.Durations.minutes(it) },
			rating = imdbRating,
		)
	}

	/** First installed streaming app among a title's TMDB watch providers. */
	private fun watchOnFor(providers: List<Int>): String? {
		if (providers.isEmpty()) return null
		return app.thelauncher.sources.StreamingServices.installed(appContext)
			.firstOrNull { (service, _) -> providers.any { it in service.tmdbProviders } }?.second
	}

	private fun latin(text: String) = app.thelauncher.designsystem.L10n.toLatin(text)

	private val translator by lazy { app.thelauncher.net.Translator(appContext) }

	/** Cache entries per UI language, so switching the TV's language refetches the text. */
	private fun artKey(id: String) = if (app.thelauncher.designsystem.L10n.serbian) "$id|sr" else id

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

	/** Every saved catalog title (the screensaver's movie-art mode uses the whole pool). */
	suspend fun pool(): List<HeroItem> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { readCatalog() }

	/** Stremio paging: "extraSupported": ["skip"] (old) or "extra": [{"name": "skip"}] (new). */
	private fun JsonObject.supportsSkip(): Boolean =
		(this["extraSupported"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == "skip" } ||
			(this["extra"] as? JsonArray).orEmpty().any { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull == "skip" }

	/** Stremio: "extraRequired": ["search"] (old) or "extra": [{"name": "search", "isRequired": true}] (new). */
	private fun JsonObject.needsExtra(): Boolean {
		if ((this["extraRequired"] as? JsonArray)?.isNotEmpty() == true) return true
		return (this["extra"] as? JsonArray).orEmpty().any { e ->
			((e as? JsonObject)?.get("isRequired") as? JsonPrimitive)?.contentOrNull == "true"
		}
	}

	companion object {
		private const val TMDB = "https://api.themoviedb.org/3"
		private const val ART_VERSION = 5 // 3: Serbian metadata + translated descriptions; 4: watch providers; 5: PNG-only logos

		private const val IMG = "https://image.tmdb.org/t/p"
		private const val CATALOG_TTL_MS = 6 * 60 * 60 * 1000L
		private const val TMDB_TTL_MS = 30L * 24 * 60 * 60 * 1000
		private const val SHOWN = 10
		private const val MAX_PAGES = 3
		private const val MAX_TMDB_ENTRIES = 1000
		private const val POOL_MAX = 500
		private const val REPICK_MS = 60 * 60 * 1000L
		private const val KEY_FETCHED_AT = "fetched_at"
		private const val KEY_SOURCE = "source"
		private const val KEY_LABEL = "label"
	}
}
