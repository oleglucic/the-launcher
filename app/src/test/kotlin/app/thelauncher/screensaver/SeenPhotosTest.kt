package app.thelauncher.screensaver

import org.junit.Assert.assertEquals
import org.junit.Test

class SeenPhotosTest {
	@Test fun newOnesFirstThenTheOldest() {
		val days = mapOf("yesterday" to 20_000, "last month" to 19_970)
		assertEquals(listOf("new", "never", "last month", "yesterday"), SeenPhotos.order(listOf("yesterday", "new", "last month", "never")) { days[it] })
	}
}
