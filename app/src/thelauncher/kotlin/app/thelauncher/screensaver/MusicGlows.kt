package app.thelauncher.screensaver

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import androidx.palette.graphics.Palette
import java.security.SecureRandom
import kotlin.math.max
import kotlin.math.min

/**
 * Music screensaver background (ROADMAP "Music screensaver rework"): the album cover itself isn't
 * shown; its colours become soft glows drifting slowly on black.
 * - One glow per distinct colour the cover really has (near-duplicates merged, capped at [MAX]),
 *   sized by how much of the cover that colour covers.
 * - Placement, size and drift are random over the whole screen (SecureRandom), new every track.
 * - A new track fades the old set out while the new one fades in.
 * Light: each glow is a plain view with a radial gradient, drawn once; drifting only changes its
 * translation and scale (RenderThread properties), so nothing is re-drawn per frame.
 */
class MusicGlows(private val host: FrameLayout) {
	private val random = SecureRandom()
	private var current: FrameLayout? = null

	/** Glows for a track: from [art]'s colours, else colours picked from [seed] (differs per song). */
	fun show(art: Bitmap?, seed: String) {
		val fromCover = art?.let(::coverColors).orEmpty()
		// Reports: how often the glows come from the cover vs colours made up from the song name.
		app.thelauncher.diag.Diagnostics.count(if (fromCover.isNotEmpty()) "glows_cover" else if (art == null) "glows_no_art" else "glows_dark_art")
		if (fromCover.isNotEmpty()) app.thelauncher.diag.Diagnostics.gauge("glows_colors", fromCover.size.toLong())
		val colors = fromCover.ifEmpty { seeded(seed) }
		val set = FrameLayout(host.context).apply { alpha = 0f }
		host.addView(set, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
		val w = host.width.takeIf { it > 0 } ?: host.resources.displayMetrics.widthPixels
		val h = host.height.takeIf { it > 0 } ?: host.resources.displayMetrics.heightPixels
		colors.forEach { (color, share) ->
			// Bigger for colours that cover more of the cover: 45–95% of the screen height.
			val size = (h * (0.45f + 0.5f * share.coerceIn(0f, 1f)) * (0.85f + 0.3f * random.nextFloat())).toInt()
			val glow = View(host.context).apply {
				background = GradientDrawable().apply {
					gradientType = GradientDrawable.RADIAL_GRADIENT
					gradientRadius = size / 2f
					setColors(intArrayOf(color, Color.argb(Color.alpha(color) / 3, Color.red(color), Color.green(color), Color.blue(color)), Color.TRANSPARENT))
				}
				alpha = 0.55f + 0.3f * random.nextFloat()
				// Anywhere on screen; a glow may hang half off an edge.
				translationX = random.nextFloat() * (w + size / 2) - size * 0.75f
				translationY = random.nextFloat() * (h + size / 2) - size * 0.75f
			}
			set.addView(glow, FrameLayout.LayoutParams(size, size))
			drift(glow, w, h, size)
		}
		val old = current
		current = set
		set.animate().alpha(1f).setDuration(FADE_MS).start()
		old?.animate()?.alpha(0f)?.setDuration(FADE_MS)?.withEndAction { stop(old); host.removeView(old) }?.start()
	}

	fun clear() {
		current?.let { set -> set.animate().alpha(0f).setDuration(FADE_MS).withEndAction { stop(set); host.removeView(set) }.start() }
		current = null
	}

	/** Slowly towards a random nearby point and size, then on to the next one, forever. */
	private fun drift(glow: View, w: Int, h: Int, size: Int) {
		val reach = max(w, h) * 0.18f
		glow.animate()
			.translationX((glow.translationX + (random.nextFloat() * 2 - 1) * reach).coerceIn(-size * 0.75f, w - size * 0.25f))
			.translationY((glow.translationY + (random.nextFloat() * 2 - 1) * reach).coerceIn(-size * 0.75f, h - size * 0.25f))
			.scaleX(0.85f + 0.35f * random.nextFloat())
			.scaleY(0.85f + 0.35f * random.nextFloat())
			.setDuration(18_000L + random.nextInt(14_000))
			.setInterpolator(AccelerateDecelerateInterpolator())
			.withEndAction { if (glow.parent != null) drift(glow, w, h, size) }
			.start()
	}

	private fun stop(set: FrameLayout) {
		for (i in 0 until set.childCount) set.getChildAt(i).animate().cancel()
	}

	companion object {
		private const val FADE_MS = 1_500L
		private const val MAX = 6
		/**
		 * No cover at all: three colours from the song's name (a base hue, a neighbour and a
		 * counterpart), so different songs still look different.
		 */
		fun seeded(seed: String): List<Pair<Int, Float>> {
			val base = ((seed.hashCode().toLong() and 0xffffffffL) % 360).toFloat()
			return listOf(0f to 0.5f, 38f to 0.35f, 180f to 0.25f).map { (shift, share) ->
				Color.HSVToColor(floatArrayOf((base + shift) % 360f, 0.6f, 0.7f)) to share
			}
		}

		/**
		 * The cover's colours with their share of the image, toned for glows. Palette's named
		 * swatches (vibrant, muted, light and dark kinds) come first so the accents of a mostly
		 * dark or mostly grey cover aren't lost, then the rest by area. Dark colours are lifted
		 * instead of dropped (only near-black greys go), brightness capped for readable text,
		 * dull colours given a little more colour. A cover with only one or two colours gets
		 * neighbouring shades of its strongest colour, so there are always at least three.
		 */
		fun coverColors(art: Bitmap): List<Pair<Int, Float>> {
			val palette = Palette.from(art).maximumColorCount(24).clearFilters().generate()
			val total = palette.swatches.sumOf { it.population }.toFloat().takeIf { it > 0 } ?: return emptyList()
			val named = listOfNotNull(
				palette.vibrantSwatch, palette.lightVibrantSwatch, palette.darkVibrantSwatch,
				palette.mutedSwatch, palette.lightMutedSwatch, palette.darkMutedSwatch,
			)
			val ordered = (named + palette.swatches.sortedByDescending { it.population }).distinct()
			val picked = mutableListOf<Pair<Int, Float>>()
			for (swatch in ordered) {
				val share = swatch.population / total
				if (share < 0.01f) continue
				val hsv = FloatArray(3).also { Color.colorToHSV(swatch.rgb, it) }
				if (hsv[2] < 0.1f && hsv[1] < 0.3f) continue // near-black: that's the background anyway
				if (hsv[1] > 0.15f) hsv[1] = (hsv[1] * 1.15f).coerceIn(0.35f, 1f)
				hsv[2] = hsv[2].coerceIn(0.38f, 0.85f)
				val color = Color.HSVToColor(hsv)
				if (picked.any { similar(it.first, color) }) continue
				picked += color to share.coerceAtLeast(0.12f)
				if (picked.size == MAX) break
			}
			if (picked.isNotEmpty() && picked.size < 3) {
				val strongest = picked.maxBy { (c, _) -> FloatArray(3).also { Color.colorToHSV(c, it) }[1] }.first
				val hsv = FloatArray(3).also { Color.colorToHSV(strongest, it) }
				for (shift in listOf(-32f, 32f, 64f)) {
					if (picked.size >= 3) break
					val s2 = if (hsv[1] < 0.15f) 0.2f else hsv[1]
					picked += Color.HSVToColor(floatArrayOf((hsv[0] + shift + 360f) % 360f, s2, (hsv[2] * 0.9f).coerceAtLeast(0.38f))) to 0.2f
				}
			}
			return picked
		}

		private fun similar(a: Int, b: Int): Boolean {
			val ha = FloatArray(3).also { Color.colorToHSV(a, it) }
			val hb = FloatArray(3).also { Color.colorToHSV(b, it) }
			val hue = kotlin.math.abs(ha[0] - hb[0]).let { min(it, 360 - it) }
			val grey = ha[1] < 0.15f && hb[1] < 0.15f
			return (grey || hue < 18f) && kotlin.math.abs(ha[2] - hb[2]) < 0.25f
		}
	}
}
