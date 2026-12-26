package app.thelauncher.diag

import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmLogTest {
	@Test
	fun whatIsCountedLandsOnTheTimeline() {
		FilmLog.begin("film", hour = 21)
		FilmLog.heard("player_switch:stalled")
		FilmLog.heard("streams_link_ms", 812)
		// Not about the film, or counted all the time.
		FilmLog.heard("dock_open:Netflix")
		FilmLog.heard("player_dropped_frames")
		val events = FilmLog.look()!!.events.map { it.substringAfter("s ") }
		assertEquals(listOf("switch:stalled", "streams_link_ms 812"), events)
		FilmLog.finish("closed")
		assertFalse(FilmLog.going)
		FilmLog.heard("player_open") // nobody listens: nothing happens
		assertNull(FilmLog.look())
	}

	@Test
	fun keepsTheBeginningAndTheEnd() {
		FilmLog.begin("film", hour = 21)
		repeat(200) { FilmLog.note("e$it") }
		val r = FilmLog.look()!!
		assertEquals(90, r.events.size)
		assertEquals(110, r.more)
		assertTrue(r.events.first().endsWith("e0") && r.events.last().endsWith("e199"))
		FilmLog.finish("closed")
	}

	@Test
	fun whatIsNothingIsNotWritten() {
		val text = FilmLog.text(FilmRecord(21, "film", legs = mutableListOf(Leg(1, 8, "left", stalls = 2))))
		assertEquals("""{"hour":21,"kind":"film","legs":[{"n":1,"of":8,"end":"left","stalls":2}]}""", text)
	}

	@Test
	fun aReportNeverOutgrowsTheServer() {
		val films = JsonArray(List(100) { JsonObject(mapOf("n" to JsonPrimitive(it), "x" to JsonPrimitive("x".repeat(1_500)))) })
		val body = Reports.withFilms(JsonObject(mapOf("frames" to JsonPrimitive(1))), films)
		assertTrue(body.toString().length < 64 * 1024)
		val kept = body["films"]!!.jsonArray
		assertEquals(JsonPrimitive(99), (kept.last() as JsonObject)["n"]) // the latest are the ones that count
		assertEquals(JsonPrimitive(100 - kept.size), body["films_left_out"])
		assertTrue(Http.json.parseToJsonElement(body.toString()) is JsonObject)
	}

	@Test
	fun findsWhereTheAppHung() {
		val trace = """
			----- pid 1 -----
			"Signal Catcher" daemon prio=5
			  at app.thelauncher.wrong.Thread.a(SourceFile:1)

			"main" prio=5 tid=1 Blocked
			  | group="main"
			  at java.lang.Object.wait(Native method)
			  at app.thelauncher.hero.HeroRepository.b(SourceFile:42)

			"other" prio=5
		""".trimIndent()
		assertEquals("hero.HeroRepository.b:42", Exits.stuckAt(trace))
		assertEquals("android.os.BinderProxy.transactNative", Exits.stuckAt("\"main\" prio=5\n  at android.os.BinderProxy.transactNative(Native method)\n"))
		assertNull(Exits.stuckAt("nothing useful"))
	}
}
