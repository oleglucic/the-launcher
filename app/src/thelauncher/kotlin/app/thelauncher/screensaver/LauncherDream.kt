package app.thelauncher.screensaver

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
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
import android.widget.LinearLayout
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
 * The Launcher's screensaver (replaces Google's Backdrop), laid out like Apple TV's: a full-screen
 * image with a slow Ken Burns drift and crossfades, where-it-is + credit bottom left, a small clock
 * bottom right. Images: photos (Bing, Reddit, Wikimedia, Unsplash; see [PhotoRepository]) and/or
 * the hero's catalog art, per the phone page. While Spotify plays: the album and track instead.
 * Plain views + animators (no Compose).
 *
 * Set it over adb (see THE-LAUNCHER.md):
 * settings put secure screensaver_components app.thelauncher.tv/app.thelauncher.screensaver.LauncherDream
 */
class LauncherDream : DreamService() {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private var slideshow: Job? = null
	private val photos by lazy { PhotoRepository(applicationContext) }
	private val translator by lazy { app.thelauncher.net.Translator(applicationContext) }
	private val slideMs by lazy { LauncherConfig(applicationContext).screensaverSeconds * 1000L }
	private lateinit var front: ImageView
	private lateinit var back: ImageView
	private lateinit var info: LinearLayout
	private lateinit var nightDim: View
	private var dateView: TextView? = null

	private fun dateText(): String = java.time.LocalDate.now().format(
		java.time.format.DateTimeFormatter.ofPattern(if (app.thelauncher.designsystem.L10n.serbian) "EEE, d. MMMM" else "EEE, d MMMM", app.thelauncher.designsystem.L10n.dateLocale),
	)
	private lateinit var content: View
	private val briefCaption by lazy { LauncherConfig(applicationContext).screensaverCaption == "brief" }
	private lateinit var caption: TextView
	private lateinit var credit: TextView
	private lateinit var clockBox: LinearLayout
	private lateinit var music: FrameLayout
	private lateinit var glows: MusicGlows
	private lateinit var musicInfo: LinearLayout
	private lateinit var musicTitle: TextView
	private lateinit var musicArtist: TextView

	override fun onAttachedToWindow() {
		app.thelauncher.designsystem.L10n.init(this) // before anything reads the UI language
		super.onAttachedToWindow()
		isInteractive = false // any key wakes it
		isFullscreen = true
		isScreenBright = true
		content = buildViews().apply { alpha = 0f }
		setContentView(content)
	}

	private var dreamStartedAt = 0L

	override fun onDreamingStarted() {
		super.onDreamingStarted()
		app.thelauncher.update.QuietInstall.dreaming = true // never restart under the screensaver
		app.thelauncher.diag.Diagnostics.init(applicationContext)
		app.thelauncher.diag.Diagnostics.count("screensaver_start")
		dreamStartedAt = android.os.SystemClock.elapsedRealtime()
		// Home has already dimmed toward black; continue from there.
		content.animate().alpha(1f).setDuration(ENTER_MS).start()
		slideshow = scope.launch { runSlideshow() }
		scope.launch { followMusic() }
		scope.launch { nudgeClock() }
		scope.launch { while (true) { dateView?.text = dateText(); delay(60_000) } }
	}

	/** A key woke the TV: fade out quickly instead of cutting, then let Home show through. */
	override fun onWakeUp() {
		content.animate().cancel()
		content.animate().alpha(0f).setDuration(EXIT_MS).withEndAction { finish() }.start()
	}

	override fun onDreamingStopped() {
		if (dreamStartedAt > 0) app.thelauncher.diag.Diagnostics.timing("screensaver_minutes", (android.os.SystemClock.elapsedRealtime() - dreamStartedAt) / 60_000)
		scope.coroutineContext[Job]?.children?.forEach { it.cancel() }
		app.thelauncher.update.QuietInstall.dreaming = false
		super.onDreamingStopped()
	}

	override fun onDetachedFromWindow() {
		scope.cancel()
		super.onDetachedFromWindow()
	}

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
				item.backdropUrl?.let { Slide(if (app.thelauncher.images.Images.highRes(this)) app.thelauncher.images.Images.tmdbSized(this, it)!! else it.replace("/t/p/w780/", "/t/p/w1280/"), item.title, listOfNotNull(item.year, item.genres.firstOrNull()).joinToString(" · ").ifEmpty { null }) }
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

