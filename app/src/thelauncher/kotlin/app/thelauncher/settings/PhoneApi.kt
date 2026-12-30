package app.thelauncher.settings

import android.content.Context
import app.thelauncher.account.Account
import app.thelauncher.account.AccountHere
import app.thelauncher.config.LauncherConfig
import app.thelauncher.config.Secrecy
import app.thelauncher.config.SettingsTable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import app.thelauncher.profile.ProfileList
import app.thelauncher.profile.Profiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * What the new phone page talks to (the page itself waits for its design). One change at a time, for
 * the person who is on the TV now and nobody else. Keys and addresses go in and never come out: of a
 * key only that it's there, of a source its server and a name for removing it.
 *
 *   GET  /api/v2/settings
 *   POST /api/v2/setting   {key, value}; an empty value: as it usually is
 *   POST /api/v2/source    {add: address} or {remove: id, from: kind}
 *   POST /api/v2/person    {rename: name} or {add: name}
 *   GET  /api/v2/account
 *   POST /api/v2/account   {do: on | code | join | keys | rename | remove | leave | delete, …}
 */
internal class PhoneApi(private val context: Context, private val scope: CoroutineScope, private val changed: suspend () -> Unit) {
	class No(val why: String) : Exception(why)
	private val config = LauncherConfig(context)

	/** null: not a request for this. Every "no" is a short word that the page has a sentence for. */
	suspend fun answer(method: String, path: String, body: String): Pair<Int, JsonObject>? {
		if (!path.startsWith(ROOT)) return null
		return try {
			val asked = if (method == "POST") runCatching { Http.json.parseToJsonElement(body) as JsonObject }.getOrElse { throw No("bad_request") } else JsonObject(emptyMap())
			when ("$method ${path.removePrefix(ROOT)}") {
				"GET settings" -> 200 to settings()
				"POST setting" -> 200 to set(asked)
				"POST source" -> 200 to source(asked)
				"POST person" -> 200 to person(asked)
				"GET account" -> 200 to account()
				"POST account" -> 200 to account(asked)
				else -> 404 to no("not_found")
			}
		} catch (e: No) {
			400 to no(e.why)
		} catch (e: java.io.IOException) {
			// Its text can hold an address.
			502 to no("no_answer")
		}
	}

	private fun no(why: String) = buildJsonObject { put("error", why) }
	private val done = buildJsonObject { put("ok", true) }

	private fun settings(): JsonObject {
		val people = Profiles.list(context)
		return buildJsonObject {
			put("tv", AccountHere.tvName(context))
			// With one person there is nobody to tell apart.
			if (people.all.size > 1) put("person", people.all.firstOrNull { it.id == people.now }?.name.orEmpty())
			put("guest", people.isGuest)
			put("settings", describe(config::text))
		}
	}

	private suspend fun set(asked: JsonObject): JsonObject {
		val (key, value) = checked(asked.text("key"), asked.text("value")) ?: throw No("not_possible")
		config.put(mapOf(key to value))
		Diagnostics.count("phone_set")
		changed()
		return done
	}

