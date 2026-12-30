package app.thelauncher.account

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Behaves as the server does, and can be made to fail. */
internal class FakeVault : Vault {
	class Row(val proof: String, var version: Int, var body: String, var notes: Map<String, String>? = null)
	val rows = HashMap<String, Row>()
	val codes = HashMap<String, String?>()
	var offline = false
	/** Does what was asked, but the answer never arrives. */
	var loseAnswer = false
	var beforePut: (suspend () -> Unit)? = null
	var puts = 0

	private fun row(keys: AccountKeys): Row? {
		if (offline) throw IOException("offline")
		return rows[keys.address]?.also { check(it.proof == keys.proof) }
	}
	private fun answered() { if (loseAnswer) { loseAnswer = false; throw IOException("lost") } }

	override suspend fun get(keys: AccountKeys): Vault.Got = row(keys).let { r ->
		when { r == null -> Vault.Got.Missing; r.notes != null -> Vault.Got.Moved(r.notes!!); else -> Vault.Got.Found(r.version, r.body) }
	}
	override suspend fun put(keys: AccountKeys, base: Int, body: String): Vault.Put {
		beforePut?.let { beforePut = null; it() }
		val r = row(keys)
		if ((r?.version ?: 0) != base || r?.notes != null) return Vault.Put.CONFLICT
		puts++
		if (r == null) rows[keys.address] = Row(keys.proof, 1, body) else { r.version++; r.body = body }
		answered()
		return Vault.Put.SAVED
	}
	override suspend fun delete(keys: AccountKeys) { row(keys); rows.remove(keys.address) }
	override suspend fun move(from: AccountKeys, base: Int, to: AccountKeys, body: String, notes: Map<String, String>): Vault.Put {
		val r = row(from)
		if (r == null || r.version != base || r.notes != null) return Vault.Put.CONFLICT
		rows[to.address] = Row(to.proof, 1, body)
		r.notes = notes; r.body = ""
		answered()
		return Vault.Put.SAVED
	}
	override suspend fun offer(keys: AccountKeys, lookup: String, sealed: String) { row(keys); codes[lookup] = sealed }
	override suspend fun take(lookup: String): Vault.Taken = when {
		offline -> throw IOException("offline")
		lookup !in codes -> Vault.Taken.Unknown
		else -> codes[lookup]?.let { codes[lookup] = null; Vault.Taken.Found(it) } ?: Vault.Taken.TooOld
	}
}

class AccountTest {
	private val vault = FakeVault()
	private var clock = 1_000_000_000_000L

	private inner class Tv(val name: String, vararg things: Pair<String, String>) {
		val things = hashMapOf(*things)
		val lost = HashSet<String>()
		var refused = emptySet<String>()
		var unknown = emptySet<String>()
		var saved: String? = null
		val account = Account(
			vault,
			object : AccountStore {
				override fun read() = saved?.let { AccountState.fromText(it)!! }
				override fun write(state: AccountState?) { saved = state?.toText() }
			},
			object : Belongings {
				override fun knows(key: String) = key !in unknown
				override fun secret(key: String) = key.endsWith("_key")
				override fun lost(key: String) = key in this@Tv.lost
				override suspend fun read() = HashMap(this@Tv.things)
				override suspend fun write(changes: Map<String, Change>): Set<String> {
					changes.filterKeys { it !in refused }.forEach { (key, c) ->
						if (this@Tv.things[key] == c.from) c.to?.let { this@Tv.things[key] = it } ?: this@Tv.things.remove(key)
					}
					return changes.keys intersect refused
				}
			},
		) { clock }

		operator fun get(key: String) = things[key]
		suspend fun set(key: String, value: String?) {
			clock += 1000
			if (value == null) things.remove(key) else things[key] = value
			account.note()
		}
		suspend fun sync() = account.sync().also { clock += 1000 }
		suspend fun joins(other: Tv): Tv {
			account.start(name, (Account.open(vault, other.account.code().shown) as Account.Joined.Ready).keys)
			sync(); other.sync()
			return this
		}
	}

