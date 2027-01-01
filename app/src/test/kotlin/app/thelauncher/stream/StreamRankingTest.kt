package app.thelauncher.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRankingTest {
	private val gb = 1_073_741_824L
	private val sound = setOf("aac", "ac3", "eac3", "opus", "flac")
	/** Like the VOX: 1080p at most, HDR10, no DTS. */
	private val small = TvAbilities(mapOf("hevc" to 1080, "avc" to 1080, "av1" to 1080), hevcTenBit = true, hdr = true, dolbyVision = false, audio = sound)
	private val big = TvAbilities(mapOf("hevc" to 2160, "avc" to 1080, "av1" to 0), hevcTenBit = true, hdr = true, dolbyVision = false, audio = sound)
	private val film = Title("tt0000001", minutes = 120)

	private fun candidate(name: String, size: Long?) = Candidate("a".repeat(40), null, name, name, Release.parse(name, size = size))
	private fun best(tv: TvAbilities, mbit: Double?, vararg c: Candidate) = Ranking.sort(c.toList(), tv, mbit, film).first().name

	@Test fun readsAReleaseName() {
		val r = Release.parse("Some.Film.2021.2160p.WEB-DL.DDP5.1.HDR.H.265-GRP.mkv")
		assertEquals(2160, r.height); assertEquals("hevc", r.codec); assertTrue(r.hdr); assertFalse(r.dolbyVisionOnly)
		assertEquals(setOf("eac3"), r.audio); assertEquals(4, r.source); assertFalse(r.junk)
	}

	@Test fun readsNumbersFromTheAddonsText() {
		val r = Release.parse("Some.Film.2021.1080p.BluRay.x264.mkv", "\uD83D\uDC64 123 \uD83D\uDCBE 2.5 GB")
		assertEquals(123, r.seeders); assertEquals((2.5 * gb).toLong(), r.size)
	}

	@Test fun junkIsJunkButTitlesAreNot() {
		listOf("Film.2024.HDCAM.x264.mkv", "Film.2024.1080p.TS.x264.mkv", "Film.2024.1080p.3D.H-SBS.mkv", "Film.1999.2160p.AI.Upscaled.mkv")
			.forEach { assertTrue(it, Release.parse(it).junk) }
		listOf("Cam.2018.1080p.WEB-DL.mkv", "The.TS.Story.2020.1080p.WEB.mkv", "Film.2020.1080p.WEB-DL.ts", "Film.2020.1080p.DTS.mkv")
			.forEach { assertFalse(it, Release.parse(it).junk) }
	}

	@Test fun aNumberInLinesBeatsTheWordUhd() {
		assertEquals(1080, Release.parse("The Matrix 1999 1080p UHD BluRay DD  5 1 Atmos DV HDR x265-SQS.mkv").height)
		assertEquals(720, Release.parse("the.matrix.720p.uhd-snyderhd.mkv").height)
		assertEquals(1440, Release.parse("The.Matrix.1999.Uncut.1440p.HDR.TrueHD.AV1").height)
		assertEquals(2160, Release.parse("Film.2020.UHD.BluRay.x265.mkv").height)
		assertEquals(1080, Release.parse("The.Matrix.1999.1080p.mkv", "4K HDR").height)
	}

	/** The real list for The Matrix on the VOX, where a scan of a cinema print came first. */
	@Test fun anOrdinaryCopyBeatsACinemaPrint() {
		val scan = candidate("The.Matrix.1999.35mm.Blu-ray(Limited Edition).1080p.x265.10Bit.HEVC.(Eng DDP 5.1 - Hin DDP 5.1).mkv", 7_800_000_000)
		val matte = candidate("The.Matrix.1999.HDTV.Hybrid.OPEN-MATTE.1080p.x265.10Bit.HEVC.(Eng AAC 7.1 - Hin DDP 5.1).mkv", 5_100_000_000)
		val web = candidate("The.Matrix.1999.MULTi.1080p.WEB.H264-N3tFliX.mkv", 3_700_000_000)
		val small720 = candidate("The.Matrix.1999.720p.10bit.BluRay.6CH.x265.HEVC-PSA.mkv", 900_000_000)
		val sorted = Ranking.sort(listOf(scan, matte, small720, web), small, 60.0, Title("tt0133093", minutes = 136)).map { it.name }
		assertEquals(web.name, sorted[0]); assertEquals(small720.name, sorted[1])
		assertTrue(Release.parse("The Matrix (1999) Remastered RiffTrax sextuple audio 720p.10bit.BluRay.x265-budgetbits.mkv").junk)
		assertTrue(Release.parse("Matrix 1 1999 Bonus - Matrix Story VOSTFR T0M.mkv").junk)
		assertFalse(Release.parse("Film.2020.1080p.BluRay.Hybrid.x265.mkv").unusual)
	}

	@Test fun dolbyVisionWithoutHdr10NeedsADolbyVisionTv() {
		assertFalse(big.canShow(Release.parse("Film.2022.2160p.WEB-DL.DV.H.265.mkv")))
		assertTrue(big.canShow(Release.parse("Film.2022.2160p.WEB-DL.DV.HDR.H.265.mkv")))
	}

	@Test fun neverAWrongEpisode() {
		val season = listOf(RemoteFile(1, "Show/Show.S02E01.mkv", gb), RemoteFile(2, "Show/Show.S02E02.mkv", gb), RemoteFile(3, "Show/Sample/sample.S02E03.mkv", 1))
		assertEquals(2, Files.pick(season, 2, 2, null)?.id)
		assertNull(Files.pick(season, 2, 3, null))
		assertNull(Files.pick(season, 1, 2, null))
		assertNull(Files.pick(listOf(RemoteFile(1, "Show.S01E05.mkv", gb)), 1, 6, null))
		assertEquals(1, Files.pick(listOf(RemoteFile(1, "Show.1x05.mkv", gb)), 1, 5, null)?.id)
	}

	@Test fun aFilmIsItsBiggestVideo() {
		val files = listOf(RemoteFile(1, "Film/trailer.mkv", 9 * gb), RemoteFile(2, "Film/Film.mkv", 4 * gb), RemoteFile(3, "Film/info.txt", 10 * gb))
		assertEquals(2, Files.pick(files, null, null, null)?.id)
	}

	@Test fun fourKOnlyWithTwiceTheSpeed() {
		val uhd = candidate("Film.2021.2160p.WEB-DL.DDP5.1.HDR.H.265.mkv", 18 * gb) // about 21 Mbit/s
		val fhd = candidate("Film.2021.1080p.WEB-DL.DDP5.1.H.264.mkv", 6 * gb) // about 7 Mbit/s
		assertEquals(uhd.name, best(big, 60.0, fhd, uhd))
		assertEquals(fhd.name, best(big, 35.0, fhd, uhd))
		assertEquals(fhd.name, best(big, null, fhd, uhd)) // speed unknown: play safe
		assertEquals(fhd.name, best(small, 200.0, fhd, uhd))
	}

	@Test fun aSlowLineGetsTheLightestFile() {
		val heavy = candidate("Film.2021.1080p.BluRay.x264.mkv", 12 * gb)
		val light = candidate("Film.2021.720p.WEB-DL.x264.mkv", 2 * gb)
		assertEquals(light.name, best(small, 5.0, heavy, light))
		assertEquals(light.name, best(small, 1.0, heavy, light))
	}

	private val atmos = TvAbilities(mapOf("hevc" to 1080, "avc" to 1080, "av1" to 1080), hevcTenBit = true, hdr = true, dolbyVision = false, audio = sound, atmos = setOf("eac3"))

	/** Dune on the VOX: a small HDR copy with plain stereo came before the ones with real sound. */
	@Test fun goodSoundBeatsASmallHdrCopy() {
		val little = candidate("Dune.Part.One.2021.1080p.10bit.HDR.WEBRip.AAC2.0.x265.mkv", 3 * gb)
		val full = candidate("Dune.Part.One.2021.1080p.WEB-DL.DDP5.1.Atmos.H.264.mkv", 9 * gb)
		val plain = candidate("Dune.Part.One.2021.1080p.WEB-DL.DDP5.1.H.264.mkv", 9 * gb)
		assertEquals(full.name, best(atmos, 60.0, little, plain, full))
		assertEquals(plain.name, best(small, 60.0, little, plain))
	}

	/** Oleg: some films live from their colours. On a TV that shows them, with enough data, and never for a less sharp picture. */
	@Test fun coloursBeatABiggerFile() {
		val lean = candidate("Film.2021.1080p.WEB-DL.HDR.DDP5.1.H.265.mkv", 5 * gb)
		val tiny = candidate("Film.2021.1080p.WEB-DL.HDR.DDP5.1.H.265.mkv", 2 * gb)
		val remux = candidate("Film.2021.1080p.BluRay.Remux.DDP5.1.H.264.mkv", 20 * gb)
		val dull = TvAbilities(mapOf("hevc" to 1080, "avc" to 1080, "av1" to 1080), hevcTenBit = true, hdr = false, dolbyVision = false, audio = sound)
		assertEquals(lean.name, best(atmos, 100.0, remux, lean))
		assertEquals(remux.name, best(atmos, 100.0, remux, tiny))
		assertEquals(remux.name, best(dull, 100.0, remux, lean))
		assertEquals(remux.name, best(atmos, 100.0, remux, candidate("Film.2021.720p.WEB-DL.HDR.DDP5.1.Atmos.H.265.mkv", 6 * gb)))
	}

	@Test fun fourKWithoutItsColoursLosesToHdr() {
		fun sure(name: String, size: Long) = candidate(name, size).let { it.copy(release = it.release.copy(known = true)) }
		val flat = sure("Film.2021.2160p.WEB-DL.DDP5.1.H.265.mkv", 18 * gb)
		val hdr = sure("Film.2021.1080p.WEB-DL.HDR.DDP5.1.H.265.mkv", 6 * gb)
		assertEquals(hdr.name, best(big, 100.0, flat, hdr))
		assertEquals(flat.name, best(big, 100.0, flat, sure("Film.2021.1080p.WEB-DL.DDP5.1.H.265.mkv", 6 * gb)))
	}

	@Test fun aLinkNobodyCheckedIsNotSure() {
		val link = candidate("Film.2021.1080p.WEB-DL.mkv", gb).copy(hash = null, url = "https://example.org/film")
		fun found(vararg c: Candidate) = Found(c.toList(), emptyList(), 1, atmos)
		assertFalse(found(link).sure(checked = true))
		assertTrue(found(link).sure(checked = false))
		assertTrue(found(link, candidate("Film.2021.1080p.WEB-DL.mkv", gb)).sure(checked = true))
	}

	@Test fun sortsAgainOnlyForAnotherLine() {
		val found = Found(emptyList(), emptyList(), 1, atmos, mbit = 50.0)
		assertFalse(found.outdated(45.0))
		assertFalse(found.outdated(60.0))
		assertTrue(found.outdated(5.0))
		assertTrue(found.outdated(90.0))
		assertTrue(Found(emptyList(), emptyList(), 1, atmos).outdated(50.0))
	}

	@Test fun whoMadeItCounts() {
		assertEquals(1, Release.parse("Film.2021.1080p.WEB-DL.DDP5.1.H.264-FLUX.mkv").repute)
		assertEquals(1, Release.parse("Film.2021.1080p.BluRay.x264-D-Z0N3.mkv").repute)
		assertEquals(-1, Release.parse("Film.2021.1080p.WEBRip.x265-MeGusta[eztv].mkv").repute)
		assertEquals(0, Release.parse("Film.2021.1080p.WEB-DL.mkv").repute)
	}

	@Test fun soundNeverCostsSharpness() {
		val sharp = candidate("Film.2021.1080p.WEBRip.AAC2.0.x264.mkv", 2 * gb)
		val loud = candidate("Film.2021.720p.BluRay.Remux.HDR.DDP5.1.Atmos.x264.mkv", 8 * gb)
		assertEquals(sharp.name, best(atmos, 100.0, loud, sharp))
	}

	@Test fun sourcesFillInWhatOthersLeaveOut() {
		val a = Release.parse("Film.2021.WEB.mkv")
		val b = Release.parse("Film.2021.2160p.WEB-DL.DDP5.1.Atmos.DV.HDR.H.265.mkv", size = 9 * gb)
		val both = a.with(b)
		assertEquals(2160, both.height); assertTrue(both.atmos); assertEquals("5.1", both.channels); assertEquals(9 * gb, both.size)
		val dv = Release.parse("Film.2021.2160p.DV.H.265.mkv")
		assertTrue(dv.dolbyVisionOnly); assertFalse(dv.with(b).dolbyVisionOnly); assertTrue(dv.with(a).dolbyVisionOnly)
	}

	@Test fun tellsCutsApart() {
		fun cut(name: String) = Release.parse(name).cut
		assertEquals("extended", cut("Film.One.2001.Extended.1080p.BluRay.x264.mkv"))
		assertEquals("extended", cut("Film One EXTENDED EDITION 2001 1080p.mkv"))
		assertEquals("extended", cut("The Lord of the Rings - The Fellowship of the Ring (2001) EE (1080p BluRay x265).mkv"))
		assertEquals("extended", cut("Film.2001.EXT.1080p.BluRay.mkv"))
		assertEquals("extended", cut("The Lord of the Rings I The Fellowship of the Ring EXTENDED 2001 1080p x265.mkv"))
		assertEquals("extended", cut("The.Lord.of.the.Rings.The.Fellowship.of.the.Ring.Extended.Editions.2001.1080p.mkv"))
		assertNull(cut("EE.Film.2001.1080p.TrueHD.x264.mkv"))
		assertEquals("director", cut("Aliens Directors Cut 1986 1080p BluRay.mkv"))
		assertEquals("director", cut("Film.1998.Director's.Cut.1080p.mkv"))
		assertEquals("director", cut("Film.1998.DC.1080p.mkv"))
		assertEquals("final", cut("Film.1982.The.Final.Cut.2160p.mkv"))
		assertEquals("uncut", cut("Film.2004.UNRATED.720p.mkv"))
		assertNull(cut("Film.One.2001.Theatrical.Cut.1080p.mkv"))
		assertNull(cut("Uncut.Gems.2019.1080p.WEB-DL.mkv"))
		assertNull(cut("Uncut Gems.mkv"))
		assertNull(cut("Film.2001.Remastered.Criterion.1080p.mkv"))
	}

	@Test fun theRealLengthDecidesWhichCutItIs() {
		val named = Release.parse("Film.1982.Final.Cut.1080p.mkv")
		assertTrue(named.longer(117)); assertTrue(named.longer(null))
		assertFalse(named.copy(minutes = 117).longer(117)); assertEquals("final", named.copy(minutes = 117).cutName(117))
		val silent = Release.parse("Film.2001.1080p.mkv")
		assertFalse(silent.longer(178)); assertNull(silent.cutName(178))
		assertTrue(silent.copy(minutes = 228).longer(178)); assertEquals("extended", silent.copy(minutes = 228).cutName(178))
		assertFalse(silent.copy(minutes = 182).longer(178)) // other credits, not another cut
		assertNull(Release.parse("Film.2001.Extended.1080p.mkv").copy(minutes = 178).cutName(178))
	}

	@Test fun theUsualCutFirstUnlessAskedOtherwise() {
		val usual = candidate("Film.2001.720p.BluRay.x264.mkv", 3 * gb)
		val long = candidate("Film.2001.Extended.1080p.BluRay.DD5.1.x264.mkv", 9 * gb)
		val film = Title("tt0120737", minutes = 178)
		assertEquals(usual.name, Ranking.sort(listOf(long, usual), small, 100.0, film).first().name)
		assertEquals(long.name, Ranking.sort(listOf(usual, long), small, 100.0, film, longCut = true).first().name)
	}

	@Test fun changesOnlyForWhatCanBeSeenOrHeard() {
		fun worth(now: String, better: String) = Ranking.worthSwitching(Release.parse(now), Release.parse(better), atmos)
		assertTrue(worth("Film.2021.720p.DDP5.1.mkv", "Film.2021.1080p.DDP5.1.mkv"))
		assertTrue(worth("Film.2021.1080p.AAC2.0.mkv", "Film.2021.1080p.DDP5.1.mkv"))
		assertTrue(worth("Film.2021.1080p.DDP5.1.mkv", "Film.2021.1080p.HDR.DDP5.1.mkv"))
		assertFalse(worth("Film.2021.1080p.HDR.DDP5.1.mkv", "Film.2021.1080p.DV.HDR.DDP5.1.mkv"))
		assertFalse(worth("Film.2021.1080p.DDP5.1.mkv", "Film.2021.1080p.HDR.AAC2.0.mkv"))
		val dull = TvAbilities(mapOf("hevc" to 1080, "avc" to 1080), hevcTenBit = true, hdr = false, dolbyVision = false, audio = sound)
		assertFalse(Ranking.worthSwitching(Release.parse("Film.2021.1080p.DDP5.1.mkv"), Release.parse("Film.2021.1080p.HDR.DDP5.1.mkv"), dull))
		assertFalse(worth("Film.2021.1080p.AAC2.0.mkv", "Film.2021.720p.DDP5.1.mkv"))
		assertFalse(worth("Film.mkv", "Film.2021.1080p.mkv")) // nobody knows what plays now
	}

	@Test fun soundTheTvCantPlayGoesLast() {
		val dts = candidate("Film.2021.1080p.BluRay.DTS.x264.mkv", 8 * gb)
		val aac = candidate("Film.2021.720p.WEB-DL.AAC2.0.x264.mkv", 2 * gb)
		assertEquals(aac.name, best(small, 100.0, dts, aac))
	}
}
