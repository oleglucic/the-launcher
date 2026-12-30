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

	private fun short(max: Int) = { text: String -> text.length <= max }

	@Test fun storiesAreWholeSentences() {
		val text = "A man wakes up. He is not alone! Dr. King finds him in 24 hours."
		assertEquals(text, wholeSentences(text, short(200)))
		assertEquals("A man wakes up. He is not alone!", wholeSentences(text, short(50)))
		assertEquals("A man wakes up.", wholeSentences(text, short(20)))
		assertEquals("", wholeSentences("  ", short(10)))
	}

	@Test fun aSentenceDoesNotEndAtAShortWord() {
		assertEquals(listOf(21), sentenceEnds("Dr. King meets J. Doe"  + "."  ).map { it - 1 })
		assertEquals("Dr. King and…", wholeSentences("Dr. King and the long road home.", short(16)))
	}

	@Test fun onlyATooLongFirstOneIsCut() {
		assertEquals("In a world,…".replace(",", ""), wholeSentences("In a world, where nobody sleeps, one man does.", short(14)))
		assertEquals("Superlong…", wholeSentences("Superlong", short(3)))
	}

	@Test fun twoBadgesAtMost() {
		assertEquals(listOf("Dolby Vision", "Atmos"), HomeBadges.pick(listOf("4K", "Dolby Vision", "Atmos", "7.1")))
		assertEquals(listOf("4K"), HomeBadges.pick(listOf("4K", "Dolby Digital+", "5.1")))
		assertEquals(emptyList<String>(), HomeBadges.pick(listOf("1080p", "DTS", "5.1")))
	}

	@Test fun badgesStandOnTheLineWithoutTheTailOfAY() {
		// Ten rows of letters from row 3, then a thin tail of two rows.
		val ink = app.thelauncher.designsystem.component.InkArea.of(20, 20) { x, y -> y in 3..12 && x in 2..17 || y in 13..14 && x == 9 }!!
		assertEquals(listOf(2, 3, 18, 15, 3, 13), listOf(ink.left, ink.top, ink.right, ink.bottom, ink.capital, ink.base))
	}

	@Test fun aPlaceIsToldOnlyForSomethingStoppedHalfway() {
		val now = 1_000_000_000_000L
		val item = HeroItem(id = "tt1", type = "movie", title = "A")
		fun stopped(position: Long, ago: Long = 0, finished: Boolean = false) =
			app.thelauncher.player.Watched(item, positionMs = position, durationMs = 100_000, at = now - ago, finished = finished)
		val halfway = { w: app.thelauncher.player.Watched -> app.thelauncher.progress.KeptAt.halfway(w, now) }
		assertEquals(listOf(true, false, false, false, false), listOf(stopped(41_000), stopped(0), stopped(95_000), stopped(41_000, finished = true), stopped(41_000, ago = 8 * 86_400_000L)).map(halfway))
	}

	@Test fun `words on a white picture stand on dark grey`() {
		assertEquals(0f, BackdropTone.behindWords(0.2f), 0f)
		for (spot in listOf(0.4f, 0.7f, 1f)) assertTrue(spot * (1 - BackdropTone.behindWords(spot)) < 0.25f)
	}
}