	private suspend fun first(vararg things: Pair<String, String>, withKeys: Boolean = false) = Tv("one", *things).also {
		it.account.start("one", withKeys = withKeys)
		assertEquals(Account.Result.SENT, it.sync())
	}

	@Test fun aSecondTvGetsTheSetupAndChangesGoBothWays() = runBlocking {
		val one = first("lang" to "sr", "size" to "2")
		val two = Tv("two").joins(one)
		assertEquals(one.things, two.things)
		assertEquals(setOf("one", "two"), one.account.tvs().values.map { it.name }.toSet())
		two.set("lang", "en"); one.set("size", null)
		two.sync(); one.sync(); two.sync()
		assertEquals(mapOf("lang" to "en"), one.things.toMap())
		assertEquals(one.things, two.things)
	}

	@Test fun nothingIsSentWhenNothingChanged() = runBlocking {
		val one = first("lang" to "sr")
		val puts = vault.puts
		repeat(5) { assertEquals(Account.Result.SAME, one.sync()) }
		assertEquals(puts, vault.puts)
	}

	@Test fun withoutInternetTheTimeOfTheChangeCounts() = runBlocking {
		val one = first("lang" to "sr"); val two = Tv("two").joins(one)
		one.set("lang", "old"); two.set("lang", "new")
		two.sync(); one.sync()
		assertEquals("new", one["lang"])
	}

	@Test fun changedAndChangedBackWithoutInternet() = runBlocking {
		val one = first("lang" to "sr")
		one.set("lang", "en"); one.set("lang", "sr")
		one.sync()
		assertEquals("sr", one["lang"])
	}

	@Test fun changedTwiceBeforeTheFirstLook() = runBlocking {
		val one = Tv("one", "lang" to "sr")
		one.account.start("one")
		one.account.note()
		one.set("lang", "en"); one.set("lang", "de")
		one.sync()
		assertEquals("de", one["lang"])
		assertEquals("de", Tv("two").joins(one)["lang"])
	}

	@Test fun whatWasHereBeforeJoiningGivesWay() = runBlocking {
		// Often, because the TVs' names are random and must not decide it.
		repeat(20) {
			val one = first("lang" to "sr")
			val two = Tv("two", "lang" to "en", "more" to "1").joins(one)
			assertEquals(mapOf("lang" to "sr", "more" to "1"), two.things.toMap())
			assertEquals(two.things, one.things)
		}
	}

	@Test fun twoAtTheSameMomentLoseNothing() = runBlocking {
		val one = first("a" to "1", "b" to "1"); val two = Tv("two").joins(one)
		one.set("a", "2"); two.set("b", "2")
		vault.beforePut = { two.account.sync() }
		one.sync(); two.sync()
		assertEquals(mapOf("a" to "2", "b" to "2"), one.things.toMap())
		assertEquals(one.things, two.things)
	}

	@Test fun anAnswerThatGetsLostDoesNoHarm() = runBlocking {
		val one = first("a" to "1")
		one.set("a", "2")
		vault.loseAnswer = true
		assertTrue(runCatching { one.sync() }.exceptionOrNull() is IOException)
		assertEquals(Account.Result.SAME, one.sync())
		assertEquals("2", Tv("two").joins(one)["a"])
	}

	@Test fun keysTravelOnlyWhenThatWasChosen() = runBlocking {
		val one = first("a" to "1", "tmdb_key" to "secret"); val two = Tv("two").joins(one)
		assertNull(two["tmdb_key"])
		two.account.shareKeys(true); two.sync(); one.sync(); two.sync()
		assertEquals("secret", two["tmdb_key"])
		// Off again: gone from the server, but no TV loses what it has.
		one.account.shareKeys(false); one.sync(); two.sync(); one.sync()
		assertEquals("secret", one["tmdb_key"])
		assertEquals("secret", two["tmdb_key"])
		assertNull(Tv("three").joins(one)["tmdb_key"])
	}

