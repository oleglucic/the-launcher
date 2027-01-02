package app.thelauncher.progress

import org.junit.Assert.assertEquals
import org.junit.Test

/** A line without "48 min left" under it: Simkl only sends the share that was watched. */
class UntimedTest {
	private fun untimed(subtitle: String?, progress: Float?) =
		SimklRepository.untimed(ProgressItem("k", "Film", subtitle, progress, null, null, 0))

	@Test fun knowsWhichCardsMissTheirTime() {
		assertEquals(true, untimed("", 0.6f))
		assertEquals(true, untimed(null, 0.004f))
		assertEquals(true, untimed("S3 E12", 0.2f))
		assertEquals(false, untimed("S3 E12, 21 min left", 0.2f))
		assertEquals(false, untimed("48 min left", 0.5f))
		// Next up: nothing has been started.
		assertEquals(false, untimed("Next up: S2 E5", null))
	}
}
