package app.thelauncher.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Adaptive frosted glass (Apple's materials do this): over dark imagery the glass is a light
 * tint, over bright imagery it turns into a dark tint, so buttons and tiles always read as a
 * surface. [LocalGlassTone] is the brightness of the image behind the controls (0 dark … 1
 * bright), measured once per hero image and animated on change.
 */
val LocalGlassTone = compositionLocalOf { 0f }

object Glass {
	private val OnDark = Color(0x2EFFFFFF) // light frost over dark images
	private val OnBright = Color(0x66101114) // smoky frost over bright images
	private val BorderOnDark = Color(0x26FFFFFF)
	private val BorderOnBright = Color(0x1FFFFFFF)

	/** Smooth switch between the two around mid-brightness (no flicker on mid-tone images). */
	private fun mix(tone: Float) = ((tone - 0.3f) / 0.3f).coerceIn(0f, 1f)

	fun fill(tone: Float): Color = lerp(OnDark, OnBright, mix(tone))
	fun border(tone: Float): Color = lerp(BorderOnDark, BorderOnBright, mix(tone))

	val fill: Color @Composable get() = fill(LocalGlassTone.current)
	val border: Color @Composable get() = border(LocalGlassTone.current)
}
