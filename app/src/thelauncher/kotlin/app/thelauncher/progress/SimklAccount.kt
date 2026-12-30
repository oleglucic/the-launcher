package app.thelauncher.progress

import android.content.SharedPreferences
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * One person's sign-in to Simkl and what is sent with it. Apart from [SimklRepository], so that
 * progress of someone whose turn it no longer is still goes out under their own name.
 * [onLost]: Simkl doesn't accept the sign-in any more.
 */
class SimklAccount(private val prefs: SharedPreferences, private val config: LauncherConfig, private val onLost: () -> Unit = {}) {
	val token: String? get() = prefs.getString(KEY_TOKEN, null)
	val canWrite: Boolean get() = prefs.getBoolean(KEY_WRITE, false)

	/** For another TV of the user's (see SetupBackup); the refresh token doesn't rotate, so both keep working. */
	fun handOver(): JsonObject? = token?.let { access ->
		buildJsonObject {
			put(KEY_TOKEN, access)
			prefs.getString(KEY_REFRESH, null)?.let { put(KEY_REFRESH, it) }
			put(KEY_EXPIRES, prefs.getLong(KEY_EXPIRES, 0L).toString())
			put(KEY_WRITE, canWrite.toString())
		}
	}

	/** What [handOver] gave on another TV; null when it isn't that. */
	fun readable(json: JsonObject): String? = json.str(KEY_TOKEN)?.takeIf { it.length < 4096 }

	fun takeOver(json: JsonObject) {
		val access = readable(json) ?: return
		prefs.edit {
			putString(KEY_TOKEN, access)
			json.str(KEY_REFRESH)?.takeIf { it.length < 4096 }?.let { putString(KEY_REFRESH, it) }
			putLong(KEY_EXPIRES, json.str(KEY_EXPIRES)?.toLongOrNull() ?: 0L)
			putBoolean(KEY_WRITE, json.str(KEY_WRITE) == "true")
		}
	}

	fun save(json: JsonObject) {
		val access = json.str("access_token") ?: error("No access token")
		val expiresIn = json.str("expires_in")?.toLongOrNull() ?: 604_800L
		prefs.edit {
			putString(KEY_TOKEN, access)
			json.str("refresh_token")?.let { putString(KEY_REFRESH, it) } // non-rotating; keep existing if absent
			putLong(KEY_EXPIRES, System.currentTimeMillis() + expiresIn * 1000)
			// Simkl drops a scope it doesn't like without an error, so only its answer counts.
			json.str("scope")?.let { putBoolean(KEY_WRITE, "media:write" in it) }
		}
	}

	fun forget() = prefs.edit { remove(KEY_TOKEN); remove(KEY_REFRESH); remove(KEY_EXPIRES); remove(KEY_WRITE) }

