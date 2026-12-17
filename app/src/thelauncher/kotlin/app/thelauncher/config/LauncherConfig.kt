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
		private const val KEY_SIMKL = "simkl_client_id"
		private const val KEY_SS_SOURCES = "screensaver_sources"
		private const val KEY_SS_MIX = "screensaver_mix"
		private const val KEY_UNSPLASH = "unsplash_key"
		private const val KEY_SS_SECONDS = "screensaver_seconds"
		private const val KEY_SS_CAPTION = "screensaver_caption"
		const val KEY_YT_CAMOUFLAGE = "youtube_camouflage"
		/** Keys whose change means the hero must be fetched / enriched again. */
		val HERO_KEYS = setOf(KEY_CATALOG_URL, KEY_CATALOG_NAME, KEY_TMDB, "translator_key", "translator_region")
		private val EXTRAS = listOf(
			"catalog_url" to KEY_CATALOG_URL,
			"catalog_names" to KEY_CATALOG_NAME,
			"tmdb_key" to KEY_TMDB,
			"simkl_client_id" to KEY_SIMKL,
			// Remote's YouTube button key code, read by app.thelauncher.keys.KeyRemapService.
			"youtube_key" to "youtube_key",
			// "on" (default) or "off": TizenTube shown as YouTube + YouTube button remap.
			"youtube_camouflage" to KEY_YT_CAMOUFLAGE,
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
		val changed = LauncherConfig(context).apply(intent)
		Timber.i("Config updated: %s", changed.joinToString())
		resultData = "updated: ${changed.joinToString()}"
	}
}
