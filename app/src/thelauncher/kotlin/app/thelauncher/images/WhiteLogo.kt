package app.thelauncher.images

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.thelauncher.diag.Diagnostics
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A logo in white, only the part that can be seen, one byte a pixel. [width] and [height]: in dp, so that all look equally big. */
class WhiteLogo(val image: ImageBitmap, val width: Float, val height: Float)

/** Makes each film's white logo once (see [WhiteRule]) and keeps it on the TV. */
object WhiteLogos {
	private val one = Mutex()
	private val kept = LinkedHashMap<String, WhiteLogo>()

	/** null: there's none, or it isn't on the TV and may not be fetched now ([download]). */
	suspend fun of(context: Context, url: String, download: Boolean): WhiteLogo? = withContext(Dispatchers.Default) {
		one.withLock {
			kept[url]?.let { return@withLock it }
			val file = File(File(context.cacheDir, "white").apply { mkdirs() }, "$RULE-" + Integer.toHexString(url.hashCode()) + "-" + url.length)
			val logo = read(file) ?: make(context, url, download, file) ?: return@withLock null
			while (kept.size >= 3) kept.remove(kept.keys.first())
			kept[url] = logo
			logo
		}
	}

	private suspend fun make(context: Context, url: String, download: Boolean, file: File): WhiteLogo? {
		val pixels = picture(context, url, download) ?: return null
		val began = SystemClock.elapsedRealtime()
		val made = try {
			WhiteRule.of(pixels, W, H)
		} catch (e: CancellationException) {
			throw e
		} catch (e: Throwable) {
			// All of it white is still its own logo. Also when there's no memory for more.
			Diagnostics.count("white_logo_failed:" + e.javaClass.simpleName)
			WhiteRule.Result(FloatArray(pixels.size) { (pixels[it] ushr 24) / 255f }, "plain")
		}
		Diagnostics.timing("white_logo_ms", SystemClock.elapsedRealtime() - began)
		Diagnostics.count("white_logo:" + made.kind.replace(' ', '_'))
		val seen = Seen.of(made.alpha, W, H) ?: run { Diagnostics.count("white_logo_empty"); return null }
		runCatching {
			DataOutputStream(GZIPOutputStream(file.outputStream())).use { it.writeInt(seen.w); it.writeInt(seen.h); it.writeFloat(seen.density); it.write(seen.bytes) }
			file.parentFile?.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP)?.forEach { it.delete() }
		}.onFailure { file.delete() }
		return seen.logo()
	}

	/** In the middle of a picture of 800 x 310, as the rule was found. The file is the one Home or the film's page has shown. */
	internal suspend fun picture(context: Context, url: String, download: Boolean): IntArray? = frame(context, url, download)?.pixels

	/** [w] and [h]: how much of the picture the logo's file fills. */
	internal class Frame(val pixels: IntArray, val w: Int, val h: Int)

	internal suspend fun frame(context: Context, url: String, download: Boolean): Frame? {
		val request = ImageRequest.Builder(context).data(Images.tmdbSized(context, url)).size(W, H).scale(Scale.FIT).allowHardware(false)
			.memoryCachePolicy(CachePolicy.DISABLED).networkCachePolicy(if (download) CachePolicy.ENABLED else CachePolicy.DISABLED).build()
		val source = ((Images.loader(context).execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: return null
		val by = minOf(W / source.width.toFloat(), H / source.height.toFloat())
		val w = source.width * by
		val h = source.height * by
		val canvas = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
		Canvas(canvas).drawBitmap(source, null, RectF((W - w) / 2, (H - h) / 2, (W + w) / 2, (H + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
		val pixels = IntArray(W * H).also { canvas.getPixels(it, 0, W, 0, 0, W, H); canvas.recycle() }
		return Frame(pixels, w.roundToInt().coerceIn(1, W), h.roundToInt().coerceIn(1, H))
	}

	/** For comparing with the drawing the rule was made with: what went in, what came out, and how long it took. */
	suspend fun tryOut(context: Context, paths: List<String>) = withContext(Dispatchers.Default) {
		val folder = File(context.getExternalFilesDir(null), "white").apply { deleteRecursively(); mkdirs() }
		paths.take(20).forEachIndexed { i, path ->
			val t0 = SystemClock.elapsedRealtime()
			val pixels = if (path.startsWith("/")) picture(context, "https://image.tmdb.org/t/p/original$path", download = true) else null
			val t1 = SystemClock.elapsedRealtime()
			if (pixels == null) { File(folder, "times.txt").appendText("$i none\n"); return@forEachIndexed }
			val made = WhiteRule.of(pixels, W, H)
			val t2 = SystemClock.elapsedRealtime()
			val turned = WhiteRule.blackToWhite(pixels, W, H)
			val t3 = SystemClock.elapsedRealtime()
			val (w, h) = Seen.of(made.alpha, W, H)?.let { size(it.w / it.h.toFloat(), it.density) } ?: (0f to 0f)
			File(folder, "times.txt").appendText("$i open=${t1 - t0} white=${t2 - t1} black=${t3 - t2} turned=${turned != null} kind=${made.kind} size=${w}x$h\n")
			val buffer = ByteBuffer.allocate(pixels.size * 4)
			buffer.asIntBuffer().put(pixels)
			File(folder, "$i.in").writeBytes(buffer.array())
			if (turned != null) File(folder, "$i.home").writeBytes(ByteBuffer.allocate(turned.size * 4).also { it.asIntBuffer().put(turned) }.array())
			File(folder, "$i.out").writeBytes(ByteArray(pixels.size) { (made.alpha[it] * 255 + .5f).toInt().toByte() })
		}
		File(folder, "times.txt").appendText("done\n")
	}

	private fun read(file: File): WhiteLogo? = runCatching {
		if (!file.exists()) return null
		DataInputStream(GZIPInputStream(file.inputStream())).use {
			val w = it.readInt()
			val h = it.readInt()
			check(w in 1..W && h in 1..H)
			Seen(w, h, it.readFloat(), ByteArray(w * h).also(it::readFully)).logo()
		}
	}.onFailure { file.delete() }.getOrNull()

	/** The part that can be seen. Many files have empty edges, and the light would stand still there. */
	internal class Seen(val w: Int, val h: Int, val density: Float, val bytes: ByteArray) {
		fun logo(): WhiteLogo {
			val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
			val row = bitmap.rowBytes
			val all = ByteArray(row * h)
			for (y in 0 until h) System.arraycopy(bytes, y * w, all, y * row, w)
			bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(all))
			val (dw, dh) = size(w / h.toFloat(), density)
			return WhiteLogo(bitmap.asImageBitmap(), dw, dh)
		}

		companion object {
			fun of(alpha: FloatArray, w: Int, h: Int): Seen? {
				var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
				for (y in 0 until h) for (x in 0 until w) if (alpha[y * w + x] > SEEN) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; y1 = y }
				if (x1 < x0) return null
				val sw = x1 - x0 + 1
				val sh = y1 - y0 + 1
				val bytes = ByteArray(sw * sh)
				var sum = 0.0
				for (y in 0 until sh) for (x in 0 until sw) { val a = alpha[(y + y0) * w + x + x0]; sum += a; bytes[y * sw + x] = (a * 255 + .5f).toInt().toByte() }
				return Seen(sw, sh, (sum / (sw * sh)).toFloat(), bytes)
			}
		}
	}

	/** Width and height in dp: a wide one isn't tiny and a box isn't loud. [a]: width / height, [f]: its alpha on average. */
	internal fun size(a: Float, f: Float): Pair<Float, Float> {
		val h = sqrt(25_000f / a) * (0.4f / f).pow(0.3f).coerceIn(0.84f, 1.12f)
		val by = minOf(1f, 340f / (h * a), 130f / h)
		return h * a * by to h * by
	}

	internal const val W = 800
	internal const val H = 310
	/** Goes up when [WhiteRule] changes: then all are made again. */
	private const val RULE = 1
	private const val KEEP = 80
	private const val SEEN = 0.1f
}
