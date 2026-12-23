package app.thelauncher.images

import android.app.ActivityManager
import android.content.Context
import androidx.core.content.getSystemService
import coil.ImageLoader
import coil.decode.SvgDecoder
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
			// Badge packs are often drawings; asked only when a picture is one.
			.components { add(SvgDecoder.Factory()) }
			.allowHardware(true)
			.respectCacheHeaders(false) // TMDB/addon images are immutable per URL
			.build()
	}

	@Volatile private var highRes: Boolean? = null

	/**
	 * Full-resolution pictures (hero backdrops, title logos, screensaver art) on TVs with the
	 * memory for them (≥ 1.5 GB, not a low-RAM device): big 4K panels showed the 780 px images
	 * stretched ~2.5× and soft. Small TVs (the ~900 MB ones) keep the light sizes, which stay fast.
	 */
	fun highRes(context: Context): Boolean = highRes ?: run {
		val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
		val info = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
		(am?.isLowRamDevice != true && info.totalMem >= 1_500L * 1024 * 1024).also { highRes = it }
	}

	/**
	 * Image URL at the size this TV should load. High-res TVs: TMDB "original", and the addon's
	 * Cinemeta/MetaHub background in "large" (its "medium" is ~1000 px, soft on 4K panels).
	 */
	fun tmdbSized(context: Context, url: String?): String? {
		if (url == null || !highRes(context)) return url
		return url.replace(Regex("""image\.tmdb\.org/t/p/w\d+/"""), "image.tmdb.org/t/p/original/")
			.replace(Regex("""(images\.metahub\.space/background)/(small|medium)/"""), "$1/large/")
	}

	fun trim() {
		loader?.memoryCache?.clear()
	}
}
