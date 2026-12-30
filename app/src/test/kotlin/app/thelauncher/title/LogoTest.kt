package app.thelauncher.title

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LogoTest {
	private fun logo(vararg logos: Pair<String?, String>) = Tmdb.pictures(
		Json.parseToJsonElement(logos.joinToString(",", "{\"logos\":[", "]}") { (language, file) ->
			"{\"iso_639_1\":${language?.let { "\"$it\"" }},\"file_path\":\"/$file\",\"vote_average\":5}"
		}).jsonObject,
	).logo?.substringAfter("/t/p/")

	@Test fun `a picture before a drawing`() = assertEquals("w500/a.png", logo("en" to "b.svg", "en" to "a.png"))

	@Test fun `an English drawing before one without a language`() = assertEquals("original/b.svg", logo(null to "a.png", "en" to "b.svg"))

	@Test fun `other languages are left out`() = assertEquals(null, logo("de" to "a.png"))
}
