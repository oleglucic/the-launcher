package app.thelauncher.designsystem

import app.thelauncher.designsystem.component.Sunlight
import app.thelauncher.home.isLongestNight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LightTest {
	@Test fun `the glow fades from the middle to nothing`() {
		val steps = (0..20).map { Sunlight.glowAt(it / 20f) }
		assertEquals(1f, steps.first(), 0f)
		assertEquals(0f, steps.last(), 0f)
		assertTrue(steps.zipWithNext().all { (a, b) -> b <= a })
	}

	@Test fun `golden on the ground, white at noon`() {
		assertEquals(LauncherColors.LowSun, Sunlight.colorAt(0f))
		assertEquals(LauncherColors.White, Sunlight.colorAt(1f))
	}

	@Test fun `dots get light only near the sun`() {
		assertEquals(0.5f, Sunlight.onDot(0f, 100f), 0f)
		assertEquals(0f, Sunlight.onDot(150f, 100f), 0f)
	}

	@Test fun `the longest night depends on where you are`() {
		assertTrue(isLongestNight(LocalDate.of(2026, 12, 21), 44.0))
		assertFalse(isLongestNight(LocalDate.of(2026, 12, 21), -34.0))
		assertTrue(isLongestNight(LocalDate.of(2026, 6, 21), -34.0))
	}
}
