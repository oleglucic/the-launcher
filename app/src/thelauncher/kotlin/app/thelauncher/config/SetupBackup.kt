package app.thelauncher.config

import android.content.Context
import androidx.core.content.edit
import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * "Copy setup to another TV" (phone page → Download setup / Load setup): one small JSON file with
 * the launcher's choices: addon and catalogs, screensaver, toggles, dock order, hidden apps and
 * shows, a weather place set by hand.
 *
 * With "everything" ticked also the keys (TMDB, translator, Unsplash, MDBList) and the TorBox and
 * Simkl sign-ins, so another TV works at once; without it they stay on this TV.
 *
 * Never in the file: Spotify (its sign-in works on one TV only) and per-TV things (the remote's
 * YouTube key code, which HDMI input the set-top box is on, the PIN).
 * The addon URLs (hero, streams, subtitles) are included (the new TV needs it), so the file is private like the URL itself.
 */
object SetupBackup {
	private const val FORMAT = "the-launcher-setup"

	private val PER_TV = setOf("youtube_key", "move_input")
	private val KEYS = setOf("tmdb_key", "simkl_client_id", "translator_key", "unsplash_key", "mdblist_key")
	private const val LONGEST = 48 * 1024 // addon addresses carry their whole settings

	fun export(context: Context, everything: Boolean = false): String {
		app.thelauncher.diag.Diagnostics.count(if (everything) "setup_export_all" else "setup_export")
		val config = context.getSharedPreferences("config", Context.MODE_PRIVATE)
		val manual = context.getSharedPreferences("location", Context.MODE_PRIVATE).getString("manual", null)
		return buildJsonObject {
			put("format", FORMAT)
			put("v", 1)
			put("config", buildJsonObject {
				LauncherConfig.exportableKeys().filter { it !in PER_TV && (everything || it !in KEYS) }.forEach { key ->
					config.getString(key, null)?.let { put(key, it) }
				}
			})
			put("dock", strings(app.thelauncher.dock.DockStore(context).load().orEmpty()))
			put("hidden_apps", strings(app.thelauncher.apps.HiddenApps.keys(context)))
			put("hidden_shows", strings(app.thelauncher.progress.HiddenProgress.hiddenShows(context)))
			manual?.let { put("weather_place", it) }
			if (everything) put("accounts", buildJsonObject {
				app.thelauncher.home.Repos.torBox(context).handOver()?.let { put("torbox", it) }
				app.thelauncher.home.Repos.simkl(context).handOver()?.let { put("simkl", it) }
			})
		}.toString()
	}

	/** Applies a setup file; returns how many settings it carried, or throws if it isn't one. */
	fun import(context: Context, text: String): Int {
		val root = Http.json.parseToJsonElement(text) as? JsonObject ?: error("Not a setup file")
		check((root["format"] as? JsonPrimitive)?.contentOrNull == FORMAT) { "Not a setup file from setl" }
		var count = 0
		val allowed = LauncherConfig.exportableKeys().toSet() - PER_TV
		(root["config"] as? JsonObject)?.let { values ->
			context.getSharedPreferences("config", Context.MODE_PRIVATE).edit {
				values.forEach { (key, value) ->
					val v = (value as? JsonPrimitive)?.contentOrNull ?: return@forEach
					if (key in allowed && v.length < LONGEST) { putString(key, v); count++ }
				}
			}
		}
		list(root["dock"])?.let { app.thelauncher.dock.DockStore(context).save(it.take(app.thelauncher.dock.DockStore.MAX_APPS)); count++ }
		list(root["hidden_apps"])?.let { keys -> keys.forEach { app.thelauncher.apps.HiddenApps.hide(context, it) }; count += keys.size }
		list(root["hidden_shows"])?.let { titles ->
			titles.forEach { app.thelauncher.progress.HiddenProgress.hideTitle(context, it) }
			count += titles.size
		}
		(root["weather_place"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.length < 2048 }?.let { place ->
			runCatching { Http.json.decodeFromString(app.thelauncher.weather.Place.serializer(), place) }.getOrNull()?.let {
				context.getSharedPreferences("location", Context.MODE_PRIVATE).edit { putString("manual", place) }
				count++
			}
		}
		(root["accounts"] as? JsonObject)?.let { accounts ->
			(accounts["torbox"] as? JsonPrimitive)?.contentOrNull?.let { if (app.thelauncher.home.Repos.torBox(context).takeOver(it)) count++ }
			(accounts["simkl"] as? JsonObject)?.let { if (app.thelauncher.home.Repos.simkl(context).takeOver(it)) count++ }
			app.thelauncher.diag.Diagnostics.count("setup_import_accounts")
		}
		return count
	}

	private fun strings(values: Collection<String>) = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }

	private fun list(element: kotlinx.serialization.json.JsonElement?): List<String>? =
		(element as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.length < 512 } }?.take(200)
}
