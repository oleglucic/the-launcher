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
	fun takesAddressesOutOfErrorTexts() {
		assertEquals("Unexpected end from <address>", Diagnostics.withoutAddresses("Unexpected end from https://cdn.example.net/dl?token=abc"))
		assertEquals("Unable to resolve <address>: No address", Diagnostics.withoutAddresses("Unable to resolve host \"my.example.net\": No address"))
		assertEquals("Failed to connect to <address>", Diagnostics.withoutAddresses("Failed to connect to my.example.net/1.2.3.4:443"))
	}
}
