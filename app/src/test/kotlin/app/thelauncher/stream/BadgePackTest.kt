package app.thelauncher.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class BadgePackTest {
	private fun pack(vararg rules: Pair<String, String>) = rules.joinToString(",", "{\"filters\":[", "],\"groups\":[]}") { (pattern, name) ->
		"{\"id\":\"$name\",\"name\":\"$name\",\"pattern\":\"${pattern.replace("\\", "\\\\")}\",\"imageURL\":\"https://example.test/$name.svg\",\"tagStyle\":\"bordered\"}"
	}

	@Test fun `finds the pictures for what we show`() {
		val found = BadgePack.read(pack(
			"(?i)\\b(4k|2160p|uhd)\\b" to "4k", "(?i)\\b(dolby.?vision|dovi|DV)\\b" to "dv", "(?i)\\bhdr10\\b" to "hdr",
			"(?i)\\bdolby.?atmos\\b" to "atmos", "^(?=.*[^0-9]5[. ][01](?![0-9]))(?!.*[^0-9][7-8][. ][01](?![0-9]))" to "51", "(?i)\\bhevc\\b" to "hevc",
		))
		assertEquals(
			mapOf("4K" to "4k", "Dolby Vision" to "dv", "HDR" to "hdr", "Atmos" to "atmos", "5.1" to "51").mapValues { "https://example.test/${it.value}.svg" },
			found,
		)
	}

	@Test fun `tells the Dolby sounds apart`() {
		val found = BadgePack.read(pack(
			"(?<![0-9])5[. ]1(?![0-9])" to "51", "(?i)\\b(?:ddp|e-?ac-?3|dd\\+)" to "ddp", "(?i)\\b(?:dd|ac-?3)\\b" to "dd",
		))
		assertEquals(mapOf("Dolby Digital+" to "ddp", "Dolby Digital" to "dd", "5.1" to "51").mapValues { "https://example.test/${it.value}.svg" }, found)
	}

	@Test fun `a broken rule doesn't cost the rest`() {
		assertEquals(setOf("1080p"), BadgePack.read(pack("(?i)(1080p" to "bad", "1080p" to "good")).keys)
	}

	@Test fun `a pack can carry its pictures`() {
		fun one(picture: String) = BadgePack.read("{\"filters\":[{\"pattern\":\"1080p\",\"imageURL\":\"$picture\"}]}")
		val picture = "data:image/svg+xml;base64,PHN2Zy8+"
		assertEquals(mapOf("1080p" to picture), one(picture))
		assertEquals("<svg/>", String(BadgePack.inside(picture)!!))
		assertEquals(emptyMap<String, String>(), one("data:image/svg+xml;base64,not a picture"))
		assertEquals(emptyMap<String, String>(), one("http://example.test/a.png"))
	}

	@Test fun `a page about a file becomes the file`() {
		assertEquals("https://pastebin.com/raw/Ab12Cd34", BadgePack.raw("https://pastebin.com/Ab12Cd34"))
		assertEquals("https://pastebin.com/raw/Ab12Cd34", BadgePack.raw("https://pastebin.com/raw/Ab12Cd34"))
		assertEquals("https://raw.githubusercontent.com/a/b/main/x/y.json", BadgePack.raw("https://github.com/a/b/blob/main/x/y.json"))
		assertEquals("https://example.test/y.json", BadgePack.raw("https://example.test/y.json"))
	}
}
