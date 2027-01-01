package app.thelauncher.screensaver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.widget.FrameLayout
import androidx.palette.graphics.Palette
import kotlin.math.PI
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * A song is a day: three round lights in the colours of its cover, one over the other, go over the sky
 * with it, left in its morning, high in the middle, right in its evening. Each light is drawn once per
 * song; after that it's only moved and faded. The ground lies over them, and a still layer of noise, so
 * that cheap panels show no rings.
 */
class SongSky(private val host: FrameLayout) {
	/** [strength]: how much of it is there while another set takes its place. */
	private class Lights(val far: View, val halo: View, val sun: View) { var strength = 1f }

	private val density = host.resources.displayMetrics.density
	private val sets = ArrayList<Lights>()
	private var colors: List<Int> = emptyList()
	private var place = 0.5f
	private var up = 0f
	private var dx = 0f
	private var dy = 0f

	init {
		host.addView(Noise(host.context), FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
		host.addView(Ground(host.context, density), FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
	}

	/** Sun, halo and far. True when they are others than before; the old ones stay until [mix] is at 1. */
	fun wear(next: List<Int>): Boolean {
		if (next == colors && sets.isNotEmpty()) return false
		colors = next
		// At most two sets: a third cover in the same second takes the place of the second.
		while (sets.size > 1) remove(sets.last())
		fun light(radius: Float, color: Int, opacity: Float) = Light(host.context, radius * density, color, opacity).also {
			val size = (2 * radius * density).toInt()
			host.addView(it, host.childCount - 2, FrameLayout.LayoutParams(size, size))
		}
		sets += Lights(light(FAR_R, next[2], 0.6f), light(HALO_R, next[1], 0.5f), light(SUN_R, next[0], 0.78f)).apply { strength = if (sets.isEmpty()) 1f else 0f }
		apply()
		return true
	}

	/** The newer set takes over from the older one, 0 to 1. */
	fun mix(t: Float) {
		if (sets.size < 2) return
		sets[1].strength = t
		sets[0].strength = 1 - t
		if (t >= 1f) remove(sets[0])
		apply()
	}

	fun clear() {
		while (sets.isNotEmpty()) remove(sets.last())
		colors = emptyList()
	}

	private fun remove(set: Lights) {
		sets.remove(set)
		listOf(set.far, set.halo, set.sun).forEach(host::removeView)
	}

	/** [p]: how much of the song has played. [up]: how far the light has risen. [dx], [dy]: against burn-in, in dp. */
	fun move(p: Float, up: Float, dx: Float, dy: Float, sinks: Boolean) {
		place = p
		this.up = up
		this.dx = dx
		this.dy = dy
		sink = if (sinks) 1 - up else 0f
		apply()
	}

	private var sink = 0f

	private fun apply() {
		val x = SongPath.x(place)
		val y = SongPath.y(place)
		for (s in sets) {
			put(s.sun, x, y + 172 * sink, SUN_R, s.strength)
			put(s.halo, 480 + (x - 480) * 0.8f, y + 52 + 172 * sink, HALO_R, s.strength)
			put(s.far, 480 + (x - 480) * 0.45f, 488 + 90 * sink, FAR_R, s.strength)
		}
	}

	private fun put(view: View, x: Float, y: Float, radius: Float, strength: Float) {
		view.translationX = (x + dx - radius) * density
		view.translationY = (y + dy - radius) * density
		view.alpha = up * strength
	}

	/** Soft to nothing: no edge and no flat middle, so it's light and not a ball. */
	private class Light(context: Context, private val radius: Float, color: Int, opacity: Float) : View(context) {
		private val paint = Paint(Paint.DITHER_FLAG).apply {
			val stops = FloatArray(STEPS + 1) { it / STEPS.toFloat() }
			val colors = IntArray(STEPS + 1) { ((SongPath.soft(stops[it]) * opacity * 255).toInt() shl 24) or (color and 0xffffff) }
			shader = RadialGradient(radius, radius, radius, colors, stops, Shader.TileMode.CLAMP)
		}

		// One shape: its opacity goes into the paint, and no picture larger than the screen is made for it.
		override fun hasOverlappingRendering() = false

		override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
	}

	/** Every pixel lighter or darker by at most 2 of 255. */
	private class Noise(context: Context) : View(context) {
		private val paint = Paint().apply {
			val random = Random(11)
			val pixels = IntArray(SIDE * SIDE) { val n = random.nextInt(-2, 3); if (n < 0) -n shl 24 else (n shl 24) or 0xffffff }
			shader = BitmapShader(Bitmap.createBitmap(pixels, SIDE, SIDE, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
		}

		override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

		private companion object { const val SIDE = 256 }
	}

	/** Black where the words stand, as much of it above them as below. */
	private class Ground(context: Context, private val density: Float) : View(context) {
		private val paint = Paint(Paint.DITHER_FLAG).apply {
			shader = LinearGradient(
				0f, TOP * density, 0f, 452f * density,
				intArrayOf(0, 0x33000000, 0x99000000.toInt(), 0xDE000000.toInt(), 0xFF000000.toInt()),
				floatArrayOf(0f, 12f / 57f, 27f / 57f, 42f / 57f, 1f), Shader.TileMode.CLAMP,
			)
		}

		override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, TOP * density, width.toFloat(), height.toFloat(), paint)

		private companion object { const val TOP = 395f }
	}

	private companion object {
		const val FAR_R = 788f
		const val HALO_R = 615f
		const val SUN_R = 480f
		const val STEPS = 16
	}
}

/** Where the light of a song stands, in dp of 960 x 540, and what it wears. */
internal object SongPath {
	fun x(p: Float): Float = 97 + 765 * p
	fun y(p: Float): Float = 555 - 248 * sin(PI.toFloat() * p)

	/** Strength at [x] of the way from the middle to the edge. */
	fun soft(x: Float): Float { val end = exp(-4.2f); return ((exp(-4.2f * x * x) - end) / (1 - end)).coerceIn(0f, 1f) }

	/** Sine, in and out. */
	fun ease(x: Float): Float = 0.5f - cos(PI.toFloat() * x.coerceIn(0f, 1f)) / 2

	/** How much of the song has played; the middle when nobody knows its length. */
	fun share(positionMs: Long, durationMs: Long): Float = if (durationMs <= 0) 0.5f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

	private fun linear(c: Int): Double { val v = c / 255.0; return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
	private fun gamma(v: Double): Int = (255 * (if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055)).let { Math.round(it).toInt().coerceIn(0, 255) }
	private fun channels(color: Int) = doubleArrayOf(linear(color shr 16 and 255), linear(color shr 8 and 255), linear(color and 255))

	/** How bright it is, 0 to 1. */
	fun luminance(color: Int): Double = channels(color).let { 0.2126 * it[0] + 0.7152 * it[1] + 0.0722 * it[2] }

	/** Holds the brightness between two values, never the colour: a white cover doesn't light up the room, a black one still has a light. */
	fun tone(color: Int, low: Double, high: Double): Int {
		val y = luminance(color)
		val by = if (y > high) high / y else if (y < low) low / maxOf(y, 0.002) else 1.0
		val (r, g, b) = channels(color).map { gamma(min(1.0, it * by)) }
		return 0xff shl 24 or (r shl 16) or (g shl 8) or b
	}

	/** Sun, halo and far, from a cover's colours and how much of it each one covers. */
	fun wear(colors: List<Pair<Int, Float>>): List<Int> {
		fun colour(c: Int) = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255) - minOf(c shr 16 and 255, c shr 8 and 255, c and 255)
		val sun = (colors.filter { it.second >= 0.05f }.ifEmpty { colors }).maxBy { colour(it.first) }
		val halo = (colors - sun).maxByOrNull { apart(it.first, sun.first) } ?: sun
		val far = (colors - sun - halo).maxByOrNull { it.second } ?: halo
		return listOf(tone(sun.first, 0.13, 0.42), tone(halo.first, 0.04, 0.24), tone(far.first, 0.02, 0.14))
	}

	/** How different two colours look (Oklab). */
	private fun apart(a: Int, b: Int): Double {
		fun lab(c: Int): DoubleArray {
			val (r, g, bl) = channels(c)
			val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * bl)
			val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * bl)
			val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * bl)
			return doubleArrayOf(0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s, 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s, 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s)
		}
		val x = lab(a)
		val y = lab(b)
		return (0..2).sumOf { (x[it] - y[it]).pow(2) }
	}
}

/** What colours a song has. */
internal object SongColors {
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
	 * The cover's colours with their share of the image. Palette's named
	 * swatches (vibrant, muted, light and dark kinds) come first so the accents of a mostly
	 * dark or mostly grey cover aren't lost, then the rest by area. Near-black greys go, unless there's
	 * nothing else; dull colours are given a little more colour. How bright they may shine is [tone]'s work. A cover with only one or two colours gets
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
			val color = Color.HSVToColor(hsv)
			if (picked.any { similar(it.first, color) }) continue
			picked += color to share
			if (picked.size == MAX) break
		}
		if (picked.isEmpty()) palette.swatches.maxByOrNull { it.population }?.let { picked += it.rgb to 1f }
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
