package app.thelauncher.config

import app.thelauncher.profile.ProfileList
import app.thelauncher.profile.Profile
import kotlinx.coroutines.launch
import app.thelauncher.profile.Profiles
import android.content.SharedPreferences
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import timber.log.Timber

/**
 * Personal settings that must never be in the repo or the public APK: the Stremio addon URL
 * (an AIOStreams link can embed debrid config), the TMDB key, the Simkl client id.
 * Stored only on the TV, set over adb (see [ConfigReceiver]).
 */
class LauncherConfig(context: Context, profile: String = Profiles.now(context)) {
	/** This TV's own settings. */
	private val prefs = context.getSharedPreferences("config", Context.MODE_PRIVATE)
	/** Those of the person whose turn it is; for the first one it's the same file. */
	private val own = Profiles.prefs(context, "config", profile)

	private fun store(key: String) = if (SettingsTable[key]?.owner == Owner.PERSON) own else prefs

	/** As it was stored, also when that is nothing at all (""). null: never set. */
	internal fun text(key: String): String? = store(key).getString(key, null)

	/** Stores them together; null takes one out. */
	internal fun put(values: Map<String, String?>) = values.entries.groupBy { store(it.key) }.forEach { (store, some) ->
		store.edit { some.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) } }
	}

	/** Tells about every change. Keep [listener] in a field: preferences hold on to it only weakly. */
	fun listen(listener: SharedPreferences.OnSharedPreferenceChangeListener) = setOf(prefs, own).forEach { it.registerOnSharedPreferenceChangeListener(listener) }

	val catalogManifestUrl: String? get() = text(KEY_CATALOG_URL)?.takeIf { it.isNotBlank() }

	/** The hero's addon: the user's, else Cinemeta (Stremio's official free catalog: popular movies and series, no key). */
	val heroManifestUrl: String get() = catalogManifestUrl ?: DEFAULT_MANIFEST
	/**
	 * Catalog names to mix in the hero, "|"-separated over adb, e.g. "Top picks for you|Trending".
	 * Empty (or "*") = every catalog in the addon.
	 */
	val catalogNames: List<String>
		get() = (text(KEY_CATALOG_NAME) ?: "")
			.split("|").map { it.trim() }.filter { it.isNotEmpty() && it != "*" }
	/** The user's own TMDB key (user-level, optional). Without it the addon's artwork is used. */
	val tmdbKey: String? get() = text(KEY_TMDB)?.takeIf { it.isNotBlank() }
	val hasOwnTmdbKey: Boolean get() = tmdbKey != null
	/** Screensaver photo sources (bing, reddit, wikimedia, unsplash), comma-separated. */
	val screensaverSources: List<String>
		get() = (text(KEY_SS_SOURCES) ?: "bing,wikimedia,unsplash")
			.split(',').map { it.trim() }.filter { it.isNotEmpty() }
	/** "photos" (default), "both" (photos + catalog art) or "movies". */
	val screensaverMix: String get() = text(KEY_SS_MIX)?.takeIf { it in listOf("photos", "both", "movies") } ?: "photos"
	/** Seconds per screensaver image (default 60). */
	val screensaverSeconds: Int get() = text(KEY_SS_SECONDS)?.toIntOrNull()?.coerceIn(10, 600) ?: 60
	/** "brief" (default: place and credit for a few seconds, then setl) or "always". */
	val screensaverCaption: String get() = if (text(KEY_SS_CAPTION) == "always") "always" else "brief"
	/** Microsoft Translator (optional, phone page): key and Azure region, e.g. "westeurope". */
	val translatorKey: String? get() = text("translator_key")?.takeIf { it.isNotBlank() }
	val translatorRegion: String? get() = text("translator_region")?.takeIf { it.isNotBlank() }
	val unsplashKey: String? get() = text(KEY_UNSPLASH)?.takeIf { it.isNotBlank() }

	/** From the phone setup page. null unsplash = keep the current key. */
	fun saveScreensaver(sources: List<String>, mix: String, unsplash: String?, seconds: String?, caption: String? = null) = put(buildMap {
		caption?.let { put(KEY_SS_CAPTION, it) }
		seconds?.toIntOrNull()?.let { put(KEY_SS_SECONDS, it.toString()) }
		put(KEY_SS_SOURCES, sources.joinToString(","))
		put(KEY_SS_MIX, mix)
		if (!unsplash.isNullOrBlank()) put(KEY_UNSPLASH, unsplash.trim())
	})

	/** TV input id with a Move set-top box on it (e.g. HDMI 1 on the family TV); shown as "MOVE". */
	val moveInput: String? get() = text("move_input")?.takeIf { it.isNotBlank() }

	/** Continue watching blurs episode pictures (stills can give the episode away). */
	val spoilerFree: Boolean get() = text(KEY_SPOILER_FREE) == "on"

	/** The bars beside a film stay unpainted. Some TVs show a bright line there, so only when asked for. */
	val trueBlack: Boolean get() = raw("true_black") == "on"

	/** Hides what the person hides on Simkl (see Spoilers). */
	val simklSpoilers: Boolean get() = on("simkl_spoilers")

	/** "Season finale" on a card of Continue watching. */
	val finaleLabel: Boolean get() = on("finale_label")

	/** Something from My list has just come out: a card in Continue watching. */
	val premieres: Boolean get() = on("premieres")

	/** What is trending on Simkl, beside what's popular in search. */
	val simklTrending: Boolean get() = on("simkl_trending")

	/** "Watch again" counts a second time on Simkl (only for PRO and VIP there). */
	val rewatches: Boolean get() = raw("rewatches") == "on"

	// ---- Home extras (each one off = costs nothing) ----

	/** More Stremio addons for the hero, one "manifest URL[|catalog names]" per line. */
	val extraAddons: List<String> get() = text("extra_addons").orEmpty()
		.lines().map { it.trim() }.filter { it.startsWith("https://") }.take(5)

	/** The user's stream addons, one manifest URL per line. None are built in or suggested. */
	val streamAddons: List<String> get() = text("stream_addons").orEmpty()
		.lines().map { it.trim() }.filter { it.startsWith("https://") }.distinct().take(5)

	/** The user's subtitle addons, asked after what's in the file and OpenSubtitles. */
	val subtitleAddons: List<String> get() = text("subtitle_addons").orEmpty()
		.lines().map { it.trim() }.filter { it.startsWith("https://") }.distinct().take(5)

	/** Search on Home and on the remote's search button. */
	val search: Boolean get() = on("search")

	/** The user's own lists above the posters in search. */
	val library: Boolean get() = on("library")
	val episodePictures: Boolean get() = on("episode_pictures")

	/** The user's own badge pictures (see BadgePack): a link, or the pack itself. null: ours. */
	val badges: String? get() = text("badges_url")?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("{") }

	/** The "Speak" key in search, on TVs that can listen. */
	val voiceSearch: Boolean get() = on("voice_search")

	/** At the end of an episode the next one starts by itself (after a countdown). */
	val nextEpisode: Boolean get() = on("next_episode")

	/** Intros and recaps: "ask" (a button), "auto" or "off". */
	val skipSegments: String get() = raw("skip_segments")?.takeIf { it in SKIP_MODES } ?: "ask"

	/** "auto" (only when the audio is in another language), "always" or "off". */
	val subtitleMode: String get() = raw("subtitles")?.takeIf { it in SUBTITLE_MODES } ?: "auto"

	/** Every voice looks the way it sounds; off: every line is an ordinary one. */
	val livingSubtitles: Boolean get() = on("living_subtitles")

	/** Age rating and "violence, nudity…" in the corner when a film starts. */
	val contentWarning: Boolean get() = on("content_warning")

	/** 1 = the TV's own caption size. */
	val subtitleScale: Float get() = when (raw("subtitle_size")) { "small" -> 0.8f; "large" -> 1.25f; "huge" -> 1.5f; else -> 1f }

	/** "Popular on Netflix / HBO Max / …" slides for streaming apps installed on this TV. */
	val serviceSlides: Boolean get() = on("service_slides")

	/**
	 * What the hero's one play button opens: "service" (default: an installed streaming app that
	 * has the title, else Nuvio), "nuvio" (Nuvio, else the streaming app) or "nuvio_only".
	 * The old "Watch on" switch set to off carries over as "nuvio_only".
	 */
	val playButton: String get() = text("play_button")?.takeIf { it in PLAY_BUTTON }
		?: if (text("watch_on") == "off") "nuvio_only" else "service"

	/** Look up which installed streaming app has each hero title (needed unless "nuvio_only"). */
	val watchOn: Boolean get() = playButton != "nuvio_only"

	/** Simkl: titles from your watchlist mixed into the hero. */
	val watchlistInHero: Boolean get() = on("watchlist_hero")

	/** Simkl: titles you've already watched left out of the hero. */
	val hideSeen: Boolean get() = on("hide_seen")

	/** Hero order leans on what you play at this time of day (learned on the TV only). */
	val timeOfDay: Boolean get() = on("time_of_day")

	/** "PlayStation is on: switch?" card on Home when the console wakes. */
	val playStationNudge: Boolean get() = on("ps_nudge")

	/** "on": when the TV wakes it asks who is there. Only with two people or more. */
	val askOnWake: Boolean get() = raw("ask_on_wake") == "on"

	/** Remote's Settings button: "panel" (our quick settings, default) or "settings" (TV Settings). */
	val settingsButtonPanel: Boolean get() = text("settings_button") != "settings"

	/** After sunset the picture on Home slowly dims and warms. */
	val eveningLight: Boolean get() = on("evening_light")

	/** 4K, HDR, Dolby Vision and Atmos after a title's rating on Home. */
	val homeBadges: Boolean get() = on("home_badges")

	/** From this hour until 05:00 no episode starts by itself. null: off. */
	val quietFrom: Int? get() = (raw("quiet_evenings")?.takeIf { it in QUIET } ?: QUIET.first()).toIntOrNull()

	private fun on(key: String) = text(key) != "off"

	/**
	 * TizenTube shown as YouTube everywhere (name, logo, banner) and the remote's YouTube button
	 * opens it. On by default; "off" shows TizenTube as itself.
	 */
	val tizenTubeAsYouTube: Boolean get() = text(KEY_YT_CAMOUFLAGE) != "off"

	/** Only the title and the apps until Down is pressed (default), or Continue watching always in sight ("classic"). */
	val fullScreenHero: Boolean get() = text("hero_layout") != "classic"

	/**
	 * The launcher's Simkl app id (app-level, like Nuvio's): built in from the SIMKL_CLIENT_ID
	 * CI secret, so every user only signs in with their own Simkl account. adb can override.
	 */
	val simklClientId: String?
		get() = text(KEY_SIMKL)?.takeIf { it.isNotBlank() }
			?: nl.ndat.tvlauncher.BuildConfig.SIMKL_CLIENT_ID.takeIf { it.isNotBlank() }

	/** From the phone setup page. Empty names = all catalogs; null tmdb = keep the current key. */
	fun save(catalogUrl: String, catalogNames: String, tmdb: String?) = put(buildMap {
		put(KEY_CATALOG_URL, catalogUrl.ifEmpty { null })
		put(KEY_CATALOG_NAME, catalogNames)
		if (!tmdb.isNullOrBlank()) put(KEY_TMDB, tmdb.trim())
	})

	/** For Launcher settings rows on the TV (same keys as the adb extras / phone page). */
	fun set(key: String, value: String) = store(key).edit { putString(key, value) }

	/** Any stored value by key (providers and other keys without their own accessor). */
	fun raw(key: String): String? = text(key)?.takeIf { it.isNotBlank() }

	/** What adb sent: the names that were taken, and those whose value that setting can't have. */
	fun apply(intent: Intent): Pair<List<String>, List<String>> {
		val changed = mutableListOf<String>()
		val refused = mutableListOf<String>()
		val values = mutableMapOf<String, String?>()
		// A new addon starts with "all catalogs" unless names are given in the same command.
		if (intent.hasExtra("catalog_url") && !intent.hasExtra("catalog_names")) values[KEY_CATALOG_NAME] = null
		SettingsTable.ALL.filter { it.forUser }.forEach { setting ->
			val given = intent.getStringExtra(setting.adb) ?: return@forEach
			val value = setting.clean(given)
			if (value == null) refused += setting.adb else { values[setting.key] = value; changed += setting.adb }
		}
		put(values)
		return changed to refused
	}

	companion object {
		const val ACTION = "app.thelauncher.tv.CONFIG"
		const val DEFAULT_MANIFEST = "https://v3-cinemeta.strem.io/manifest.json"
		private const val KEY_CATALOG_URL = "catalog_url"
		private const val KEY_CATALOG_NAME = "catalog_name"
		private const val KEY_TMDB = "tmdb_key"
		val SKIP_MODES = listOf("ask", "auto", "off")
		private const val KEY_SIMKL = "simkl_client_id"
		private const val KEY_SS_SOURCES = "screensaver_sources"
		private const val KEY_SS_MIX = "screensaver_mix"
		private const val KEY_UNSPLASH = "unsplash_key"
		private const val KEY_SS_SECONDS = "screensaver_seconds"
		private const val KEY_SS_CAPTION = "screensaver_caption"
		const val KEY_YT_CAMOUFLAGE = "youtube_camouflage"
		const val KEY_SPOILER_FREE = "spoiler_free"
		val PLAY_BUTTON = listOf("service", "nuvio", "nuvio_only")
		val QUIET = listOf("22", "23", "24", "off")
		const val KEY_FIRST_EVENING = "first_evening"
		const val KEY_APPS_HELD = "apps_held"
		val SUBTITLE_MODES = listOf("auto", "always", "off")
		val SUBTITLE_SIZES = listOf("small", "normal", "large", "huge")
		/** Keys whose change means the hero must be fetched / enriched again. */
		val HERO_KEYS: Set<String> by lazy { SettingsTable.ALL.filter { it.hero }.mapTo(HashSet()) { it.key } }
	}
}