	/** Access tokens last 7 days; refresh a day early (refresh token: 180 days, sliding). */
	suspend fun validToken(clientId: String): String? {
		val current = token ?: return null
		if (System.currentTimeMillis() < prefs.getLong(KEY_EXPIRES, Long.MAX_VALUE) - REFRESH_EARLY_MS) return current
		val refreshToken = prefs.getString(KEY_REFRESH, null) ?: return current
		val (code, text) = Http.postForm(
			"$API/oauth2/token?$APP",
			mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken, "client_id" to clientId),
		)
		return when {
			code == 200 -> { save(Http.json.parseToJsonElement(text).jsonObject); token }
			oauthError(text) == "invalid_grant" -> { forget(); onLost(); null } // revoked/expired: sign in again
			else -> current // network/server trouble: try the old one, retry next time
		}
	}

	/** null: not signed in, or only allowed to read. */
	suspend fun write(path: String, query: String, body: JsonObject): Pair<Int, String>? {
		val clientId = config.simklClientId ?: return null
		if (!canWrite) return null
		val token = validToken(clientId) ?: return null
		return Http.request(
			"POST", "$API/$path?client_id=$clientId&$APP$query",
			headers = mapOf("simkl-api-key" to clientId, "Authorization" to "Bearer $token"),
			body = body.toString().toByteArray(), contentType = "application/json",
		)
	}

	/** Sends pauses and stops from our player to Simkl (through [ProgressOutbox]). */
	val progress = object : ProgressService {
		override val id = "simkl"
		override val connected: Boolean get() = token != null && config.simklClientId != null

		override suspend fun send(action: String, watching: Watching, percent: Double): ProgressService.Reply {
			return reply(write("scrobble/$action", "&min_progress=${app.thelauncher.player.WatchHistory.DONE_PERCENT}", watching.body(percent, nested = false)))
		}

		override suspend fun mark(action: String, watching: Watching, episodes: List<String>, at: Long): ProgressService.Reply = when (action) {
			ProgressOutbox.WATCHED -> reply(write("sync/history", "", watching.markBody(episodes, at)))
			// A film without its "watched" leaves Simkl's lists; of a series only these episodes are taken back.
			ProgressOutbox.UNWATCHED -> reply(write("sync/history/remove", "", watching.markBody(episodes, null)))
			else -> dropPaused(watching)
		}

		private fun reply(answer: Pair<Int, String>?): ProgressService.Reply {
			val (code, body) = answer ?: return ProgressService.Reply.SignIn
			return when {
				// 409: already marked as watched within the last hour.
				code in 200..299 || code == 409 -> ProgressService.Reply.Done
				code == 401 || code == 403 -> ProgressService.Reply.SignIn
				// One change per account every 20 s, reported as a plain 400.
				code == 400 && "RATE_LIMIT" in body -> ProgressService.Reply.Later
				code == 400 || code == 404 || code == 422 -> ProgressService.Reply.Refused
				else -> ProgressService.Reply.Later
			}
		}
	}

	/** Takes a half-watched film or episode off Simkl's "paused" list. */
	private suspend fun dropPaused(watching: Watching): ProgressService.Reply {
		val clientId = config.simklClientId ?: return ProgressService.Reply.SignIn
		if (!canWrite) return ProgressService.Reply.SignIn
		val token = validToken(clientId) ?: return ProgressService.Reply.SignIn
		val headers = mapOf("simkl-api-key" to clientId, "Authorization" to "Bearer $token")
		val (code, text) = Http.request("GET", "$API/sync/playback?client_id=$clientId&$APP", headers = headers)
		if (code == 401 || code == 403) return ProgressService.Reply.SignIn
		if (code !in 200..299) return ProgressService.Reply.Later
		val id = (Http.json.parseToJsonElement(text) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { o ->
			val ids = ((o["movie"] ?: o["show"]) as? JsonObject)?.get("ids") as? JsonObject
			val episode = o["episode"] as? JsonObject
			ids?.str("imdb") == watching.imdb && episode?.str("season")?.toIntOrNull() == watching.season &&
				(episode?.str("number") ?: episode?.str("episode"))?.toIntOrNull() == watching.episode
		}?.str("id") ?: return ProgressService.Reply.Done
		val (gone, _) = Http.request("DELETE", "$API/sync/playback/$id?client_id=$clientId&$APP", headers = headers)
		return if (gone in 200..299 || gone == 404) ProgressService.Reply.Done else ProgressService.Reply.Later
	}

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

	companion object {
		const val API = "https://api.simkl.com"
		const val APP = "app-name=the-launcher&app-version=1.0"
		private const val KEY_TOKEN = "token"
		private const val KEY_REFRESH = "refresh_token"
		private const val KEY_EXPIRES = "expires_at"
		private const val KEY_WRITE = "can_write"
		private const val REFRESH_EARLY_MS = 24 * 60 * 60 * 1000L

		/** What went wrong, in OAuth's own word. */
		fun oauthError(body: String): String? = runCatching { (Http.json.parseToJsonElement(body).jsonObject["error"] as? JsonPrimitive)?.contentOrNull }.getOrNull()
	}
}
