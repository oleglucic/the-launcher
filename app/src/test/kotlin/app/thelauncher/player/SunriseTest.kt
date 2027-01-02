package app.thelauncher.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SunriseTest {
	@Test fun `the rest of the way goes at the same pace`() {
		assertEquals(2_000, Sunrise.left(0f, 2_000))
		assertEquals(1_000, Sunrise.left(0.5f, 2_000))
	}

	@Test fun `nearly full is still no jump`() {
		assertEquals(300, Sunrise.left(0.95f, 2_000))
		assertEquals(300, Sunrise.left(1f, 2_000))
		assertEquals(100, Sunrise.left(1f, 100))
	}

	/** Otherwise the limit would cut off the light it is there for. */
	@Test fun `the whole light fits into the longest wait`() {
		assertTrue(Sunrise.WHOLE_MS + Sunrise.FULL_MS + Sunrise.DARK_MS + 500 < Sunrise.LONGEST_MS)
	}
}
