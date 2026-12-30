package app.thelauncher.hero

import android.graphics.RadialGradient
import android.graphics.Matrix
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.thelauncher.images.Images
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pre-composes a hero slide ONCE: backdrop (center-cropped) + the shade from below + a dark corner
 * behind the weather + the image-adaptive top protection, baked into a single bitmap (hardware, GPU memory). A slide
 * change then only crossfades two finished images instead of redrawing two backdrops and three
 * full-screen gradients every frame (that ran at ~14 fps on this TV).
 */
object BackdropComposer {
	private val cache = LruCache<String, ImageBitmap>(2) // current + next

	fun cached(url: String, w: Int, h: Int, page: Boolean = false): ImageBitmap? = cache.get(key(url, w, h, page))

	/** [page]: for a title's own page, where the words stand higher than on Home and on the left. */
	suspend fun compose(context: Context, url: String, w: Int, h: Int, page: Boolean = false): ImageBitmap? {
		cache.get(key(url, w, h, page))?.let { return it }
		val source = withContext(Dispatchers.IO) {
			// Source at the composite's size, which is the screen's.
			val request = ImageRequest.Builder(context).data(Images.backdrop(context, url))
				.size(w, h)
				.scale(coil.size.Scale.FILL)
				.allowHardware(false) // we draw it into our own canvas
				.precision(coil.size.Precision.INEXACT) // never enlarged here: our canvas scales it, and we can see its real size
				.memoryCachePolicy(CachePolicy.DISABLED) // the composite is what we keep
				.build()
			((Images.loader(context).execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
		} ?: return null
		// Soft-slide check for the reports: the picture is much smaller than what it fills.
		if (source.width < w * 3 / 4) {
			app.thelauncher.diag.Diagnostics.count("hero_soft:" + app.thelauncher.diag.Diagnostics.publicHost(runCatching { java.net.URI(url).host }.getOrNull() ?: "?"))
		}

		val composed = withContext(Dispatchers.Default) {
			val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
			val canvas = Canvas(out)
			// Center-crop the source into the target.
			val scale = maxOf(w / source.width.toFloat(), h / source.height.toFloat())
			val sw = (w / scale).toInt()
			val sh = (h / scale).toInt()
			val sx = (source.width - sw) / 2
			val sy = 0 // keep the top (faces/subjects usually sit high in backdrops)
			canvas.drawBitmap(source, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))

			val black = 0xFF000000.toInt()
			fun a(alpha: Float) = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24
			val paint = Paint()
			// From below, behind the title, its story and the apps.
			paint.shader = LinearGradient(0f, h * (285f / 540f), 0f, h.toFloat(), intArrayOf(0, a(0.72f), a(0.92f)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
			canvas.drawRect(0f, h * (285f / 540f), w.toFloat(), h.toFloat(), paint)
			if (page) {
				val p = BackdropTone.behindWords(brightestBehindWords(source))
				if (p > 0f) {
					// Full strength along the left edge, gone 760 from it; from 90 to 610 high.
					val cx = (w * 200 / 960).toFloat() // a whole pixel, or the two halves leave a light line
					val cy = h * (350f / 540f)
					fun side(rx: Float) = RadialGradient(0f, 0f, 1f, intArrayOf(a(p), a(p * 0.97f), a(p * 0.86f), a(p * 0.38f), 0), floatArrayOf(0f, 0.35f, 0.55f, 0.8f, 1f), Shader.TileMode.CLAMP).apply {
						setLocalMatrix(Matrix().apply { setScale(rx, h * (260f / 540f)); postTranslate(cx, cy) })
					}
					paint.shader = side(w * (560f / 960f))
					canvas.drawRect(cx, 0f, w.toFloat(), h.toFloat(), paint)
					paint.shader = side(w * 40f) // straight on, to the left edge
					canvas.drawRect(0f, 0f, cx, h.toFloat(), paint)
				}
			}
			// A soft dark corner behind the weather: 330 wide, 150 high.
			val cornerW = w * (330f / 960f)
			val cornerH = h * (150f / 540f)
			paint.shader = RadialGradient(0f, 0f, 1f, intArrayOf(a(CORNER), a(CORNER * 0.72f), a(CORNER * 0.3f), 0), floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP).apply {
				setLocalMatrix(Matrix().apply { setScale(cornerW, cornerH); postTranslate(w.toFloat(), 0f) })
			}
			canvas.drawRect(w - cornerW, 0f, w.toFloat(), cornerH, paint)
			// Top protection, only as strong as this image needs (0 on dark images).
			val p = protectionFor(source)
			if (p > 0.62f) app.thelauncher.diag.Diagnostics.count("hero_shade_strong")
			if (p > 0f) {
				val top = h * (138f / 540f)
				paint.shader = LinearGradient(
					0f, 0f, 0f, top,
					intArrayOf(a(p), a(p * 0.7f), a(p * 0.38f), a(p * 0.12f), 0),
					floatArrayOf(0f, 0.3f, 0.55f, 0.8f, 1f),
					Shader.TileMode.CLAMP,
				)
				canvas.drawRect(0f, 0f, w.toFloat(), top, paint)
			}
			// Frosted glass and its light/dark tint come from this finished image, so the glass shows
			// exactly what's behind it (black where the picture fades to black).
			// A page's picture serves only when Home hasn't made one: Home's is lighter.
			if (!page || app.thelauncher.designsystem.Frost.tone(url) == null) app.thelauncher.designsystem.Frost.storeFromComposed(url, out)
			(out.copy(Bitmap.Config.HARDWARE, false)?.also { out.recycle() } ?: out).asImageBitmap()
		}
		cache.put(key(url, w, h, page), composed)
		return composed
	}

	fun clear() = cache.evictAll()

	/** Brightest region and spot behind the clock and the weather → protection strength, see [BackdropTone]. */
	private fun protectionFor(bitmap: Bitmap): Float {
		val small = Bitmap.createScaledBitmap(bitmap, 48, 27, true)
		val strip = (small.height * 0.22f).toInt().coerceAtLeast(1)
		val light = Array(strip) { y ->
			FloatArray(small.width) { x ->
				val c = small.getPixel(x, y)
				0.2126f * (c shr 16 and 0xFF) / 255f + 0.7152f * (c shr 8 and 0xFF) / 255f + 0.0722f * (c and 0xFF) / 255f
			}
		}
		// Time and date on the left, weather on the right, which already has its dark corner.
		val sides = listOf(Triple(0f, 0.32f, 1f), Triple(0.7f, 1f, 1f - CORNER * 0.5f))
		val average = sides.maxOf { (from, to, left) ->
			val columns = (small.width * from).toInt() until (small.width * to).toInt()
			light.sumOf { row -> columns.sumOf { row[it].toDouble() } }.toFloat() / (strip * columns.count()) * left
		}
		// The rows the words stand on.
		var spot = 0f
		for ((from, to, left) in sides) for (y in 1 until minOf(3, strip - 1)) for (x in (small.width * from).toInt()..(small.width * to).toInt() - SPOT) {
			var sum = 0f
			for (i in 0 until SPOT) sum += light[y][x + i] + light[y + 1][x + i]
			spot = maxOf(spot, sum / (SPOT * 2) * left)
		}
		if (small !== bitmap) small.recycle()
		return BackdropTone.protection(average, spot)
	}

	/** Strength of the dark corner behind the weather. */
	private const val CORNER = 0.68f

	/** A short word, in columns of the small copy. */
	private const val SPOT = 4

	/** The lightest word-sized place where a page's name, facts and story stand: 4 to 56 % across, 45 to 76 % down. */
	private fun brightestBehindWords(bitmap: Bitmap): Float {
		val small = Bitmap.createScaledBitmap(bitmap, 48, 27, true)
		var spot = 0f
		for (y in 12..19) for (x in 2..27 - SPOT) {
			var sum = 0f
			for (i in 0 until SPOT) for (row in y..y + 1) {
				val c = small.getPixel(x + i, row)
				sum += 0.2126f * (c shr 16 and 0xFF) / 255f + 0.7152f * (c shr 8 and 0xFF) / 255f + 0.0722f * (c and 0xFF) / 255f
			}
			spot = maxOf(spot, sum / (SPOT * 2))
		}
		if (small !== bitmap) small.recycle()
		return spot
	}

	private fun key(url: String, w: Int, h: Int, page: Boolean) = "$url@${w}x$h" + if (page) "p" else ""
}
