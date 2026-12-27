package app.thelauncher.config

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
class LauncherConfig(context: Context) {
	private val prefs = context.getSharedPreferences("config", Context.MODE_PRIVATE)

	val catalogManifestUrl: String? get() = prefs.getString(KEY_CATALOG_URL, null)?.takeIf { it.isNotBlank() }

	/** The hero's addon: the user's, else Cinemeta (Stremio's official free catalog: popular movies and series, no key). */
	val heroManifestUrl: String get() = catalogManifestUrl ?: DEFAULT_MANIFEST
	/**
	 * Catalog names to mix in the hero, "|"-separated over adb, e.g. "Top picks for you|Trending".
	 * Empty (or "*") = every catalog in the addon.
	 */
	val catalogNames: List<String>
		get() = (prefs.getString(KEY_CATALOG_NAME, null) ?: "")
			.split("|").map { it.trim() }.filter { it.isNotEmpty() && it != "*" }
	/** The user's own TMDB key (user-level, optional). Without it the addon's artwork is used. */
	val tmdbKey: String? get() = prefs.getString(KEY_TMDB, null)?.takeIf { it.isNotBlank() }
	val hasOwnTmdbKey: Boolean get() = tmdbKey != null
	/** Screensaver photo sources (bing, reddit, wikimedia, unsplash), comma-separated. */
	val screensaverSources: List<String>
		get() = (prefs.getString(KEY_SS_SOURCES, null) ?: "bing,wikimedia,unsplash")
			.split(',').map { it.trim() }.filter { it.isNotEmpty() }
	/** "photos" (default), "both" (photos + catalog art) or "movies". */
	val screensaverMix: String get() = prefs.getString(KEY_SS_MIX, null)?.takeIf { it in listOf("photos", "both", "movies") } ?: "photos"
	/** Seconds per screensaver image (default 60). */
	val screensaverSeconds: Int get() = prefs.getString(KEY_SS_SECONDS, null)?.toIntOrNull()?.coerceIn(10, 600) ?: 60
	/** "always" (default) or "brief" (place + credit for a few seconds, then hidden). */
	val screensaverCaption: String get() = if (prefs.getString(KEY_SS_CAPTION, null) == "brief") "brief" else "always"
	/** Microsoft Translator (optional, phone page): key and Azure region, e.g. "westeurope". */
	val translatorKey: String? get() = prefs.getString("translator_key", null)?.takeIf { it.isNotBlank() }
	val translatorRegion: String? get() = prefs.getString("translator_region", null)?.takeIf { it.isNotBlank() }
	val unsplashKey: String? get() = prefs.getString(KEY_UNSPLASH, null)?.takeIf { it.isNotBlank() }

	/** From the phone setup page. null unsplash = keep the current key. */
	fun saveScreensaver(sources: List<String>, mix: String, unsplash: String?, seconds: String?, caption: String? = null) = prefs.edit {
		caption?.let { putString(KEY_SS_CAPTION, it) }
		seconds?.toIntOrNull()?.let { putString(KEY_SS_SECONDS, it.toString()) }
		putString(KEY_SS_SOURCES, sources.joinToString(","))
		putString(KEY_SS_MIX, mix)
		if (!unsplash.isNullOrBlank()) putString(KEY_UNSPLASH, unsplash.trim())
	}

	/** TV input id with a Move set-top box on it (e.g. HDMI 1 on the family TV); shown as "MOVE". */
	val moveInput: String? get() = prefs.getString("move_input", null)?.takeIf { it.isNotBlank() }

	/** Continue watching blurs episode pictures (stills can give the episode away). */
	val spoilerFree: Boolean get() = prefs.getString(KEY_SPOILER_FREE, null) == "on"

	// ---- Home extras (each one off = costs nothing) ----

	/** More Stremio addons for the hero, one "manifest URL[|catalog names]" per line. */
	val extraAddons: List<String> get() = prefs.getString("extra_addons", null).orEmpty()
		.lines().map { it.trim() }.filter { it.startsWith("https://") }.take(5)

	/** The user's stream addons, one manifest URL per line. None are built in or suggested. */
	val streamAddons: List<String> get() = prefs.getString("stream_addons", null).orEmpty()
		.lines().map { it.trim() }.filter { it.startsWith("https://") }.distinct().take(5)

	/** The user's subtitle addons, asked after what's in the file and OpenSubtitles. */
	val subtitleAddons: List<String> get() = prefs.getString("subtitle_addons", null).orEmpty()
		.lines().map { it.trim() }.filter { it.startsWith("https://") }.distinct().take(5)

