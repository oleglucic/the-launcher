package app.thelauncher.account

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocksTest {
	private val id = ByteArray(32) { it.toByte() }

	/** RFC 5869, test case 1. */
	@Test fun hkdfIsTheStandardOne() = assertEquals(
		"3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
		Locks.hex(Locks.hkdf(Locks.bytes("0b".repeat(22)), Locks.bytes("000102030405060708090a0b0c"), Locks.bytes("f0f1f2f3f4f5f6f7f8f9"), 42)),
	)

	@Test fun oneIdGivesTheSameKeysOnEveryTv() {
		val a = AccountKeys(id); val b = AccountKeys(id.copyOf())
		assertEquals(a.address, b.address)
		assertEquals("{}", b.unlock(a.lock("{}", 3), 3))
		assertEquals(32, a.address.length)
		assertEquals(64, a.proof.length)
		assertFalse(a.proof.startsWith(a.address))
		assertNotEquals(a.address, AccountKeys.new().address)
	}

	@Test fun whatWasTouchedOrIsOldDoesntOpen() {
		val keys = AccountKeys(id)
		val locked = keys.lock("setup", 7)
		assertThrows(Exception::class.java) { keys.unlock(locked, 8) }
		assertThrows(Exception::class.java) { AccountKeys.new().unlock(locked, 7) }
		val bytes = Locks.fromText(locked).also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
		assertThrows(Exception::class.java) { keys.unlock(Locks.text(bytes), 7) }
		assertNotEquals("the same setup must not look the same twice", locked, keys.lock("setup", 7))
	}

	@Test fun aCodeBringsTheIdAcross() {
		val shown = JoinCode.new()
		assertTrue(shown.code.length == 8 && shown.code.none { it in "0O1I" })
		val typed = JoinCode.of(shown.shown.lowercase())!!
		assertEquals(shown.lookup, typed.lookup)
		assertArrayEquals(id, typed.unlock(shown.lock(id)))
		val other = JoinCode.of(if (shown.code == "AAAAAAAA") "BBBBBBBB" else "AAAAAAAA")!!
		assertNotEquals(shown.lookup, other.lookup)
		assertThrows(Exception::class.java) { other.unlock(shown.lock(id)) }
	}

	@Test fun whatCantBeACode() {
		assertEquals("K7MR4WXP", JoinCode.clean(" k7mr-4wxp "))
		listOf("", "K7MR4WX", "K7MR4WXPP", "K7MR4WX0", "K7MR4WXI").forEach { assertNull(it, JoinCode.clean(it)) }
	}

	@Test fun onlyTheRightTvReadsItsMessage() {
		val (public, private) = Locks.pair()
		val (otherPublic, otherPrivate) = Locks.pair()
		val sealed = Locks.sealFor(public, "moved", id)
		assertArrayEquals(id, Locks.openWith(private, public, "moved", sealed))
		assertThrows(Exception::class.java) { Locks.openWith(otherPrivate, otherPublic, "moved", sealed) }
	}
}
