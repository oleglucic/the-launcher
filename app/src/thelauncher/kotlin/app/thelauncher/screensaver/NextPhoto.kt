package app.thelauncher.screensaver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.core.content.edit
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.L10n
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroRepository
import app.thelauncher.images.Images
import app.thelauncher.net.Http
import app.thelauncher.net.Translator
import app.thelauncher.update.QuietInstall
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
data class Slide(val url: String, val caption: String, val credit: String?, val photo: Photo? = null)

/** A slide whose picture is open, with its shade already in it, and whose words are in the TV's language. */
class ReadySlide(val slide: Slide, val picture: Bitmap, val caption: String)

/**
 * The screensaver's next photo, opened before it's needed: the following one while a photo stands, the
 * first one while Home still dims. Only ever one waiting. When the screensaver ends only its name is
 * kept (its file is on the TV already), so the next evening begins with it. Main thread.
 */
object NextPhoto {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private var coming: Deferred<ReadySlide?>? = null
	private var leaving: Job? = null
	private val slides = ArrayDeque<Slide>()
	private var chosen = ""

	/** Home dims: only when it's our screensaver that comes. */
	fun homeDims(context: Context) {
		val ours = runCatching {
			Settings.Secure.getString(context.contentResolver, "screensaver_components").orEmpty().startsWith(context.packageName) &&
				Settings.Secure.getInt(context.contentResolver, "screensaver_enabled", 1) == 1
		}.getOrDefault(false)
		if (ours) prepare(context)
	}

	/** Home is bright again. If the screensaver didn't begin, the picture is let go. */
	fun homeIsBack() {
		if (coming == null) return
		leaving?.cancel()
		leaving = scope.launch { delay(10_000); if (!QuietInstall.dreaming) letGo(null) }
	}

