package app.thelauncher.stream

import app.thelauncher.profile.Profiles
import android.content.Context
import androidx.compose.runtime.Immutable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.coroutines.sync.withLock
import java.net.URLEncoder

@Immutable
sealed interface TorBoxState {
	data object SignedOut : TorBoxState
	/** [qrUrl] opens TorBox's own sign-in page with the code filled in. */
	data class Pin(val code: String, val qrUrl: String, val shortUrl: String) : TorBoxState
	data object SignedIn : TorBoxState
}

/** TorBox said no; [code] is its own error name (safe to report: no links, no account). */
class TorBoxException(val code: String) : Exception(code)

data class RemoteFile(val id: Int, val name: String, val size: Long)

/**
 * The user's own TorBox account: sign-in with a code (no key typed anywhere), which releases are
 * ready, and links to play them.
 *
 * The access token lives in a no-backup file, so it never reaches Android's cloud backup; "Copy
 * setup to another TV" takes it along only when the user ticks that. Links and the token are never logged or reported.
 */
class TorBox(context: Context) {
	private val appContext = context.applicationContext
	private val tokenFile = Profiles.file(context, "torbox_token")
	/** Torrents this launcher added ("id time" per line), so cleanup never touches the user's own. */
	private val addedFile = Profiles.file(context, "torbox_added")

	private val reading = kotlinx.coroutines.sync.Mutex()
	@Volatile private var mine: Pair<Map<String, Int>, Long>? = null
	/** Made ahead, each used once: a link that stops working is never handed out again. */
	private val links = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

	@Volatile private var token: String? = runCatching { tokenFile.readText().trim().takeIf { it.isNotEmpty() } }.getOrNull()
	private val _state = MutableStateFlow<TorBoxState>(if (token == null) TorBoxState.SignedOut else TorBoxState.SignedIn)
	val state: StateFlow<TorBoxState> = _state.asStateFlow()
	val signedIn: Boolean get() = token != null

	/** Shows a code and waits until it's approved on the phone, expires or the caller cancels. */
	suspend fun signIn() {
		val start = call(Http.request("GET", "$API/user/auth/device/start?app=TheLauncher")).obj() ?: throw TorBoxException("NO_CODE")
		val deviceCode = start.str("device_code") ?: throw TorBoxException("NO_CODE")
		val interval = (start.str("interval")?.toLongOrNull() ?: 5L).coerceIn(3L, 30L)
		val seconds = (start.str("expires_in")?.toLongOrNull() ?: 600L).coerceIn(60L, 600L)
		_state.value = TorBoxState.Pin(
			code = start.str("code").orEmpty(),
			qrUrl = (start.str("verification_url_complete") ?: start.str("verification_url")).orEmpty(),
			shortUrl = start.str("friendly_verification_url").orEmpty().removePrefix("https://"),
		)
		try {
			val until = android.os.SystemClock.elapsedRealtime() + seconds * 1000
			while (android.os.SystemClock.elapsedRealtime() < until) {
				delay(interval * 1000)
				val body = buildJsonObject { put("device_code", deviceCode) }.toString()
				val reply = try {
					call(Http.request("POST", "$API/user/auth/device/token", body = body.toByteArray(), contentType = "application/json")).obj()
				} catch (e: CancellationException) {
					throw e
				} catch (e: TorBoxException) {
					if (e.code == "DEVICE_CODE_USED" || e.code == "ITEM_NOT_FOUND") return
					null // not approved yet, or TorBox is briefly busy
				} catch (e: java.io.IOException) {
					null
				}
				val access = reply?.str("access_token")?.takeIf { it.isNotBlank() } ?: continue
				tokenFile.writeText(access)
				token = access
				app.thelauncher.account.SignedOut.byHand(appContext, "torbox")
				Diagnostics.count("torbox_signed_in")
				return
			}
		} finally {
			_state.value = if (token == null) TorBoxState.SignedOut else TorBoxState.SignedIn
		}
	}

	/** The sign-in for another TV of the user's (see SetupBackup). */
	fun handOver(): String? = token

	/** Signs in with what [handOver] gave on another TV. */
	fun takeOver(access: String): Boolean {
		val clean = access.trim()
		if (clean.isEmpty() || clean.length > 4096 || clean.any { it.isWhitespace() || it.isISOControl() }) return false
		if (clean == token) return true
		forget()
		tokenFile.writeText(clean)
		token = clean
		_state.value = TorBoxState.SignedIn
		return true
	}

	/** Forgets the account completely on this TV. */
	fun signOut() {
		app.thelauncher.account.SignedOut.byHand(appContext, "torbox")
		forget()
	}

