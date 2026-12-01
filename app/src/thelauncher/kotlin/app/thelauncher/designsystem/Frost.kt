package app.thelauncher.designsystem

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.thelauncher.images.Images
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Real frosted glass without live blur (too heavy for TV GPUs, and Android 11 has none): a tiny,
 * properly blurred copy of the image behind is drawn inside the panel, aligned with the screen,
 * under a tint. Made once per image (96x54, three box-blur passes ≈ Gaussian), cached.
 *
 * Why not RenderEffect / Modifier.blur (Android 12+)? Those blur live, every frame, on the GPU;
 * Home's backdrop is a still picture that changes every ~12 s, so blurring it once on the CPU is
 * cheaper on every Android version and looks the same. System cross-window blur is used where the
 * TV supports it (Launcher settings), with this as the fallback.
 */
object Frost {
	private val cache = LruCache<String, ImageBitmap>(4) // current, next (prefetched), previous
	private val tones = LruCache<String, Float>(8)

	/** Called by the backdrop composer with the finished (software) image: blur a small copy. */
	fun storeFromComposed(url: String, composed: Bitmap) {
		val small = Bitmap.createScaledBitmap(composed, 96, 54, true).let { if (it === composed) it.copy(Bitmap.Config.ARGB_8888, true) else it }
		repeat(3) { boxBlur(small, 3) }
		tones.put(url, lowerBrightness(small))
		composedCache.put(url, small.asImageBitmap())
	}

	private val composedCache = LruCache<String, ImageBitmap>(4)

	/**
	 * Frost for what's on screen: the finished image's (waits up to ~2 s for the composer, which
	 * normally has it already: the next slide is prepared ahead), else the original picture's.
	 */
	suspend fun forScreen(context: Context, url: String): ImageBitmap? {
		repeat(20) {
			composedCache.get(url)?.let { return it }
			kotlinx.coroutines.delay(100)
		}
		return composedCache.get(url) ?: blurred(context, url)
	}

	/** Brightness (0..1) behind the hero buttons, apps and cards, from the finished image. */
	fun tone(url: String): Float? = tones.get(url)

	private fun lowerBrightness(b: Bitmap): Float {
		var sum = 0f
		var n = 0
		for (y in (b.height * 0.6f).toInt() until b.height) for (x in 0 until (b.width * 0.8f).toInt()) {
			val c = b.getPixel(x, y)
			sum += 0.2126f * (c shr 16 and 0xFF) / 255f + 0.7152f * (c shr 8 and 0xFF) / 255f + 0.0722f * (c and 0xFF) / 255f
			n++
		}
		return if (n == 0) 0f else sum / n
	}

	suspend fun blurred(context: Context, url: String): ImageBitmap? = cache.get(url) ?: withContext(Dispatchers.Default) {
		val request = ImageRequest.Builder(context).data(url).size(96, 54).allowHardware(false).build()
		val source = ((Images.loader(context).execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
			?: return@withContext null
		val small = Bitmap.createScaledBitmap(source, 96, 54, true).copy(Bitmap.Config.ARGB_8888, true)
		repeat(3) { boxBlur(small, 3) } // three box passes ≈ a Gaussian
		small.asImageBitmap().also { cache.put(url, it) }
	}

	private fun boxBlur(b: Bitmap, r: Int) {
		val w = b.width
		val h = b.height
		val src = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
		val tmp = IntArray(w * h)
		fun pass(from: IntArray, to: IntArray, horizontal: Boolean) {
			for (y in 0 until h) for (x in 0 until w) {
				var rs = 0; var gs = 0; var bs = 0; var n = 0
				for (k in -r..r) {
					val xx = if (horizontal) (x + k).coerceIn(0, w - 1) else x
					val yy = if (horizontal) y else (y + k).coerceIn(0, h - 1)
					val c = from[yy * w + xx]
					rs += c shr 16 and 0xFF; gs += c shr 8 and 0xFF; bs += c and 0xFF; n++
				}
				to[y * w + x] = (0xFF shl 24) or ((rs / n) shl 16) or ((gs / n) shl 8) or (bs / n)
			}
		}
		pass(src, tmp, true)
		pass(tmp, src, false)
		b.setPixels(src, 0, w, 0, 0, w, h)
	}
}

/**
 * Panel background: frosted [image] (the blurred picture behind, aligned to the screen) under
 * [tint]; without an image, [fallback] (a flat, denser tint).
 */
@Composable
fun Modifier.frostedPanel(image: ImageBitmap?, tint: Color, fallback: Color, corner: Dp): Modifier {
	var origin by remember { mutableStateOf(Offset.Zero) }
	val config = LocalConfiguration.current
	val density = LocalDensity.current
	val screen = with(density) { IntSize(config.screenWidthDp.dp.roundToPx(), config.screenHeightDp.dp.roundToPx()) }
	return this
		.onGloballyPositioned { origin = it.positionInRoot() }
		.drawBehind {
			val radius = CornerRadius(corner.toPx())
			val path = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, radius)) }
			clipPath(path) {
				if (image != null) {
					drawImage(
						image,
						dstOffset = IntOffset(-origin.x.toInt(), -origin.y.toInt()),
						dstSize = screen,
						filterQuality = FilterQuality.High,
					)
					drawRect(tint)
				} else {
					drawRect(fallback)
				}
			}
		}
}

private val Int.dp get() = androidx.compose.ui.unit.Dp(this.toFloat())

/** The blurred image behind Home's controls right now (null: nothing to frost, e.g. music). */
val LocalFrost = androidx.compose.runtime.compositionLocalOf<ImageBitmap?> { null }

/** While the hero crossfades: the previous slide's frost and how far the fade is (0 old … 1 new). */
val LocalFrostPrevious = androidx.compose.runtime.compositionLocalOf<ImageBitmap?> { null }
val LocalFrostMix = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.State<Float>?> { null }

/** The image Home is showing right now, for windows on top of Home (Launcher settings). */
object HomeBackdrop {
	@Volatile var url: String? = null
}

/**
 * Frosted glass under a control (buttons, app tiles, cards): the blurred picture behind it,
 * aligned to the screen and clipped to its shape. The control draws its own adaptive tint on top.
 */
@Composable
fun Modifier.frostedSurface(corner: Dp): Modifier {
	val image = LocalFrost.current ?: return this
	val previous = LocalFrostPrevious.current
	val mix = LocalFrostMix.current
	var origin by remember { mutableStateOf(Offset.Zero) }
	val config = LocalConfiguration.current
	val density = LocalDensity.current
	val screen = with(density) { IntSize(config.screenWidthDp.dp.roundToPx(), config.screenHeightDp.dp.roundToPx()) }
	return this
		.onGloballyPositioned { origin = it.positionInRoot() }
		.drawBehind {
			val path = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(corner.toPx()))) }
			clipPath(path) {
				val offset = IntOffset(-origin.x.toInt(), -origin.y.toInt())
				val m = mix?.value ?: 1f
				if (previous != null && m < 1f) drawImage(previous, dstOffset = offset, dstSize = screen, filterQuality = FilterQuality.High)
				drawImage(image, dstOffset = offset, dstSize = screen, alpha = if (previous != null) m else 1f, filterQuality = FilterQuality.High)
			}
		}
}

@Composable
fun frostedModifier(corner: Dp): Modifier = Modifier.frostedSurface(corner)
