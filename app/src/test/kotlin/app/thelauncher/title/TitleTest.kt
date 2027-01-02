package app.thelauncher.title

import app.thelauncher.hero.HeroItem
import app.thelauncher.player.Playback
import app.thelauncher.player.ResumePoint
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
	@Test fun thePauseScreenTellsOfTheEpisodeAndNeverOfTheSeries() {
		val series = TitleDetails(HeroItem(id = "tt1", type = "series", title = "A", description = "the series"))
		assertEquals("this episode", pauseText(series, true, Episode(1, 2, overview = "this episode")))
		assertNull(pauseText(series, true, Episode(1, 2)))
		assertNull(pauseText(series, true, null))
		assertEquals("the series", pauseText(series, false, null)) // a film's own text
	}

	@Test fun anEpisodeWithoutATextGetsTheEnglishOne() {
		assertEquals(Episode(1, 2, overview = "text", english = true), withEnglish(Episode(1, 2), "text"))
		assertEquals(Episode(1, 2, overview = "tekst"), withEnglish(Episode(1, 2, overview = "tekst"), "text"))
		assertEquals(Episode(1, 2), withEnglish(Episode(1, 2), null))
	}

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

	@Test fun resultsWithoutAPictureComeLastAndTwinsAreJoined() {
		fun item(id: String, title: String, poster: String?) = HeroItem(id = id, type = "movie", title = title, year = "2001", posterUrl = poster)
		val out = TitleRepository.tidy(listOf(item("1", "Other", null), item("2", "Film", "a"), item("3", "Film again", "a"), item("4", "Film", null), item("5", "Film", "b")))
		assertEquals(listOf("2", "5", "1"), out.map { it.id })
	}

	@Test fun rolesAndCollectionsInSerbian() {
		assertEquals("Lično - voditelj", TitleRepository.role("Self - Host", serbian = true))
		assertEquals("Jessica (glas)", TitleRepository.role("Jessica (voice)", serbian = true))
		assertEquals("Selfridge", TitleRepository.role("Selfridge", serbian = true))
		assertEquals("Paul", TitleRepository.role("Paul (uncredited)", serbian = false))
		assertNull(TitleRepository.role("(uncredited)", serbian = true))
		assertEquals("Dune – kolekcija", TitleRepository.collection("Dune Collection", serbian = true))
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

	private val series = TitleDetails(
		HeroItem(id = "tt1", type = "series", title = "Series"),
		episodes = listOf(Episode(0, 1), Episode(1, 1), Episode(1, 2), Episode(2, 1), Episode(2, 2, airedAt = Long.MAX_VALUE)),
	)

	@Test fun playGoesOnAfterTheLastWatchedEpisode() {
		assertEquals(1 to 1, Playback.episodeToPlay(series, null))
		assertEquals(2 to 1, Playback.episodeToPlay(series, null) { it in setOf("1:1", "1:2") })
		// A gap in what was marked doesn't send anyone back.
		assertEquals(2 to 1, Playback.episodeToPlay(series, null) { it == "1:2" })
		// All seen that's out: from the start, never one that hasn't aired.
		assertEquals(1 to 1, Playback.episodeToPlay(series, null) { true })
		assertEquals(1 to 2, Playback.episodeToPlay(series, ResumePoint(1, 2, 5_000, 0.1f, 0)) { it == "2:1" })
	}

	@Test fun peopleKeepTheirOwnNames() {
		fun person(name: String, original: String) = kotlinx.serialization.json.JsonObject(mapOf("name" to kotlinx.serialization.json.JsonPrimitive(name), "original_name" to kotlinx.serialization.json.JsonPrimitive(original)))
		assertEquals("Denis Villeneuve", TitleRepository.called(person("Дени Вилнев", "Denis Villeneuve")))
		assertEquals("Timothée Chalamet", TitleRepository.called(person("Timothée Chalamet", "Timothée Chalamet")))
		assertEquals("Emir Kusturica", TitleRepository.called(person("Емир Кустурица", "Емир Кустурица")))
	}

	@Test fun aTextCutOffAtItsSourceEndsWithAWholeSentence() {
		assertEquals("Paul leaves home.", TitleRepository.whole("Paul leaves home. On the desert planet he must..."))
		assertEquals("Paul leaves home.", TitleRepository.whole("Paul leaves home. On the desert planet he must…"))
		assertEquals("He must...", TitleRepository.whole("He must..."))
		assertEquals("All of it.", TitleRepository.whole("All of it. "))
	}

	@Test fun theShortTextFitsTwoLines() {
		val short = "A young heir travels to the most dangerous planet in the universe."
		val long = "Paul leaves home with his family for a desert planet. " + "There, he meets a people who have waited for him for a very long time. ".repeat(4)
		assertEquals(short, TitleRepository.brief(listOf(long, short)))
		assertEquals("Paul leaves home with his family for a desert planet. There, he meets a people who have waited for him for a very long time.", TitleRepository.brief(listOf(long)))
		assertNull(TitleRepository.brief(emptyList()))
	}
}
