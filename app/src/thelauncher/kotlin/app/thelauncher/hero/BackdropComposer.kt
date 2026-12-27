package app.thelauncher.hero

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
 * Pre-composes a hero slide ONCE: backdrop (center-cropped) + left scrim + bottom fade + the
 * image-adaptive top protection, baked into a single bitmap (hardware, GPU memory). A slide
 * change then only crossfades two finished images instead of redrawing two backdrops and three
 * full-screen gradients every frame (that ran at ~14 fps on this TV).
 */
object BackdropComposer {
	private val cache = LruCache<String, ImageBitmap>(2) // current + next

	fun cached(url: String, w: Int, h: Int): ImageBitmap? = cache.get(key(url, w, h))

	suspend fun compose(context: Context, url: String, w: Int, h: Int): ImageBitmap? {
		cache.get(key(url, w, h))?.let { return it }
		val source = withContext(Dispatchers.IO) {
			// Source at the composite's size: original TMDB image on high-res TVs, else the 780 px one.
			val request = ImageRequest.Builder(context).data(Images.tmdbSized(context, url))
				.size(if (Images.highRes(context)) w else 780, if (Images.highRes(context)) h else 439)
				.allowHardware(false) // we draw it into our own canvas
				.precision(coil.size.Precision.INEXACT) // never enlarged here: our canvas scales it, and we can see its real size
				.memoryCachePolicy(CachePolicy.DISABLED) // the composite is what we keep
				.build()
			((Images.loader(context).execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
		} ?: return null
		// Soft-slide check for the reports: the picture is much smaller than what it fills.
		if (Images.highRes(context) && source.width < w * 3 / 4) {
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
			// Left scrim behind the title and text.
			paint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(a(LEFT_SCRIM), a(0.45f), 0), floatArrayOf(0f, 0.36f, 0.62f), Shader.TileMode.CLAMP)
			canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
			// Bottom fade into the black page.
			paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0, 0, black), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
			canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
			// Top protection, only as strong as this image needs (0 on dark images).
			val p = protectionFor(source)
			if (p > 0.62f) app.thelauncher.diag.Diagnostics.count("hero_shade_strong")
			if (p > 0f) {
				val top = h * (110f / 430f)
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
			app.thelauncher.designsystem.Frost.storeFromComposed(url, out)
			(out.copy(Bitmap.Config.HARDWARE, false)?.also { out.recycle() } ?: out).asImageBitmap()
		}
		cache.put(key(url, w, h), composed)
		return composed
	}

	fun clear() = cache.evictAll()

	/** Brightest top-strip region and spot (clock / dock / weather) → protection strength, see [BackdropTone]. */
	private fun protectionFor(bitmap: Bitmap): Float {
		val small = Bitmap.createScaledBitmap(bitmap, 48, 27, true)
		val strip = (small.height * 0.22f).toInt().coerceAtLeast(1)
		val light = Array(strip) { y ->
			FloatArray(small.width) { x ->
				val c = small.getPixel(x, y)
				0.2126f * (c shr 16 and 0xFF) / 255f + 0.7152f * (c shr 8 and 0xFF) / 255f + 0.0722f * (c and 0xFF) / 255f
			}
		}
		val average = listOf(0f to 0.36f, 0.36f to 0.64f, 0.7f to 1f).maxOf { (from, to) ->
			val columns = (small.width * from).toInt() until (small.width * to).toInt()
			light.sumOf { row -> columns.sumOf { row[it].toDouble() } }.toFloat() / (strip * columns.count())
		}
		// The rows the words stand on, from the dock to the right edge: the left has its own shade.
		var spot = 0f
		for (y in 1 until minOf(3, strip - 1)) for (x in (small.width * 0.36f).toInt()..small.width - SPOT) {
			var sum = 0f
			for (i in 0 until SPOT) sum += light[y][x + i] + light[y + 1][x + i]
			spot = maxOf(spot, sum / (SPOT * 2))
		}
		if (small !== bitmap) small.recycle()
		return BackdropTone.protection(average, spot)
	}

	/** A short word, in columns of the small copy. */
	private const val SPOT = 4

	private fun key(url: String, w: Int, h: Int) = "$url@${w}x$h"
}