	private suspend fun runSlideshow() {
		val slides = playlist()
		if (slides.isEmpty()) {
			info.alpha = 0f
			return // just the clock on black (offline, nothing cached yet)
		}
		var i = 0
		var misses = 0
		var skipped = 0
		while (true) {
			val slide = slides[i % slides.size]
			i++
			// Time of day: darker images at night, no near-black ones by day (like Apple's day/night
			// aerials). Skip at most a full round, so a one-sided list still plays.
			if (skipped < MAX_SKIPS && !fitsTimeOfDay(slide.url)) { skipped++; continue }
			skipped = 0
			val image = load(slide.url)
			if (image == null) {
				// Everything failing usually means no network yet: wait a minute and try again.
				if (++misses >= minOf(slides.size, 10)) { misses = 0; delay(60_000) }
				continue
			}
			misses = 0
			show(image, slide)
			if (seen.add(slide.url) && slide.photo != null) app.thelauncher.diag.Diagnostics.count("screensaver_repeat")
			slide.photo?.let { scope.launch { photos.track(it) } }
			delay(slideMs)
		}
	}

	private val luminance = HashMap<String, Float>()

	/** Average brightness 0..1 from a tiny software decode (the full image comes from the disk cache later). */
	private suspend fun brightness(url: String): Float? = luminance[url] ?: runCatching {
		val request = ImageRequest.Builder(this).data(url).size(32, 18).allowHardware(false).memoryCacheKey("lum:$url").build()
		val bitmap = ((Images.loader(this).execute(request) as? SuccessResult)?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
			?: return@runCatching null
		val small = Bitmap.createScaledBitmap(bitmap, 16, 9, true)
		var sum = 0.0
		for (y in 0 until small.height) for (x in 0 until small.width) {
			val c = small.getPixel(x, y)
			sum += (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0
		}
		(sum / (small.width * small.height)).toFloat()
	}.getOrNull()?.also { luminance[url] = it }

	/** After sunset / before sunrise at the TV's location (from the weather data). */
	private fun isNight(): Boolean = app.thelauncher.weather.WeatherRepository.isDark(applicationContext)

	private suspend fun fitsTimeOfDay(url: String): Boolean {
		val b = brightness(url) ?: return true
		return if (isNight()) b < 0.42f else b > 0.12f
	}

	private suspend fun load(url: String): Drawable? = runCatching {
		val request = ImageRequest.Builder(this).data(url).size(1920, 1080).build()
		(Images.loader(this).execute(request) as? SuccessResult)?.drawable
	}.onFailure { Timber.w(it, "Screensaver image failed") }.getOrNull()

	private fun show(image: Drawable, slide: Slide) {
		back.setImageDrawable(image)
		back.alpha = 0f
		back.translationZ = Z_INCOMING // fade the new image in on top of the current one
		// Ken Burns: slow zoom and pan, a different direction each slide.
		val dir = if ((0..1).random() == 0) 1f else -1f
		back.scaleX = 1.0f; back.scaleY = 1.0f; back.translationX = 0f
		AnimatorSet().apply {
			playTogether(
				ObjectAnimator.ofFloat(back, View.SCALE_X, 1.0f, 1.08f),
				ObjectAnimator.ofFloat(back, View.SCALE_Y, 1.0f, 1.08f),
				ObjectAnimator.ofFloat(back, View.TRANSLATION_X, 0f, dir * 30f * resources.displayMetrics.density),
			)
			duration = slideMs + FADE_MS
			interpolator = LinearInterpolator()
			start()
		}
		back.animate().alpha(1f).setDuration(FADE_MS).withEndAction {
			front.setImageDrawable(null)
			// Swap roles: the visible image becomes the front for the next crossfade.
			val old = front
			front = back
			back = old
			front.translationZ = Z_FRONT
			back.translationZ = Z_BACK
		}.start()
		info.animate().setStartDelay(0).alpha(0f).setDuration(FADE_MS / 2).withEndAction {
			caption.text = slide.caption
			// Tag first: a cached translation returns at once (Main.immediate), before any later line.
			caption.tag = slide.url
			// Serbian TV: captions are descriptions ("Brown bear fishing in river, Katmai…"), so they're
			// translated (cached on the TV after the first time).
			if (slide.photo != null && app.thelauncher.designsystem.L10n.serbian) scope.launch {
				translator.captionToSerbian(slide.caption)?.let { if (caption.tag == slide.url) caption.text = it }
			}
			credit.text = if (slide.photo != null) localizedCredit(slide.credit.orEmpty()) else slide.credit.orEmpty()
			credit.visibility = if (slide.credit.isNullOrEmpty()) View.GONE else View.VISIBLE
			// Burn-in care without visible motion: the caption only shifts while it's hidden.
			info.translationX = (-1..1).random() * nudgePx
			info.translationY = (-1..0).random() * nudgePx
			info.animate().setStartDelay(0).alpha(1f).setDuration(FADE_MS / 2).withEndAction {
				// "Brief" captions: where it is for a few seconds, then just the picture.
				if (briefCaption) info.animate().alpha(0f).setStartDelay(CAPTION_MS).setDuration(FADE_MS).start()
			}.start()
			nightDim.animate().alpha(if (isNight()) 0.25f else 0f).setDuration(FADE_MS).start()
		}.start()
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
			?: return app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.screensaver_photo_by, text)
		val (who, where) = split.destructured
		return app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.screensaver_photo_by_on, who, where)
	}

