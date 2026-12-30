package app.thelauncher.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
}
