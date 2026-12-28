package app.thelauncher.screensaver

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.async
import coil.request.CachePolicy
import app.thelauncher.home.animationsOff
import app.thelauncher.diag.Diagnostics
import app.thelauncher.designsystem.L10n
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.MotionEvent
import android.view.KeyEvent
import android.text.TextUtils
import android.os.SystemClock
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.service.dreams.DreamService
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextClock
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import app.thelauncher.config.LauncherConfig
import app.thelauncher.hero.HeroRepository
import app.thelauncher.images.Images
import app.thelauncher.media.MediaSessions
import app.thelauncher.media.NowPlaying
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R
import timber.log.Timber

/**
 * The screensaver: every photo is a day. It rises out of the dark, stays, and sets; one black view with
 * a soft edge slides over the picture and the words, nothing is drawn again. Place, credit and date
 * leave after some seconds, then setl stands opposite the time. Photos (see [PhotoRepository]) and/or
 * the hero's catalog art, per the settings; while music plays, its song and the cover's colours.
 * OK, Back and Home wake the TV, Up and Down bring the words back, Left and Right the next photo.
 * Plain views + animators (no Compose).
 *
 * Set it over adb (see THE-LAUNCHER.md):
 * settings put secure screensaver_components app.thelauncher.tv/app.thelauncher.screensaver.LauncherDream
 */
class LauncherDream : DreamService() {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	/** What is on: the photos, or the change to or from music. */
	private var stage: Job? = null
	/** The words coming and leaving. */
	private var words: Job? = null
		set(value) { field?.cancel(); field = value }
	private var slide: Slide? = null
	/** The dark is away. */
	private var light = false
	private val another = Channel<Unit>(Channel.CONFLATED)
	private val photos by lazy { PhotoRepository(applicationContext) }
	private val translator by lazy { app.thelauncher.net.Translator(applicationContext) }
	private val slideMs by lazy { LauncherConfig(applicationContext).screensaverSeconds * 1000L }
	private lateinit var content: View
	private lateinit var photo: ImageView
	private lateinit var nightDim: View
	private lateinit var music: FrameLayout
	private lateinit var glows: MusicGlows
	/** Everything written; moves together against burn-in. */
	private lateinit var lines: FrameLayout
	private lateinit var caption: TextView
	private lateinit var credit: TextView
	private lateinit var clock: View
	private lateinit var date: TextView
	private lateinit var word: View
	private lateinit var dark: View

	private val wordsStay by lazy { LauncherConfig(applicationContext).screensaverCaption == "always" }
	private val calm by lazy { animationsOff(applicationContext) }
	private val screen by lazy { windowManager.maximumWindowMetrics.bounds }
	private val density by lazy { resources.displayMetrics.density }

	private fun dateText(): String = java.time.LocalDate.now().format(
		java.time.format.DateTimeFormatter.ofPattern(if (L10n.serbian) "EEEE, d. MMMM" else "EEEE, d MMMM", L10n.dateLocale),
	).lowercase(L10n.dateLocale)

	override fun onAttachedToWindow() {
		L10n.init(this) // before anything reads the UI language
		super.onAttachedToWindow()
		isInteractive = true // see dispatchKeyEvent
		isFullscreen = true
		isScreenBright = true
		content = buildViews().apply { alpha = 0f }
		setContentView(content)
	}

	private var dreamStartedAt = 0L

	override fun onDreamingStarted() {
		super.onDreamingStarted()
		app.thelauncher.update.QuietInstall.dreaming = true // never restart under the screensaver
		Diagnostics.init(applicationContext)
		Diagnostics.count("screensaver_start")
		dreamStartedAt = SystemClock.elapsedRealtime()
		// Home has already dimmed toward black; the two change places in the dark.
		content.animate().alpha(1f).setDuration(DARK_MS).start()
		stage = scope.launch { runSlideshow() }
		scope.launch { followMusic() }
		scope.launch { while (true) { date.text = dateText(); delay(60_000) } }
	}

