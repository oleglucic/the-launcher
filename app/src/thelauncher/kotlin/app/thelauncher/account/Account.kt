package app.thelauncher.account

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where the locked setups are kept. Every call may throw an IOException: no internet, or the server doesn't answer. */
interface Vault {
	sealed interface Got {
		data class Found(val version: Int, val body: String) : Got
		/** The setup has a new id; for each TV that may know it, a message only that TV can open. */
		data class Moved(val notes: Map<String, String>) : Got
		data object Missing : Got
	}
	enum class Put { SAVED, CONFLICT }
	sealed interface Taken {
		data class Found(val sealed: String) : Taken
		data object TooOld : Taken
		data object Unknown : Taken
	}

	suspend fun get(keys: AccountKeys): Got
	/** Only when the version there is still [base]; 0: only when there is nothing yet. It becomes [base] + 1. */
	suspend fun put(keys: AccountKeys, base: Int, body: String): Put
	suspend fun delete(keys: AccountKeys)
	/** In one step: [body] as version 1 of [to], and [notes] in place of [from], if that is still at [base]. */
	suspend fun move(from: AccountKeys, base: Int, to: AccountKeys, body: String, notes: Map<String, String>): Put
	suspend fun offer(keys: AccountKeys, lookup: String, sealed: String)
	/** Works once. */
	suspend fun take(lookup: String): Taken
}

/** What one person has on this TV, as far as it may travel. */
interface Belongings {
	/** Can this version do something with it? What it doesn't know is kept for the TVs that do. */
	fun knows(key: String): Boolean
	/** A key or a sign-in: travels only when that was chosen. */
	fun secret(key: String): Boolean
	/** A sign-in the service itself ended. That is no wish to sign out, so the other TVs don't follow. */
	fun lost(key: String): Boolean
	/** Do both say the same? */
	fun same(key: String, a: String?, b: String?): Boolean = a == b
	suspend fun read(): Map<String, String>
	/** Each only if it's still what it was ([Change.from]): someone may be changing it right now. Returns what couldn't be used here. */
	suspend fun write(changes: Map<String, Change>): Set<String>
}
data class Change(val from: String?, val to: String?)

/** What this TV remembers of the account. Holds the id: never in a backup, a log or a report. */
@Serializable
data class AccountState(
	val id: String,
	val tv: String,
	val public: String,
	val private: String,
	/** 0: never saved online yet. */
	val version: Int = 0,
	val setup: Setup = Setup(),
	/** What was here after the last look, to see what changed since. null: known to be empty. */
	val known: Map<String, String?> = emptyMap(),
	val syncedAt: Long = 0,
	/** Came by code to a setup that exists already. */
	val joined: Boolean = false,
	/** A new id that may or may not have reached the server. */
	val movingTo: String? = null,
) {
	fun toText(): String = JSON.encodeToString(serializer(), this)
	override fun toString() = "AccountState" // so that it can't end up in a log

	companion object {
		private val JSON = Json { ignoreUnknownKeys = true }
		fun fromText(text: String): AccountState? = runCatching { JSON.decodeFromString(serializer(), text) }.getOrNull()
	}
}

/** Where [AccountState] is kept. null: there is no account. */
interface AccountStore {
	fun read(): AccountState?
	fun write(state: AccountState?)
}

@Serializable
data class TvEntry(val name: String, val public: String, val seen: Long)

/**
 * One person's setup, the same on all of their TVs. No name, no e-mail, no password: whoever has the
 * id has the setup, and the server can't read it.
 *
 * What changed here gets the time at which it changed ([note]), also without internet. [sync] then
 * takes what is online, keeps the newest of every setting, and saves that if nobody else did meanwhile.
 */