	private fun forget() {
		token = null
		mine = null
		links.clear()
		tokenFile.delete()
		addedFile.delete()
		_state.value = TorBoxState.SignedOut
	}

	/** The files of each release that is ready to play right now, by lower-case hash. */
	suspend fun ready(hashes: List<String>): Map<String, List<RemoteFile>> {
		if (hashes.isEmpty()) return emptyMap()
		val body = buildJsonObject { put("hashes", buildJsonArray { hashes.forEach { add(JsonPrimitive(it)) } }) }.toString()
		val data = authed("POST", "/torrents/checkcached?format=object&list_files=true", body.toByteArray(), "application/json")
		return (data as? JsonObject).orEmpty().entries.associate { (hash, item) -> hash.lowercase() to files((item as? JsonObject)?.get("files")) }
	}

	/**
	 * A playable link for a file of a ready release. [pick] chooses the file from the list TorBox
	 * gives for the added torrent, because file numbers can differ from the ones an addon knows.
	 */
	suspend fun link(hash: String, wanted: String?, pick: (List<RemoteFile>) -> RemoteFile?): String {
		links.remove("$hash|$wanted")?.let { (link, at) -> if (android.os.SystemClock.elapsedRealtime() - at < LINK_MS) return link }
		val started = System.nanoTime()
		val known = owned(hash)
		val made = try {
			make(known ?: add(hash, onlyIfReady = true), pick)
		} catch (e: TorBoxException) {
			// Removed on torbox.app since we last looked: add it again.
			if (known == null) throw e
			mine = null
			make(owned(hash) ?: add(hash, onlyIfReady = true), pick)
		}
		Diagnostics.timing("streams_link_ms", (System.nanoTime() - started) / 1_000_000)
		return made
	}

	/** Ahead of Play. Something already in the account gets its link now; nothing is added just for looking at a page. */
	suspend fun warm(hash: String, wanted: String?, pick: (List<RemoteFile>) -> RemoteFile?) {
		if (links.containsKey("$hash|$wanted")) return
		val id = owned(hash) ?: return
		links["$hash|$wanted"] = make(id, pick) to android.os.SystemClock.elapsedRealtime()
	}

