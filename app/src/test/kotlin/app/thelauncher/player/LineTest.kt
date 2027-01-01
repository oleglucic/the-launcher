package app.thelauncher.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineTest {
	/** Bytes that arrive in a second at so many Mbit/s. */
	private fun LineMeter.second(mbit: Double, loading: Boolean = true) { add((mbit * 125_000).toLong()); second(1_000, loading) }

	@Test fun saysNothingBeforeItKnows() {
		val m = LineMeter()
		repeat(5) { m.second(2.0) }
		assertNull(m.mbit)
		m.second(2.0)
		assertEquals(2.0, m.mbit!!, 0.01)
		assertNull(m.sure)
		repeat(5) { m.second(2.0) }
		assertEquals(2.0, m.sure!!, 0.01)
	}

	@Test fun restingIsNotSlow() {
		val m = LineMeter()
		repeat(8) { m.second(20.0) }
		repeat(60) { m.second(0.0, loading = false) }
		assertEquals(20.0, m.mbit!!, 0.01)
	}

	@Test fun noticesWhenTheLineGoesSlow() {
		val m = LineMeter()
		repeat(40) { m.second(15.0) }
		repeat(30) { m.second(1.0) }
		assertEquals(1.0, m.mbit!!, 0.01)
		assertEquals(15.0, m.best, 0.01)
	}

	@Test fun startsOverWithAnotherFile() {
		val m = LineMeter()
		repeat(10) { m.second(5.0) }
		m.fresh()
		assertNull(m.mbit)
		assertEquals(0.0, m.best, 0.0)
	}

	/** The cable is out: the last trickle must not look like a slow line, nor be remembered as one. */
	@Test fun nothingIsNotSlow() {
		val m = LineMeter()
		repeat(20) { m.second(40.0) }
		repeat(3) { m.second(0.0) }
		assertFalse(m.silent)
		m.second(0.0)
		assertTrue(m.silent)
		repeat(30) { m.second(0.0) }
		assertEquals(40.0, m.mbit!!, 0.01)
		m.second(3.0)
		assertFalse(m.silent)
	}

	@Test fun aFullStoreIsNotSilent() {
		val m = LineMeter()
		repeat(8) { m.second(20.0) }
		repeat(60) { m.second(0.0, loading = false) }
		assertFalse(m.silent)
		repeat(6) { m.second(0.0) }
		assertTrue(m.silent)
		m.fresh()
		assertFalse(m.silent)
	}

	/** New Year's Eve: the film began at 6.4 Mbit/s and went on with a heavier one when the line got slow. */
	@Test fun neverGoesToSomethingHeavier() {
		assertEquals(3, SlowLine.pick(6.4, listOf(8.6, 6.2, null, 1.9), 3.7))
		assertNull(SlowLine.pick(1.9, listOf(8.6, 6.2, null), 1.0))
	}

	/** The episode went through eight versions. Straight to the one that fits is one change. */
	@Test fun goesStraightToTheOneThatFits() {
		assertEquals(3, SlowLine.pick(7.6, listOf(5.3, 3.2, 1.6, 1.1), 1.4))
		assertEquals(2, SlowLine.pick(7.6, listOf(5.3, 3.2, 1.6, 1.1), 2.2))
	}

	@Test fun staysWhenNothingIsClearlyLighter() {
		assertNull(SlowLine.pick(1.6, listOf(1.5, 1.4), 0.4))
		assertNull(SlowLine.pick(1.6, emptyList(), 0.4))
		// Too heavy as well, but much better than this one.
		assertEquals(0, SlowLine.pick(7.6, listOf(3.2), 0.4))
	}

	@Test fun changingAlwaysEnds() {
		var now = 40.0
		val all = List(60) { 40.0 * (60 - it) / 60 }
		var changes = 0
		while (true) { now = all[SlowLine.pick(now, all, 0.5) ?: break]; changes++ }
		assertTrue(changes <= 3)
	}

	@Test fun knowsWhoseFaultItIs() {
		assertTrue(SlowLine.tooSlow(6.4, 6.4))
		assertFalse(SlowLine.tooSlow(6.4, 30.0))
		assertFalse(SlowLine.tooSlow(null, 1.0))
		assertFalse(SlowLine.tooSlow(6.4, null))
	}
}
