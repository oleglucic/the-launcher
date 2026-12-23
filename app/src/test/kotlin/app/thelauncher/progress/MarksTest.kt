package app.thelauncher.progress

import app.thelauncher.hero.HeroItem
import app.thelauncher.player.WatchHistory
import app.thelauncher.player.Watched
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarksTest {
	private val show = HeroItem(id = "tt1", type = "series", title = "Show")
	private val film = HeroItem(id = "tt2", type = "movie", title = "Film")
	private val order = listOf("1:1", "1:2", "1:3", "2:1")

	private fun mark(old: Watched?, episodes: Set<String>, watched: Boolean, elsewhere: Set<String> = emptySet()) =
		WatchHistory.marked(old, show, episodes, watched, order, elsewhere, 5)

	@Test fun `what was watched elsewhere since isn't open any more`() {
		val started = Watched(film, positionMs = 1_000, durationMs = 10_000, at = 1_000_000)
		val episode = Watched(show, 1, 2, positionMs = 1_000, durationMs = 10_000, at = 1_000_000)
		fun open(vararg entries: LibraryEntry) = app.thelauncher.player.Playback.stillOpen(listOf(started, episode), entries.toList())
		val seen = LibraryEntry("1", "tt2", "movie", "Film", status = Library.COMPLETED, at = 2_000_000)
		assertEquals(listOf(episode), open(seen))
		// Watched before, now being watched again.
		assertEquals(listOf(started, episode), open(seen.copy(at = 500_000)))
		val series = LibraryEntry("2", "tt1", "series", "Show", status = Library.WATCHING, watched = setOf("1:1"), at = 2_000_000)
		assertEquals(listOf(started, episode), open(series))
		assertEquals(listOf(started), open(series.copy(watched = setOf("1:1", "1:2"))))
	}

	@Test fun `goes on after the last watched episode, across seasons`() {
		val w = mark(null, setOf("1:3"), true)!!
		assertEquals(2 to 1, w.season to w.episode)
		assertFalse(w.finished)
		assertTrue(mark(w, setOf("2:1"), true)!!.finished)
	}

	@Test fun `taking back an old episode doesn't move the place`() {
		val w = mark(mark(null, setOf("1:1", "1:2", "1:3"), true), setOf("1:1"), false)!!
		assertEquals(2 to 1, w.season to w.episode)
		assertEquals(setOf("1:2", "1:3"), w.done)
	}

	@Test fun `taking back the last one goes back to it, taking back all forgets the show`() {
		val w = mark(null, setOf("1:1", "1:2"), true)
		assertEquals(1 to 2, mark(w, setOf("1:2"), false)!!.let { it.season to it.episode })
		assertNull(mark(w, order.toSet(), false))
	}

	@Test fun `an episode in progress keeps its place, unless it's the one marked`() {
		val half = Watched(show, 1, 2, positionMs = 1000, durationMs = 5000)
		assertEquals(1000L, mark(half, setOf("1:1"), true)!!.positionMs)
		assertEquals(1 to 3, mark(half, setOf("1:2"), true)!!.let { it.season to it.episode })
	}

	@Test fun `episodes watched elsewhere count, specials don't move the story`() {
		assertEquals(2 to 1, mark(null, setOf("1:1"), true, elsewhere = setOf("1:2", "1:3"))!!.let { it.season to it.episode })
		assertTrue(mark(null, setOf("0:1"), true)!!.finished)
	}

	@Test fun `a show completed in one go keeps the rest when one episode is taken back`() {
		val done = LibraryEntry("7", "tt1", "series", "Show", status = Library.COMPLETED)
		val e = Library.marked(done, show, setOf("2:1"), false, order, 5)!!
		assertEquals(Library.WATCHING, e.status)
		assertEquals(setOf("1:1", "1:2", "1:3"), e.watched)
		assertEquals(Library.COMPLETED, Library.marked(e, show, setOf("2:1"), true, order, 6)!!.status)
	}

	@Test fun `a film is watched or gone`() {
		assertEquals(Library.COMPLETED, Library.marked(null, film, null, true, emptyList(), 5)!!.status)
		assertNull(Library.marked(LibraryEntry("8", "tt2", "movie", "Film", status = Library.COMPLETED), film, null, false, emptyList(), 5))
	}

	@Test fun `shelves mix this TV and Simkl, and the TV knows better`() {
		val entries = listOf(
			LibraryEntry("7", "tt1", "series", "Show", status = Library.WATCHING, at = 50),
			LibraryEntry("8", "tt2", "movie", "Film", status = Library.COMPLETED, at = 90),
			LibraryEntry("9", "tt3", "movie", "Later", status = Library.PLANNED, at = 10),
		)
		val history = listOf(Watched(film, positionMs = 10, durationMs = 100, at = 99))
		assertEquals(listOf("tt2", "tt1"), Library.shelf(Library.WATCHING, entries, history).map { it.id })
		assertEquals(emptyList<String>(), Library.shelf(Library.COMPLETED, entries, history).map { it.id })
		assertEquals(listOf("tt3"), Library.shelf(Library.PLANNED, entries, history).map { it.id })
	}

	@Test fun `My list gains and loses a title at once, and Simkl's answer replaces the note`() {
		val seen = LibraryEntry("8", "tt9", "movie", "Seen", status = Library.COMPLETED)
		val with = Library.planned(listOf(seen), film, true, 5)
		assertEquals(listOf("tt2", "tt9"), with.map { it.id })
		assertEquals(listOf("tt2"), Library.shelf(Library.PLANNED, with, emptyList()).map { it.id })
		assertEquals(listOf(seen), Library.planned(with, film, false, 6))
		val watched = LibraryEntry("70", "tt2", "movie", "Film", status = Library.COMPLETED)
		assertEquals(listOf(watched, seen), Library.together(listOf(watched), with, null))
		assertEquals(listOf(watched), Library.together(listOf(watched), with, setOf("70")))
	}

	@Test fun `only episodes have a picture of their own`() {
		assertEquals("https://episodes.metahub.space/tt1/2/3/w500.jpg", app.thelauncher.player.Playback.still("tt1", 2, 3))
		assertNull(app.thelauncher.player.Playback.still("tt2", null, null))
		assertNull(app.thelauncher.player.Playback.still("tmdb:5", 1, 1))
	}

	@Test fun `reads Simkl's lists`() {
		val answer = Json.parseToJsonElement(
			"""{"shows":[{"last_watched_at":"2026-05-15T00:35:15Z","user_rating":8,"status":"watching","show":{"title":"Show","year":2010,"ids":{"simkl":2090,"imdb":"tt1","tmdb":"5"}},"seasons":[{"number":1,"episodes":[{"number":2},{"number":3}]}]}],
			"movies":[{"added_to_watchlist_at":"2026-05-15T00:35:15Z","last_watched_at":null,"user_rating":null,"status":"plantowatch","movie":{"title":"Film","ids":{"simkl":3,"tmdb":"9"}}}]}""",
		) as JsonObject
		val ratings = mutableMapOf<String, Int?>()
		val list = Library.read(answer, ratings)
		assertEquals(listOf("tmdb:9", "tt1"), list.map { it.id })
		assertEquals(setOf("1:2", "1:3"), list[1].watched)
		assertEquals(mapOf<String, Int?>("tt1" to 8), ratings)
	}

	@Test fun `names every episode to the services`() {
		assertEquals(
			"""{"shows":[{"ids":{"imdb":"tt1"},"seasons":[{"number":1,"episodes":[{"number":2},{"number":10}]},{"number":2,"episodes":[{"number":1}]}]}]}""",
			Watching("tt1").markBody(listOf("2:1", "1:10", "1:2"), null).toString(),
		)
		assertEquals("""{"movies":[{"ids":{"imdb":"tt2"},"watched_at":"1970-01-01T00:00:05Z"}]}""", Watching("tt2").markBody(emptyList(), 5_400).toString())
	}
}
