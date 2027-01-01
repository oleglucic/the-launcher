package app.thelauncher.images

import coil.decode.DecodeResult
import coil.decode.Decoder
import coil.request.Options
import okhttp3.OkHttpClient
import app.thelauncher.net.Http
import android.app.ActivityManager
import android.content.Context
import androidx.core.content.getSystemService
import app.thelauncher.diag.Diagnostics
import coil.EventListener
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.network.HttpException
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult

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
			// Wikimedia refuses (403) whoever doesn't say what they are.
			.okHttpClient {
				OkHttpClient.Builder().addInterceptor { chain ->
					chain.proceed(chain.request().newBuilder().header("User-Agent", Http.USER_AGENT).build())
				}.build()
			}
			.eventListenerFactory { Arrival() }
			.allowHardware(true)
			.respectCacheHeaders(false) // TMDB/addon images are immutable per URL
			.build()
	}

	/** For the reports: pictures that don't come, and how long those from the internet take. */
	private class Arrival : EventListener {
		private var started = 0L
		private var drawing = 0L

		override fun decodeStart(request: ImageRequest, decoder: Decoder, options: Options) { drawing = if (decoder is SvgDecoder) System.nanoTime() else 0L }

		override fun decodeEnd(request: ImageRequest, decoder: Decoder, options: Options, result: DecodeResult?) {
			if (drawing > 0) Diagnostics.timing("image_svg_ms", (System.nanoTime() - drawing) / 1_000_000)
		}

		override fun onStart(request: ImageRequest) { started = System.nanoTime() }

		override fun onSuccess(request: ImageRequest, result: SuccessResult) {
			if (result.dataSource == DataSource.NETWORK) Diagnostics.timing("image_ms", (System.nanoTime() - started) / 1_000_000)
		}

		override fun onError(request: ImageRequest, result: ErrorResult) {
			val host = request.data.toString().takeIf { it.startsWith("http") }?.let { runCatching { java.net.URI(it).host }.getOrNull() } ?: return
			val why = (result.throwable as? HttpException)?.response?.code ?: result.throwable.javaClass.simpleName
			Diagnostics.count("image_fail:${Diagnostics.publicHost(host)}:$why")
		}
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

	/** A picture that fills the screen: never smaller than a 720p screen, which is what the small TVs draw. */
	fun backdrop(context: Context, url: String): String =
		if (highRes(context)) tmdbSized(context, url)!! else url.replace("image.tmdb.org/t/p/w780/", "image.tmdb.org/t/p/w1280/")

	fun trim() {
		loader?.memoryCache?.clear()
	}
}
