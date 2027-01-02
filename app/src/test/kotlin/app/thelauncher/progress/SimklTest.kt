package app.thelauncher.progress

import app.thelauncher.hero.HeroItem
import app.thelauncher.player.Playback
import app.thelauncher.player.Watched
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SimklTest {
	private fun json(text: String) = Json.parseToJsonElement(text)
	private fun read(text: String) = Library.read(json(text) as JsonObject, mutableMapOf())

	/** /sync spells it small and /scrobble big: both only mean "a little later", and the mark must not be thrown away. */
	@Test fun `busy is never a no`() {
		assertEquals(ProgressService.Reply.Later, SimklAccount.replyTo(400, """{"error":"rate_limit"}"""))
		assertEquals(ProgressService.Reply.Later, SimklAccount.replyTo(400, """{"error":"RATE_LIMIT"}"""))
		assertEquals(ProgressService.Reply.Later, SimklAccount.replyTo(429, ""))
		assertEquals(ProgressService.Reply.Refused, SimklAccount.replyTo(400, """{"error":"empty_field"}"""))
		// Nothing was paused there: then it's gone already.
		assertEquals(ProgressService.Reply.Done, SimklAccount.replyTo(409, """{"error":"empty"}"""))
	}

	@Test fun `a new day begins at midnight in New York`() {
		assertEquals(Instant.parse("2027-01-03T05:00:00Z").toEpochMilli(), SimklAccount.newDay(Instant.parse("2027-01-02T12:00:00Z").toEpochMilli()))
		assertEquals(Instant.parse("2027-07-02T04:00:00Z").toEpochMilli(), SimklAccount.newDay(Instant.parse("2027-07-02T03:00:00Z").toEpochMilli()))
	}

	@Test fun `reads what comes next, and when it aired`() {
		val e = read("""{"shows":[{"status":"watching","last_watched_at":"2027-01-01T00:00:00Z","next_to_watch":"S08E03","next_to_watch_info":{"season":8,"episode":3,"date":"2027-01-01T21:00:00-05:00"},"show":{"title":"Show","ids":{"simkl":1,"imdb":"tt1"}}}]}""").single()
		assertEquals("8:3", e.next)
		assertEquals(Instant.parse("2027-01-02T02:00:00Z").toEpochMilli(), e.nextAt)
		assertTrue(SimklRepository.isNew(e.nextAt, e.nextAt + 1000))
		assertFalse(SimklRepository.isNew(e.nextAt, e.nextAt + 8L * 24 * 3_600_000))
		assertFalse(SimklRepository.isNew(0, 1000))
	}

	private val anime = """{"anime":[
		{"status":"completed","anime_type":"tv","mapped_tvdb_seasons":[1],"last_watched_at":"2026-01-01T00:00:00Z","show":{"title":"Anime","ids":{"simkl":1,"imdb":"tt5"}}},
		{"status":"watching","anime_type":"tv","mapped_tvdb_seasons":[2],"last_watched_at":"2026-02-01T00:00:00Z","next_to_watch":"S01E04","show":{"title":"Anime 2","ids":{"simkl":2,"imdb":"tt5"}},
			"seasons":[{"number":1,"episodes":[{"number":3,"tvdb":{"season":2,"episode":3}}]}]}]}"""

	@Test fun `anime is counted by its usual seasons and is one title`() {
		val parts = read(anime)
		assertEquals(listOf(listOf(1), emptyList()), parts.map { it.seasons })
		assertEquals("2:4", parts[1].next)
		val whole = Library.whole(parts).single()
		assertEquals("2", whole.simkl)
		assertEquals(Library.WATCHING, whole.status)
		assertTrue(whole.has("1:7"))
		assertTrue(whole.has("2:3"))
		assertFalse(whole.has("2:4"))
		// A change of one season leaves the other where it was.
		assertEquals(setOf("1", "2"), Library.together(listOf(parts[1].copy(watched = setOf("2:3", "2:4"))), parts, null).map { it.simkl }.toSet())
	}

	private val show = HeroItem(id = "tt1", type = "series", title = "Show")

	@Test fun `a show put aside leaves the row until it is played again`() {
		val begun = Watched(show, 1, 2, positionMs = 1_000, durationMs = 10_000, at = 1_000_000)
		val before = LibraryEntry("1", "tt1", "series", "Show", status = Library.WATCHING, at = 900_000)
		val held = Library.moved(listOf(before.copy(status = Library.HOLD)), listOf(before), 2_000_000).single()
		assertEquals(2_000_000L, held.moved)
		assertEquals(emptyList<Watched>(), Playback.stillOpen(listOf(begun), listOf(held)))
		assertEquals(1, Playback.stillOpen(listOf(begun.copy(at = 3_000_000)), listOf(held)).size)
		assertEquals(listOf("tt1"), Library.shelf(Library.HOLD, listOf(held), listOf(begun)).map { it.id })
		assertEquals(emptyList<String>(), Library.shelf(Library.WATCHING, listOf(held), listOf(begun)).map { it.id })
	}

	@Test fun `says which list, and the usual seasons of anime, to Simkl only`() {
		assertEquals("""{"shows":[{"to":"hold","title":"Show","year":2020,"ids":{"imdb":"tt1"}}]}""", Watching("tt1", name = "Show", year = 2020).listBody("hold").toString())
		assertTrue("\"use_tvdb_anime_seasons\":true" in Watching("tt1").markBody(listOf("1:1"), null, simkl = true).toString())
		assertFalse("use_tvdb" in Watching("tt1").markBody(listOf("1:1"), null).toString())
		// Taken off the "paused" list: no percentage.
		assertEquals("""{"movie":{"ids":{"imdb":"tt2"}}}""", Watching("tt2").body(null, nested = false).toString())
	}

	@Test fun `finds endings and the first episode`() {
		val about = SimklExtras.episodes(json("""[{"type":"special","episode":1,"finale_type":2},{"season":1,"episode":1,"type":"episode","date":"2027-01-01T00:00:00Z","finale_type":null},{"season":1,"episode":8,"type":"episode","finale_type":2}]"""), 5)
		assertEquals(mapOf("1:8" to SimklExtras.SEASON), about.finales)
		assertEquals(Instant.parse("2027-01-01T00:00:00Z").toEpochMilli(), about.premiere)
	}

	@Test fun `a date that can still change is asked for again`() {
		val day = 24 * 3_600_000L
		val now = 100 * day
		assertFalse(SimklExtras.fresh(SimklExtras.About(now - 2 * day), now))
		assertTrue(SimklExtras.fresh(SimklExtras.About(now - 2 * day, premiere = now - 10 * day), now))
		assertFalse(SimklExtras.fresh(SimklExtras.About(now - 4 * day, premiere = now + 10 * day), now))
	}

	@Test fun `follows what the person chose on Simkl`() {
		val c = SimklChoices.read(json("""{"account":{"type":"vip"},"preferences":{"spoilers":{"hide_episode_images":true,"hide_ratings":true},"dashboard":{"my_list":{"premieres_days":0}}}}""") as JsonObject)
		assertTrue(c.hidePictures && c.hideRatings && c.paid)
		assertFalse(c.hideTitles || c.hideTexts)
		assertEquals(0, c.premiereDays)
		assertEquals(14, SimklChoices.read(JsonObject(emptyMap())).premiereDays)
	}

	@Test fun `reads what is trending`() {
		val list = SimklTrending.items(json("""[{"title":"Film","poster":"1/2","release_date":"03/26/2026","ids":{"simkl_id":1,"imdb":"tt7"}},{"title":"No id","ids":{}}]"""), "movie")
		assertEquals(listOf("tt7" to "2026"), list.map { it.id to it.year })
	}
}
