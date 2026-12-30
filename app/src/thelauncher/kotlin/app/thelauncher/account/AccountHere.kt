package app.thelauncher.account

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.config.Secrecy
import app.thelauncher.config.SettingsTable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import app.thelauncher.profile.ProfileList
import app.thelauncher.profile.Profiles
import app.thelauncher.progress.HiddenProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import nl.ndat.tvlauncher.BuildConfig
import java.io.File

/** The things of the person whose turn it is: what a saved setup has too, without the dock and hidden apps (other TVs have other apps). */
internal class MyBelongings(private val context: Context) : Belongings {
	private val config = LauncherConfig(context)
	private val location get() = Profiles.prefs(context, "location")

	private fun setting(key: String) = SettingsTable[key]?.takeIf { s -> s in SettingsTable.copied(withKeys = true) }

	override fun knows(key: String) = key == TORBOX || key == SIMKL || key == WEATHER || key.startsWith(HIDDEN) || setting(key) != null
	override fun secret(key: String) = key == TORBOX || key == SIMKL || setting(key)?.secrecy == Secrecy.KEY
	override fun lost(key: String) = SignedOut.lost(context, key)

	/** Simkl's sign-in gets a new access token every week on each TV; it's still the same one. */
	override fun same(key: String, a: String?, b: String?): Boolean =
		a == b || key == SIMKL && a != null && b != null && refresh(a).let { it != null && it == refresh(b) }

	private fun refresh(text: String): String? = json(text)?.get("refresh_token")?.let { (it as? JsonPrimitive)?.contentOrNull }
	private fun json(text: String): JsonObject? = runCatching { Http.json.parseToJsonElement(text) as? JsonObject }.getOrNull()

	override suspend fun read(): Map<String, String> = withContext(Dispatchers.IO) {
		buildMap {
			// Nothing stored and an empty value mean the same.
			SettingsTable.copied(withKeys = true).forEach { s -> config.text(s.key)?.takeIf { it.isNotBlank() }?.let { put(s.key, it) } }
			HiddenProgress.hiddenShows(context).forEach { put(HIDDEN + it, "1") }
			location.getString("manual", null)?.let { put(WEATHER, it) }
			Repos.torBox(context).handOver()?.let { put(TORBOX, it) }
			Repos.simkl(context).handOver()?.let { put(SIMKL, it.toString()) }
		}
	}

	override suspend fun write(changes: Map<String, Change>): Set<String> = withContext(Dispatchers.IO) {
		val current = read()
		val refused = mutableSetOf<String>()
		val settings = mutableMapOf<String, String?>()
		changes.filter { (key, c) -> same(key, current[key], c.from) }.forEach { (key, c) ->
			val to = c.to
			val fits = when {
				key == TORBOX -> if (to == null) { Repos.torBox(context).signOut(); true } else Repos.torBox(context).takeOver(to)
				key == SIMKL -> if (to == null) { Repos.simkl(context).signOut(); true } else json(to)?.let { Repos.simkl(context).takeOver(it) } == true
				key == WEATHER -> weather(to)
				key.startsWith(HIDDEN) -> {
					val title = key.removePrefix(HIDDEN)
					if (to == null) HiddenProgress.showAgain(context, title) else HiddenProgress.hideTitle(context, title)
					true
				}
				to == null -> { settings[key] = null; true }
				else -> setting(key)?.clean(to)?.also { settings[key] = it } != null
			}
			if (!fits) refused += key
		}
		if (settings.isNotEmpty()) config.put(settings)
		refused
	}

	private fun weather(place: String?): Boolean {
		val fits = place == null || runCatching { Http.json.decodeFromString(app.thelauncher.weather.Place.serializer(), place) }.isSuccess
		if (fits) location.edit { if (place == null) remove("manual") else putString("manual", place) }
		return fits
	}

	companion object {
		const val TORBOX = "torbox"
		const val SIMKL = "simkl"
		const val WEATHER = "weather_place"
		const val HIDDEN = "hidden_show:"
	}
}

/** Which sign-ins a service ended by itself. The person didn't ask for it, so their other TVs stay signed in. */
object SignedOut {
	private const val PREFS = "account"
	private fun prefs(context: Context) = Profiles.prefs(context, PREFS)
	fun byService(context: Context, key: String) = prefs(context).edit { putBoolean("lost:$key", true) }
	/** Signed in or out by the person. The time is there so that the account hears of it at once. */
	fun byHand(context: Context, key: String) = prefs(context).edit { remove("lost:$key"); putLong("at:$key", System.currentTimeMillis()) }
	fun lost(context: Context, key: String) = prefs(context).getBoolean("lost:$key", false)
}

/** In one file without a backup: Android's cloud must not get the id. */
internal class AccountFile(private val file: File) : AccountStore {
	private var loaded = false
	private var state: AccountState? = null

	@Synchronized override fun read(): AccountState? {
		if (!loaded) {
			state = if (file.exists()) AccountState.fromText(file.readText()) else null
			loaded = true
		}
		return state
	}

	/** Whole or not at all: half a file would be a lost account. */
	@Synchronized override fun write(state: AccountState?) {
		if (state == null) file.delete() else {
			val new = File(file.path + ".new")
			new.outputStream().use { it.write(state.toText().toByteArray()); it.fd.sync() }
			check(new.renameTo(file)) { "Not saved" }
		}
		this.state = state
		loaded = true
	}
}

