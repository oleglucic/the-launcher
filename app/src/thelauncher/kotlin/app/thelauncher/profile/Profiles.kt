package app.thelauncher.profile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Process
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.HomeActivity
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.File

/** One of the people who use this TV. */
@Serializable
data class Profile(val id: String, val name: String = "")

/**
 * The people of this TV and whose turn it is. The first one is always there and has the empty id,
 * so everything saved before there were profiles is theirs. Every change gives a new list, or null
 * when it can't be.
 */
@Serializable
data class ProfileList(
	val all: List<Profile> = listOf(Profile(FIRST)),
	val now: String = FIRST,
	/** Removed, with something of theirs maybe still on the TV. */
	val gone: List<String> = emptyList(),
) {
	val isGuest: Boolean get() = now == GUEST

	/** What was read may have been cut short or come from a newer version. */
	fun repaired(): ProfileList {
		val people = (if (all.any { it.id == FIRST }) all else listOf(Profile(FIRST)) + all).filter { it.id == FIRST || ID.matches(it.id) }.distinctBy { it.id }
		return copy(all = people, now = now.takeIf { n -> n == GUEST || people.any { it.id == n } } ?: FIRST, gone = gone.filter { g -> g == GUEST && now != GUEST || ID.matches(g) && people.none { it.id == g } })
	}

	fun add(id: String, name: String): ProfileList? {
		val clean = name(name, except = null) ?: return null
		if (all.size >= MAX || !ID.matches(id) || all.any { it.id == id } || id in gone) return null
		return copy(all = all + Profile(id, clean))
	}

	fun rename(id: String, name: String): ProfileList? {
		val clean = name(name, except = id) ?: return null
		return if (all.none { it.id == id }) null else copy(all = all.map { if (it.id == id) it.copy(name = clean) else it })
	}

	/** What a guest leaves behind is removed as soon as someone else comes. */
	fun use(id: String): ProfileList? = when {
		id == GUEST -> copy(now = id, gone = gone - GUEST)
		all.none { it.id == id } -> null
		else -> copy(now = id, gone = if (isGuest) (gone - GUEST) + GUEST else gone)
	}

	/** Not the first, and not the one in use. */
	fun remove(id: String): ProfileList? =
		if (id == FIRST || id == now || all.none { it.id == id }) null else copy(all = all.filter { it.id != id }, gone = gone + id)

	fun swept(id: String): ProfileList = copy(gone = gone - id)

	/** A name as it's kept; null when it can't be one, or someone here has it. */
	private fun name(text: String, except: String?): String? {
		val clean = text.replace(Regex("\\s+"), " ").trim()
		return clean.takeIf { it.isNotEmpty() && it.length <= LONGEST_NAME && all.none { p -> p.id != except && p.name.equals(it, ignoreCase = true) } }
	}

	companion object {
		const val FIRST = ""
		/** Always possible, never in the list: an empty setl that remembers nothing. */
		const val GUEST = "guest"
		const val MAX = 6
		const val LONGEST_NAME = 20
		private val ID = Regex("[0-9a-f]{8}")
	}
}

/**
 * Where each person's things are kept. Everything personal asks here for its preferences and
 * files: the first profile has the names from before there were profiles, others have their own.
 *
 * Nearly everything is a person's: sources, sign-ins, keys, lists, the look. The TV itself has only
 * what depends on its screen, inputs and remote, its updates and its reports.
 *
 * [use] starts the app again: what one person has in memory must never reach the next.
 */
object Profiles {
	private const val PREFS = "profiles"
	private const val KEY = "saved"
	private const val KEY_SINCE = "changing_since"

	/** Preferences that belong to a person. Of "config" the keys that SettingsTable says are theirs. */
	val PERSON_PREFS = setOf(
		"config", "simkl", "hero", "spotify", "hidden_progress", "kept_at", "hero_taste", "dock", "hidden_apps", "home_badges",
		"location", "weather", "screensaver_photos", "screensaver_seen", "account",
	)

	/** This TV's, whoever sits in front of it. "streams": only how fast the line is. */
	val TV_PREFS = setOf("profiles", "arrive", "streams", "updater", "reports", "lock", "crash_guard")

	/** A person's files (and one folder, "streams"), and whether Android may back them up. */
	val PERSON_FILES = mapOf(
		"account" to false, "torbox_token" to false, "torbox_added" to false, "streams" to false,
		"watch_history.json" to false, "progress_outbox.json" to false, "preparing.json" to false,
		"hero_catalog.json" to true, "simkl_progress.json" to true, "simkl_library.json" to true, "simkl_ratings.json" to true,
		"simkl_watchlist.json" to true, "simkl_seen.json" to true, "tmdb_cache.json" to true, "translations.json" to true,
		"badges.json" to true, "screensaver_photos_v3.json" to true,
	)

	@Volatile private var saved: ProfileList? = null

