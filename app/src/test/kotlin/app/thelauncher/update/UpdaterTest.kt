package app.thelauncher.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
	private fun release(code: Int, url: String = "https://github.com/oleglucic/the-launcher/releases/download/v0.8.14/launcher-0.8.14.apk") =
		"""{"versionCode": $code, "versionName": "0.8.14", "apkUrl": "$url", "sha256": "ab12", "minSdk": 30}"""

	@Test
	fun onlyAHigherVersionIsAnUpdate() {
		assertEquals("0.8.14", Updater.newer(release(814), installed = 813)?.version)
		assertNull(Updater.newer(release(813), installed = 813))
		assertNull(Updater.newer(release(812), installed = 813))
	}

	@Test
	fun neverTakesAnAppFromElsewhere() {
		assertThrows(IllegalStateException::class.java) { Updater.newer(release(814, "https://example.net/launcher.apk"), installed = 813) }
		assertThrows(IllegalStateException::class.java) { Updater.newer(release(814, "https://github.com/someone/the-launcher/launcher.apk"), installed = 813) }
	}

	@Test
	fun anAnswerThatIsNoReleaseIsNotUpToDate() {
		assertThrows(IllegalStateException::class.java) { Updater.newer("{}", installed = 813) }
	}

	@Test
	fun saysNoInternetOnlyWhenThatIsTheReason() {
		assertEquals(UpdateLook.NoInternet, Updater.problem(java.net.UnknownHostException("github.com")))
		assertEquals(UpdateLook.NoInternet, Updater.problem(java.net.SocketTimeoutException()))
		assertEquals(UpdateLook.Failed, Updater.problem(IllegalStateException("HTTP 503")))
		assertEquals(UpdateLook.Failed, Updater.problem(java.io.IOException("No space left on device")))
	}

	private val day = 24 * 60 * 60 * 1000L
	private val now = 1_800_000_000_000L

	@Test
	fun asksOnceADay() {
		assertTrue(Updater.due(now, checkedAt = 0, retryAt = 0))
		assertFalse(Updater.due(now, checkedAt = now - day + 1, retryAt = 0))
		assertTrue(Updater.due(now, checkedAt = now - day, retryAt = 0))
	}

	/** Without internet nothing was checked: again soon, not tomorrow, but not at every press of Home either. */
	@Test
	fun aCheckThatDidNotGetThroughIsTriedAgainSoon() {
		val again = now + Updater.pause(UpdateLook.NoInternet)!!
		assertFalse(Updater.due(now + 1_000, checkedAt = 0, retryAt = again))
		assertTrue(Updater.due(again, checkedAt = 0, retryAt = again))
		assertTrue(Updater.pause(UpdateLook.NoInternet)!! <= 10 * 60 * 1000L)
		// A broken download is ten megabytes each time.
		assertTrue(Updater.pause(UpdateLook.Failed)!! >= 60 * 60 * 1000L)
		assertNull(Updater.pause(UpdateLook.UpToDate))
		assertNull(Updater.pause(UpdateLook.Ready("0.8.14")))
	}

	/** A TV without internet often has the wrong date: a time in the future must not hold updates up. */
	@Test
	fun aClockThatWasAheadDoesNotStopIt() {
		assertTrue(Updater.due(now, checkedAt = now + 30 * day, retryAt = 0))
		assertTrue(Updater.due(now, checkedAt = 0, retryAt = now + 30 * day))
	}
}
