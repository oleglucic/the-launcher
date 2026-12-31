package app.thelauncher.settings

import app.thelauncher.designsystem.L10n
import app.thelauncher.diag.Reports
import app.thelauncher.dock.DockStore
import app.thelauncher.home.Repos
import app.thelauncher.lock.PinLock
import app.thelauncher.progress.SimklState
import app.thelauncher.screensaver.PhotoRepository
import app.thelauncher.stream.BadgePack
import app.thelauncher.stream.Torznab
import app.thelauncher.update.UpdateLook
import app.thelauncher.update.Updater
import nl.ndat.tvlauncher.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
 * What the phone page (assets/phone.html) talks to. One change at a time, for
 * the person who is on the TV now and nobody else. Keys and addresses go in and never come out: of a
 * key only that it's there, of a source its server and a name for removing it.
 *
 *   GET  /api/v2/settings  everything the page shows, asked again every few seconds while it's open
 *   POST /api/v2/setting   {key, value}; an empty value: as it usually is
 *   GET  /api/v2/names     what the sources call themselves and their lists: this asks each of them
 *   POST /api/v2/source    {add: address} or {remove | rest | use | earlier: id} or {choose: id, names: "A|B"}
 *   POST /api/v2/person    {rename: name}, {add: name, me: name of who was alone}, {remove: id} or {use: id}
 *   GET  /api/v2/picture   what stands on Home, for the TV in the picture
 *   POST /api/v2/tv        {pin: four digits, or empty}, {reports: on | off} or {update: look}
 *   POST /api/v2/trouble   the page itself broke; only counted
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
				"GET names" -> 200 to names()
				"POST source" -> 200 to source(asked)
				"GET picture" -> 200 to picture()
				"POST tv" -> 200 to tv(asked)
				"POST trouble" -> 200 to done.also { Diagnostics.count("phone_trouble") }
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
			put("lang", if (L10n.serbian) "sr" else "en")
			put("version", BuildConfig.VERSION_NAME)
			put("guest", people.isGuest)
			// Of the others the name, nothing else.
			put("now", people.now)
			put("people", buildJsonArray { people.all.forEach { p -> add(buildJsonObject { put("id", p.id); put("name", p.name) }) } })
			put("settings", describe { key ->
				when (key) { // these have a usual value that the table doesn't know
					"screensaver_sources" -> config.screensaverSources.joinToString(",")
					"screensaver_seconds" -> config.screensaverSeconds.toString()
					"play_button" -> config.playButton
					else -> config.text(key)
				}
			})
			put("sources", buildJsonArray {
				sources().all.forEach { s ->
					add(buildJsonObject {
						put("id", s.id)
						put("host", hostOf(s.address))
						put("gives", buildJsonArray { s.gives.forEach { add(it) } })
						put("names", buildJsonArray { s.names.forEach { add(it) } })
						put("resting", s.resting)
					})
				}
			})
			put("services", buildJsonObject {
				put("torbox", Repos.torBox(context).signedIn)
				put("simkl", Repos.simkl(context).state.value.let { it is SimklState.SignedIn })
				Repos.spotify(context).let { if (it.available) put("spotify", it.connected.value) }
			})
			val location = Repos.weather(context).location
			location.current()?.let { put("place", it.name); put("place_auto", location.manual() == null) }
			put("pin", PinLock.isSet(context))
			if (Reports.available) put("reports", Reports.enabled(context))
			put("update", updater.shown().let { now ->
				buildJsonObject {
					put("look", now.name)
					((now as? UpdateLook.Ready)?.version ?: (now as? UpdateLook.Getting)?.version)?.let { put("version", it) }
					put("asks", updater.promptNeeded)
				}
			})
		}
	}

	private val updater = Updater(context)
	private fun sources() = SourceList.read(config::text)

	/** The title Home opens with, the weather, the apps below and a screensaver photo. The phone gets pictures only from places whose addresses hold no keys. */
	private suspend fun picture(): JsonObject = withContext(Dispatchers.IO) {
		val title = Repos.hero(context).items.value.firstOrNull { open(it.backdropUrl) != null }
		val weather = Repos.weather(context).weather.value
		val photo = PhotoRepository(context).cached().firstOrNull { it.source in config.screensaverSources && open(it.url) != null }
		buildJsonObject {
			title?.let {
				put("title", it.title)
				put("back", open(it.backdropUrl))
				put("logo", open(it.logoUrl))
				put("meta", listOfNotNull(it.genres.firstOrNull(), it.runtime, it.rating?.let { r -> "★ $r" }).joinToString("   "))
				put("text", it.description?.take(200))
			}
			weather?.let { put("degrees", it.temperature); put("sky", it.condition) }
			photo?.let { put("photo", open(it.url)); put("caption", it.caption.take(80)); put("credit", it.credit?.take(60)) }
			put("apps", buildJsonArray {
				DockStore(context).load().orEmpty().filter { '.' in it && ':' !in it }.mapNotNull { pkg ->
					runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)) }.toString() }.getOrNull()
				}.take(5).forEach { add(L10n.toLatin(it)) }
			})
		}
	}

	private suspend fun tv(asked: JsonObject): JsonObject {
		val pin = asked.text("pin")
		val reports = asked.text("reports")
		when {
			pin != null -> if (pin.isEmpty()) PinLock.clear(context) else if (PIN.matches(pin)) PinLock.set(context, pin) else throw No("not_possible")
			reports != null -> if (Reports.available) Reports.setEnabled(context, reports == "on") else throw No("not_possible")
			asked.text("update") != null -> { Diagnostics.count("update_asked_phone"); updater.askNow(); return done }
			else -> throw No("bad_request")
		}
		changed()
		return done
	}

	private suspend fun set(asked: JsonObject): JsonObject {
		val (key, value) = checked(asked.text("key"), asked.text("value")) ?: throw No("not_possible")
		if (key == "badges_url" && value != null) {
			val pictures = try { BadgePack.check(context, value) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw No("cant_be_read") }
			if (pictures == 0) throw No("gives_nothing")
		}
		config.put(mapOf(key to value))
		Diagnostics.count("phone_set")
		Diagnostics.count("setting:$key")
		changed()
		return done
	}

	private suspend fun source(asked: JsonObject): JsonObject {
		val before = sources()
		val id = listOf("remove", "rest", "use", "earlier", "choose").firstNotNullOfOrNull { asked.text(it) }
		if (id != null) {
			val after = when {
				"remove" in asked -> before.remove(id)
				"rest" in asked -> before.rest(id) ?: throw No("too_many")
				"use" in asked -> before.use(id) ?: throw No("too_many")
				"earlier" in asked -> before.earlier(id)
				else -> before.choose(id, SourceList.names(asked.text("names").orEmpty() + "|"))
			}
			return keep(before, after)
		}
		val address = SettingsTable["catalog_url"]?.clean(asked.text("add")?.ifEmpty { null } ?: throw No("bad_request")) ?: throw No("not_an_address")
		val about = try { ask(address) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw No("cant_be_read") }
		if (about.gives.isEmpty()) throw No("gives_nothing")
		val new = Source(address, about.gives.toSet(), names = before.find(idOf(address))?.names.orEmpty())
		keep(before, before.add(new) ?: throw No("too_many"))
		Diagnostics.count("phone_source_added")
		about.gives.forEach { Diagnostics.count("phone_source_gives:$it") }
		return buildJsonObject {
			put("ok", true)
			put("id", new.id)
			put("name", about.name)
			put("gives", buildJsonArray { about.gives.forEach { add(it) } })
		}
	}

	private suspend fun keep(before: SourceList, after: SourceList): JsonObject {
		after.changes(before).takeIf { it.isNotEmpty() }?.let { config.put(it); changed() }
		return done
	}

	/** What a source says about itself. */
	private class About(val name: String?, val gives: List<String>, val lists: List<Pair<String, String>>)

	private suspend fun ask(address: String): About {
		if (Torznab.isAddress(address)) return About(Torznab.serverName(Http.get(Torznab.capabilities(address), timeoutMs = 8_000)), listOf(SourceList.FILMS), emptyList())
		val manifest = Http.json.parseToJsonElement(Http.get(address, timeoutMs = 8_000)) as JsonObject
		return About(manifest.text("name")?.take(80)?.ifEmpty { null }, gives(manifest), lists(manifest))
	}

	/** Asked by the TV: the phone gets names, never the address. */
	private suspend fun names(): JsonObject = coroutineScope {
		val found = sources().all.map { s -> async { s to runCatching { ask(s.address) }.onFailure { if (it is CancellationException) throw it }.getOrNull() } }.awaitAll()
		buildJsonObject {
			found.forEach { (source, about) ->
				put(source.id, buildJsonObject {
					put("answers", about != null)
					about?.name?.let { put("name", it) }
					put("lists", buildJsonArray { about?.lists.orEmpty().forEach { (name, type) -> add(buildJsonObject { put("name", name); put("type", type) }) } })
				})
			}
		}
	}

	/** Their own things; of somebody else only that they are there, or go. */
	private suspend fun person(asked: JsonObject): JsonObject {
		val people = Profiles.list(context)
		if (people.isGuest) throw No("guest")
		val rename = asked.text("rename")
		val add = asked.text("add")
		val remove = asked.text("remove")
		val use = asked.text("use")
		when {
			rename != null -> if (!Profiles.rename(context, people.now, rename)) throw No("name")
			add != null -> {
				if (people.all.size >= ProfileList.MAX) throw No("too_many")
				val me = asked.text("me")
				val id = (if (me != null) Profiles.addBeside(context, me, add) else Profiles.add(context, add)) ?: throw No("name")
				changed()
				return buildJsonObject { put("ok", true); put("id", id) }
			}
			remove != null -> {
				if (people.remove(remove) == null) throw No(if (remove == people.now) "in_use" else "not_found")
				if (!Profiles.remove(context, remove)) throw No("not_possible")
			}
			use != null -> {
				if (people.use(use) == null || use == people.now || use == ProfileList.GUEST) throw No("not_possible")
				Diagnostics.count("phone_change")
				// The answer first: the change ends the app, and this page with it.
				outside.launch { delay(ANSWER_MS); Profiles.use(context, use) }
				return done
			}
			else -> throw No("bad_request")
		}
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

		private val PIN = Regex("[0-9]{4}")
		private const val ANSWER_MS = 700L
		/** The settings close when the person changes; this has to go on. */
		private val outside = CoroutineScope(SupervisorJob() + Dispatchers.Default)

		/** Where pictures come from without anyone's key in the address. */
		private val OPEN = setOf("image.tmdb.org", "images.metahub.space", "www.bing.com", "upload.wikimedia.org", "images.unsplash.com")
		internal fun open(address: String?): String? = address?.takeIf { it.startsWith("https://") && hostOf(it) in OPEN }

		private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()
		private fun lines(text: String?): List<String> = text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }

		/** Enough to say which one is meant; the address can't be read from it. */
		internal fun idOf(address: String): String = java.security.MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

		/** Only the server's name: what follows it, and what stands before an @, can hold a key. */
		private fun hostOf(address: String): String = runCatching { java.net.URI(address.substringBefore('|').trim()).host }.getOrNull().orEmpty()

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
			if (setting.key in SourceList.KEYS) return null
			val clean = setting.clean(value ?: return null) ?: return null
			return setting.key to clean.ifEmpty { null }
		}

		/** From a source's own description of itself. */
		internal fun gives(manifest: JsonObject): List<String> {
			val offers = (manifest["resources"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("name") ?: it).let { n -> (n as? JsonPrimitive)?.contentOrNull } }
			return listOfNotNull(SourceList.FILMS.takeIf { "stream" in offers }, SourceList.LISTS.takeIf { lists(manifest).isNotEmpty() }, SourceList.SUBTITLES.takeIf { "subtitles" in offers })
		}

		/** Name and type. A list that must be searched can't stand on Home. */
		internal fun lists(manifest: JsonObject): List<Pair<String, String>> = (manifest["catalogs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { c ->
			(c["extraRequired"] as? JsonArray).isNullOrEmpty() &&
				(c["extra"] as? JsonArray).orEmpty().none { ((it as? JsonObject)?.get("isRequired") as? JsonPrimitive)?.contentOrNull == "true" }
		}.map { it.text("name").orEmpty() to it.text("type").orEmpty() }
	}
}