	private suspend fun source(asked: JsonObject): JsonObject {
		asked.text("remove")?.let { id ->
			val from = asked.text("from")?.takeIf { it in KINDS.values } ?: throw No("bad_request")
			val left = lines(config.text(from)).filter { idOf(it) != id }
			config.put(mapOf(from to left.joinToString("\n").ifEmpty { null }))
			changed()
			return done
		}
		// Stremio's "install" links start with stremio://; it's the same address.
		val address = asked.text("add")?.replace(Regex("^stremio://"), "https://") ?: throw No("bad_request")
		if (!address.startsWith("https://") || address.any { it.isWhitespace() }) throw No("not_an_address")
		val manifest = runCatching { Http.json.parseToJsonElement(Http.get(address, timeoutMs = 8_000)) as JsonObject }
			.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; throw No("cant_be_read") }
		val gives = gives(manifest)
		if (gives.isEmpty()) throw No("gives_nothing")
		val new = gives.associate { kind ->
			val key = KINDS.getValue(kind)
			val all = (lines(config.text(key)) + address).distinct()
			if (all.size > SettingsTable.MAX_ADDONS) throw No("too_many")
			key to (SettingsTable[key]?.clean(all.joinToString("\n")) ?: throw No("not_an_address"))
		}
		config.put(new)
		Diagnostics.count("phone_source_added")
		changed()
		return buildJsonObject { put("ok", true); put("gives", buildJsonArray { gives.forEach { add(it) } }) }
	}

	/** Their own name, or somebody new. Who is on the TV is changed on the TV. */
	private suspend fun person(asked: JsonObject): JsonObject {
		val people = Profiles.list(context)
		if (people.isGuest) throw No("guest")
		asked.text("rename")?.let { if (!Profiles.rename(context, people.now, it)) throw No("name") }
			?: asked.text("add")?.let {
				if (people.all.size >= ProfileList.MAX) throw No("too_many")
				Profiles.add(context, it) ?: throw No("name")
			} ?: throw No("bad_request")
		changed()
		return done
	}

	// ---- The account ----

	private fun account(): JsonObject {
		val account = AccountHere.of(context)
		return buildJsonObject {
			put("possible", account != null)
			put("on", account?.on == true)
			if (account?.on != true) return@buildJsonObject
			put("keys", account.withKeys)
			put("saved_at", account.savedAt)
			put("tvs", buildJsonArray {
				account.tvs().entries.sortedBy { it.key != account.thisTv }.forEach { (id, tv) ->
					add(buildJsonObject { put("id", id); put("name", tv.name); put("seen", tv.seen); put("this", id == account.thisTv) })
				}
			})
		}
	}

	private suspend fun account(asked: JsonObject): JsonObject {
		val account = AccountHere.of(context) ?: throw No("not_possible")
		val what = asked.text("do")
		if (what != "on" && what != "join" && !account.on) throw No("off")
		Diagnostics.count("account_do:" + if (what in DO) what else "other")
		when (what) {
			"on" -> {
				if (account.on) throw No("already_on")
				AccountHere.turnOn(context, account, withKeys = asked.text("keys") == "true")
			}
			"code" -> {
				// The setup has to be there before anyone can be brought to it.
				if (account.savedAt == 0L) account.sync()
				val code = AccountHere.timed("account_code_ms") { account.code() }
				return buildJsonObject { put("code", code.shown); put("seconds", 600) }
			}
			"join" -> when (AccountHere.join(context, asked.text("code").orEmpty(), asked.text("name"), scope)) {
				AccountHere.Join.WRONG -> throw No("wrong_code")
				AccountHere.Join.TOO_OLD -> throw No("old_code")
				AccountHere.Join.NAME -> throw No("name")
				AccountHere.Join.TOO_MANY -> throw No("too_many")
				AccountHere.Join.HERE -> Unit
				AccountHere.Join.NEW_PERSON -> return buildJsonObject { put("ok", true); put("new_person", true) }
			}
			"keys" -> { account.shareKeys(asked.text("value") == "true"); AccountHere.sync(account) }
			"rename" -> {
				val name = asked.text("name")?.takeIf { it.length <= 24 } ?: throw No("name")
				account.rename(asked.text("tv") ?: throw No("bad_request"), name)
				AccountHere.sync(account)
			}
			"remove" -> if (account.remove(asked.text("tv") ?: throw No("bad_request")) == Account.Result.BUSY) throw No("busy")
			"leave" -> account.leave(anyway = asked.text("anyway") == "true")
			"delete" -> account.deleteOnline()
			else -> throw No("bad_request")
		}
		changed()
		return account()
	}

	companion object {
		const val ROOT = "/api/v2/"
		private val DO = setOf("on", "code", "join", "keys", "rename", "remove", "leave", "delete")

		/** What a source can give, and where it's kept. One source can give more than one. */
		val KINDS = mapOf("films" to "stream_addons", "lists" to "extra_addons", "subtitles" to "subtitle_addons")

		private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()
		private fun lines(text: String?): List<String> = text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }

		/** Enough to say which one is meant; the address can't be read from it. */
		internal fun idOf(address: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

		/** Only the server's name: what follows it, and what stands before an @, can hold a key. */
		private fun hostOf(address: String): String = runCatching { java.net.URI(address).host }.getOrNull().orEmpty()

		/** Every setting a person can change, with what it can be. */
		internal fun describe(stored: (String) -> String?): JsonObject = buildJsonObject {
			SettingsTable.ALL.filter { it.forUser }.forEach { s ->
				val now = stored(s.key)?.takeIf { it.isNotBlank() }
				put(s.key, buildJsonObject {
					when (s.secrecy) {
						Secrecy.KEY -> put("set", now != null)
						Secrecy.ADDRESS -> put("items", buildJsonArray {
							// A badge pack can be its whole text instead of an address.
							if (now?.startsWith("{") == true) add(buildJsonObject { put("id", idOf(now)); put("host", "") })
							else lines(now).forEach { add(buildJsonObject { put("id", idOf(it)); put("host", hostOf(it)) }) }
						})
						Secrecy.NONE -> {
							put("value", now ?: s.values?.first().orEmpty())
							s.values?.let { all -> put("values", buildJsonArray { all.forEach { add(it) } }) }
						}
					}
				})
			}
		}

		/** As it is to be stored; null: there is no such setting, or it can't be that. */
		internal fun checked(key: String?, value: String?): Pair<String, String?>? {
			val setting = key?.let { SettingsTable[it] }?.takeIf { it.forUser } ?: return null
			// Several addresses in one: those go through "source", one by one.
			if (setting.key in KINDS.values && !value.isNullOrEmpty()) return null
			val clean = setting.clean(value ?: return null) ?: return null
			return setting.key to clean.ifEmpty { null }
		}

		/** From a source's own description of itself. */
		internal fun gives(manifest: JsonObject): List<String> {
			val offers = (manifest["resources"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("name") ?: it).let { n -> (n as? JsonPrimitive)?.contentOrNull } }
			// A list that must be searched can't stand on Home.
			val lists = (manifest["catalogs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.any { c ->
				(c["extraRequired"] as? JsonArray).isNullOrEmpty() &&
					(c["extra"] as? JsonArray).orEmpty().none { ((it as? JsonObject)?.get("isRequired") as? JsonPrimitive)?.contentOrNull == "true" }
			}
			return listOfNotNull("films".takeIf { "stream" in offers }, "lists".takeIf { lists }, "subtitles".takeIf { "subtitles" in offers })
		}
	}
}
