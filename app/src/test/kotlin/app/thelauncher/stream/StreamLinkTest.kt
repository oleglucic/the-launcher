package app.thelauncher.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamLinkTest {
	private val id = "ABCDEF0123456789abcdef0123456789abcdef01"
	private val setup = "1111111111222222222233333333334444444444"

	@Test fun `finds the release in a link`() {
		assertEquals(id.lowercase(), StreamFinder.releaseId("https://addon.example/resolve/$id/0/film.mkv", "https://addon.example/manifest.json"))
	}

	@Test fun `the user's own setup is not a release`() {
		val manifest = "https://addon.example/$setup/manifest.json"
		assertNull(StreamFinder.releaseId("https://addon.example/$setup/play/12", manifest))
		assertEquals(id.lowercase(), StreamFinder.releaseId("https://addon.example/$setup/play/$id", manifest))
	}

	@Test fun `longer codes are not cut into a release`() {
		assertNull(StreamFinder.releaseId("https://addon.example/play/${id}ff", "https://addon.example/manifest.json"))
	}

	@Test fun `a wait clip is too short, a shorter cut is not`() {
		assertEquals(48 * 60_000L, StreamFinder.shortest(120))
		assertEquals(120_000L, StreamFinder.shortest(null))
	}
}