	private suspend fun make(id: Int, pick: (List<RemoteFile>) -> RemoteFile?): String {
		var found: List<RemoteFile> = emptyList()
		for (attempt in 0 until 4) {
			if (attempt > 0) delay(400L * attempt)
			found = files((authed("GET", "/torrents/myitem?id=$id&files=true&bypass_cache=true") as? JsonObject)?.get("files"))
			if (found.isNotEmpty()) break
		}
		val file = pick(found) ?: throw TorBoxException("NO_FILE")
		// TorBox takes the token as a parameter here (its API has no other way), over HTTPS only.
		val data = authed("GET", "/torrents/requestdl?token=${enc(token.orEmpty())}&torrent_id=$id&file_id=${file.id}")
		return (data as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") } ?: throw TorBoxException("NO_LINK")
	}

	/** Has TorBox download a release that isn't ready yet. */
	suspend fun prepare(hash: String): Int = owned(hash) ?: add(hash, onlyIfReady = false)

	/** 0..1, or null when TorBox no longer has it. */
	suspend fun progress(id: Int): Float? {
		val item = authed("GET", "/torrents/myitem?id=$id&bypass_cache=true") as? JsonObject ?: return null
		if (item.str("download_finished") == "true") return 1f
		return item.str("progress")?.toFloatOrNull()?.coerceIn(0f, 0.99f) ?: 0f
	}

	/** Gives up on a release this launcher added; never touches the user's own. */
	suspend fun drop(id: Int) {
		if (id !in added()) return
		mine = null
		val body = buildJsonObject { put("torrent_id", id); put("operation", "delete") }.toString()
		authed("POST", "/torrents/controltorrent", body.toByteArray(), "application/json")
		saveAdded(added() - id)
	}

	/** Removes what this launcher added and nobody played for [days] days. */
	suspend fun cleanUp(days: Int = 30) {
		mine = null
		val limit = System.currentTimeMillis() - days * 86_400_000L
		for ((id, time) in added()) {
			if (time > limit) continue
			val body = buildJsonObject { put("torrent_id", id); put("operation", "delete") }.toString()
			val gone = try {
				authed("POST", "/torrents/controltorrent", body.toByteArray(), "application/json"); true
			} catch (e: TorBoxException) {
				e.code == "ITEM_NOT_FOUND" || e.code == "NOT_OWNER"
			}
			if (gone) saveAdded(added() - id)
		}
	}

	/** Mbit/s from TorBox's nearest server right now, or null. Reads for about 2 s at most. */
	suspend fun speed(): Double? {
		val list = call(Http.request("GET", "$API/speedtest")) as? JsonArray ?: return null
		val servers = list.mapNotNull { it as? JsonObject }
		val url = (servers.firstOrNull { it.str("closest") == "true" } ?: servers.firstOrNull())?.str("url") ?: return null
		return Http.speed(url)
	}

	/** Our id for a torrent that's already in the account (the user's own included). */
	private suspend fun owned(hash: String): Int? =
		account()[hash.lowercase()]
			?.also { id -> if (id in added()) saveAdded(added() + (id to System.currentTimeMillis())) } // played again: keep longer

	/** Everything in the account, id by hash. Read once for a page and the Play that follows it. */
	private suspend fun account(): Map<String, Int> = reading.withLock {
		mine?.takeIf { android.os.SystemClock.elapsedRealtime() - it.second < ACCOUNT_MS }?.first
			?: (authed("GET", "/torrents/mylist?files=false&bypass_cache=true") as? JsonArray).orEmpty()
				.mapNotNull { it as? JsonObject }
				.mapNotNull { o -> (o.str("hash")?.lowercase() ?: return@mapNotNull null) to (o.str("id")?.toIntOrNull() ?: return@mapNotNull null) }
				.toMap()
				.also { mine = it to android.os.SystemClock.elapsedRealtime() }
	}

	private suspend fun add(hash: String, onlyIfReady: Boolean): Int {
		require(HASH.matches(hash)) { "Bad hash" }
		val (type, body) = Http.multipart(
			mapOf("magnet" to "magnet:?xt=urn:btih:$hash", "add_only_if_cached" to "$onlyIfReady", "allow_zip" to "false"),
		)
		val data = authed("POST", "/torrents/createtorrent", body, type) as? JsonObject
		val id = data?.str("torrent_id")?.toIntOrNull() ?: throw TorBoxException("NOT_ADDED")
		saveAdded(added() + (id to System.currentTimeMillis()))
		mine = mine?.let { (ids, at) -> ids + (hash.lowercase() to id) to at }
		return id
	}

	private fun added(): Map<Int, Long> = synchronized(addedFile) {
		runCatching { addedFile.readLines() }.getOrDefault(emptyList()).mapNotNull { line ->
			val (id, time) = line.split(' ').takeIf { it.size == 2 } ?: return@mapNotNull null
			(id.toIntOrNull() ?: return@mapNotNull null) to (time.toLongOrNull() ?: return@mapNotNull null)
		}.toMap()
	}

	private fun saveAdded(items: Map<Int, Long>) = synchronized(addedFile) {
		if (token != null) addedFile.writeText(items.entries.joinToString("\n") { "${it.key} ${it.value}" })
	}

	private suspend fun authed(method: String, path: String, body: ByteArray? = null, type: String? = null): JsonElement? {
		val mine = token ?: throw TorBoxException("SIGNED_OUT")
		return try {
			call(Http.request(method, API + path, mapOf("Authorization" to "Bearer $mine"), body, type))
		} catch (e: TorBoxException) {
			// Access withdrawn on torbox.app: show "Connect" again instead of failing forever.
			if (e.code == "BAD_TOKEN" && token == mine) {
				app.thelauncher.account.SignedOut.byService(appContext, "torbox")
				forget()
			}
			throw e
		}
	}

	private fun call(reply: Pair<Int, String>): JsonElement? {
		val root = runCatching { Http.json.parseToJsonElement(reply.second) as? JsonObject }.getOrNull()
		if (reply.first in 200..299 && root?.str("success") == "true") return root["data"]
		val code = root?.str("error")?.takeIf { CODE.matches(it) } ?: "HTTP_${reply.first}"
		if (code != "DEVICE_CODE_NOT_USED") Diagnostics.count("torbox_error:$code")
		throw TorBoxException(code)
	}

	private fun files(element: JsonElement?): List<RemoteFile> = (element as? JsonArray).orEmpty().mapNotNull { f ->
		val o = f as? JsonObject ?: return@mapNotNull null
		RemoteFile(o.str("id")?.toIntOrNull() ?: return@mapNotNull null, o.str("name") ?: o.str("short_name") ?: return@mapNotNull null, o.str("size")?.toLongOrNull() ?: 0L)
	}

	private fun JsonElement?.obj() = this as? JsonObject
	private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
	private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

	companion object {
		private const val API = "https://api.torbox.app/v1/api"
		/** Short, so something the user adds on another device meanwhile is still recognised as theirs. */
		private const val ACCOUNT_MS = 120_000L
		private const val LINK_MS = 1_800_000L
		private val CODE = Regex("[A-Z_]{3,60}")
		val HASH = Regex("[0-9a-fA-F]{40}")
	}
}
