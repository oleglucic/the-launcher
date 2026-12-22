package app.thelauncher.title

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentsTest {
	private val hour = 3_600_000L
	private fun read(json: String) = Segments.read(Json.parseToJsonElement(json).jsonObject)

	@Test
	fun readsWhatIsTimed() {
		val found = read("""{"intro":{"start_ms":314500,"end_ms":331000},"recap":null,"outro":{"start_ms":2843000,"end_ms":2901000},"no_intro":false}""")
		assertEquals(listOf(Segment(Segment.Kind.Intro, 314_500, 331_000), Segment(Segment.Kind.Credits, 2_843_000, 2_901_000)), found)
		assertEquals(emptyList<Segment>(), Segments.read(null))
	}

	@Test
	fun leavesOutTimesFromAnotherCut() {
		val late = Segment(Segment.Kind.Credits, hour + 1, hour + 60_000)
		val long = Segment(Segment.Kind.Intro, 0, 900_000)
		val good = Segment(Segment.Kind.Intro, 10_000, 70_000)
		assertEquals(listOf(good), Segments.plausible(listOf(late, long, good), hour))
	}

	@Test
	fun offersOnlyWhatHasSomethingAfterIt() {
		val intro = Segment(Segment.Kind.Intro, 10_000, 70_000)
		assertFalse(intro.skippable(9_000, hour))
		assertTrue(intro.skippable(10_000, hour))
		assertFalse(intro.skippable(68_000, hour))
		assertFalse(Segment(Segment.Kind.Credits, hour - 60_000, hour - 25_000).skippable(hour - 50_000, hour))
		assertFalse(Segment(Segment.Kind.Credits, hour - 60_000, Long.MAX_VALUE).skippable(hour - 50_000, hour))
		assertTrue(Segment(Segment.Kind.Credits, hour - 60_000, hour - 25_000, more = true).skippable(hour - 50_000, hour))
		// A scene after the credits.
		assertTrue(Segment(Segment.Kind.Credits, hour - 300_000, hour - 90_000).skippable(hour - 200_000, hour))
	}
}
