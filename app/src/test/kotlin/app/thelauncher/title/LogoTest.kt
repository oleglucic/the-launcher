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

	@Test fun `a drawing before a picture`() = assertEquals("original/b.svg", logo("en" to "a.png", "en" to "b.svg"))

	@Test fun `an English picture before a drawing without a language`() = assertEquals("w500/b.png", logo(null to "a.svg", "en" to "b.png"))

	@Test fun `other languages are left out`() = assertEquals(null, logo("de" to "a.png"))
}