	/** Search on Home and on the remote's search button. */
	val search: Boolean get() = on("search")

	/** The user's own lists above the posters in search. */
	val library: Boolean get() = on("library")
	val episodePictures: Boolean get() = on("episode_pictures")

	/** The user's own badge pictures (see BadgePack): a link, or the pack itself. null: ours. */
	val badges: String? get() = prefs.getString("badges_url", null)?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("{") }

	/** The "Speak" key in search, on TVs that can listen. */
	val voiceSearch: Boolean get() = on("voice_search")

	/** At the end of an episode the next one starts by itself (after a countdown). */
	val nextEpisode: Boolean get() = on("next_episode")

	/** Intros and recaps: "ask" (a button), "auto" or "off". */
	val skipSegments: String get() = raw("skip_segments")?.takeIf { it in SKIP_MODES } ?: "ask"

	/** "auto" (only when the audio is in another language), "always" or "off". */
	val subtitleMode: String get() = raw("subtitles")?.takeIf { it in SUBTITLE_MODES } ?: "auto"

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
	val playButton: String get() = prefs.getString("play_button", null)?.takeIf { it in PLAY_BUTTON }
		?: if (prefs.getString("watch_on", null) == "off") "nuvio_only" else "service"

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

	/** Remote's Settings button: "panel" (our quick settings, default) or "settings" (TV Settings). */
	val settingsButtonPanel: Boolean get() = prefs.getString("settings_button", null) != "settings"

	/** After sunset the picture on Home slowly dims and warms. */
	val eveningLight: Boolean get() = on("evening_light")

	/** A film stopped halfway in the last days waits on Home. Off: Continue watching already shows it (Oleg, 27 Dec 2026). */
	val leftOff: Boolean get() = prefs.getString("left_off", null) == "on"

	/** From this hour until 05:00 no episode starts by itself. null: off. */
	val quietFrom: Int? get() = (raw("quiet_evenings")?.takeIf { it in QUIET } ?: QUIET.first()).toIntOrNull()

	private fun on(key: String) = prefs.getString(key, null) != "off"

	/**
	 * TizenTube shown as YouTube everywhere (name, logo, banner) and the remote's YouTube button
	 * opens it. On by default; "off" shows TizenTube as itself.
	 */
	val tizenTubeAsYouTube: Boolean get() = prefs.getString(KEY_YT_CAMOUFLAGE, null) != "off"

	/** Dock in the top bar ("top", default) or below the hero ("below"). */
	val dockBelowHero: Boolean get() = prefs.getString("dock_position", null) == "below"

	/** Full-screen hero with Continue watching peeking in (default) vs. the classic split layout. */
	val fullScreenHero: Boolean get() = prefs.getString("hero_layout", null) != "classic"

	/**
	 * The launcher's Simkl app id (app-level, like Nuvio's): built in from the SIMKL_CLIENT_ID
	 * CI secret, so every user only signs in with their own Simkl account. adb can override.
	 */
	val simklClientId: String?
		get() = prefs.getString(KEY_SIMKL, null)?.takeIf { it.isNotBlank() }
			?: nl.ndat.tvlauncher.BuildConfig.SIMKL_CLIENT_ID.takeIf { it.isNotBlank() }

	/** From the phone setup page. Empty names = all catalogs; null tmdb = keep the current key. */
	fun save(catalogUrl: String, catalogNames: String, tmdb: String?) = prefs.edit {
		if (catalogUrl.isEmpty()) remove(KEY_CATALOG_URL) else putString(KEY_CATALOG_URL, catalogUrl)
		putString(KEY_CATALOG_NAME, catalogNames)
		if (!tmdb.isNullOrBlank()) putString(KEY_TMDB, tmdb.trim())
	}

	/** For Launcher settings rows on the TV (same keys as the adb extras / phone page). */
	fun set(key: String, value: String) = prefs.edit { putString(key, value) }

	/** Any stored value by key (providers and other keys without their own accessor). */
	fun raw(key: String): String? = prefs.getString(key, null)?.takeIf { it.isNotBlank() }

	fun apply(intent: Intent): List<String> {
		val changed = mutableListOf<String>()
		prefs.edit {
			// A new addon starts with "all catalogs" unless names are given in the same command.
			if (intent.hasExtra("catalog_url") && !intent.hasExtra("catalog_names")) remove(KEY_CATALOG_NAME)
			for ((extra, key) in EXTRAS) {
				intent.getStringExtra(extra)?.let { value ->
					putString(key, value.trim())
					changed += extra
				}
			}
		}
		return changed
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
		val SUBTITLE_MODES = listOf("auto", "always", "off")
		val SUBTITLE_SIZES = listOf("small", "normal", "large", "huge")
		/** Keys whose change means the hero must be fetched / enriched again. */
		val HERO_KEYS = setOf(
			KEY_CATALOG_URL, KEY_CATALOG_NAME, KEY_TMDB, "translator_key", "translator_region",
			"extra_addons", "service_slides", "watch_on", "play_button", "watchlist_hero", "hide_seen", "time_of_day",
			"mdblist_key", "mdblist_lists", "trakt_lists", "tmdb_lists",
		)
		/** Stored config keys (for SetupBackup; it leaves out keys and per-TV values itself). */
		fun exportableKeys(): List<String> = EXTRAS.map { it.second }.distinct()

		private val EXTRAS = listOf(
			"catalog_url" to KEY_CATALOG_URL,
			"catalog_names" to KEY_CATALOG_NAME,
			"tmdb_key" to KEY_TMDB,
			"simkl_client_id" to KEY_SIMKL,
			// Remote's YouTube button key code, read by app.thelauncher.keys.KeyRemapService.
			"youtube_key" to "youtube_key",
			// "on" (default) or "off": TizenTube shown as YouTube + YouTube button remap.
			"youtube_camouflage" to KEY_YT_CAMOUFLAGE,
			"spoiler_free" to KEY_SPOILER_FREE,
			"extra_addons" to "extra_addons",
			"stream_addons" to "stream_addons",
			"badges_url" to "badges_url",
			// "on": also list cinema recordings, 3D, upscales and what this TV can't play.
			"show_all_streams" to "show_all_streams",
			// "off": don't ask RemuxDB what is really inside the files.
			"file_facts" to "file_facts",
			// "extended": the longer cut of a film first, when there is one.
			"film_cut" to "film_cut",
			// "off": a better version found after the film began waits for the next Play.
			"better_stream" to "better_stream",
			// "on": remove what the launcher added to TorBox, 30 days after it was last played.
			"torbox_cleanup" to "torbox_cleanup",
			// Player: languages are "auto", "original" (audio) or two letters; the rest "on"/"off".
			"subtitle_addons" to "subtitle_addons",
			"audio_language" to "audio_language",
			"subtitles" to "subtitles",
			"subtitle_language" to "subtitle_language",
			"subtitle_size" to "subtitle_size",
			"online_subtitles" to "online_subtitles",
			"subtitle_sync" to "subtitle_sync",
			"content_warning" to "content_warning",
			// "off": the picture stays where it was until the new place is chosen (slow connections).
			"seek_preview" to "seek_preview",
			// "force": the TV switches to the film's 24 pictures a second even with a short black screen.
			"frame_rate" to "frame_rate",
			"next_episode" to "next_episode",
			"skip_segments" to "skip_segments",
			"evening_light" to "evening_light",
			"left_off" to "left_off",
			// Hour from which episodes wait: "22" (default), "23", "24" or "off".
			"quiet_evenings" to "quiet_evenings",
			"search" to "search",
			"library" to "library",
			"episode_pictures" to "episode_pictures",
			"voice_search" to "voice_search",
			"service_slides" to "service_slides",
			"watch_on" to "watch_on",
			// "service" (default), "nuvio" or "nuvio_only".
			"play_button" to "play_button",
			"watchlist_hero" to "watchlist_hero",
			"hide_seen" to "hide_seen",
			"time_of_day" to "time_of_day",
			"ps_nudge" to "ps_nudge",
			"settings_button" to "settings_button",
			// Providers (groundwork; connected later): MDBList key + list ids, Trakt and TMDB list ids.
			"mdblist_key" to "mdblist_key",
			"mdblist_lists" to "mdblist_lists",
			"trakt_lists" to "trakt_lists",
			"tmdb_lists" to "tmdb_lists",
			// "full" (default) or "classic".
			"hero_layout" to "hero_layout",
			// "top" (default) or "below".
			"dock_position" to "dock_position",
			"move_input" to "move_input",
			"translator_key" to "translator_key",
			"translator_region" to "translator_region",
			"screensaver_sources" to KEY_SS_SOURCES,
			"screensaver_mix" to KEY_SS_MIX,
			"unsplash_key" to KEY_UNSPLASH,
			"screensaver_seconds" to KEY_SS_SECONDS,
			"screensaver_caption" to KEY_SS_CAPTION,
		)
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
		val changed = LauncherConfig(context).apply(intent)
		Timber.i("Config updated: %s", changed.joinToString())
		resultData = "updated: ${changed.joinToString()}"
	}
}
