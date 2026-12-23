package app.thelauncher.stream

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StreamMemoryTest {
	@get:Rule val folder = TemporaryFolder()

	private fun candidate(hash: String?, url: String?) = Candidate(hash, url, "Film.2024.1080p", null, Release.parse("Film.2024.1080p", "", null))

	@Test fun linksAreKeptForADayAndReleasesLonger() {
		val memory = StreamMemory(folder.root)
		memory.write("film", listOf(candidate("a".repeat(40), null), candidate(null, "https://example.test/film"), candidate(null, null)))
		assertEquals(2, memory.read("film").size)
		assertEquals("https://example.test/film", memory.read("film")[1].url)
		folder.root.listFiles()!!.forEach { it.setLastModified(System.currentTimeMillis() - 2 * 86_400_000L) }
		assertEquals(listOf("a".repeat(40)), memory.read("film").map { it.hash })
		memory.clear()
		assertEquals(0, memory.read("film").size)
	}
}
