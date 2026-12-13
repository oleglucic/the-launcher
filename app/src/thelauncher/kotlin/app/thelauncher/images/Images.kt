package app.thelauncher.images

import android.app.ActivityManager
import android.content.Context
import androidx.core.content.getSystemService
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache

/**
 * Our own Coil loader (upstream's has debug logging and default cache sizes). Sized for a
 * 1 GB TV: small memory cache, 150 MB disk cache, hardware bitmaps, always decoded at the
 * requested (display) size. [trim] drops the memory cache on memory pressure.
 */
object Images {
	@Volatile private var loader: ImageLoader? = null

	fun loader(context: Context): ImageLoader = loader ?: synchronized(this) {
		loader ?: build(context.applicationContext).also { loader = it }
	}

	private fun build(context: Context): ImageLoader {
		val am = context.getSystemService<ActivityManager>()
		val lowRam = am?.isLowRamDevice == true
		return ImageLoader.Builder(context)
			.memoryCache {
				// Capped: a percentage of the heap is ~38 MB on these TVs; 12 MB holds the visible images,
				// everything else reloads instantly from the disk cache.
				MemoryCache.Builder(context).maxSizeBytes(if (lowRam) 8 * 1024 * 1024 else 12 * 1024 * 1024).build()
			}
			.diskCache {
				DiskCache.Builder()
					.directory(context.cacheDir.resolve("images"))
					.maxSizeBytes(150L * 1024 * 1024)
					.build()
			}
			.allowHardware(true)
			.respectCacheHeaders(false) // TMDB/addon images are immutable per URL
			.build()
	}

	fun trim() {
		loader?.memoryCache?.clear()
	}
}
