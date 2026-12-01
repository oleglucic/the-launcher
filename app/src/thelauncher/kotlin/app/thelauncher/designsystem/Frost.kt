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
 * under a tint. Made once per image (64x36, three box-blur passes), cached.
 */
object Frost {
	private val cache = LruCache<String, ImageBitmap>(2)

	suspend fun blurred(context: Context, url: String): ImageBitmap? = cache.get(url) ?: withContext(Dispatchers.Default) {
		val request = ImageRequest.Builder(context).data(url).size(64, 36).allowHardware(false).build()
		val source = ((Images.loader(context).execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
			?: return@withContext null
		val small = Bitmap.createScaledBitmap(source, 64, 36, true).copy(Bitmap.Config.ARGB_8888, true)
		repeat(3) { boxBlur(small, 2) }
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

/**
 * Frosted glass under a control (buttons, app tiles, cards): the blurred picture behind it,
 * aligned to the screen and clipped to its shape. The control draws its own adaptive tint on top.
 */
@Composable
fun Modifier.frostedSurface(corner: Dp): Modifier {
	val image = LocalFrost.current ?: return this
	var origin by remember { mutableStateOf(Offset.Zero) }
	val config = LocalConfiguration.current
	val density = LocalDensity.current
	val screen = with(density) { IntSize(config.screenWidthDp.dp.roundToPx(), config.screenHeightDp.dp.roundToPx()) }
	return this
		.onGloballyPositioned { origin = it.positionInRoot() }
		.drawBehind {
			val path = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(corner.toPx()))) }
			clipPath(path) {
				drawImage(image, dstOffset = IntOffset(-origin.x.toInt(), -origin.y.toInt()), dstSize = screen, filterQuality = FilterQuality.High)
			}
		}
}

@Composable
fun frostedModifier(corner: Dp): Modifier = Modifier.frostedSurface(corner)