	@Test fun aSignInThatStoppedWorkingIsNoSignOut() = runBlocking {
		val one = first("torbox_key" to "t", withKeys = true); val two = Tv("two").joins(one)
		one.lost += "torbox_key"; one.set("torbox_key", null)
		one.sync(); two.sync()
		assertEquals("t", two["torbox_key"])
		assertNull("the dead one must not come back", one["torbox_key"])
		// Signed in again on the other TV: that one does.
		two.set("torbox_key", "new"); two.sync(); one.sync()
		assertEquals("new", one["torbox_key"])
		// Signing out by hand is for all.
		one.lost.clear(); one.set("torbox_key", null); one.sync(); two.sync()
		assertNull(two["torbox_key"])
	}

	@Test fun aNewerTvDoesNotSufferFromAnOlderOne() = runBlocking {
		val one = first("new_thing" to "x", "a" to "9")
		val old = Tv("old").apply { unknown = setOf("new_thing"); refused = setOf("a") }.joins(one)
		assertTrue(old.things.isEmpty())
		old.set("b", "1"); old.sync(); one.sync()
		assertEquals(mapOf("new_thing" to "x", "a" to "9", "b" to "1"), one.things.toMap())
	}

	@Test fun aCodeWorksOnce() = runBlocking {
		val code = first("a" to "1").account.code().shown
		assertTrue(Account.open(vault, code) is Account.Joined.Ready)
		assertEquals(Account.Joined.TooOld, Account.open(vault, code))
		assertEquals(Account.Joined.Wrong, Account.open(vault, "hello"))
	}

	@Test fun aRemovedTvHearsNothingMoreAndTheOthersNoticeNothing() = runBlocking {
		val one = first("a" to "1"); val two = Tv("two").joins(one); val three = Tv("three").joins(one)
		one.sync(); two.sync()
		assertEquals(Account.Result.SENT, one.account.remove(two.account.thisTv!!))
		assertEquals(Account.Result.REMOVED, two.sync())
		assertFalse(two.account.on)
		assertEquals("1", two["a"])
		three.set("a", "2"); three.sync(); one.sync()
		assertEquals("2", one["a"])
		assertEquals(setOf("one", "three"), one.account.tvs().values.map { it.name }.toSet())
	}

	@Test fun removingSurvivesALostAnswerAndNoInternet() = runBlocking {
		val one = first("a" to "1"); val two = Tv("two").joins(one)
		vault.loseAnswer = true
		assertTrue(runCatching { one.account.remove(two.account.thisTv!!) }.isFailure)
		assertEquals(Account.Result.SAME, one.sync())
		assertEquals(Account.Result.REMOVED, two.sync())
		assertEquals(listOf("one"), one.account.tvs().values.map { it.name })
	}

	@Test fun leavingAndTheLastOneTakesItOffline() = runBlocking {
		val one = first("a" to "1"); val two = Tv("two").joins(one)
		two.account.leave(); one.sync()
		assertEquals("1", two["a"])
		assertEquals(listOf("one"), one.account.tvs().values.map { it.name })
		vault.offline = true
		assertTrue(runCatching { one.account.leave() }.exceptionOrNull() is IOException)
		assertTrue(one.account.on)
		vault.offline = false
		one.account.leave()
		assertTrue(vault.rows.isEmpty())
	}

	@Test fun deletedOnlineStaysOnTheTvs() = runBlocking {
		val one = first("a" to "1"); val two = Tv("two").joins(one)
		one.account.deleteOnline()
		assertEquals(Account.Result.DELETED, two.sync())
		assertEquals("1", two["a"])
		assertEquals(Account.Result.OFF, two.sync())
	}

	@Test fun theServerSeesNothingReadable() = runBlocking {
		val one = first("tmdb_key" to "very-secret-value", withKeys = true)
		val row = vault.rows.values.single()
		assertFalse("secret" in row.body)
		assertFalse(row.body.contains(AccountState.fromText(one.saved!!)!!.id))
		assertNotEquals(row.proof, AccountState.fromText(one.saved!!)!!.id)
		assertEquals("AccountState", AccountState.fromText(one.saved!!).toString())
	}
}
