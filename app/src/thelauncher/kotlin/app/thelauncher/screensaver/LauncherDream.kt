package app.thelauncher.screensaver

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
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
import app.thelauncher.hero.HeroItem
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
 * The Launcher's screensaver (replaces Google's Backdrop). Large artwork from the hero's catalogs
 * (already cached on disk), slow crossfades with a gentle Ken Burns drift, a big clock. While
 * Spotify plays: the album art and track instead. Plain views + animators (no Compose), nothing
 * fetched except the images themselves.
 *
 * Set it over adb (see THE-LAUNCHER.md):
 * settings put secure screensaver_components app.thelauncher.tv/app.thelauncher.screensaver.LauncherDream
 */
class LauncherDream : DreamService() {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private var slideshow: Job? = null
	private lateinit var front: ImageView
	private lateinit var back: ImageView
	private lateinit var caption: TextView
	private lateinit var clockBox: LinearLayout
	private lateinit var music: LinearLayout
	private lateinit var musicBackdrop: ImageView
	private lateinit var musicArt: ImageView
	private lateinit var musicTitle: TextView
	private lateinit var musicArtist: TextView

	override fun onAttachedToWindow() {
		super.onAttachedToWindow()
		isInteractive = false // any key wakes it
		isFullscreen = true
		isScreenBright = true
		setContentView(buildViews())
	}

	override fun onDreamingStarted() {
		super.onDreamingStarted()
		slideshow = scope.launch { runSlideshow() }
		scope.launch { followMusic() }
		scope.launch { driftClock() }
	}

	override fun onDreamingStopped() {
		scope.coroutineContext[Job]?.children?.forEach { it.cancel() }
		super.onDreamingStopped()
	}

	override fun onDetachedFromWindow() {
		scope.cancel()
		super.onDetachedFromWindow()
	}

	// ---- Slideshow -------------------------------------------------------------------------

	private suspend fun runSlideshow() {
		val items = HeroRepository(applicationContext).items.value
			.filter { it.backdropUrl != null }
			.shuffled()
		if (items.isEmpty()) {
			caption.text = ""
			return // clock on black (no catalog set up yet)
		}
		var i = 0
		while (true) {
			val item = items[i % items.size]
			val image = load(largeBackdrop(item))
			if (image != null) show(image, item)
			i++
			delay(SLIDE_MS)
		}
	}

	private suspend fun load(url: String): Drawable? = runCatching {
		val request = ImageRequest.Builder(this).data(url).size(1280, 720).build()
		(Images.loader(this).execute(request) as? SuccessResult)?.drawable
	}.onFailure { Timber.w(it, "Screensaver image failed") }.getOrNull()

	/** The hero stores TMDB's w780 backdrops; the screensaver shows them full screen. */
	private fun largeBackdrop(item: HeroItem): String = item.backdropUrl!!.replace("/t/p/w780/", "/t/p/w1280/")

