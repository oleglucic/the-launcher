package app.thelauncher.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * App banners and monochrome icons, decoded once at display size and kept as hardware bitmaps
 * (pixels live in graphics memory, not the Java heap). A few dozen small bitmaps at most;
 * [clear] drops them on memory pressure.
 */
object Banners {
	private data class Cached(val bitmap: ImageBitmap?)

	private val banners = ConcurrentHashMap<String, Cached>()
	private val monochrome = ConcurrentHashMap<String, Cached>()

	/** The app's 16:9 TV banner at [widthPx]×[heightPx], or null if it has none. */
	suspend fun banner(context: Context, item: LauncherItem, widthPx: Int, heightPx: Int): ImageBitmap? {
		banners[item.key]?.let { return it.bitmap }
		val bitmap = withContext(Dispatchers.IO) {
			val pm = context.packageManager
			runCatching {
				val drawable = item.bannerIntent?.let { pm.getActivityBanner(it) }
					?: pm.getActivityBanner(item.launchIntent)
					?: item.packageName?.let { pm.getApplicationBanner(it) }
				drawable?.toBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)?.toHardware()?.asImageBitmap()
			}.getOrNull()
		}
		banners[item.key] = Cached(bitmap)
		return bitmap
	}

	/** The app's own monochrome themed-icon layer (Android 13+), or null. Tint it at draw time. */
	suspend fun monochromeIcon(context: Context, item: LauncherItem, sizePx: Int): ImageBitmap? {
		monochrome[item.key]?.let { return it.bitmap }
		val bitmap = withContext(Dispatchers.IO) {
			runCatching {
				val icon = item.packageName?.let { context.packageManager.getApplicationIcon(it) } as? AdaptiveIconDrawable
				icon?.monochrome?.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)?.toHardware()?.asImageBitmap()
			}.getOrNull()
		}
		monochrome[item.key] = Cached(bitmap)
		return bitmap
	}

	fun forget(key: String) {
		banners.remove(key)
		monochrome.remove(key)
	}

	fun clear() {
		banners.clear()
		monochrome.clear()
	}

	private fun Bitmap.toHardware(): Bitmap = copy(Bitmap.Config.HARDWARE, false)?.also { recycle() } ?: this
}
