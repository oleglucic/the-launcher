package app.thelauncher.hero

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.thelauncher.images.Images
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Text colour per top-bar region, chosen from the brightness of the backdrop behind it. */
@Immutable
data class TopBarTones(val left: Color, val center: Color, val right: Color) {
	companion object {
		val Light = TopBarTones(Color.White, Color.White, Color.White)
	}
}

/**
 * Reads a tiny (48×27) software copy of the backdrop, once per image, and averages the
 * brightness of the top strip in three regions: clock/date (left), dock (centre), weather
 * (right). Bright → near-black text, dark → white. Accounts for the hero's left scrim.
 */
object BackdropTone {
	private val Dark = Color(0xFF0A0A0A)
	private const val BRIGHT = 0.58f

	suspend fun tones(context: Context, url: String, leftScrimAlpha: Float): TopBarTones = withContext(Dispatchers.Default) {
		val request = ImageRequest.Builder(context).data(url).size(48, 27).allowHardware(false).build()
		val result = Images.loader(context).execute(request) as? SuccessResult ?: return@withContext TopBarTones.Light
		val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return@withContext TopBarTones.Light
		val stripHeight = (bitmap.height * 0.22f).toInt().coerceAtLeast(1)
		fun region(from: Float, to: Float, scrim: Float): Color {
			val l = luminance(bitmap, (bitmap.width * from).toInt(), (bitmap.width * to).toInt(), stripHeight) * (1f - scrim)
			return if (l > BRIGHT) Dark else Color.White
		}
		TopBarTones(
			left = region(0f, 0.36f, leftScrimAlpha),
			center = region(0.36f, 0.64f, 0f),
			right = region(0.7f, 1f, 0f),
		)
	}

	private fun luminance(bitmap: Bitmap, x0: Int, x1: Int, height: Int): Float {
		var sum = 0f
		var n = 0
		for (y in 0 until height) for (x in x0 until x1.coerceAtMost(bitmap.width)) {
			val c = bitmap.getPixel(x, y)
			val r = (c shr 16 and 0xFF) / 255f
			val g = (c shr 8 and 0xFF) / 255f
			val b = (c and 0xFF) / 255f
			sum += 0.2126f * r + 0.7152f * g + 0.0722f * b
			n++
		}
		return if (n == 0) 0f else sum / n
	}
}
