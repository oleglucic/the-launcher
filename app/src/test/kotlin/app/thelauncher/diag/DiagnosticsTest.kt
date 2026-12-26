package app.thelauncher.diag

import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticsTest {
	@Test
	fun neverNamesSomeonesOwnServer() {
		assertEquals("api.simkl.com", Diagnostics.publicHost("api.simkl.com"))
		assertEquals("private", Diagnostics.publicHost("my-addon.example.net"))
		assertEquals("private", Diagnostics.publicHost("notsimkl.com"))
	}

	@Test
	fun saysWhereAWarningCameFrom() {
		fun at(name: String, line: Int) = StackTraceElement(name, "a", "SourceFile", line)
		assertEquals("hero.HeroRepository.a:12", Diagnostics.place(arrayOf(at("java.net.Socket", 1), at("app.thelauncher.diag.Diagnostics", 2), at("app.thelauncher.hero.HeroRepository", 12))))
		assertEquals(null, Diagnostics.place(arrayOf(at("java.net.Socket", 1))))
	}

	@Test
	fun takesAddressesOutOfErrorTexts() {
		assertEquals("Unexpected end from <address>", Diagnostics.withoutAddresses("Unexpected end from https://cdn.example.net/dl?token=abc"))
		assertEquals("Unable to resolve <address>: No address", Diagnostics.withoutAddresses("Unable to resolve host \"my.example.net\": No address"))
		assertEquals("Failed to connect to <address>", Diagnostics.withoutAddresses("Failed to connect to my.example.net/1.2.3.4:443"))
	}
}