/**
 * Receives settings from adb. Protected by the DUMP permission, so only adb shell (not other
 * apps) can send it. Example:
 *
 * adb shell am broadcast -a app.thelauncher.tv.CONFIG -n app.thelauncher.tv/app.thelauncher.config.ConfigReceiver \
 *     --es catalog_url "https://…/manifest.json" --es catalog_names "Top picks for you|Trending" --es tmdb_key "…"
 *
 * Values are never logged; Home picks them up the next time it resumes.
 */
class ConfigReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action != LauncherConfig.ACTION) return
		// adb: --es diagnostics export → /sdcard/Android/data/app.thelauncher.tv/files/diagnostics.json
		if (intent.getStringExtra("diagnostics") == "export") {
			app.thelauncher.diag.Diagnostics.init(context.applicationContext)
			val out = java.io.File(context.getExternalFilesDir(null), "diagnostics.json")
			runCatching { out.writeText(app.thelauncher.diag.Diagnostics.export(context, nl.ndat.tvlauncher.BuildConfig.VERSION_NAME)) }
			resultData = "exported: ${out.absolutePath}"
			return
		}
		// adb: --es pin reset → forgotten PIN for Launcher settings
		if (intent.getStringExtra("pin") == "reset") {
			app.thelauncher.lock.PinLock.clear(context)
			resultData = "pin cleared"
			return
		}
		if (intent.hasExtra("test_apps")) {
			app.thelauncher.apps.TestApps.set(intent.getIntExtra("test_apps", 0))
			resultData = "test apps: ${app.thelauncher.apps.TestApps.list.size}"
			return
		}
		// adb: --es white_logo "/a.svg|/b.png" (TMDB paths) → files/white/<n>.in, .out and times.txt, to compare with the drawing
		intent.getStringExtra("white_logo")?.let { paths ->
			val ctx = context.applicationContext
			resultData = "drawing"
			later { app.thelauncher.images.WhiteLogos.tryOut(ctx, paths.split('|')) }
			return
		}
		intent.getStringExtra("profile")?.let { return profile(context.applicationContext, it) }
		val (changed, refused) = LauncherConfig(context).apply(intent)
		Timber.i("Config updated: %s", changed.joinToString())
		resultData = "updated: ${changed.joinToString()}" + if (refused.isEmpty()) "" else ", not a value it can have: ${refused.joinToString()}"
	}

	/**
	 * Profiles over adb, by their place in the list, for trying them before there is a screen:
	 * --es profile list | new:<name> | call:<place>:<name> | use:<place> | use:guest | remove:<place>. The answer has no names in it.
	 */
	private fun profile(context: Context, command: String) {
		val list = Profiles.list(context)
		val what = command.substringBefore(':')
		val rest = command.substringAfter(':', "")
		val chosen = if (rest == ProfileList.GUEST) Profile(rest) else rest.toIntOrNull()?.let { list.all.getOrNull(it) }
		when {
			what == "list" -> resultData = "profiles: ${list.all.size}, now: ${if (list.isGuest) "guest" else list.all.indexOfFirst { it.id == list.now }.toString()}, being removed: ${list.gone.size}"
			what == "new" -> resultData = if (Profiles.add(context, rest) != null) "added at ${list.all.size}" else "not added: no name, one that is taken, or too many"
			what == "call" -> resultData = if (rest.substringBefore(':').toIntOrNull()?.let(list.all::getOrNull)?.let { Profiles.rename(context, it.id, rest.substringAfter(':', "")) } == true) "named" else "not named: no such place, no name, or one that is taken"
			what == "use" && chosen != null && chosen.id != list.now -> { resultData = "changing"; later { Profiles.use(context, chosen.id) } }
			what == "remove" && chosen != null && list.remove(chosen.id) != null -> { resultData = "removing"; later { Profiles.remove(context, chosen.id) } }
			else -> resultData = "can't do that"
		}
	}

	/** The process stays until it's done. */
	private fun later(work: suspend () -> Unit) {
		val pending = goAsync()
		kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
			// The answer first: a change of the profile ends this process.
			pending.finish()
			work()
		}
	}
}
