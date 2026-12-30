package app.thelauncher.dock

import org.junit.Assert.assertEquals
import org.junit.Test

class DockKeysTest {
	/** A console that sleeps isn't on the screen, but it keeps its place in the dock. */
	@Test fun whatIsAwayStaysInTheDock() {
		val old = listOf("nuvio", "spotify", "playstation", "move")
		val seen = setOf("nuvio", "spotify", "move", "kodi")
		assertEquals(listOf("spotify", "nuvio", "playstation", "move"), dockKeys(old, listOf("spotify", "nuvio", "move"), seen))
		assertEquals(listOf("nuvio", "spotify", "playstation", "move", "kodi"), dockKeys(old, listOf("nuvio", "spotify", "move", "kodi"), seen))
		assertEquals(listOf("nuvio", "playstation"), dockKeys(old, listOf("nuvio"), seen))
		assertEquals(listOf("nuvio"), dockKeys(null, listOf("nuvio"), seen))
	}
}