	fun prepare(context: Context) {
		leaving?.cancel()
		if (coming?.isCancelled == true) coming = null
		if (coming == null) coming = scope.async(Dispatchers.Default) { runCatching { next(context.applicationContext) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull() }
	}

	/** Whether [take] answers at once. */
	val ready: Boolean get() = coming?.isCompleted == true

	/** The next one; waits for it. null: there are no photos at all. Being cancelled loses nothing. */
	suspend fun take(context: Context): ReadySlide? {
		prepare(context)
		val next = coming?.await()
		coming = null
		return next
	}

	/** The screensaver is over (or music plays): no picture stays in memory, but it is the first next time. */
	@OptIn(ExperimentalCoroutinesApi::class)
	fun letGo(context: Context?) {
		val waiting = coming ?: return
		coming = null
		val slide = if (waiting.isCompleted && !waiting.isCancelled) waiting.getCompleted()?.slide else null
		waiting.cancel()
		if (slide == null) return
		synchronized(slides) { slides.addFirst(slide) }
		context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit { putString(NEXT, runCatching { Http.json.encodeToString(Slide.serializer(), slide) }.getOrNull()) }
	}

	private suspend fun next(context: Context): ReadySlide? {
		val began = SystemClock.elapsedRealtime()
		var misses = 0
		var skipped = 0
		while (true) {
			val slide = pull(context) ?: return null
			val bright = brightness(context, slide.url)
			if (bright == null) {
				// Everything failing usually means no network yet: wait a minute and try again.
				if (++misses >= 10) { misses = 0; delay(60_000) }
				continue
			}
			val night = app.thelauncher.weather.WeatherRepository.isDark(context)
			// Time of day: darker images at night, no near-black ones by day (like Apple's day/night
			// aerials). Skip at most a few, so a one-sided list still plays.
			if (skipped < MAX_SKIPS && !(if (night) bright < 0.42f else bright > 0.12f)) { skipped++; continue }
			val picture = open(context, slide.url, night) ?: continue
			// Serbian TV: captions are descriptions ("Brown bear fishing in river, Katmai…"), so they're
			// translated (kept on the TV after the first time).
			val caption = if (slide.photo == null || !L10n.serbian) null
				else withTimeoutOrNull(5_000) { runCatching { Translator(context).captionToSerbian(slide.caption) }.getOrNull() }
			Diagnostics.timing("screensaver_prepare_ms", SystemClock.elapsedRealtime() - began)
			return ReadySlide(slide, picture, caption ?: slide.caption)
		}
	}

	/** The list, made anew when it's used up or other photos were chosen in the settings. */
	private suspend fun pull(context: Context): Slide? {
		val config = LauncherConfig(context)
		val wanted = config.screensaverMix + config.screensaverSources
		synchronized(slides) { if (chosen == wanted) slides.removeFirstOrNull()?.let { return it } }
		val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val first = if (chosen.isEmpty()) prefs.getString(NEXT, null)?.let { runCatching { Http.json.decodeFromString(Slide.serializer(), it) }.getOrNull() } else null
		val list = playlist(context, config.screensaverMix)
		val fits = first?.takeIf { f -> list.any { it.url == f.url } }
		return synchronized(slides) {
			chosen = wanted
			slides.clear()
			fits?.let(slides::add)
			slides.addAll(list.filter { it.url != fits?.url })
			slides.removeFirstOrNull()
		}
	}

	private suspend fun playlist(context: Context, mix: String): List<Slide> {
		val photos = PhotoRepository(context)
		val seen = SeenPhotos(context)
		val photoSlides = if (mix == "movies") emptyList() else {
			// Start from the cache at once; refresh in the background when stale (≤ every 12 h).
			val cached = photos.cached()
			val list = cached.ifEmpty { runCatching { photos.refreshIfStale() }.getOrNull().orEmpty() }
			if (cached.isNotEmpty()) scope.launch { runCatching { photos.refreshIfStale() } }
			list.map { Slide(it.url, it.caption, it.credit, it) }
		}
		val movieSlides = if (mix == "photos") emptyList() else HeroRepository(context).pool()
			.mapNotNull { item ->
				item.backdropUrl?.let { Slide(Images.backdrop(context, it), item.title, listOfNotNull(item.year, item.genres.firstOrNull()).joinToString(" · ").ifEmpty { null }) }
			}
		// What this TV hasn't shown yet, then what it showed longest ago.
		fun fresh(list: List<Slide>) = seen.freshFirst(list) { it.url }
		return when {
			movieSlides.isEmpty() -> fresh(photoSlides)
			photoSlides.isEmpty() -> fresh(movieSlides)
			// Both: three photos, then one movie.
			else -> {
				val p = fresh(photoSlides).iterator()
				val m = fresh(movieSlides).iterator()
				buildList {
					while (p.hasNext() || m.hasNext()) {
						repeat(3) { if (p.hasNext()) add(p.next()) }
						if (m.hasNext()) add(m.next())
					}
				}
			}
		}
	}

	private suspend fun bitmap(context: Context, url: String, w: Int, h: Int): Bitmap? {
		val request = ImageRequest.Builder(context).data(url).size(w, h).scale(Scale.FILL).allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED).build()
		return ((Images.loader(context).execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
	}

	/** Brings a photo onto the TV without opening it whole; its average brightness 0..1, null if it can't be had. */
	private suspend fun brightness(context: Context, url: String): Float? {
		val small = Bitmap.createScaledBitmap(bitmap(context, url, 32, 18) ?: return null, 16, 9, true)
		var sum = 0.0
		for (y in 0 until small.height) for (x in 0 until small.width) {
			val c = small.getPixel(x, y)
			sum += (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
		}
		return (sum / (small.width * small.height)).toFloat()
	}

	/** At the screen's size, with the shade behind the words (and the night's dimming) in it: nothing to blend while it stands or moves. */
	private suspend fun open(context: Context, url: String, night: Boolean): Bitmap? {
		val screen = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
		val w = screen.width()
		val h = screen.height()
		val source = bitmap(context, url, w, h) ?: return null
		val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		val canvas = Canvas(out)
		val by = maxOf(w / source.width.toFloat(), h / source.height.toFloat())
		val sw = (w / by).toInt().coerceAtMost(source.width)
		val sh = (h / by).toInt().coerceAtMost(source.height)
		val sx = (source.width - sw) / 2
		val sy = (source.height - sh) / 2
		canvas.drawBitmap(source, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
		if (night) canvas.drawColor(0x40000000)
		canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint(Paint.DITHER_FLAG).apply {
			shader = LinearGradient(0f, 0f, 0f, h.toFloat(), SHADE, null, Shader.TileMode.CLAMP)
		})
		return out.copy(Bitmap.Config.HARDWARE, false)?.also { out.recycle() } ?: out
	}

	/** From top to bottom, only behind what's written. */
	val SHADE = intArrayOf(0x00000000, 0x00000000, 0x33000000, 0x8C000000.toInt())

	private const val PREFS = "screensaver_photos"
	private const val NEXT = "next"
	/** Night/day filter: images checked per slide before showing one anyway (each check downloads it). */
	private const val MAX_SKIPS = 6
}
