package app.thelauncher.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SetupTest {
	private val base = Setup().with("a", "1", 100, "tv1").with("b", "1", 100, "tv1")

	@Test fun twoTvsChangeDifferentThings() {
		val one = base.with("a", "2", 200, "tv1")
		val two = base.with("b", "3", 150, "tv2")
		assertEquals("2" to "3", one.merge(two).let { it["a"] to it["b"] })
	}

	@Test fun ofTheSameThingTheLastChangeWins() {
		val one = base.with("a", "2", 200, "tv1")
		val two = base.with("a", "3", 300, "tv2")
		assertEquals("3", one.merge(two)["a"])
		assertEquals("3", two.merge(one)["a"])
	}

	@Test fun whatWasRemovedStaysRemoved() {
		val removed = base.with("a", null, 200, "tv1")
		assertNull(removed.merge(base)["a"])
		assertNull(base.merge(removed)["a"])
	}

	@Test fun aWrongClockCanNeitherBlockNorBeBlocked() {
		val future = base.with("a", "future", 9_000_000_000_000, "tv2")
		// A TV with the right clock changes it afterwards.
		assertEquals("now", future.merge(future.with("a", "now", 300, "tv1"))["a"])
		// One that thinks it's 1970 too.
		assertEquals("old", base.merge(base.with("a", "old", 5, "tv3"))["a"])
	}

	/** Whatever the order, and however often: all TVs end up with the same. */
	@Test fun mergingAlwaysEndsTheSame() {
		val random = Random(7)
		repeat(200) {
			val tvs = List(3) { tv ->
				(1..6).fold(base) { s, _ -> s.with("abcd"[random.nextInt(4)].toString(), listOf(null, "x", "y").random(random), random.nextLong(90, 110), "tv${random.nextInt(2)}$tv".take(3)) }
			}
			val (a, b, c) = tvs
			val all = a.merge(b).merge(c)
			assertEquals(all, c.merge(a).merge(b))
			assertEquals(all, a.merge(b.merge(c)))
			assertEquals(all, all.merge(b))
			assertEquals(all.toText(), c.merge(b).merge(a).toText())
		}
	}

	@Test fun tidying() {
		val year = 366L * 24 * 3_600_000
		val s = base.with("gone", null, 100, "tv1").with("tmdb_key", "k", 100, "tv1")
		val tidy = s.tidied(year + 100) { it != "tmdb_key" }
		assertEquals(setOf("a", "b"), tidy.entries.keys)
		assertTrue("gone" in s.tidied(200) { true }.entries)
	}

	@Test fun textAndBackAndWhatANewerVersionAdds() {
		val s = base.with("c", null, 100, "tv1")
		assertEquals(s, Setup.fromText(s.toText()))
		assertEquals("9", Setup.fromText("""{"entries":{"new_one":{"v":"9","at":5,"by":"x","more":1}},"later":true}""")["new_one"])
	}
}
