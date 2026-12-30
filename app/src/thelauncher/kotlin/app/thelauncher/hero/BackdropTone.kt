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
 * requires. The brightest small spot decides, not the average: weather is one word, and a white
 * collar right behind it made it unreadable while the rest of the picture was dark.
 */
object BackdropTone {
	/** What a completely white picture needs. */
	const val MAX = 0.9f
	/** How much of the gradient's strength is left at the height of the words. */
	const val AT_TEXT = 0.6f
	/** Brightness behind the words that keeps them easy to read. */
	private const val CALM = 0.45f

	/** 0 for dark images (no gradient at all). [average]: the brightest part of the strip; [spot]: its brightest word-sized place. */
	fun protection(average: Float, spot: Float): Float {
		val forSpot = if (spot <= CALM) 0f else (1f - CALM / spot) / AT_TEXT
		return maxOf((average - 0.25f) * 1.5f, forSpot).coerceIn(0f, MAX)
	}

	/** Strength of the shade behind a page's own words, for the brightest word-sized [spot] there; 0 where it's dark anyway. */
	fun behindWords(spot: Float): Float = if (spot <= WORDS) 0f else (1f - WORDS / spot).coerceAtMost(0.8f)

	/** Small grey words stand on it, so darker than behind the clock. */
	private const val WORDS = 0.24f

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