/**
 * The account of the person whose turn it is. Off, it does nothing: no listener, no request. On, it
 * looks when Home comes back (at most every [LOOK_MS]) and a few seconds after a change here.
 */
object AccountHere {
	private const val LOOK_MS = 15 * 60_000L
	private const val SETTLE_MS = 5_000L
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	@Volatile private var account: Account? = null
	private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
	private var waiting: Job? = null
	private var lookedAt = 0L

	private fun vault(): Vault? = BuildConfig.ACCOUNT_URL.trimEnd('/').takeIf { it.startsWith("https://") }?.let { WebVault(it) }

	/** null: this build has no server, or a guest is here. */
	fun of(context: Context): Account? {
		account?.let { return it }
		val c = context.applicationContext
		if (Profiles.now(c) == ProfileList.GUEST) return null
		val vault = vault() ?: return null
		return synchronized(this) { account ?: Account(vault, AccountFile(Profiles.file(c, "account")), MyBelongings(c)).also { account = it } }
	}

	/** From Home, each time it comes back. */
	fun look(context: Context) {
		val c = context.applicationContext
		scope.launch {
			val account = of(c)?.takeIf { it.on } ?: return@launch
			watch(c)
			val now = android.os.SystemClock.elapsedRealtime()
			if (lookedAt == 0L || now - lookedAt > LOOK_MS) sync(account)
		}
	}

	/** While it's on: what changes here is remembered at once and sent a little later. */
	fun watch(context: Context) = synchronized(this) {
		if (listener != null) return@synchronized
		val c = context.applicationContext
		val new = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changed(c) }
		listener = new
		LauncherConfig(c).listen(new)
		listOf("hidden_progress", "location", "simkl", "account").forEach { Profiles.prefs(c, it).registerOnSharedPreferenceChangeListener(new) }
	}

	private fun changed(context: Context) = synchronized(this) {
		waiting?.cancel()
		waiting = scope.launch {
			delay(SETTLE_MS)
			val account = of(context)?.takeIf { it.on } ?: return@launch
			// From here on it finishes: half a look is worse than one too many.
			scope.launch { runCatching { account.note() }.onFailure { Diagnostics.count("account_note_fail") }; sync(account) }
		}
	}

	/** null: it didn't work, and is tried again at the next look or change. */
	suspend fun sync(account: Account): Account.Result? {
		val start = android.os.SystemClock.elapsedRealtime()
		return runCatching { account.sync() }
			.onSuccess {
				lookedAt = start
				Diagnostics.count("account_sync:" + it.name.lowercase())
				Diagnostics.timing("account_sync_ms", android.os.SystemClock.elapsedRealtime() - start)
			}
			.onFailure { e ->
				if (e is kotlinx.coroutines.CancellationException) throw e
				// Only the kind: a text could quote an address.
				Diagnostics.count("account_sync_fail:" + if (e is java.io.IOException) "net" else e.javaClass.simpleName)
			}
			.getOrNull()
	}

	/** Counts how long the slow part takes on a weak TV. */
	internal suspend fun <T> timed(name: String, what: suspend () -> T): T {
		val start = android.os.SystemClock.elapsedRealtime()
		return withContext(Dispatchers.Default) { what() }.also { Diagnostics.timing(name, android.os.SystemClock.elapsedRealtime() - start) }
	}

	suspend fun turnOn(context: Context, account: Account, withKeys: Boolean) {
		account.start(tvName(context), withKeys = withKeys)
		watch(context)
		sync(account)
	}

	enum class Join { WRONG, TOO_OLD, NAME, TOO_MANY, HERE, NEW_PERSON }

	/**
	 * Brings a person to this TV. Nothing of anyone here is replaced: when the one on the TV has a setup
	 * already, a new person called [name] is added and the TV changes to them.
	 */
	suspend fun join(context: Context, typed: String, name: String?, scope: CoroutineScope): Join {
		val c = context.applicationContext
		val vault = vault() ?: return Join.WRONG
		val people = Profiles.list(c)
		val mine = of(c) ?: return Join.WRONG
		val empty = !mine.on && MyBelongings(c).read().isEmpty()
		// Asked before the code is used up: it works only once.
		if (!empty) {
			if (people.all.size >= ProfileList.MAX) return Join.TOO_MANY
			if (name == null || people.add("ffffffff", name) == null) return Join.NAME
		}
		val keys = when (val opened = timed("account_code_ms") { Account.open(vault, typed) }) {
			is Account.Joined.Ready -> opened.keys
			Account.Joined.TooOld -> return Join.TOO_OLD
			Account.Joined.Wrong -> return Join.WRONG
		}
		if (empty) {
			mine.start(tvName(c), keys)
			watch(c)
			sync(mine)
			Diagnostics.count("account_joined:here")
			return Join.HERE
		}
		val id = Profiles.add(c, name!!) ?: return Join.NAME
		// Theirs only: the setup comes when they are the one on the TV.
		Account(vault, AccountFile(Profiles.file(c, "account", id)), MyBelongings(c)).start(tvName(c), keys)
		Diagnostics.count("account_joined:new")
		// After the phone has its answer: this ends the app.
		scope.launch { delay(1_000); Profiles.use(c, id) }
		return Join.NEW_PERSON
	}

	fun tvName(context: Context): String =
		(android.provider.Settings.Global.getString(context.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL).take(24)
}
