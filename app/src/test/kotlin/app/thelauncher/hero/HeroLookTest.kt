package app.thelauncher.hero

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class HeroLookTest {
	private fun light(c: Double) = if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

	/** The weather word (white at 78 %) against any brightness behind it: 3 to 1 or better. */
	@Test fun theTopRowReadsOnEveryPicture() {
		for (i in 0..100) {
			val spot = i / 100f
			val behind = spot * (1.0 - BackdropTone.protection(0f, spot) * BackdropTone.AT_TEXT)
			val word = behind + (1 - behind) * 0.78
			val contrast = (light(word) + 0.05) / (light(behind) + 0.05)
			assertTrue("$spot: $contrast", contrast >= 3.0)
		}
	}

	@Test fun darkPicturesStayAsTheyAre() = assertEquals(0f, BackdropTone.protection(0.2f, 0.4f), 0f)

	@Test fun listNamesDontShout() {
		assertEquals("the core", catalogName("THE CORE", serbian = false))
		assertEquals("top picks for you", catalogName("Top Picks for You", serbian = false))
		assertEquals("preporuke za tebe", catalogName("Top Picks for You", serbian = true))
		assertEquals("Because you loved Wednesday", catalogName("Because you loved Wednesday", serbian = false))
		assertEquals("HBO originals", catalogName("HBO ORIGINALS", serbian = false))
		assertEquals("BBC", catalogName("BBC", serbian = false))
	}
}