	private fun show(image: Drawable, item: HeroItem) {
		back.setImageDrawable(image)
		back.alpha = 0f
		// Ken Burns: slow zoom and pan, a different direction each slide.
		val dir = if ((0..1).random() == 0) 1f else -1f
		back.scaleX = 1.0f; back.scaleY = 1.0f; back.translationX = 0f
		AnimatorSet().apply {
			playTogether(
				ObjectAnimator.ofFloat(back, View.SCALE_X, 1.0f, 1.08f),
				ObjectAnimator.ofFloat(back, View.SCALE_Y, 1.0f, 1.08f),
				ObjectAnimator.ofFloat(back, View.TRANSLATION_X, 0f, dir * 30f * resources.displayMetrics.density),
			)
			duration = SLIDE_MS + FADE_MS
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
		caption.animate().alpha(0f).setDuration(FADE_MS / 2).withEndAction {
			caption.text = item.title
			caption.animate().alpha(1f).setDuration(FADE_MS / 2).start()
		}.start()
	}

	// ---- Music -----------------------------------------------------------------------------

	private suspend fun followMusic() {
		MediaSessions(applicationContext).state()
			.map { it as? NowPlaying.Music }
			.map { m -> m?.takeIf { it.playing } }
			.distinctUntilChanged { a, b -> a?.title == b?.title && a?.artist == b?.artist && (a == null) == (b == null) }
			.collect { m ->
				if (m == null) {
					music.animate().alpha(0f).setDuration(FADE_MS).start()
					if (slideshow?.isActive != true) slideshow = scope.launch { runSlideshow() }
				} else {
					slideshow?.cancel()
					musicArt.setImageBitmap(m.art)
					musicBackdrop.setImageBitmap(m.art)
					musicTitle.text = m.title
					musicArtist.text = listOfNotNull(m.album, m.artist).let { if (it.size == 2) "${it[0]} by ${it[1]}" else it.firstOrNull().orEmpty() }
					music.animate().alpha(1f).setDuration(FADE_MS).start()
				}
			}
	}

	/** Moves the clock a few pixels every minute so nothing sits still on the panel for hours. */
	private suspend fun driftClock() {
		val px = 12f * resources.displayMetrics.density
		while (true) {
			delay(60_000)
			clockBox.animate().translationX((-1..1).random() * px).translationY((-1..1).random() * px).setDuration(2_000).start()
		}
	}

	// ---- Views -----------------------------------------------------------------------------

	private fun buildViews(): View {
		val ctx = this
		fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
		val sans = ResourcesCompat.getFont(ctx, R.font.instrument_sans)
		val serif = ResourcesCompat.getFont(ctx, R.font.instrument_serif)
		fun image() = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
		fun text(sp: Float, color: Int, face: android.graphics.Typeface?) = TextView(ctx).apply {
			setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
			setTextColor(color)
			typeface = face
			setShadowLayer(12f, 0f, 2f, 0x99000000.toInt())
		}

		val root = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK) }
		// Draw order is fixed with translationZ (the two images swap roles each slide).
		back = image().also { it.translationZ = Z_BACK; root.addView(it, MATCH_PARENT, MATCH_PARENT) }
		front = image().also { it.translationZ = Z_FRONT; root.addView(it, MATCH_PARENT, MATCH_PARENT) }
		// Soft scrims so the clock and caption stay readable on bright artwork.
		root.addView(View(ctx).apply {
			background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x80000000.toInt(), 0x00000000, 0x00000000, 0x99000000.toInt()))
			translationZ = 2f
			outlineProvider = null
		}, MATCH_PARENT, MATCH_PARENT)

		caption = text(18f, 0xCCFFFFFF.toInt(), sans).also {
			it.translationZ = 3f
			root.addView(it, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
				leftMargin = dp(48); bottomMargin = dp(36)
			})
		}

		clockBox = LinearLayout(ctx).apply {
			translationZ = 5f
			orientation = LinearLayout.VERTICAL
			gravity = Gravity.END
			addView(TextClock(ctx).apply {
				format12Hour = "h:mm"; format24Hour = "HH:mm"
				setTextSize(TypedValue.COMPLEX_UNIT_SP, 72f)
				setTextColor(Color.WHITE)
				typeface = serif
				setShadowLayer(16f, 0f, 2f, 0x99000000.toInt())
			})
			addView(TextClock(ctx).apply {
				format12Hour = "EEEE, d MMMM"; format24Hour = "EEEE, d MMMM"
				setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
				setTextColor(0xCCFFFFFF.toInt())
				typeface = sans
				setShadowLayer(12f, 0f, 2f, 0x99000000.toInt())
			})
		}
		root.addView(clockBox, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
			rightMargin = dp(48); topMargin = dp(28)
		})

		// Music: blurred, dimmed art fills the screen; the cover and track sit in the middle.
		music = LinearLayout(ctx).apply {
			translationZ = 4f
			outlineProvider = null
			orientation = LinearLayout.VERTICAL
			gravity = Gravity.CENTER
			alpha = 0f
		}
		val musicLayer = FrameLayout(ctx)
		musicBackdrop = image().apply {
			setRenderEffect(RenderEffect.createBlurEffect(80f, 80f, Shader.TileMode.CLAMP))
			alpha = 0.45f
		}
		musicLayer.addView(musicBackdrop, MATCH_PARENT, MATCH_PARENT)
		val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
		musicArt = ImageView(ctx).apply {
			scaleType = ImageView.ScaleType.CENTER_CROP
			clipToOutline = true
			outlineProvider = object : android.view.ViewOutlineProvider() {
				override fun getOutline(view: View, outline: android.graphics.Outline) =
					outline.setRoundRect(0, 0, view.width, view.height, 8f * resources.displayMetrics.density)
			}
			elevation = dp(12).toFloat()
		}
		column.addView(musicArt, LinearLayout.LayoutParams(dp(300), dp(300)).apply { bottomMargin = dp(24) })
		musicTitle = text(28f, Color.WHITE, sans).apply { gravity = Gravity.CENTER }
		musicArtist = text(18f, 0xB3FFFFFF.toInt(), sans).apply { gravity = Gravity.CENTER }
		column.addView(musicTitle)
		column.addView(musicArtist)
		musicLayer.addView(column, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
		music.addView(musicLayer, MATCH_PARENT, MATCH_PARENT)
		music.setBackgroundColor(Color.BLACK)
		root.addView(music, MATCH_PARENT, MATCH_PARENT)
		return root
	}

	private companion object {
		const val SLIDE_MS = 20_000L
		const val FADE_MS = 1_500L
		const val Z_BACK = 0f
		const val Z_FRONT = 1f
	}
}