	/** A key woke the TV: fade out quickly instead of cutting, then let Home show through. */
	override fun onWakeUp() {
		content.animate().cancel()
		content.animate().alpha(0f).setDuration(EXIT_MS).withEndAction { finish() }.start()
	}

	override fun onDreamingStopped() {
		if (dreamStartedAt > 0) Diagnostics.timing("screensaver_minutes", (SystemClock.elapsedRealtime() - dreamStartedAt) / 60_000)
		scope.coroutineContext[Job]?.children?.forEach { it.cancel() }
		app.thelauncher.update.QuietInstall.dreaming = false
		super.onDreamingStopped()
	}

	override fun onDetachedFromWindow() {
		scope.cancel()
		super.onDetachedFromWindow()
	}

	// ---- Keys ------------------------------------------------------------------------------

	override fun dispatchKeyEvent(event: KeyEvent): Boolean {
		if (event.action != KeyEvent.ACTION_DOWN) return true
		when (event.keyCode) {
			KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (event.repeatCount == 0 && !musicOn && slide != null && !wordsStay && light) {
				Diagnostics.count("screensaver_words")
				words = scope.launch { bringWords(0) }
			}
			KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if (event.repeatCount == 0 && !musicOn && light) {
				Diagnostics.count("screensaver_next")
				another.trySend(Unit)
			}
			else -> wakeUp()
		}
		return true
	}

	override fun dispatchTouchEvent(event: MotionEvent): Boolean { wakeUp(); return true }

	override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean { wakeUp(); return true }

	// ---- Slideshow -------------------------------------------------------------------------

	private val seen by lazy { SeenPhotos(applicationContext) }

	private data class Slide(val url: String, val caption: String, val credit: String?, val photo: Photo? = null)

