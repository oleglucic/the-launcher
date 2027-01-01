package app.thelauncher.screensaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SongPathTest {
	private fun hex(s: String) = (0xff000000 or s.toLong(16)).toInt()

	@Test fun goesOverTheSky() {
		assertEquals(97f, SongPath.x(0f), 0.01f)
		assertEquals(862f, SongPath.x(1f), 0.01f)
		assertEquals(555f, SongPath.y(0f), 0.01f)
		assertEquals(307f, SongPath.y(0.5f), 0.01f)
		assertEquals(555f, SongPath.y(1f), 0.01f)
	}

	@Test fun isSoftToNothing() {
		assertEquals(1f, SongPath.soft(0f), 0.0001f)
		assertEquals(0f, SongPath.soft(1f), 0.0001f)
		for (i in 1..16) assertTrue(SongPath.soft(i / 16f) < SongPath.soft((i - 1) / 16f))
	}

	@Test fun knowsWhereTheSongIs() {
		assertEquals(0.25f, SongPath.share(60_000, 240_000), 0.001f)
		assertEquals(1f, SongPath.share(250_000, 240_000), 0f)
		assertEquals("radio", 0.5f, SongPath.share(999_999, 0), 0f)
	}

	@Test fun holdsTheBrightness() {
		for (c in listOf("ffffff", "f2f2ee", "000000", "0a0a0a", "e0202a", "7fb4cf")) {
			val y = SongPath.luminance(SongPath.tone(hex(c), 0.13, 0.42))
			assertTrue("$c: $y", c == "000000" || y in 0.125..0.425)
		}
		// Within its room nothing is touched.
		assertEquals(hex("7fb4cf"), SongPath.tone(hex("7fb4cf"), 0.13, 0.42))
		// The colour stays: red doesn't turn grey.
		val red = SongPath.tone(hex("e0202a"), 0.02, 0.05)
		assertTrue((red shr 16 and 255) > 4 * (red shr 8 and 255))
	}

	@Test fun choosesWhoIsWho() {
		val grey = hex("808080") to 0.6f
		val blue = hex("4060a0") to 0.25f
		val dot = hex("ff0000") to 0.02f
		val brown = hex("604030") to 0.13f
		val (sun, halo, far) = SongPath.wear(listOf(grey, blue, dot, brown))
		// The red dot is too small to be the sun, but nothing differs more from the blue.
		assertEquals(SongPath.tone(blue.first, 0.13, 0.42), sun)
		assertEquals(SongPath.tone(dot.first, 0.04, 0.24), halo)
		assertEquals(SongPath.tone(grey.first, 0.02, 0.14), far)
	}

	@Test fun oneColourIsEnough() = assertEquals(3, SongPath.wear(listOf(hex("336699") to 1f)).size)
}
