package app.thelauncher.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TorznabTest {
	private val id = "ABCDEF0123456789abcdef0123456789abcdef01"
	private fun item(name: String, imdb: String, hash: String = id) = """<item><title>$name</title><size>2000000000</size>
		<torznab:attr name="imdb" value="$imdb"/><torznab:attr name="infohash" value="$hash"/><torznab:attr name="seeders" value="12"/></item>"""
	private fun page(vararg items: String) = """<?xml version="1.0"?><rss xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel><title>x</title>${items.joinToString("")}</channel></rss>"""

	@Test fun `reads name, id, size and seeders`() {
		val c = Torznab.read(page(item("Some &amp; Film 1968 1080p BluRay x264", "tt0063350")), "tt0063350").single()
		assertEquals("Some & Film 1968 1080p BluRay x264", c.name)
		assertEquals(id.lowercase(), c.hash)
		assertEquals(2_000_000_000L, c.release.size)
		assertEquals(12, c.release.seeders)
		assertEquals(1080, c.release.height)
	}

	@Test fun `another film or no usable id is left out`() {
		assertTrue(Torznab.read(page(item("Other 1999 720p", "tt0133093"), item("Film 1968 720p", "tt0063350", hash = "short")), "tt0063350").isEmpty())
	}

	@Test fun `asks for the title and keeps the user's key`() {
		assertEquals("https://x.example/torznab/api?apikey=k&t=movie&imdbid=tt0063350", Torznab.address("https://x.example/torznab/api?t=search&apikey=k", Title("tt0063350")))
		assertEquals("https://x.example/api?t=tvsearch&imdbid=tt0903747&season=1&ep=2", Torznab.address("https://x.example/api", Title("tt0903747", 1, 2)))
	}

	@Test fun `addons and services are told apart`() {
		assertTrue(Torznab.isAddress("https://x.example/v0/torznab/api?apikey=k"))
		assertFalse(Torznab.isAddress("https://x.example/api/manifest.json"))
		assertFalse(Torznab.isAddress("https://x.example/manifest.json"))
	}

	@Test fun `the service's own name is read for its credit`() {
		assertEquals("https://x.example/api?apikey=k&t=caps", Torznab.capabilities("https://x.example/api?apikey=k"))
		assertEquals("Some Service", Torznab.serverName("""<caps><server version="1.0" title="Some Service"/></caps>"""))
	}
}