	private suspend fun playlist(): List<Slide> {
		val mix = LauncherConfig(applicationContext).screensaverMix
		val photoSlides = if (mix == "movies") emptyList() else {
			// Start from the cache at once; refresh in the background when stale (≤ every 12 h).
			val cached = photos.cached()
			val list = cached.ifEmpty { runCatching { photos.refreshIfStale() }.getOrNull().orEmpty() }
			if (cached.isNotEmpty()) scope.launch { runCatching { photos.refreshIfStale() } }
			list.map { Slide(it.url, it.caption, it.credit, it) }
		}
		val movieSlides = if (mix == "photos") emptyList() else HeroRepository(applicationContext).pool()
			.mapNotNull { item ->
				item.backdropUrl?.let { Slide(Images.backdrop(this, it), item.title, listOfNotNull(item.year, item.genres.firstOrNull()).joinToString(" · ").ifEmpty { null }) }
			}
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

	/** What this TV hasn't shown yet, then what it showed longest ago. */
	private fun fresh(list: List<Slide>): List<Slide> = seen.freshFirst(list) { it.url }

	private suspend fun runSlideshow(): Unit = coroutineScope {
		val slides = playlist()
		if (slides.isEmpty()) { empty(); return@coroutineScope } // offline, nothing cached yet
		var i = 0
		/** The next one, already on the TV. */
		suspend fun pick(): Slide {
			var misses = 0
			var skipped = 0
			while (true) {
				val next = slides[i++ % slides.size]
				val bright = download(next.url)
				if (bright == null) {
					// Everything failing usually means no network yet: wait a minute and try again.
					if (++misses >= minOf(slides.size, 10)) { misses = 0; delay(60_000) }
					continue
				}
				// Time of day: darker images at night, no near-black ones by day (like Apple's day/night
				// aerials). Skip at most a few, so a one-sided list still plays.
				if (skipped < MAX_SKIPS && !fitsTimeOfDay(bright)) { skipped++; continue }
				return next
			}
		}
		var coming = async { pick() }
		while (true) {
			// Nothing for a while: the time doesn't wait for the photo.
			val due = SystemClock.elapsedRealtime()
			val next = (if (light) null else withTimeoutOrNull(FIRST_MS) { coming.await() }) ?: run {
				if (!light) empty()
				coming.await()
			}
			// It stays until the next one is here.
			(SystemClock.elapsedRealtime() - due).let { if (it > 1_000) Diagnostics.timing("screensaver_wait_ms", it) }
			sets()
			// Opened in the dark, after the old one is let go: never two in memory.
			val began = SystemClock.elapsedRealtime()
			val image = load(next.url)
			val took = SystemClock.elapsedRealtime() - began
			Diagnostics.timing("screensaver_open_ms", took)
			coming = async { pick() }
			if (image == null) continue
			delay(DARK_MS - took)
			another.tryReceive()
			show(image, next)
			if (seen.add(next.url) && next.photo != null) Diagnostics.count("screensaver_repeat")
			next.photo?.let { this@LauncherDream.scope.launch { photos.track(it) } }
			withTimeoutOrNull(slideMs) { another.receive() }
		}
	}

	/** Brings a photo onto the TV without opening it whole; its average brightness 0..1, null if it can't be had. */
	private suspend fun download(url: String): Float? = runCatching {
		val request = ImageRequest.Builder(this).data(url).size(32, 18).allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED).build()
		val bitmap = ((Images.loader(this).execute(request) as? SuccessResult)?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
			?: return@runCatching null
		val small = Bitmap.createScaledBitmap(bitmap, 16, 9, true)
		var sum = 0.0
		for (y in 0 until small.height) for (x in 0 until small.width) {
			val c = small.getPixel(x, y)
			sum += (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
		}
		(sum / (small.width * small.height)).toFloat()
	}.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()

	/** After sunset / before sunrise at the TV's location (from the weather data). */
	private fun isNight(): Boolean = app.thelauncher.weather.WeatherRepository.isDark(applicationContext)

	private fun fitsTimeOfDay(brightness: Float) = if (isNight()) brightness < 0.42f else brightness > 0.12f

	private suspend fun load(url: String): Drawable? = runCatching {
		val request = ImageRequest.Builder(this).data(url).size(screen.width(), screen.height()).scale(coil.size.Scale.FILL)
			.memoryCachePolicy(CachePolicy.DISABLED).build()
		(Images.loader(this).execute(request) as? SuccessResult)?.drawable
	}.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; Timber.w(it, "Screensaver image failed") }.getOrNull()

	/** The photo rises. Returns when it's up. */
	private suspend fun show(image: Drawable, next: Slide) {
		slide = next
		photo.setImageDrawable(image)
		photo.scaleX = 1f; photo.scaleY = 1f
		if (!calm) photo.animate().scaleX(ZOOM).scaleY(ZOOM).setInterpolator(LinearInterpolator()).setDuration(RISE_MS + slideMs + SET_MS).start()
		nightDim.alpha = if (isNight()) 0.25f else 0f
		caption.text = next.caption
		// Tag first: a cached translation returns at once (Main.immediate), before any later line.
		caption.tag = next.url
		// Serbian TV: captions are descriptions ("Brown bear fishing in river, Katmai…"), so they're
		// translated (cached on the TV after the first time).
		if (next.photo != null && L10n.serbian) scope.launch {
			translator.captionToSerbian(next.caption)?.let { if (caption.tag == next.url) caption.text = it }
		}
		credit.text = if (next.photo != null) localizedCredit(next.credit.orEmpty()) else next.credit.orEmpty()
		words = scope.launch { bringWords(WORDS_IN_MS) }
		rises()
	}

	/** No photo to show: the time and setl on black. */
	private suspend fun empty() {
		Diagnostics.count("screensaver_empty")
		clock.translationY = SINK * density
		word.alpha = WORD
		rises()
	}

	/** The light comes from the bottom edge upwards. */
	private suspend fun rises() {
		light = true
		if (calm) fade(0f) else moveDark(-dark.height.toFloat(), RISE_MS)
	}

	/** The dark comes down from the top, over the picture and everything written. Leaves all ready for the next. */
	private suspend fun sets() {
		if (light) { if (calm) fade(1f) else moveDark(0f, SET_MS) }
		light = false
		slide = null
		words = null
		photo.animate().cancel()
		photo.setImageDrawable(null)
		listOf(caption, credit, date, word, clock).forEach { it.animate().cancel() }
		listOf(caption, credit, date, word).forEach { it.alpha = 0f }
		clock.translationY = 0f
		shift()
	}

	private suspend fun moveDark(to: Float, ms: Long) {
		dark.animate().translationY(to).setInterpolator(AccelerateDecelerateInterpolator()).setDuration(ms).start()
		delay(ms)
	}

	/** With Android's "remove animations" its animators only jump, so this one counts itself. */
	private suspend fun fade(to: Float) {
		val from = dark.alpha
		for (step in 1..25) { dark.alpha = from + (to - from) * step / 25f; delay(16) }
	}

	/** Against burn-in: everything written moves together, only while nobody sees it. */
	private fun shift() {
		lines.translationX = (-10..10).random() * density
		lines.translationY = (-10..10).random() * density
		shiftedAt = SystemClock.elapsedRealtime()
	}

	private var shiftedAt = 0L

	/** Place, credit and date for some seconds, then setl opposite the time. */
	private suspend fun bringWords(after: Long) {
		word.animate().alpha(0f).setStartDelay(0).setDuration(LEAVE_MS / 3).start()
		clock.animate().translationY(0f).setStartDelay(0).setInterpolator(AccelerateDecelerateInterpolator()).setDuration(LEAVE_MS / 3).start()
		listOf(caption to 1f, credit to SOFT, date to SOFT).forEach { (view, alpha) -> view.animate().alpha(alpha).setStartDelay(after).setDuration(WORDS_MS).start() }
		if (wordsStay) return
		delay((if (after > 0) RISE_MS else WORDS_MS) + READ_MS)
		date.animate().alpha(0f).setStartDelay(0).setDuration(LEAVE_MS * 2 / 3).start()
		listOf(caption, credit).forEach { it.animate().alpha(0f).setStartDelay(LEAVE_MS / 3).setDuration(LEAVE_MS * 2 / 3).start() }
		delay(LEAVE_MS)
		clock.animate().translationY(SINK * density).setStartDelay(0).setInterpolator(AccelerateDecelerateInterpolator()).setDuration(LEAVE_MS).start()
		word.animate().alpha(WORD).setStartDelay(LEAVE_MS / 2).setDuration(LEAVE_MS).start()
	}

	/**
	 * "Photo by X on Unsplash", whichever way the source stored it ("X · Getty Images",
	 * "X, Wikimedia Commons, CC BY 4.0"). Serbian uses the press-credit form ("Foto: X · Unsplash"), since a
	 * sentence would need the photographer's gender (snimio / snimila) and the site's name declined.
	 */
	private fun localizedCredit(credit: String): String {
		if (credit.isEmpty()) return credit
		val text = credit.removePrefix("Photo by ")
		val split = Regex("^(.+?)(?: on (?=Unsplash$)|, (?=Wikimedia Commons(?:, .+)?$)| · )(.+)$").find(text)
			?: return L10n.tr(R.string.screensaver_photo_by, text)
		val (who, where) = split.destructured
		return L10n.tr(R.string.screensaver_photo_by_on, who, where)
	}

	// ---- Music -----------------------------------------------------------------------------

	private var musicOn = false
	private var shownTrack: String? = null
	private var shownQuality = 0
	private var coverJob: Job? = null

	private suspend fun followMusic() {
		MediaSessions(applicationContext).state()
			.map { (it as? NowPlaying.Music)?.takeIf { m -> m.playing } }
			// Also when only the cover changes: Spotify often sends the picture after the title.
			.distinctUntilChanged { a, b -> a?.title == b?.title && a?.artist == b?.artist && (a?.art == null) == (b?.art == null) && a?.artUri == b?.artUri }
			.collect { m ->
				if (m == null) {
					shownTrack = null
					coverJob?.cancel()
					if (!musicOn) return@collect
					musicOn = false
					stage?.cancel()
					stage = scope.launch {
						sets()
						music.visibility = View.GONE
						glows.clear()
						runSlideshow()
					}
				} else {
					val track = app.thelauncher.media.CoverArt.key(m.title, m.artist)
					val newTrack = track != shownTrack
					shownTrack = track
					if (!musicOn) {
						musicOn = true
						stage?.cancel()
						// The photo sets, the music rises.
						stage = scope.launch {
							sets()
							delay(DARK_MS)
							music.visibility = View.VISIBLE
							song?.let(::write)
							listOf(caption to 1f, credit to SOFT, date to SOFT).forEach { (view, alpha) -> view.alpha = alpha }
							rises()
						}
					}
					// Glows from the best cover we can find; redone if a better one turns up for the same song.
					coverJob?.cancel()
					if (newTrack) shownQuality = -1
					coverJob = scope.launch {
						val cover = app.thelauncher.media.CoverArt.resolve(applicationContext, m)
						val quality = if (cover.bitmap == null) 0 else if (cover.source == "session_small") 1 else 2
						if (quality > shownQuality) {
							if (shownQuality >= 0) Diagnostics.count("glows_art_late")
							glows.show(cover.bitmap, seed = track)
							shownQuality = quality
						}
					}
					song = m
					// The song text fades over to the new one. Before the light is there, the stage writes it.
					if (newTrack && music.visibility == View.VISIBLE) {
						val move = SystemClock.elapsedRealtime() - shiftedAt > 10 * 60_000L
						val fading = if (move) listOf(lines) else listOf(caption, credit)
						fading.forEach { it.animate().alpha(0f).setStartDelay(0).setDuration(MUSIC_TEXT_MS).start() }
						scope.launch {
							delay(MUSIC_TEXT_MS)
							// Meanwhile the music may have stopped, and the words be a photo's.
							if (move) shift()
							if (musicOn) song?.let(::write)
							fading.forEach { it.animate().alpha(if (it === credit) SOFT else 1f).setStartDelay(0).setDuration(MUSIC_TEXT_MS).start() }
						}
					}
				}
			}
	}

	private var song: NowPlaying.Music? = null

	private fun write(m: NowPlaying.Music) {
		caption.tag = null // a photo's translation may still come
		caption.text = m.title
		credit.text = when {
			m.album != null && m.artist != null -> L10n.tr(R.string.media_by, m.album, m.artist)
			else -> m.album ?: m.artist.orEmpty()
		}
	}

	// ---- Views -----------------------------------------------------------------------------

	private fun buildViews(): View {
		val ctx = this
		fun dp(v: Float) = (v * density).toInt()
		val sans = ResourcesCompat.getFont(ctx, R.font.instrument_sans)
		/** Written on the line [stands] from the top, of 540. */
		fun TextView.written(sp: Float, opacity: Float, bold: Boolean, stands: Float) = apply {
			setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
			setTextColor(Color.WHITE)
			alpha = opacity
			typeface = Typeface.create(sans, if (bold) Typeface.BOLD else Typeface.NORMAL)
			setShadowLayer(10f, 0f, 1f, 0x99000000.toInt())
			setLastBaselineToBottomHeight(dp(540f - stands))
		}
		fun shade(vararg colors: Int) = View(ctx).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors) }
		fun place(side: Int, wide: Boolean = false) = FrameLayout.LayoutParams(if (wide) MATCH_PARENT else WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or side).apply {
			leftMargin = dp(MARGIN)
			// Long titles wrap to a second line instead of running under the time.
			rightMargin = dp(MARGIN + if (wide) CLOCK_CORNER else 0f)
		}