	private fun own(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

	fun list(context: Context): ProfileList = saved ?: synchronized(this) {
		saved ?: read(own(context).getString(KEY, null)).also {
			// Before anything of theirs is read. A guest starts empty every time the app does, so it can't be forgotten.
			if (it.isGuest) wipe(context, ProfileList.GUEST)
			saved = it
		}
	}

	internal fun read(text: String?): ProfileList =
		text?.let { runCatching { Http.json.decodeFromString(ProfileList.serializer(), it) }.getOrNull() }?.repaired() ?: ProfileList()

	/** Whose turn it is. Stays the same as long as the process lives. */
	fun now(context: Context): String = list(context).now

	fun isFirst(context: Context): Boolean = now(context) == ProfileList.FIRST

	/** [name] of a preferences file as [profile] has it. */
	internal fun nameFor(name: String, profile: String): String = if (profile == ProfileList.FIRST) name else "$name@$profile"

	fun prefs(context: Context, name: String, profile: String = now(context)): SharedPreferences {
		require(name in PERSON_PREFS) { name }
		return context.getSharedPreferences(nameFor(name, profile), Context.MODE_PRIVATE)
	}

	fun file(context: Context, name: String, profile: String = now(context)): File {
		val backedUp = requireNotNull(PERSON_FILES[name]) { name }
		return File(folder(if (backedUp) context.filesDir else context.noBackupFilesDir, profile), name)
	}

	private fun folder(root: File, profile: String): File =
		if (profile == ProfileList.FIRST) root else File(root, "profiles/$profile").apply { mkdirs() }

	// ---- Changes ----

	private fun change(context: Context, make: (ProfileList) -> ProfileList?): Boolean = synchronized(this) {
		val new = make(list(context)) ?: return false
		if (!own(context).edit().putString(KEY, Http.json.encodeToString(ProfileList.serializer(), new)).commit()) return false
		saved = new
		true
	}

	/** The new person's id, or null: too many, no name, or a name that's taken. */
	fun add(context: Context, name: String): String? {
		val id = java.security.SecureRandom().let { r -> ByteArray(4).also(r::nextBytes) }.joinToString("") { "%02x".format(it) }
		return id.takeIf { change(context) { it.add(id, name) } }?.also { Diagnostics.count("profile_added") }
	}

	fun rename(context: Context, id: String, name: String): Boolean = change(context) { it.rename(id, name) }

	/** Everything of theirs goes from this TV. Not for the first, or the one in use. */
	suspend fun remove(context: Context, id: String): Boolean = withContext(Dispatchers.IO) {
		if (!change(context) { it.remove(id) }) return@withContext false
		Diagnostics.count("profile_removed")
		Repos.forgetOther(id)
		sweep(context)
		true
	}

	/** Removes what is left of people who were removed, also when the TV was switched off in the middle of it. */
	fun sweep(context: Context) {
		list(context).gone.forEach { id ->
			if (wipe(context, id)) change(context) { it.swept(id) } else Diagnostics.count("profile_sweep_fail")
		}
	}

	private fun wipe(context: Context, id: String): Boolean {
		require(id != ProfileList.FIRST) // theirs have no name of their own to delete by
		PERSON_PREFS.forEach { context.deleteSharedPreferences(nameFor(it, id)) }
		return listOf(context.filesDir, context.noBackupFilesDir).map { File(it, "profiles/$id").deleteRecursively() }.all { it }
	}

	/** The TV goes to sleep: a guest is forgotten. Ending the app is enough, it wipes them when it starts. */
	fun slept(context: Context) {
		if (!list(context).isGuest) return
		Diagnostics.count("guest_forgotten")
		Process.killProcess(Process.myPid())
	}

	/** Someone else's turn. Doesn't return when it works: Home opens again as theirs. */
	suspend fun use(context: Context, id: String): Boolean {
		val app = context.applicationContext
		val before = list(app)
		if (id == before.now || before.use(id) == null) return false
		withContext(Dispatchers.IO) {
			// Everything still on its way to the storage, of this person and of the TV. A write that hangs must not hold it up for ever.
			withTimeoutOrNull(WAIT_MS) { Repos.settle() } ?: Diagnostics.count("profile_change_hurried")
			PERSON_PREFS.forEach { prefs(app, it, before.now).edit().commit() }
			TV_PREFS.forEach { app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().commit() }
			app.getSharedPreferences("config", Context.MODE_PRIVATE).edit().commit()
		}
		// One write decides it: pulling the plug leaves either the old or the new person, never half of both.
		if (!change(app) { it.use(id) }) return false
		withContext(Dispatchers.IO) {
			own(app).edit().putLong(KEY_SINCE, System.currentTimeMillis()).commit()
			Diagnostics.count("profile_change")
			Diagnostics.saveNow()
		}
		app.startActivity(Intent(app, ChangeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(ChangeActivity.PID, Process.myPid()))
		return true
	}

	/** Home is on the screen: how long the change took. */
	fun arrived(context: Context) {
		val since = own(context).getLong(KEY_SINCE, 0L)
		if (since == 0L) return
		own(context).edit().remove(KEY_SINCE).apply()
		(System.currentTimeMillis() - since).takeIf { it in 0..60_000 }?.let { Diagnostics.timing("profile_change_ms", it) }
	}

	private const val WAIT_MS = 2_000L
}

/**
 * Closes the app and opens Home anew. It runs in a process of its own, because a process can't
 * start itself again. Nothing on it but black, like the start of the TV.
 */
class ChangeActivity : Activity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val old = intent.getIntExtra(PID, 0)
		if (old > 0 && old != Process.myPid()) Process.killProcess(old)
		startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
		finish()
		Runtime.getRuntime().exit(0)
	}

	companion object {
		const val PID = "pid"
	}
}
