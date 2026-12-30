package app.thelauncher.allapps

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class AppNamesTest {
	private fun app(key: String, name: String, own: String = name, logo: Any? = null) = NamedApp(key, name, own, logo)

	@Test fun differentNamesStayAsTheyAre() =
		assertEquals(mapOf("a" to ShownName("Kodi"), "b" to ShownName("VLC")), AppNames.of(listOf(app("d", "Nuvio")), listOf(app("a", "Kodi"), app("b", "VLC"))))

	/** The dock says YouTube; the other one below is called what it calls itself. */
	@Test fun theAppsOwnNameComesFirst() {
		assertEquals(ShownName("TizenTube"), AppNames.of(listOf(app("yt", "YouTube")), listOf(app("tt", "YouTube", "TizenTube"))).getValue("tt"))
		val both = AppNames.of(emptyList(), listOf(app("yt", "YouTube"), app("tt", "YouTube", "TizenTube")))
		assertEquals(listOf("YouTube", "TizenTube"), both.values.map { it.text })
	}

	@Test fun thenTheirLogosTellThemApart() {
		val shown = AppNames.of(emptyList(), listOf(app("a", "Radio", logo = 1), app("b", "Radio", logo = 2)))
		assertEquals(listOf(ShownName("Radio", true), ShownName("Radio", true)), shown.values.toList())
	}

	@Test fun thenANumber() {
		assertEquals(listOf("Radio", "Radio 2", "Radio 3"), AppNames.of(emptyList(), listOf(app("a", "Radio"), app("b", "radio", "Radio"), app("c", "Radio"))).values.map { it.text })
		// One logo doesn't tell two apart, nor does the same one twice.
		assertEquals(listOf("Radio", "Radio 2"), AppNames.of(emptyList(), listOf(app("a", "Radio", logo = 1), app("b", "Radio"))).values.map { it.text })
		assertEquals(listOf("Radio", "Radio 2"), AppNames.of(emptyList(), listOf(app("a", "Radio", logo = 1), app("b", "Radio", logo = 1))).values.map { it.text })
		// A number that another app already has.
		assertEquals(listOf("Radio", "Radio 3", "Radio 2"), AppNames.of(emptyList(), listOf(app("a", "Radio"), app("b", "Radio"), app("c", "Radio 2"))).values.map { it.text })
	}

	@Test fun byTheAlphabetAndTwoBeforeTen() {
		val order = listOf("Aplikacija 10", "Šah", "aplikacija 2", "Sat", "Čitač", "Cirkus", "Disney+", "Aplikacija").sortedWith(ByName(Locale.forLanguageTag("sr-Latn-RS")))
		assertEquals(listOf("Aplikacija", "aplikacija 2", "Aplikacija 10", "Cirkus", "Čitač", "Disney+", "Sat", "Šah"), order)
	}
}
