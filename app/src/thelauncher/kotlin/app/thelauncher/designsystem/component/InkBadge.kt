package app.thelauncher.designsystem.component

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.thelauncher.images.Images
import app.thelauncher.stream.BadgePack
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Dimension
import coil.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A badge on a line of text; [picture] when the user's own pack has one. */
@Immutable
class InkBadge(val name: String, val picture: InkPicture?)

/** Cut to what is really drawn. The capitals reach from [top] to [base], both parts of its height. */
@Immutable
class InkPicture(val image: ImageBitmap, val top: Float, val base: Float)

/** The pack's pictures for Home, made ready before they are shown. A handful, a few kB each. */
object InkPictures {
	private class Kept(val source: String, val picture: InkPicture?)
	private val kept = HashMap<String, Kept>()

	/** Ready now, or null: nothing arrives late in front of someone. */
	fun of(name: String): InkPicture? = synchronized(kept) { kept[name]?.picture }

	suspend fun prepare(context: Context, names: Collection<String>) {
		BadgePack.load(context)
		val pack = BadgePack.pictures.value
		for (name in names) {
			val source = pack[name]
			if (source == null) { synchronized(kept) { kept.remove(name) }; continue }
			if (synchronized(kept) { kept[name]?.source == source }) continue
			val made = withContext(Dispatchers.Default) { runCatching { load(context, source) }.getOrNull() }
			synchronized(kept) { kept[name] = Kept(source, made) }
		}
	}

	private suspend fun load(context: Context, source: String): InkPicture? {
		val high = (26 * context.resources.displayMetrics.density).toInt()
		val request = ImageRequest.Builder(context)
			.data(BadgePack.inside(source)?.let(java.nio.ByteBuffer::wrap) ?: source)
			.size(Size(Dimension.Undefined, Dimension.Pixels(high)))
			.allowHardware(false) // its pixels are read
			.memoryCachePolicy(CachePolicy.DISABLED)
			.build()
		val bitmap = (Images.loader(context).execute(request).drawable as? BitmapDrawable)?.bitmap ?: return null
		val pixels = IntArray(bitmap.width * bitmap.height)
		bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
		val ink = InkArea.of(bitmap.width, bitmap.height) { x, y -> pixels[y * bitmap.width + x] ushr 24 > 60 } ?: return null
		val cut = Bitmap.createBitmap(bitmap, ink.left, ink.top, ink.right - ink.left, ink.bottom - ink.top)
		val tall = (ink.bottom - ink.top).toFloat()
		return InkPicture(cut.asImageBitmap(), (ink.capital - ink.top) / tall, (ink.base - ink.top) / tall)
	}
}

/** Where something is drawn in a picture, and between which rows its capitals stand. Ends are the first row or column after it. */
internal class InkArea(val left: Int, val top: Int, val right: Int, val bottom: Int, val capital: Int, val base: Int) {
	companion object {
		fun of(width: Int, height: Int, drawn: (Int, Int) -> Boolean): InkArea? {
			val rows = IntArray(height)
			var left = width
			var right = 0
			for (y in 0 until height) for (x in 0 until width) if (drawn(x, y)) {
				rows[y]++
				if (x < left) left = x
				if (x >= right) right = x + 1
			}
			val top = rows.indexOfFirst { it > 0 }
			if (top < 0) return null
			// The tail of a "y" is a thin thing below the line: it doesn't count.
			val much = rows.max() * 0.2f
			return InkArea(left, top, right, rows.indexOfLast { it > 0 } + 1, rows.indexOfFirst { it >= much }, rows.indexOfLast { it >= much } + 1)
		}
	}
}