class Account(
	private val vault: Vault,
	private val store: AccountStore,
	private val here: Belongings,
	private val now: () -> Long = System::currentTimeMillis,
) {
	enum class Result { OFF, SAME, SENT, RECEIVED, BUSY, DELETED, REMOVED }
	private val one = Mutex()

	val on: Boolean get() = store.read() != null
	val withKeys: Boolean get() = store.read()?.setup?.withKeys == true
	/** 0: never yet. */
	val savedAt: Long get() = store.read()?.syncedAt ?: 0
	val thisTv: String? get() = store.read()?.tv
	fun tvs(): Map<String, TvEntry> = store.read()?.setup?.tvs().orEmpty()

	/** Turns it on for this person: with a new id, or with one that came by code. */
	suspend fun start(name: String, joining: AccountKeys? = null, withKeys: Boolean? = null) = one.withLock {
		val keys = joining ?: AccountKeys.new()
		check(store.read() == null)
		val (public, private) = Locks.pair()
		val tv = Locks.hex(Locks.random(4))
		var setup = Setup().with(TV + tv, tvText(TvEntry(name, public, now())), now(), tv)
		if (withKeys != null) setup = setup.with(KEYS, withKeys.toString(), now(), tv)
		store.write(AccountState(Locks.hex(keys.id), tv, public, private, setup = setup, joined = joining != null))
	}

	suspend fun shareKeys(on: Boolean) = edit { it.copy(setup = it.setup.with(KEYS, on.toString(), now(), it.tv)) }
	suspend fun rename(tv: String, name: String) = edit { s ->
		val entry = s.setup.tvs()[tv] ?: return@edit s
		s.copy(setup = s.setup.with(TV + tv, tvText(entry.copy(name = name)), now(), s.tv))
	}

	/** Remembers what changed here and when. Works without internet. */
	suspend fun note() = edit { noted(it, here.read()) }

	private suspend fun edit(change: suspend (AccountState) -> AccountState) = one.withLock {
		val state = store.read() ?: return@withLock
		change(state).let { if (it != state) store.write(it) }
	}

	private fun travels(setup: Setup): (String) -> Boolean = setup.withKeys.let { with -> { key: String -> with || own(key) || !here.secret(key) } }

	private fun noted(state: AccountState, local: Map<String, String>): AccountState {
		val travels = travels(state.setup)
		var setup = state.setup
		val known = HashMap(state.known)
		// Someone who joins gives way: until the first look nobody knows what the account has.
		val time = if (state.joined && state.syncedAt == 0L) { key: String -> if (key in state.known) now() else 1L } else { _: String -> now() }
		(local.keys + state.known.keys).filter { here.knows(it) && travels(it) }.forEach { key ->
			val value = local[key]
			if (value == null && here.lost(key)) return@forEach
			val changed = if (key in state.known) !here.same(key, value, state.known[key])
			// Never met before: what the account has comes first, else what is here joins it.
			else value != null && setup[key] == null
			if (changed && !here.same(key, setup[key], value)) setup = setup.with(key, value, time(key), state.tv)
			// So that changing it back is a change too.
			if (changed) known[key] = value
		}
		return state.copy(setup = setup, known = known)
	}

	suspend fun sync(): Result = one.withLock { settleMove(); syncNow() }

	private suspend fun syncNow(): Result {
		var received = false
		repeat(TRIES) {
			val state = noted(store.read() ?: return Result.OFF, here.read())
			store.write(state)
			val keys = AccountKeys(Locks.bytes(state.id))
			val (base, online) = when (val got = vault.get(keys)) {
				is Vault.Got.Found -> got.version to Setup.fromText(keys.unlock(got.body, got.version))
				is Vault.Got.Moved -> {
					val id = got.notes[state.tv]?.let { Locks.openWith(state.private, state.public, MOVED, it) }
					store.write(id?.let { state.copy(id = Locks.hex(it), version = 1) })
					if (id == null) return Result.REMOVED
					return@repeat
				}
				Vault.Got.Missing -> {
					// It was there before: another TV deleted everything. What is on this TV stays.
					if (state.version > 0) { store.write(null); return Result.DELETED }
					0 to Setup()
				}
			}
			val (merged, changed) = settle(state, online)
			received = received || changed
			if (base > 0 && merged.setup == online) {
				store.write(merged.copy(version = base, syncedAt = now()))
				return if (received) Result.RECEIVED else Result.SAME
			}
			store.write(merged)
			if (vault.put(keys, base, keys.lock(merged.setup.toText(), base + 1)) == Vault.Put.SAVED) {
				store.write(merged.copy(version = base + 1, syncedAt = now()))
				return if (received) Result.RECEIVED else Result.SENT
			}
		}
		return Result.BUSY
	}

	/** The newest of both, and this TV made to match. What was written here is remembered only after it's written. */
	private suspend fun settle(state: AccountState, online: Setup): Pair<AccountState, Boolean> {
		var setup = state.setup.merge(online)
		val mine = setup.tvs()[state.tv]
		if (mine == null || now() - mine.seen > DAY_MS) {
			setup = setup.with(TV + state.tv, tvText(TvEntry(mine?.name.orEmpty(), state.public, now())), now(), state.tv)
		}
		setup = setup.tidied(now(), travels(setup))
		// Something the account has never heard of. Mostly keys, when another TV just chose that they travel.
		val local = here.read()
		val travels = travels(setup)
		local.filterKeys { it !in setup.entries && it !in state.known && here.knows(it) && travels(it) }
			.forEach { (key, value) -> setup = setup.with(key, value, now(), state.tv) }
		val changes = setup.entries.filterKeys { !own(it) && here.knows(it) }
			// A sign-in that stopped working comes back only as a new one.
			.filterNot { (key, e) -> local[key] == null && here.lost(key) && e.v == state.known[key] }
			.mapNotNull { (key, e) -> if (!here.same(key, e.v, local[key])) key to Change(local[key], e.v) else null }.toMap()
		val refused = if (changes.isEmpty()) emptySet() else here.write(changes)
		val known = setup.entries.filterKeys { !own(it) && here.knows(it) }.mapValues { (key, e) -> if (key in refused) local[key] else e.v }
		return state.copy(setup = setup, known = known) to (changes.keys - refused).isNotEmpty()
	}

	/** A code for another TV. The old one stops working. */
	suspend fun code(): JoinCode {
		val state = checkNotNull(store.read())
		val keys = AccountKeys(Locks.bytes(state.id))
		return JoinCode.new().also { vault.offer(keys, it.lookup, it.lock(keys.id)) }
	}

	/**
	 * This TV no longer takes part and keeps what it has. The last one takes the setup off the server
	 * too. Without internet it throws and nothing changes, unless [anyway].
	 */
	suspend fun leave(anyway: Boolean = false) = one.withLock {
		try {
			settleMove()
			if (syncNow() == Result.BUSY) throw java.io.IOException("busy")
			val state = store.read() ?: return@withLock
			val keys = AccountKeys(Locks.bytes(state.id))
			val left = state.setup.with(TV + state.tv, null, now(), state.tv)
			if (left.tvs().isEmpty()) vault.delete(keys)
			else if (vault.put(keys, state.version, keys.lock(left.toText(), state.version + 1)) == Vault.Put.CONFLICT) throw java.io.IOException("busy")
		} catch (e: java.io.IOException) {
			if (!anyway) throw e
		}
		store.write(null)
	}

	/** Everything online goes; every TV keeps what it has. */
	suspend fun deleteOnline() = one.withLock {
		settleMove()
		val state = store.read() ?: return@withLock
		vault.delete(AccountKeys(Locks.bytes(state.id)))
		store.write(null)
	}

	/**
	 * Another TV may no longer take part: the setup gets a new id, which only the others are told.
	 * What that TV already has, it keeps; keys that were on it can only be changed at their services.
	 */
	suspend fun remove(tv: String): Result = one.withLock {
		settleMove()
		repeat(TRIES) {
			val result = syncNow()
			if (result !in GOOD) return@withLock result
			val state = checkNotNull(store.read())
			if (tv == state.tv || tv !in state.setup.tvs()) return@withLock Result.SAME
			val from = AccountKeys(Locks.bytes(state.id))
			val to = AccountKeys.new()
			val setup = state.setup.with(TV + tv, null, now(), state.tv)
			val notes = setup.tvs().filterKeys { it != state.tv }.mapValues { (_, other) -> Locks.sealFor(other.public, MOVED, to.id) }
			// First remembered, then sent: an answer that gets lost must not lose the setup.
			store.write(state.copy(movingTo = Locks.hex(to.id)))
			if (vault.move(from, state.version, to, to.lock(setup.toText(), 1), notes) == Vault.Put.SAVED) {
				store.write(state.copy(id = Locks.hex(to.id), version = 1, setup = setup))
				return@withLock Result.SENT
			}
			store.write(state)
		}
		Result.BUSY
	}

	private suspend fun settleMove() {
		val state = store.read() ?: return
		val to = state.movingTo ?: return
		val arrived = vault.get(AccountKeys(Locks.bytes(to))) is Vault.Got.Found
		store.write(if (arrived) state.copy(id = to, version = 1, movingTo = null) else state.copy(movingTo = null))
	}

	sealed interface Joined {
		data class Ready(val keys: AccountKeys) : Joined
		data object Wrong : Joined
		data object TooOld : Joined
	}

	companion object {
		const val TV = "tv:"
		const val KEYS = "account:keys"
		private const val MOVED = "moved"
		private const val TRIES = 4
		private const val DAY_MS = 24 * 3_600_000L
		private val GOOD = setOf(Result.SAME, Result.SENT, Result.RECEIVED)
		private val JSON = Json { ignoreUnknownKeys = true }

		/** Belongs to the account itself, not to the person's settings. */
		fun own(key: String) = key.startsWith(TV) || key == KEYS
		private fun tvText(tv: TvEntry) = JSON.encodeToString(TvEntry.serializer(), tv)
		private val Setup.withKeys: Boolean get() = this[KEYS] == "true"
		private fun Setup.tvs(): Map<String, TvEntry> = entries.filter { it.key.startsWith(TV) && it.value.v != null }
			.mapNotNull { (key, e) -> runCatching { key.removePrefix(TV) to JSON.decodeFromString(TvEntry.serializer(), e.v!!) }.getOrNull() }.toMap()

		/** What someone typed on the new TV. The code is used up by this; [start] with the keys comes next. */
		suspend fun open(vault: Vault, typed: String): Joined {
			val code = JoinCode.of(typed) ?: return Joined.Wrong
			return when (val taken = vault.take(code.lookup)) {
				is Vault.Taken.Found -> Joined.Ready(AccountKeys(code.unlock(taken.sealed)))
				Vault.Taken.TooOld -> Joined.TooOld
				Vault.Taken.Unknown -> Joined.Wrong
			}
		}
	}
}
