package app.thelauncher.progress

import android.content.SharedPreferences
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import nl.ndat.tvlauncher.BuildConfig
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * One person's sign-in to Simkl and what is sent with it. Apart from [SimklRepository], so that
 * progress of someone whose turn it no longer is still goes out under their own name.
 * [onLost]: Simkl doesn't accept the sign-in any more.
 */
class SimklAccount(private val prefs: SharedPreferences, private val config: LauncherConfig, private val onLost: () -> Unit = {}) {
	val token: String? get() = prefs.getString(KEY_TOKEN, null)
	val canWrite: Boolean get() = prefs.getBoolean(KEY_WRITE, false)

	/** One renewal at a time: each ends the access token before it. */
	private val renewing = Mutex()
	private val posting = Mutex()
	private var postedAt = 0L

	/** Another TV has this sign-in too: signing out here must not end it there. */
	val shared: Boolean get() = prefs.getBoolean(KEY_SHARED, false)

	/**
	 * For another TV of the user's (see SetupBackup). Both then renew the same sign-in, and a renewal ends the access
	 * token the other one has: that TV gets a 401 and renews too (see [call]).
	 */
	fun handOver(): JsonObject? = token?.let { access ->
		if (!shared) prefs.edit { putBoolean(KEY_SHARED, true) }
		buildJsonObject {
			put(KEY_TOKEN, access)
			prefs.getString(KEY_REFRESH, null)?.let { put(KEY_REFRESH, it) }
			put(KEY_EXPIRES, prefs.getLong(KEY_EXPIRES, 0L).toString())
			put(KEY_WRITE, canWrite.toString())
		}
	}

	/** What [handOver] gave on another TV; null when it isn't that. */
	fun readable(json: JsonObject): String? = json.str(KEY_TOKEN)?.takeIf { it.length < 4096 }

	/** [json] is the sign-in we have, perhaps with a newer access token. */
	fun same(json: JsonObject): Boolean = token != null && json.str(KEY_REFRESH).let { it != null && it == prefs.getString(KEY_REFRESH, null) }

	fun newer(json: JsonObject): Boolean = (json.str(KEY_EXPIRES)?.toLongOrNull() ?: 0L) > prefs.getLong(KEY_EXPIRES, 0L)

	fun takeOver(json: JsonObject) {
		val access = readable(json) ?: return
		prefs.edit {
			putBoolean(KEY_SHARED, true)
			putString(KEY_TOKEN, access)
			json.str(KEY_REFRESH)?.takeIf { it.length < 4096 }?.let { putString(KEY_REFRESH, it) }
			putLong(KEY_EXPIRES, json.str(KEY_EXPIRES)?.toLongOrNull() ?: 0L)
			putBoolean(KEY_WRITE, json.str(KEY_WRITE) == "true")
		}
	}

	/** A sign-in made on this TV, with a code: nobody else has it. */
	fun signedIn(json: JsonObject) {
		forget()
		save(json)
	}

