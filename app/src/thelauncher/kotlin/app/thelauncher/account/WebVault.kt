package app.thelauncher.account

import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.IOException

/**
 * Our server (account-worker/). The address and the proof go in a header: addresses of pages end up
 * in logs, headers don't. [ask]: method, path, headers, body → status and text.
 */
internal class WebVault(
	private val ask: suspend (String, String, Map<String, String>, String?) -> Pair<Int, String>,
) : Vault {
	constructor(server: String) : this({ method, path, headers, body ->
		Http.request(method, server + path, headers, body?.toByteArray(), body?.let { "application/json" })
	})

	private fun sign(keys: AccountKeys) = mapOf("Authorization" to "setl ${keys.address}.${keys.proof}")
	private fun json(text: String) = runCatching { Http.json.parseToJsonElement(text) as JsonObject }.getOrElse { throw IOException("Not our server") }
	private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull ?: throw IOException("Not our server")
	private fun failed(code: Int): Nothing = throw IOException("HTTP $code")

	override suspend fun get(keys: AccountKeys): Vault.Got {
		val (code, text) = ask("GET", "/v1/setup", sign(keys), null)
		return when (code) {
			200 -> json(text).let { found ->
				(found["moved"] as? JsonObject)?.let { notes ->
					Vault.Got.Moved(notes.mapNotNull { (tv, note) -> (note as? JsonPrimitive)?.contentOrNull?.let { tv to it } }.toMap())
				} ?: Vault.Got.Found((found["version"] as? JsonPrimitive)?.intOrNull ?: throw IOException("Not our server"), found.text("body"))
			}
			// Only our own "nothing here" counts. Any other 404 would make this TV leave the account.
			404 -> if (json(text).text("error") == "no setup") Vault.Got.Missing else failed(code)
			else -> failed(code)
		}
	}

	override suspend fun put(keys: AccountKeys, base: Int, body: String) =
		saved(ask("PUT", "/v1/setup", sign(keys), buildJsonObject { put("base", base); put("body", body) }.toString()).first)

	override suspend fun move(from: AccountKeys, base: Int, to: AccountKeys, body: String, notes: Map<String, String>) = saved(
		ask("POST", "/v1/move", sign(from), buildJsonObject {
			put("base", base); put("address", to.address); put("proof", to.proof); put("body", body)
			put("notes", buildJsonObject { notes.forEach { (tv, note) -> put(tv, note) } })
		}.toString()).first,
	)

	private fun saved(code: Int) = when (code) {
		200 -> Vault.Put.SAVED
		409 -> Vault.Put.CONFLICT
		else -> failed(code)
	}

	override suspend fun delete(keys: AccountKeys) {
		val (code, _) = ask("DELETE", "/v1/setup", sign(keys), null)
		if (code != 200) failed(code)
	}

	override suspend fun offer(keys: AccountKeys, lookup: String, sealed: String) {
		val (code, _) = ask("POST", "/v1/code", sign(keys), buildJsonObject { put("lookup", lookup); put("sealed", sealed) }.toString())
		if (code != 200) failed(code)
	}

	override suspend fun take(lookup: String): Vault.Taken {
		val (code, text) = ask("POST", "/v1/join", emptyMap(), buildJsonObject { put("lookup", lookup) }.toString())
		return when (code) {
			200 -> Vault.Taken.Found(json(text).text("sealed"))
			410 -> Vault.Taken.TooOld
			404 -> if (json(text).text("error") == "no code") Vault.Taken.Unknown else failed(code)
			else -> failed(code)
		}
	}
}
