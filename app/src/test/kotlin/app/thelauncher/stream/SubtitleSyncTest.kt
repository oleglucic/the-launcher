package app.thelauncher.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SubtitleSyncTest {
	/** Two hours of talk: lines 1.5 to 9 s apart, with a few long silences. */
	private fun film(seed: Int): LongArray {
		val r = Random(seed)
		var t = 40_000L
		return buildList { while (t < 7_200_000) { add(t); t += r.nextLong(1_500, 9_000) + if (r.nextInt(40) == 0) 60_000 else 0 } }.toLongArray()
	}

	/** The same talk written down by someone else: some lines missing, all a little off. */
	private fun retold(lines: LongArray, seed: Int, move: (Long) -> Long): LongArray {
		val r = Random(seed)
		return lines.filter { r.nextInt(5) > 0 }.map { move(it) + r.nextLong(-120, 120) }.sorted().toLongArray()
	}

	@Test fun findsAConstantDelay() {
		val real = film(1)
		val late = retold(real, 2) { it + 12_300 }
		val fit = SubtitleSync.fit(late, real, wholeFilm = true)!!
		assertEquals(1.0, fit.ratio, 0.0)
		assertTrue("${fit.offsetMs}", abs(fit.offsetMs + 12_300) < 150)
	}

	@Test fun findsAFasterCopy() {
		val real = film(3)
		val pal = retold(real, 4) { (it * 24_000.0 / 1001 / 25).toLong() }
		val fit = SubtitleSync.fit(pal, real, wholeFilm = true)!!
		assertEquals(25 / (24_000.0 / 1001), fit.ratio, 0.0001)
		assertTrue("${fit.offsetMs}", abs(fit.offsetMs) < 200)
	}

	@Test fun aFewMinutesAreEnough() {
		val real = film(5)
		val early = retold(real, 6) { it - 4_000 }
		val fit = SubtitleSync.fit(early, real.copyOfRange(100, 130), wholeFilm = false)
		assertNotNull(fit)
		assertTrue(abs(fit!!.offsetMs - 4_000) < 150)
	}

	@Test fun anotherFilmIsLeftAlone() {
		var wrong = 0
		for (i in 0 until 40) {
			if (SubtitleSync.fit(film(100 + i), film(200 + i), wholeFilm = true) != null) wrong++
			for (n in listOf(15, 30, 60)) if (SubtitleSync.fit(film(100 + i), film(200 + i).copyOfRange(50, 50 + n), wholeFilm = false) != null) wrong++
		}
		assertEquals(0, wrong)
	}

	@Test fun tooLittleToTell() = assertNull(SubtitleSync.fit(film(1), longArrayOf(1_000, 5_000), wholeFilm = false))

	@Test fun theSameReleaseIsTrusted() {
		val file = "The.Matrix.1999.1080p.BluRay.x264-GROUP.mkv"
		assertTrue(SubtitleFinder.trusted(OnlineSubtitle("u", "en", "The Matrix 1999 1080p BluRay x264-GROUP.srt"), file))
		assertFalse(SubtitleFinder.trusted(OnlineSubtitle("u", "en", "The.Matrix.1999.720p.WEB.x264-OTHER.srt"), file))
		assertFalse(SubtitleFinder.trusted(OnlineSubtitle("u", "en", "The.Matrix.1999.srt"), "The.Matrix.1999.mkv"))
		assertTrue(SubtitleFinder.trusted(OnlineSubtitle("u", "en", "", exact = true), null))
	}

	@Test fun fingerprintOfAFile() {
		val start = ByteArray(65_536)
		start[0] = 1
		start[8] = 2
		assertEquals("0000000000020003", FileHash.hash(start, ByteArray(65_536), 131_072))
	}

	@Test fun badgesFromAName() {
		val sound = setOf("aac", "ac3", "eac3")
		val heights = mapOf("hevc" to 2160, "avc" to 1080, "av1" to 0)
		val good = TvAbilities(heights, hevcTenBit = true, hdr = true, dolbyVision = true, audio = sound + "truehd", atmos = setOf("eac3", "truehd"))
		fun of(name: String, tv: TvAbilities = good) = Badges.of(Release.parse(name), tv)
		// The same film on a TV with neither Dolby Vision nor Atmos: what it falls back to.
		val plain = TvAbilities(heights, hevcTenBit = true, hdr = true, dolbyVision = false, audio = sound)
		assertEquals(listOf("4K", "HDR", "Dolby Digital", "5.1"), of("Dune.2021.2160p.BluRay.DV.HDR.TrueHD.Atmos.7.1.DD5.1.x265-GRP.mkv", plain))
		assertEquals(listOf("4K", "HDR", "Dolby Digital+", "5.1"), of("Dune.2021.2160p.WEB-DL.DV.HDR.DDP5.1.Atmos.H.265-GRP.mkv", plain))
		val old = TvAbilities(heights, hevcTenBit = true, hdr = false, dolbyVision = false, audio = sound)
		assertEquals(listOf("4K", "Dolby Digital+", "5.1"), of("Dune.2021.2160p.WEB-DL.HDR.DDP5.1.H.265-GRP.mkv", old))
		assertEquals(listOf("4K", "Dolby Vision", "Atmos", "7.1"), of("Dune.2021.2160p.BluRay.DV.HDR.TrueHD.Atmos.7.1.x265-GRP.mkv"))
		assertEquals(listOf("1080p", "Dolby Digital+", "5.1"), of("Dune.2021.1080p.WEB-DL.DDP5.1.H264-GRP.mkv"))
		assertEquals(listOf("1080p", "Dolby Digital", "5.1"), of("Dune.2021.1080p.BluRay.AC3.5.1.x264-GRP.mkv"))
		assertEquals(listOf("1080p"), of("Dune.2021.1080p.WEBRip.AAC2.0.x264-GRP.mkv"))
		// Only DTS on a TV without it: nothing about the sound is promised.
		assertEquals(listOf("1080p"), of("Dune.2021.1080p.BluRay.DTS.5.1.x264-GRP.mkv"))
		assertEquals(listOf("1080p"), of("Dune.2021.1080p.WEB.H264-GRP.mkv"))
	}
}