	private fun save(json: JsonObject) {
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

	fun forget() = prefs.edit { listOf(KEY_TOKEN, KEY_REFRESH, KEY_EXPIRES, KEY_WRITE, KEY_SHARED, KEY_LIMIT).forEach { remove(it) } }

	/** Access tokens last 7 days; refresh a day early (refresh token: 180 days, sliding). */
	suspend fun validToken(clientId: String): String? {
		val current = token ?: return null
		if (System.currentTimeMillis() < prefs.getLong(KEY_EXPIRES, Long.MAX_VALUE) - REFRESH_EARLY_MS) return current
		return renewed(clientId, current)
	}

	/** An access token instead of [old]; [old] itself when that didn't work now. null: the sign-in is over. */
	private suspend fun renewed(clientId: String, old: String): String? = renewing.withLock {
		val current = token ?: return null
		if (current != old) return current // renewed while we waited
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

	/**
	 * Every request made as this person; null: not signed in. A 401 mostly means that another TV with the same sign-in
	 * has renewed it: once more with a new token. Only when Simkl refuses to renew is the sign-in over.
	 */
	private suspend fun call(method: String, path: String, query: String = "", body: JsonObject? = null, timeoutMs: Int = 10_000, wholeMs: Int = timeoutMs): Pair<Int, String>? {
		val clientId = config.simklClientId ?: return null
		val wait = prefs.getLong(KEY_LIMIT, 0L) - System.currentTimeMillis()
		if (wait in 1..DAY_MS) return 429 to DAILY // used up for today: asking again is no use
		suspend fun ask(token: String) = Http.request(
			method, "$API/$path${if ('?' in path) '&' else '?'}client_id=$clientId&$APP$query",
			headers = mapOf("simkl-api-key" to clientId, "Authorization" to "Bearer $token"),
			body = body?.toString()?.toByteArray(), contentType = body?.let { "application/json" }, timeoutMs = timeoutMs, wholeMs = wholeMs,
		)
		val token = validToken(clientId) ?: return null
		var answer = ask(token)
		if (answer.first == 401) {
			val fresh = renewed(clientId, token) ?: return null
			if (fresh != token) {
				Diagnostics.count("simkl_token_replaced")
				answer = ask(fresh)
			} else if (prefs.getString(KEY_REFRESH, null) == null) {
				forget()
				onLost()
				return null
			}
		}
		if (answer.first == 429 && DAILY in answer.second) {
			Diagnostics.count("simkl_daily_limit")
			prefs.edit { putLong(KEY_LIMIT, newDay(System.currentTimeMillis())) }
		}
		return answer
	}

	/** [path] may have a query of its own. Throws when there is no answer to use. */
	suspend fun read(path: String): JsonElement {
		val (code, text) = call("GET", path, timeoutMs = 20_000, wholeMs = 60_000) ?: error("Not signed in")
		check(code == 200) { "HTTP $code" }
		return Http.json.parseToJsonElement(text)
	}

	/** null: not signed in, or only allowed to read. Simkl takes one a second. */
	suspend fun write(path: String, query: String, body: JsonObject): Pair<Int, String>? {
		if (!canWrite) return null
		return posting.withLock {
			delay((postedAt + POST_EVERY_MS - System.nanoTime() / 1_000_000).coerceIn(0L, POST_EVERY_MS))
			try { call("POST", path, query, body) } finally { postedAt = System.nanoTime() / 1_000_000 }
		}
	}

	/** Ends the sign-in at Simkl too. To be asked before [forget]; what it returns is sent afterwards. */
	fun revoking(): (suspend () -> Unit)? {
		val clientId = config.simklClientId ?: return null
		val token = (prefs.getString(KEY_REFRESH, null) ?: token)?.takeIf { !shared } ?: return null
		return { Http.postForm("$API/oauth2/revoke?$APP", mapOf("token" to token, "client_id" to clientId)) }
	}

	/** Sends pauses and stops from our player to Simkl (through [ProgressOutbox]). */
	val progress = object : ProgressService {
		override val id = "simkl"
		override val connected: Boolean get() = token != null && config.simklClientId != null

		override suspend fun send(action: String, watching: Watching, percent: Double): ProgressService.Reply {
			// Seen before and watched again on purpose: only the end of it counts (see Rewatches).
			val again = if (action == "stop" && watching.again && percent >= app.thelauncher.player.WatchHistory.DONE_PERCENT) "&allow_rewatch=yes" else ""
			return reply(write("scrobble/$action", "&min_progress=${app.thelauncher.player.WatchHistory.DONE_PERCENT}$again", watching.body(percent, nested = false)))
		}

		override suspend fun mark(action: String, watching: Watching, episodes: List<String>, at: Long): ProgressService.Reply = when (action) {
			ProgressOutbox.WATCHED -> reply(write("sync/history", "", watching.markBody(episodes, at, simkl = true)))
			// A film without its "watched" leaves Simkl's lists; of a series only these episodes are taken back.
			ProgressOutbox.UNWATCHED -> reply(write("sync/history/remove", "", watching.markBody(episodes, null, simkl = true)))
			ProgressOutbox.HOLD, ProgressOutbox.DROPPED, ProgressOutbox.WATCHING -> reply(write("sync/add-to-list", "", watching.listBody(action)))
			// Off the "paused" list, and nothing is marked. 409: there was nothing.
			else -> reply(write("scrobble/cancel", "", watching.body(null, nested = false)))
		}

		private fun reply(answer: Pair<Int, String>?): ProgressService.Reply = answer?.let { (code, body) -> replyTo(code, body) } ?: ProgressService.Reply.SignIn
	}

	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

	companion object {
		const val API = "https://api.simkl.com"
		/** The name must never change. */
		val APP = "app-name=the-launcher&app-version=" + java.net.URLEncoder.encode(BuildConfig.VERSION_NAME, "UTF-8")
		private const val KEY_TOKEN = "token"
		private const val KEY_REFRESH = "refresh_token"
		private const val KEY_EXPIRES = "expires_at"
		private const val KEY_WRITE = "can_write"
		private const val KEY_SHARED = "shared"
		private const val KEY_LIMIT = "limit_until"
		private const val DAY_MS = 24 * 60 * 60 * 1000L
		private const val REFRESH_EARLY_MS = DAY_MS
		private const val POST_EVERY_MS = 1_100L
		/** Also "app_limit_exceeded": both last until the new day. */
		private const val DAILY = "limit_exceeded"

		/** Simkl counts its days in New York. */
		internal fun newDay(now: Long): Long =
			ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), ZoneId.of("America/New_York")).toLocalDate().plusDays(1).atTime(LocalTime.MIDNIGHT).atZone(ZoneId.of("America/New_York")).toInstant().toEpochMilli()

		internal fun replyTo(code: Int, body: String): ProgressService.Reply = when {
			// 409: already marked as watched within the last hour.
			code in 200..299 || code == 409 -> ProgressService.Reply.Done
			code == 401 || code == 403 -> ProgressService.Reply.SignIn
			// Still busy with the last change: a plain 400, spelled differently by each part of Simkl.
			code == 400 && body.contains("rate_limit", ignoreCase = true) -> ProgressService.Reply.Later
			code == 400 || code == 404 || code == 422 -> ProgressService.Reply.Refused
			else -> ProgressService.Reply.Later
		}

		/** What went wrong, in OAuth's own word. */
		fun oauthError(body: String): String? = runCatching { (Http.json.parseToJsonElement(body).jsonObject["error"] as? JsonPrimitive)?.contentOrNull }.getOrNull()
	}
}
