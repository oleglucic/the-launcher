package app.thelauncher.title

import app.thelauncher.hero.HeroItem
import app.thelauncher.stream.Candidate
import app.thelauncher.stream.Lang
import app.thelauncher.stream.OnlineSubtitle
import app.thelauncher.stream.Ranking
import app.thelauncher.stream.Release
import app.thelauncher.stream.SubtitleFinder
import app.thelauncher.stream.Title
import app.thelauncher.stream.TvAbilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleTest {
	private val past = 1_000L
	private val future = System.currentTimeMillis() + 86_400_000L
	private val show = TitleDetails(
		HeroItem(id = "tt1", type = "series", title = "Show"),
		episodes = listOf(Episode(0, 1, airedAt = past), Episode(1, 1, airedAt = past), Episode(1, 2, airedAt = past), Episode(2, 1, airedAt = past), Episode(2, 2, airedAt = future)),
	)

	@Test fun theNextEpisodeCrossesSeasonsButNotIntoTheFuture() {
		assertEquals(2, show.after(1, 1)?.number)
		assertEquals(2 to 1, show.after(1, 2)?.let { it.season to it.number })
		assertNull(show.after(2, 1))
		assertEquals(listOf(1, 2, 0), show.seasons)
	}

	@Test fun ratingsArePlainAgesOutsideAmerica() {
		assertEquals("14+", TitleRepository.age("TV-14", american = false))
		assertEquals("TV-14", TitleRepository.age("TV-14", american = true))
		assertEquals("12+", TitleRepository.age("12A", american = false))
		assertEquals("16+", TitleRepository.age("16", american = false))
		assertEquals("PG", TitleRepository.age("PG", american = false))
		assertNull(TitleRepository.age("NR", american = false))
	}

	@Test fun oneTitleFromTwoServicesIsOneResult() {
		val tmdb = HeroItem(id = "tmdb:603", type = "movie", title = "The Matrix", year = "1999", posterUrl = "better")
		val cinemeta = HeroItem(id = "tt0133093", type = "movie", title = "The Matrix", year = "1999", posterUrl = "plain")
		val remake = HeroItem(id = "tt9", type = "movie", title = "The Matrix", year = "2030")
		val out = TitleRepository.combine(listOf(tmdb), listOf(cinemeta, remake))
		assertEquals(listOf("tt0133093", "tt9"), out.map { it.id })
		assertEquals("better", out.first().posterUrl)
	}

	@Test fun languagesByAnyName() {
		listOf("srp", "scc", "sr-RS", "hbs-srp", "SR").forEach { assertEquals(it, "sr", Lang.of(it)) }
		assertEquals("en", Lang.of("eng"))
		assertTrue(Lang.same("sr", "hr")); assertFalse(Lang.same("sr", "en")); assertFalse(Lang.same(null, null))
		assertEquals(listOf("hr", "sr", "bs", "sh"), Lang.withRelatives("hr"))
	}

	@Test fun subtitlesForTheSameReleaseComeFirst() {
		val other = OnlineSubtitle("https://a", "sr", "Film.2021.720p.HDTV.x264-AAA")
		val same = OnlineSubtitle("https://b", "sr", "Film.2021.1080p.BluRay.x265-BBB")
		assertEquals(same, SubtitleFinder.sort(listOf(other, same), "Film.2021.1080p.BluRay.x265-BBB.mkv").first())
	}

	@Test fun aDubInAnotherLanguageGoesBehind() {
		val tv = TvAbilities(mapOf("hevc" to 1080, "avc" to 1080, "av1" to 0), hevcTenBit = true, hdr = true, dolbyVision = false, audio = setOf("aac", "ac3", "eac3"))
		fun candidate(name: String) = Candidate("a".repeat(40), null, name, name, Release.parse(name, size = 4_000_000_000L))
		val italian = candidate("Film.2021.1080p.WEB-DL.ITA.AAC.H.265.mkv")
		val plain = candidate("Film.2021.720p.WEB-DL.AAC.H.264.mkv")
		assertEquals(plain.name, Ranking.sort(listOf(italian, plain), tv, 100.0, Title("tt1", minutes = 100), wanted = listOf("sr", "en")).first().name)
		assertEquals(italian.name, Ranking.sort(listOf(italian, plain), tv, 100.0, Title("tt1", minutes = 100), wanted = listOf("it")).first().name)
	}
}
