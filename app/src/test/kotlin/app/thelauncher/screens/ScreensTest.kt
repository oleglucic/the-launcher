package app.thelauncher.screens

import android.app.Activity
import android.app.Application
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.catalog.DesignCatalogActivity
import app.thelauncher.profile.Profiles
import app.thelauncher.profile.WhoActivity
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val TV = "w960dp-h540dp-land-television-xhdpi"

/** A trial: real screens drawn on GitHub, without a TV. The pictures land in app/build/screens. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = TV)
class ScreensTest {
	@get:Rule val compose = createEmptyComposeRule()

	private val app get() = ApplicationProvider.getApplicationContext<Application>()

	@Before fun aRemoteNotAFinger() {
		InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
		L10n.init(app)
	}

	/** Time stands still unless we move it, so endless movements can't hang the test. */
	private inline fun <reified A : Activity> shown(then: () -> Unit) {
		compose.mainClock.autoAdvance = false
		ActivityScenario.launch(A::class.java).use {
			pass(1_500)
			then()
		}
	}

	private fun pass(ms: Long) = repeat((ms / 100).toInt()) { compose.mainClock.advanceTimeBy(100) }
	private fun picture(name: String) = compose.onRoot().captureRoboImage("build/screens/$name.png")
	private fun press(key: Key) { compose.onRoot().performKeyInput { pressKey(key) }; pass(800) }

	@Test fun catalog() = shown<DesignCatalogActivity> { picture("catalog") }

	private fun who(name: String) {
		Profiles.addBeside(app, "Ana", "Živojin")
		shown<WhoActivity> {
			picture("$name-1")
			press(Key.DirectionDown)
			picture("$name-2-down")
		}
	}

	@Test fun whoInEnglish() = who("who-en")

	@Test @Config(qualifiers = "sr-rRS-$TV") fun whoInSerbian() = who("who-sr")
}
