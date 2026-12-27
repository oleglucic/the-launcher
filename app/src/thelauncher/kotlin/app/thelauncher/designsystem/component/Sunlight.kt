package app.thelauncher.designsystem.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.thelauncher.designsystem.LauncherColors
import kotlin.math.hypot
import kotlin.random.Random

/**
 * The sun as light, not a circle: wide, soft and golden when it's low, small, bright and white at
 * noon, with a small heart so its place stays exact. [low] and [noon] are half sizes of the glow.
 */
class Sunlight private constructor(
	private val lowWide: Dp, private val lowHigh: Dp, private val noon: Dp,
	private val weak: Float,
	private val lowHeart: Dp, private val noonHeart: Dp,
) {
	private var tint = Color.Unspecified
	private var filter: ColorFilter? = null

	/** [h]: 0 on the ground, 1 at noon. [grown]: how much of it is there, while it comes up. */
	fun draw(scope: DrawScope, at: Offset, h: Float, grown: Float = 1f) = with(scope) {
		if (grown <= 0f) return@with
		val color = colorAt(h)
		if (color != tint) { tint = color; filter = ColorFilter.tint(color) }
		fun light(image: ImageBitmap, wide: Float, high: Float, alpha: Float) {
			if (alpha <= 0f) return
			val half = image.width / 2f
			withTransform({
				translate(at.x, at.y)
				scale(wide * grown / half, high * grown / half, Offset.Zero)
			}) { drawImage(image, Offset(-half, -half), alpha = alpha, colorFilter = filter) }
		}
		light(glow, lerp(lowWide.toPx(), noon.toPx(), h), lerp(lowHigh.toPx(), noon.toPx(), h), lerp(weak, 0.62f, h) * grown)
		val heart = lerp(lowHeart.toPx(), noonHeart.toPx(), h)
		light(softHeart, heart, heart, 0.88f * (1f - h) * grown)
		light(clearHeart, heart, heart, h * grown)
	}

	companion object {
		/** Kept by whoever draws it: it remembers its last colour. */
		fun ofPause() = Sunlight(122.dp, 56.dp, 52.dp, 0.34f, 9.dp, 6.5.dp)
		fun ofPanel() = Sunlight(74.dp, 35.dp, 35.dp, 0.42f, 8.dp, 6.dp)

		fun colorAt(h: Float): Color = lerp(LauncherColors.LowSun, LauncherColors.White, (h / 0.95f).coerceIn(0f, 1f))

		/** What a dot that far from the sun gets of its light, on top of its own. */
		fun onDot(distance: Float, reach: Float): Float = 0.5f * (1f - distance / reach).coerceIn(0f, 1f)

		private val STOPS = floatArrayOf(0f, 0.08f, 0.2f, 0.38f, 0.62f, 1f)
		private val LIGHT = floatArrayOf(1f, 0.78f, 0.46f, 0.2f, 0.06f, 0f)

		/** How strong the glow is at [r] of the way from the middle to its edge. */
		internal fun glowAt(r: Float): Float {
			val i = STOPS.indexOfLast { it <= r }
			if (i < 0) return 1f
			if (i >= STOPS.lastIndex) return 0f
			return lerp(LIGHT[i], LIGHT[i + 1], (r - STOPS[i]) / (STOPS[i + 1] - STOPS[i]))
		}

		// Drawn once, then only scaled, faded and tinted. The grain keeps a cheap TV from showing rings.
		private val glow by lazy { disc(128, grain = 2.5f, ::glowAt) }
		private val softHeart by lazy { disc(48, 0f) { edge(it, 0.35f) } }
		private val clearHeart by lazy { disc(48, 0f) { edge(it, 0.72f) } }

		private fun edge(r: Float, from: Float) = ((1f - r) / (1f - from)).coerceIn(0f, 1f)

		private fun disc(side: Int, grain: Float, strength: (Float) -> Float): ImageBitmap {
			val random = Random(7)
			val middle = (side - 1) / 2f
			val pixels = IntArray(side * side) { i ->
				val a = strength((hypot(i % side - middle, i / side - middle) / (side / 2f)).coerceAtMost(1f)) * 255f
				val shown = if (a <= 0f) 0f else a + (random.nextFloat() - 0.5f) * 2f * grain
				(shown.toInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
			}
			return android.graphics.Bitmap.createBitmap(pixels, side, side, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
		}
	}
}
