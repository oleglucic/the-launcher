package app.thelauncher.diag

import app.thelauncher.profile.Profiles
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
			put("home_badges", c.homeBadges)
			put("addon_set", c.catalogManifestUrl != null)
			put("extra_addons", c.extraAddons.size)
			put("tmdb_key", c.hasOwnTmdbKey)
			put("simkl", Profiles.prefs(context, "simkl").getString("token", null) != null)
			put("profiles", Profiles.list(context).all.size)
			put("ask_on_wake", c.askOnWake)
			// How many TVs, nothing else about it. 0: off.
			put("account_tvs", app.thelauncher.account.AccountHere.of(context)?.tvs()?.size ?: 0)
			put("service_slides", c.serviceSlides)
			put("play_button", c.playButton)
			put("watchlist_hero", c.watchlistInHero)
			put("hide_seen", c.hideSeen)
			put("time_of_day", c.timeOfDay)
			put("ps_nudge", c.playStationNudge)
			put("spoiler_free", c.spoilerFree)
			put("true_black", c.trueBlack)
			put("simkl_spoilers", c.simklSpoilers)
			put("finale_label", c.finaleLabel)
			put("premieres", c.premieres)
			put("simkl_trending", c.simklTrending)
			put("rewatches", c.rewatches)
			put("simkl_shared", Profiles.prefs(context, "simkl").getBoolean("shared", false))
			put("settings_button", if (c.settingsButtonPanel) "quick" else "tv")
			put("pin", app.thelauncher.lock.PinLock.isSet(context))
			put("hidden_apps", app.thelauncher.apps.HiddenApps.keys(context).size)
			put("dock_apps", app.thelauncher.dock.DockStore(context).load()?.size ?: 0)
			put("hidden_shows", app.thelauncher.progress.HiddenProgress.hiddenShows(context).size)
			put("providers", buildJsonArray {
				app.thelauncher.sources.Providers.ALL.filter { it.configured(c) }.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.id)) }
			})
			put("services", buildJsonArray {
				app.thelauncher.sources.StreamingServices.installed(context).forEach { add(kotlinx.serialization.json.JsonPrimitive(it.first.name)) }
			})
			// Search and player.
			put("search", c.search)
			put("library", c.library)
			put("episode_pictures", c.episodePictures)
			put("own_badges", c.badges != null)
			put("voice_search", app.thelauncher.search.VoiceInput.on(context))
			put("torbox", app.thelauncher.home.Repos.torBox(context).signedIn)
			put("stream_addons", c.streamAddons.size)
			put("subtitle_addons", c.subtitleAddons.size)
			put("resting_addons", c.raw("resting_addons").orEmpty().lines().count { it.isNotBlank() })
			put("subtitles", c.subtitleMode)
			put("subtitle_size", c.raw("subtitle_size") ?: "normal")
			put("living_subtitles", c.livingSubtitles)
			put("skip_segments", c.skipSegments)
			put("next_episode", c.nextEpisode)
			put("content_warning", c.contentWarning)
			listOf("online_subtitles", "subtitle_sync", "seek_preview", "file_facts", "better_stream").forEach { put(it, c.raw(it) != "off") }
			put("frame_rate", if (c.raw("frame_rate") == "force") "force" else "auto")
			put("film_cut", if (c.raw("film_cut") == "extended") "extended" else "usual")
			put("show_all_streams", c.raw("show_all_streams") == "on")
			runCatching { app.thelauncher.stream.TvAbilities.read(context) }.getOrNull()?.let { tv ->
				put("tv_picture", tv.picture)
				put("tv_sound", tv.sound)
				put("tv_hdr", tv.hdr)
				put("tv_dolby_vision", tv.dolbyVision)
			}
			put("screen", "${metrics.widthPixels}x${metrics.heightPixels}")
			put("ram_mb", (context.getSystemService(android.app.ActivityManager::class.java)?.let { am ->
				android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem / (1024 * 1024)
			} ?: 0L))
			put("free_storage_mb", context.filesDir.usableSpace / (1024 * 1024))
			context.getSystemService(android.net.ConnectivityManager::class.java)?.let { cm -> cm.getNetworkCapabilities(cm.activeNetwork) }?.let {
				put("network", if (it.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) "cable" else "wifi")
			}
			put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
		}
	}.getOrDefault(JsonObject(emptyMap()))
}
