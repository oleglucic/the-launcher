package app.thelauncher.profile

import app.thelauncher.config.Owner
import app.thelauncher.config.SettingsTable
import nl.ndat.tvlauncher.R
import app.thelauncher.designsystem.L10n
import app.thelauncher.config.LauncherConfig
import android.provider.Settings
import android.os.SystemClock
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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
	/** Whose turn it was before the guest's: it is theirs again when the TV wakes. */
	val last: String = FIRST,
	/** The first person was removed. Nobody gets the empty id again. */
	val withoutFirst: Boolean = false,
) {
	val isGuest: Boolean get() = now == GUEST

	/** What was read may have been cut short or come from a newer version. */
	fun repaired(): ProfileList {
		val known = all.filter { it.id == FIRST && !withoutFirst || ID.matches(it.id) }.distinctBy { it.id }
		// Someone has to be there; and only who was removed on purpose stays away.
		val without = withoutFirst && known.isNotEmpty()
		val people = if (without || known.any { it.id == FIRST }) known else listOf(Profile(FIRST)) + known
		val anyone = people.first().id
		return copy(
			all = people, withoutFirst = without,
			now = now.takeIf { n -> n == GUEST || people.any { it.id == n } } ?: anyone,
			last = last.takeIf { l -> people.any { it.id == l } } ?: anyone,
			gone = gone.filter { g -> g == GUEST && now != GUEST || g == FIRST && without || ID.matches(g) && people.none { it.id == g } },
		)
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
		id == GUEST -> copy(now = id, last = if (isGuest) last else now, gone = gone - GUEST)
		all.none { it.id == id } -> null
		else -> copy(now = id, gone = if (isGuest) (gone - GUEST) + GUEST else gone)
	}

	/** The TV has slept: a guest is gone, and whoever was there before them is back. */
	fun woken(): ProfileList = if (isGuest) use(last) ?: use(all.first().id) ?: this else this

	/** Not the one in use, and never the last one. */
	fun remove(id: String): ProfileList? {
		val left = all.filter { it.id != id }
		if (id == now || left.size == all.size || left.isEmpty()) return null
		return copy(all = left, gone = gone + id, last = if (last == id) left.first().id else last, withoutFirst = withoutFirst || id == FIRST)
	}

	fun swept(id: String): ProfileList = copy(gone = gone - id)

	/** A name as it's kept; null when it can't be one, or someone here has it. */
	private fun name(text: String, except: String?): String? {
		val clean = text.replace(Regex("\\s+"), " ").trim()
		return clean.takeIf { it.isNotEmpty() && it.length <= LONGEST_NAME && it.lowercase() !in THE_GUESTS && all.none { p -> p.id != except && p.name.equals(it, ignoreCase = true) } }
	}

	companion object {
		const val FIRST = ""
		/** Always possible, never in the list: an empty setl that remembers nothing. */
		const val GUEST = "guest"
		const val MAX = 6
		const val LONGEST_NAME = 20
		private val ID = Regex("[0-9a-f]{8}")
		/** What the guest is called on the screen, in both languages. */
		private val THE_GUESTS = setOf("guest", "gost")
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
	/** The TV has slept and nobody has said yet who is there. */
	private const val KEY_ASK = "ask"
	/** When someone last said who they are: which start of the TV, and how long it had been in deep sleep by then. */
	private const val KEY_BOOT = "boot"
	private const val KEY_NAP = "nap"

	/** Preferences that belong to a person. Of "config" the keys that SettingsTable says are theirs. */
	val PERSON_PREFS = setOf(
		"config", "simkl", "hero", "spotify", "hidden_progress", "kept_at", "hero_taste", "dock", "hidden_apps", "home_badges",
		"location", "weather", "screensaver_photos", "screensaver_seen", "account", "stopped",
	)

	/** This TV's, whoever sits in front of it. "streams": only how fast the line is. */
	val TV_PREFS = setOf("profiles", "arrive", "streams", "updater", "reports", "lock", "crash_guard")

	/** A person's files (and one folder, "streams"), and whether Android may back them up. */
	val PERSON_FILES = mapOf(
		"account" to false, "torbox_token" to false, "torbox_added" to false, "streams" to false,
		"watch_history.json" to false, "progress_outbox.json" to false, "preparing.json" to false,
		"hero_catalog.json" to true, "simkl_progress.json" to true, "simkl_library.json" to true, "simkl_ratings.json" to true,
		"simkl_watchlist.json" to true, "simkl_extras.json" to true, "simkl_seen.json" to true, "tmdb_cache.json" to true, "translations.json" to true,
		"stopped.jpg" to false, "badges.json" to true, "screensaver_photos_v3.json" to true,
	)

	@Volatile private var saved: ProfileList? = null

	private fun own(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

	fun list(context: Context): ProfileList = saved ?: synchronized(this) {
		saved ?: read(own(context).getString(KEY, null)).let {
			if (!it.isGuest) return@let it
			// Before anything of theirs is read. A guest starts empty every time the app does, so it can't be forgotten.
			wipe(context, ProfileList.GUEST)
			// The TV lost its power, or slept while the app wasn't running: their visit is over.
			if (sleptSince(context)) it.woken().also { back -> store(context, back) } else it
		}.also { saved = it }
	}

	private fun store(context: Context, list: ProfileList): Boolean =
		own(context).edit().putString(KEY, Http.json.encodeToString(ProfileList.serializer(), list)).commit()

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
		if (Turn.leaving != null) return false // the next person is already written down
		val new = make(list(context)) ?: return false
		if (!store(context, new)) return false
		saved = new
		true
	}

	private fun newId() = java.security.SecureRandom().let { r -> ByteArray(4).also(r::nextBytes) }.joinToString("") { "%02x".format(it) }

	/** The new person's id, or null: too many, no name, or a name that's taken. */
	fun add(context: Context, name: String): String? {
		val id = newId()
		return id.takeIf { change(context) { it.add(id, name) } }?.also { Diagnostics.count("profile_added") }
	}

	fun rename(context: Context, id: String, name: String): Boolean = change(context) { it.rename(id, name) }

	/** Someone new, and with them a name for the one who was alone and had none: both or neither. */
	fun addBeside(context: Context, me: String, name: String): String? {
		val id = newId()
		return id.takeIf { change(context) { it.rename(it.now, me)?.add(id, name) } }?.also { Diagnostics.count("profile_added") }
	}

	/** Everything of theirs goes from this TV. Not for the one in use. */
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
		if (id == ProfileList.FIRST) return wipeFirst(context)
		PERSON_PREFS.forEach { context.deleteSharedPreferences(nameFor(it, id)) }
		return listOf(context.filesDir, context.noBackupFilesDir).map { File(it, "profiles/$id").deleteRecursively() }.all { it }
	}

	/** Theirs lie where the TV's own and everybody else's folders are too: only what is a person's goes. */
	private fun wipeFirst(context: Context): Boolean {
		require(list(context).withoutFirst)
		(PERSON_PREFS - "config").forEach { context.deleteSharedPreferences(it) }
		val config = context.getSharedPreferences("config", Context.MODE_PRIVATE)
		val tv = SettingsTable.ALL.filter { it.owner == Owner.TV }.map { it.key }.toSet()
		val emptied = config.edit().apply { (config.all.keys - tv).forEach(::remove) }.commit()
		return PERSON_FILES.map { (name, backedUp) -> File(if (backedUp) context.filesDir else context.noBackupFilesDir, name).deleteRecursively() }.all { it } && emptied
	}

	/** As they are called on the screen. Someone who is alone has no name. */
	fun label(id: String, name: String): String = when {
		id == ProfileList.GUEST -> L10n.tr(R.string.who_guest)
		name.isEmpty() -> L10n.tr(R.string.who_you)
		else -> name
	}

	fun label(context: Context): String = list(context).let { l -> label(l.now, l.all.firstOrNull { it.id == l.now }?.name.orEmpty()) }

	// ---- When the TV wakes ----

	/** With one person there is nobody to ask for. */
	private fun asks(context: Context): Boolean = list(context).all.size > 1 && LauncherConfig(context).askOnWake

	private fun boot(context: Context) = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
	private fun nap() = SystemClock.elapsedRealtime() - SystemClock.uptimeMillis()

	private fun sleptSince(context: Context): Boolean = own(context).let { it.getInt(KEY_BOOT, -1) != boot(context) || nap() - it.getLong(KEY_NAP, 0L) > NAP_MS }

	/** Someone has said who is there. */
	fun answered(context: Context) {
		own(context).edit().remove(KEY_ASK).putInt(KEY_BOOT, boot(context)).putLong(KEY_NAP, nap()).apply()
		Turn.asking = false
	}

	/** The app starts: does the TV wake with a question that nobody has answered yet? */
	fun started(context: Context) {
		if (asks(context) && (own(context).getBoolean(KEY_ASK, false) || sleptSince(context))) Turn.asking = true
	}

	/**
	 * The TV goes to sleep. A guest is forgotten: ending the app is enough, it wipes them when it starts. If the
	 * TV asks who is there, the question already stands on the screen when it wakes.
	 */
	fun slept(context: Context) {
		if (Turn.leaving != null) return
		val guest = list(context).isGuest
		val asks = asks(context)
		if (asks) own(context).edit().putBoolean(KEY_ASK, true).commit()
		if (guest) {
			Diagnostics.count("guest_forgotten")
			Screens.finishAll()
			change(context) { it.woken() }
			Diagnostics.saveNow()
			Process.killProcess(Process.myPid())
		} else if (asks) {
			Turn.asking = true
			WhoActivity.open(context, "wake")
		}
	}

	// ---- Someone else's turn ----

	/**
	 * Someone else's turn. When it works this process ends soon after: Home opens again as theirs.
	 * [until]: the name stands on the screen; everything that takes time is done before that.
	 */
	suspend fun use(context: Context, id: String, until: suspend () -> Unit = {}): Boolean {
		val app = context.applicationContext
		val before = list(app)
		val after = before.use(id)
		if (id == before.now || after == null || Turn.leaving != null) return false
		withContext(Dispatchers.Main) { Screens.finishAll() }
		// Everything still on its way to the storage, of this person and of the TV. A write that hangs must not hold it up for ever.
		withContext(Dispatchers.IO) {
			withTimeoutOrNull(WAIT_MS) { Stopped.keep(app) }
			withTimeoutOrNull(WAIT_MS) { Repos.settle() } ?: Diagnostics.count("profile_change_hurried")
		}
		until()
		val name = label(id, before.all.firstOrNull { it.id == id }?.name.orEmpty())
		val written = withContext(Dispatchers.IO) {
			PERSON_PREFS.forEach { prefs(app, it, before.now).edit().commit() }
			TV_PREFS.forEach { app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().commit() }
			app.getSharedPreferences("config", Context.MODE_PRIVATE).edit().commit()
			Diagnostics.count("profile_change")
			Diagnostics.saveNow()
			// One write decides it: pulling the plug leaves either the old or the new person, never half of both.
			// What this process has in memory stays as it was until it ends, so nothing of one reaches the other.
			synchronized(this@Profiles) {
				own(app).edit()
					.putString(KEY, Http.json.encodeToString(ProfileList.serializer(), list(app).use(id) ?: after))
					.putLong(KEY_SINCE, System.currentTimeMillis())
					.remove(KEY_ASK).putInt(KEY_BOOT, boot(app)).putLong(KEY_NAP, nap())
					.commit().also { if (it) Turn.leaving = name }
			}
		}
		if (!written) return false
		withContext(Dispatchers.Main) {
			// Home comes first and shows the name too: whatever stood over it is closed, and it lies right under the other one.
			app.startActivities(
				arrayOf(
					Intent(app, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION),
					Intent(app, ChangeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
						.putExtra(ChangeActivity.PID, Process.myPid()).putExtra(ChangeActivity.NAME, name),
				),
			)
		}
		return true
	}

	/** The app starts because the person changed: since when their name has been on the screen. Null for every other start. */
	fun changedAt(context: Context): Long? =
		own(context).getLong(KEY_SINCE, 0L).takeIf { it > 0L && System.currentTimeMillis() - it in 0..30_000 }

	/** Home is on the screen: how long the change took. */
	fun arrived(context: Context) {
		val since = own(context).getLong(KEY_SINCE, 0L)
		if (since == 0L) return
		own(context).edit().remove(KEY_SINCE).apply()
		(System.currentTimeMillis() - since).takeIf { it in 0..60_000 }?.let { Diagnostics.timing("profile_change_ms", it) }
	}

	private const val WAIT_MS = 2_000L
	private const val NAP_MS = 60_000L
}
