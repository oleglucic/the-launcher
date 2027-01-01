package app.thelauncher.images

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhiteLogoTest {
	@Test fun allLookEquallyBig() {
		val (wideW, wideH) = WhiteLogos.size(6.5f, 0.4f)
		assertEquals(340f, wideW, 0.5f)
		assertEquals(52.3f, wideH, 0.5f)
		val (boxW, boxH) = WhiteLogos.size(1.9f, 0.4f)
		assertEquals(114.7f, boxH, 0.5f)
		assertEquals(1.9f, boxW / boxH, 0.01f)
		// Solid ones are a little smaller, thin ones a little larger, never by much.
		assertTrue(WhiteLogos.size(1.9f, 1f).second < boxH)
		assertTrue(WhiteLogos.size(1f, 0.05f).second <= 130f)
	}

	@Test fun onlyWhatCanBeSeen() {
		val alpha = FloatArray(20 * 10)
		for (y in 4..6) for (x in 5..9) alpha[y * 20 + x] = 1f
		alpha[0] = 0.05f
		val seen = WhiteLogos.Seen.of(alpha, 20, 10)!!
		assertEquals(5, seen.w)
		assertEquals(3, seen.h)
		assertEquals(1f, seen.density, 0.001f)
		assertNull(WhiteLogos.Seen.of(FloatArray(200), 20, 10))
	}
}
