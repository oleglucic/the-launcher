package app.thelauncher.baselineprofile

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records which code runs on a cold start of Home and the usual moves (hero, dock, Continue
 * watching, All apps), so Android compiles exactly that ahead of time when the APK is installed.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
	@get:Rule
	val rule = BaselineProfileRule()

	@Test
	fun home() = rule.collect(packageName = PACKAGE, includeInStartupProfile = true) {
		pressHome()
		startActivityAndWait(
			Intent().setComponent(ComponentName(PACKAGE, "app.thelauncher.home.HomeActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
		)
		device.waitForIdle()
		Thread.sleep(3_000) // hero, weather, catalogs settle
		repeat(4) { device.pressDPadRight(); Thread.sleep(400) } // hero buttons, carousel
		device.pressDPadUp(); Thread.sleep(600) // top bar / dock
		repeat(4) { device.pressDPadRight(); Thread.sleep(400) }
		repeat(3) { device.pressDPadDown(); Thread.sleep(800) } // back down, apps, Continue watching, All apps
		repeat(6) { device.pressDPadDown(); Thread.sleep(400) } // scroll All apps
		device.pressBack(); Thread.sleep(1_000)
	}

	private companion object {
		const val PACKAGE = "app.thelauncher.tv"
	}
}
