package app.thelauncher.hero

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import app.thelauncher.images.Images
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * How much protection the top bar needs on a backdrop, the way streaming apps do it: text stays
 * one colour (white), and a soft gradient sits behind the top bar only, as strong as the image
 * requires. Reads a tiny 48x27 software copy once per image and takes the brightest region of
 * the top strip (clock, dock, weather), so the strongest spot decides.
 */
object BackdropTone {
	/** 0 for dark images (no gradient at all) up to [MAX] for very bright ones. */
	suspend fun protection(context: Context, url: String): Float = withContext(Dispatchers.Default) {
		val request = ImageRequest.Builder(context).data(url).size(48, 27).allowHardware(false).build()
		val result = Images.loader(context).execute(request) as? SuccessResult ?: return@withContext 0f
		val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return@withContext 0f
		val strip = (bitmap.height * 0.22f).toInt().coerceAtLeast(1)
		val regions = listOf(0f to 0.36f, 0.36f to 0.64f, 0.7f to 1f)
		val brightest = regions.maxOf { (from, to) ->
			var sum = 0f
			var n = 0
			for (y in 0 until strip) for (x in (bitmap.width * from).toInt() until (bitmap.width * to).toInt()) {
				val c = bitmap.getPixel(x, y)
				sum += 0.2126f * (c shr 16 and 0xFF) / 255f + 0.7152f * (c shr 8 and 0xFF) / 255f + 0.0722f * (c and 0xFF) / 255f
				n++
			}
			if (n == 0) 0f else sum / n
		}
		// White text needs ~4.5:1. Below ~0.25 luminance it already has it; scale up from there.
		((brightest - 0.25f) * 1.5f).coerceIn(0f, MAX)
	}

	const val MAX = 0.62f

	/** Average brightness (0..1) of the lower-left area behind the hero buttons, apps and cards. */
	suspend fun lowerBrightness(context: Context, url: String): Float = withContext(Dispatchers.Default) {
		val request = ImageRequest.Builder(context).data(url).size(48, 27).allowHardware(false).build()
		val result = Images.loader(context).execute(request) as? SuccessResult ?: return@withContext 0f
		val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return@withContext 0f
		var sum = 0f
		var n = 0
		for (y in (bitmap.height * 0.55f).toInt() until bitmap.height) for (x in 0 until (bitmap.width * 0.75f).toInt()) {
			val c = bitmap.getPixel(x, y)
			sum += 0.2126f * (c shr 16 and 0xFF) / 255f + 0.7152f * (c shr 8 and 0xFF) / 255f + 0.0722f * (c and 0xFF) / 255f
			n++
		}
		if (n == 0) 0f else sum / n
	}
}