		val root = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK) }
		photo = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
		root.addView(photo, MATCH_PARENT, MATCH_PARENT)
		// Slightly dimmer late at night.
		nightDim = View(ctx).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
		root.addView(nightDim, MATCH_PARENT, MATCH_PARENT)

		// Music: the cover's colours as slow glows on black (no cover).
		music = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
		glows = MusicGlows(music)
		root.addView(music, MATCH_PARENT, MATCH_PARENT)

		// A soft shade along the bottom only, behind what's written.
		root.addView(shade(0x00000000, 0x00000000, 0x33000000, 0x8C000000.toInt()), MATCH_PARENT, MATCH_PARENT)

		lines = FrameLayout(ctx)
		caption = TextView(ctx).written(20f, 0f, true, UPPER).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
		credit = TextView(ctx).written(13f, 0f, false, LOWER).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
		clock = TextClock(ctx).apply { format12Hour = "h:mm"; format24Hour = "HH:mm" }.written(30f, 0.9f, true, UPPER)
		// Date drawn by us (TextClock always uses the system's script): Serbian TVs get Latin.
		date = TextView(ctx).written(13f, 0f, false, LOWER).apply { text = dateText() }
		word = ImageView(ctx).apply { setImageResource(R.drawable.setl_wordmark); adjustViewBounds = true; alpha = 0f }
		lines.addView(caption, place(Gravity.START, wide = true))
		lines.addView(credit, place(Gravity.START, wide = true))
		lines.addView(clock, place(Gravity.END))
		lines.addView(date, place(Gravity.END))
		lines.addView(word, place(Gravity.START).apply { height = dp(WORD_HIGH); width = dp(WORD_HIGH * 159.2f / 73.1f); bottomMargin = dp(540f - UPPER - SINK) })
		root.addView(lines, MATCH_PARENT, MATCH_PARENT)

		// The dark: one screen of black, then an edge 1.25 screens long and soft at both ends.
		val soft = 24
		dark = View(ctx).apply {
			background = GradientDrawable().apply {
				orientation = GradientDrawable.Orientation.TOP_BOTTOM
				val solid = 1f / DARK_HIGH
				setColors(
					IntArray(soft + 2) { i -> if (i == 0) Color.BLACK else { val x = (i - 1f) / soft; Color.argb(((1f - x * x * (3 - 2 * x)) * 255).toInt(), 0, 0, 0) } },
					FloatArray(soft + 2) { i -> if (i == 0) 0f else solid + (1f - solid) * (i - 1f) / soft },
				)
			}
		}
		root.addView(dark, FrameLayout.LayoutParams(MATCH_PARENT, (screen.height() * DARK_HIGH).toInt(), Gravity.TOP))
		return root
	}

	private companion object {
		const val RISE_MS = 2_800L
		const val SET_MS = 2_000L
		/** Between two photos. */
		const val DARK_MS = 600L
		const val DARK_HIGH = 2.25f
		const val ZOOM = 1.04f
		/** The words come while the photo still rises, and can be read this long once it's up. */
		const val WORDS_IN_MS = 1_700L
		const val WORDS_MS = 1_200L
		const val READ_MS = 8_000L
		const val LEAVE_MS = 1_500L
		/** So long the first photo may take before the time stands there alone. */
		const val FIRST_MS = 6_000L
		const val MUSIC_TEXT_MS = 600L
		const val EXIT_MS = 500L
		/** Night/day filter: images checked per slide before showing one anyway (each check downloads it). */
		const val MAX_SKIPS = 6

		// In dp, of a screen 540 high.
		const val MARGIN = 48f
		const val UPPER = 485f
		const val LOWER = 506f
		/** From the upper line down to where the time and setl stand alone. */
		const val SINK = 24f
		const val WORD_HIGH = 21f
		/** Room kept free for the time and date. */
		const val CLOCK_CORNER = 200f
		const val SOFT = 0.75f
		const val WORD = 0.72f
	}
}