	// ---- Music -----------------------------------------------------------------------------

	private var shownTrack: String? = null
	private var shownQuality = 0
	private var coverJob: kotlinx.coroutines.Job? = null

	private suspend fun followMusic() {
		MediaSessions(applicationContext).state()
			.map { (it as? NowPlaying.Music)?.takeIf { m -> m.playing } }
			// Also when only the cover changes: Spotify often sends the picture after the title.
			.distinctUntilChanged { a, b -> a?.title == b?.title && a?.artist == b?.artist && (a?.art == null) == (b?.art == null) && a?.artUri == b?.artUri }
			.collect { m ->
				if (m == null) {
					shownTrack = null
					coverJob?.cancel()
					music.animate().alpha(0f).setDuration(FADE_MS).withEndAction { glows.clear() }.start()
					if (slideshow?.isActive != true) slideshow = scope.launch { runSlideshow() }
				} else {
					slideshow?.cancel()
					val track = app.thelauncher.media.CoverArt.key(m.title, m.artist)
					val newTrack = track != shownTrack
					// Glows from the best cover we can find; redone if a better one turns up for the same song.
					coverJob?.cancel()
					if (newTrack) shownQuality = -1
					coverJob = scope.launch {
						val cover = app.thelauncher.media.CoverArt.resolve(applicationContext, m)
						val quality = if (cover.bitmap == null) 0 else if (cover.source == "session_small") 1 else 2
						if (quality > shownQuality) {
							if (shownQuality >= 0) app.thelauncher.diag.Diagnostics.count("glows_art_late")
							glows.show(cover.bitmap, seed = track)
							shownQuality = quality
						}
					}
					shownTrack = track
					if (!newTrack) return@collect
					// The song text fades over to the new one.
					musicInfo.animate().alpha(0f).setDuration(MUSIC_TEXT_MS).withEndAction {
						musicTitle.text = m.title
						musicArtist.text = when {
							m.album != null && m.artist != null -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.media_by, m.album, m.artist)
							else -> m.album ?: m.artist.orEmpty()
						}
						musicInfo.animate().alpha(1f).setDuration(MUSIC_TEXT_MS).start()
					}.start()
					music.animate().alpha(1f).setDuration(FADE_MS).start()
				}
			}
	}

	/** Moves the clock a few pixels about every 10 minutes, faded out and back in so it never slides on screen. */
	private suspend fun nudgeClock() {
		while (true) {
			delay(10 * 60_000L)
			clockBox.animate().alpha(0f).setDuration(FADE_MS / 2).withEndAction {
				clockBox.translationX = (-1..1).random() * nudgePx
				clockBox.translationY = (-1..0).random() * nudgePx
				clockBox.animate().alpha(1f).setDuration(FADE_MS / 2).start()
			}.start()
		}
	}

	private val nudgePx by lazy { 10f * resources.displayMetrics.density }

	// ---- Views -----------------------------------------------------------------------------

	private fun buildViews(): View {
		val ctx = this
		fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
		val sans = ResourcesCompat.getFont(ctx, R.font.instrument_sans)
		fun image() = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
		fun text(sp: Float, color: Int, face: Typeface?, style: Int = Typeface.NORMAL) = TextView(ctx).apply {
			setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
			setTextColor(color)
			typeface = Typeface.create(face, style)
			setShadowLayer(10f, 0f, 1f, 0x99000000.toInt())
			maxLines = 1
			ellipsize = android.text.TextUtils.TruncateAt.END
		}

		val root = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK) }
		// Draw order is fixed with translationZ (the two images swap roles each slide).
		back = image().also { it.translationZ = Z_BACK; root.addView(it, MATCH_PARENT, MATCH_PARENT) }
		front = image().also { it.translationZ = Z_FRONT; root.addView(it, MATCH_PARENT, MATCH_PARENT) }
		// A soft scrim along the bottom only, where the caption and clock sit.
		root.addView(View(ctx).apply {
			background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0x00000000, 0x33000000, 0x8C000000.toInt()))
			translationZ = 2f
			outlineProvider = null
		}, MATCH_PARENT, MATCH_PARENT)

		// Slightly dimmer late at night.
		nightDim = View(ctx).apply { setBackgroundColor(Color.BLACK); alpha = 0f; translationZ = 1.8f; outlineProvider = null }
		root.addView(nightDim, MATCH_PARENT, MATCH_PARENT)

		val bottomMargin = dp(36)
		val sideMargin = dp(52)

		// Bottom left: where it is, and who took it.
		info = LinearLayout(ctx).apply {
			orientation = LinearLayout.VERTICAL
			translationZ = 3f
			alpha = 0f
		}
		caption = text(20f, Color.WHITE, sans, Typeface.BOLD).apply { maxLines = 2 }
		credit = text(13f, 0xB3FFFFFF.toInt(), sans)
		info.addView(caption)
		info.addView(credit)
		// Full width minus the clock's corner: long titles wrap to a second line instead of running
		// under the clock.
		root.addView(info, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
			leftMargin = sideMargin; rightMargin = sideMargin + ClockCorner.let(::dp); this.bottomMargin = bottomMargin
		})

		// Bottom right: a small clock and the date.
		clockBox = LinearLayout(ctx).apply {
			orientation = LinearLayout.VERTICAL
			gravity = Gravity.END
			translationZ = 5f
			addView(TextClock(ctx).apply {
				format12Hour = "h:mm"; format24Hour = "HH:mm"
				setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
				setTextColor(Color.WHITE)
				typeface = Typeface.create(sans, Typeface.BOLD)
				setShadowLayer(10f, 0f, 1f, 0x99000000.toInt())
			})
			// Date drawn by us (TextClock always uses the system's script): Serbian TVs get Latin.
			addView(TextView(ctx).apply {
				setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
				setTextColor(0xB3FFFFFF.toInt())
				typeface = sans
				setShadowLayer(10f, 0f, 1f, 0x99000000.toInt())
				dateView = this
				text = dateText()
			})
		}
		root.addView(clockBox, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
			rightMargin = sideMargin; this.bottomMargin = bottomMargin
		})

		// Music: the cover's colours as slow glows on black (no cover); the song and "Album, Artist"
		// bottom left like a photo caption, the clock stays bottom right.
		music = FrameLayout(ctx).apply {
			translationZ = 4f
			alpha = 0f
			setBackgroundColor(Color.BLACK)
		}
		glows = MusicGlows(music)
		// Soft shade along the bottom so the text and clock read on any glow.
		music.addView(View(ctx).apply {
			background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0x00000000, 0x40000000, 0x99000000.toInt()))
		}, MATCH_PARENT, MATCH_PARENT)
		musicInfo = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
		musicTitle = text(20f, Color.WHITE, sans, Typeface.BOLD).apply { maxLines = 2 }
		musicArtist = text(13f, 0xB3FFFFFF.toInt(), sans)
		musicInfo.addView(musicTitle)
		musicInfo.addView(musicArtist)
		music.addView(musicInfo, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
			leftMargin = sideMargin; rightMargin = sideMargin + ClockCorner.let(::dp); this.bottomMargin = bottomMargin
		})
		root.addView(music, MATCH_PARENT, MATCH_PARENT)
		return root
	}

	private companion object {
		const val FADE_MS = 3_000L
		const val MUSIC_TEXT_MS = 600L
		/** Room kept free for the clock + date at the bottom right (dp). */
		const val ClockCorner = 200
		const val CAPTION_MS = 6_000L
		/** Night/day filter: images checked per slide before showing one anyway (each check downloads it). */
		const val MAX_SKIPS = 6
		const val ENTER_MS = 2_000L
		const val EXIT_MS = 500L
		const val Z_BACK = 0f
		const val Z_FRONT = 1f
		const val Z_INCOMING = 1.5f
	}
}
