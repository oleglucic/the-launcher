package app.thelauncher.diag

import android.content.Context
import android.os.Build
import app.thelauncher.config.LauncherConfig
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Which features this TV uses, sent with each daily report so the numbers can be read in context
 * ("Watch on was never pressed" means little if no streaming app is installed). Only on/off
 * values, counts and public app names: never keys, URLs, titles, places or account names.
 */
object SetupSnapshot {
	fun of(context: Context): JsonObject = runCatching {
		val c = LauncherConfig(context)
		val metrics = context.resources.displayMetrics
		buildJsonObject {
			put("hero_layout", if (c.fullScreenHero) "full" else "classic")
			put("dock", if (c.dockBelowHero) "below" else "top")
			put("addon_set", c.catalogManifestUrl != null)
			put("extra_addons", c.extraAddons.size)
			put("tmdb_key", c.hasOwnTmdbKey)
			put("simkl", context.getSharedPreferences("simkl", Context.MODE_PRIVATE).getString("token", null) != null)
			put("service_slides", c.serviceSlides)
			put("play_button", c.playButton)
			put("watchlist_hero", c.watchlistInHero)
			put("hide_seen", c.hideSeen)
			put("time_of_day", c.timeOfDay)
			put("ps_nudge", c.playStationNudge)
			put("spoiler_free", c.spoilerFree)
			put("settings_button", if (c.settingsButtonPanel) "quick" else "tv")
			put("pin", app.thelauncher.lock.PinLock.isSet(context))
			put("hidden_apps", app.thelauncher.apps.HiddenApps.keys(context).size)
			put("hidden_shows", app.thelauncher.progress.HiddenProgress.hiddenShows(context).size)
			put("providers", buildJsonArray {
				app.thelauncher.sources.Providers.ALL.filter { it.configured(c) }.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.id)) }
			})
			put("services", buildJsonArray {
				app.thelauncher.sources.StreamingServices.installed(context).forEach { add(kotlinx.serialization.json.JsonPrimitive(it.first.name)) }
			})
			put("screen", "${metrics.widthPixels}x${metrics.heightPixels}")
			put("ram_mb", (context.getSystemService(android.app.ActivityManager::class.java)?.let { am ->
				android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem / (1024 * 1024)
			} ?: 0L))
			put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
		}
	}.getOrDefault(JsonObject(emptyMap()))
}
