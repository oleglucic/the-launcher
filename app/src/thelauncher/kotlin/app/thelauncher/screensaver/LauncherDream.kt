package app.thelauncher.screensaver

import android.view.animation.DecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.animation.TimeInterpolator
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.Channel
import app.thelauncher.home.animationsOff
import app.thelauncher.diag.Diagnostics
import app.thelauncher.designsystem.L10n
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.MotionEvent
import android.view.KeyEvent
import android.text.TextUtils
import android.os.SystemClock
import android.graphics.Color
import android.graphics.Typeface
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
import app.thelauncher.images.Images
import app.thelauncher.media.MediaSessions
import app.thelauncher.media.NowPlaying
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R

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
	private val slideMs by lazy { LauncherConfig(applicationContext).screensaverSeconds * 1000L }
	private lateinit var content: View
	private lateinit var photo: ImageView
	private lateinit var music: FrameLayout
	private lateinit var sky: SongSky
	/** Everything written; moves together against burn-in. */
	private lateinit var lines: FrameLayout
	/** What was taken, left, and the time, right: between two songs only the left one is out of sight. */
	private lateinit var left: FrameLayout
	private lateinit var right: FrameLayout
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
		NextPhoto.letGo(applicationContext)
		sky.clear()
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

	private suspend fun runSlideshow() {
		if (!light) Diagnostics.count(if (NextPhoto.ready) "screensaver_first_ready" else "screensaver_first_late")
		while (true) {
			// Nothing for a while: the time doesn't wait for the photo.
			val due = SystemClock.elapsedRealtime()
			val next = (if (light) null else withTimeoutOrNull(FIRST_MS) { NextPhoto.take(this@LauncherDream) }) ?: run {
				if (!light) empty()
				NextPhoto.take(this@LauncherDream)
			}
			if (next == null) { delay(60_000); continue } // offline, nothing on the TV yet
			// It stays until the next one is here.
			(SystemClock.elapsedRealtime() - due).let { if (it > 1_000) Diagnostics.timing("screensaver_wait_ms", it) }
			sets()
			photo.setImageBitmap(next.picture)
			delay(DARK_MS)
			another.tryReceive()
			show(next)
			// While this one stands, the next is opened.
			NextPhoto.prepare(this@LauncherDream)
			if (seen.add(next.slide.url) && next.slide.photo != null) Diagnostics.count("screensaver_repeat")
			next.slide.photo?.let { scope.launch { photos.track(it) } }
			withTimeoutOrNull(slideMs) { another.receive() }
		}
	}

	/** The photo rises. Returns when it's up. */
	private suspend fun show(next: ReadySlide) {
		slide = next.slide
		room(CLOCK_CORNER)
		photo.scaleX = 1f; photo.scaleY = 1f
		if (!calm) photo.animate().scaleX(ZOOM).scaleY(ZOOM).setInterpolator(LinearInterpolator()).setDuration(RISE_MS + slideMs + SET_MS).start()
		caption.text = next.caption
		val by = next.slide.credit.orEmpty()
		credit.text = if (next.slide.photo != null) localizedCredit(by) else by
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
		if (calm) fade(0f) else moveDark(-dark.height.toFloat(), RISE_MS, DecelerateInterpolator(PACE))
	}

	/** The dark comes down from the top, over the picture and everything written. Leaves all ready for the next. */
	private suspend fun sets() {
		if (light) { if (calm) fade(1f) else moveDark(0f, SET_MS, AccelerateInterpolator(PACE)) }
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

	/** Slow where the light is, quick where it's black anyway: nobody waits in the dark. */
	private suspend fun moveDark(to: Float, ms: Long, pace: TimeInterpolator) {
		dark.animate().translationY(to).setInterpolator(pace).setDuration(ms).start()
		delay(ms)
	}

	/** With Android's "remove animations" its animators only jump, so this one counts itself. */
	private suspend fun fade(to: Float) {
		val from = dark.alpha
		for (step in 1..25) { dark.alpha = from + (to - from) * step / 25f; delay(16) }
	}

	/** Against burn-in: everything written moves together, only while nobody sees it. */
	private fun shift() {
		moveX = (-10..10).random() * density
		moveY = (-10..10).random() * density
		for (side in listOf(left, right)) { side.animate().cancel(); side.translationX = moveX; side.translationY = moveY }
		shiftedAt = SystemClock.elapsedRealtime()
	}

	private var shiftedAt = 0L
	private var moveX = 0f
	private var moveY = 0f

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
	/** The colours of [shownTrack], and whose light is on the sky. */
	private var wears: List<Int>? = null
	private var onSky: String? = null
	/** When the last song was skipped, and whether the one on the sky was. */
	private var skippedAt = 0L
	private var skipped = false

	/** How far the light has risen, and where in the song it stands. */
	private var up = 0f
	private var at = 0.5f
	private var glideFrom = 0f
	private var glideSince = 0L
	private var mixSince = 0L
	private var skyX = 0f
	private var skyY = 0f
	private var placedAt = 0L

	private suspend fun followMusic() {
		MediaSessions(applicationContext).state()
			.map { (it as? NowPlaying.Music)?.takeIf { m -> m.playing } }
			.collect { m ->
				if (m == null) {
					shownTrack = null
					coverJob?.cancel()
					if (!musicOn) return@collect
					musicOn = false
					stage?.cancel()
					stage = scope.launch { musicLeaves(); runSlideshow() }
					return@collect
				}
				val track = app.thelauncher.media.CoverArt.key(m.title, m.artist)
				val before = song
				val newTrack = track != shownTrack
				if (newTrack && shownTrack != null && before != null) {
					// Long before its end: somebody has skipped it.
					skipped = before.durationMs > 0 && before.durationMs - before.positionNow() > SET_MS + JUMP_MS
					if (skipped) { skippedAt = SystemClock.elapsedRealtime(); Diagnostics.count("music_skip") }
				}
				shownTrack = track
				song = m
				// Spotify often sends the picture after the title.
				if (newTrack || (before?.art == null) != (m.art == null) || before?.artUri != m.artUri) findColors(m, track, newTrack)
				if (!musicOn) {
					musicOn = true
					skipped = false
					stage?.cancel()
					NextPhoto.letGo(applicationContext)
					stage = scope.launch { musicComes(); days() }
				} else if (newTrack && music.visibility == View.VISIBLE) words = scope.launch { rename(move = true) }
			}
	}

	/** Colours from the best cover there is; better ones may turn up for the same song. */
	private fun findColors(m: NowPlaying.Music, track: String, newTrack: Boolean) {
		coverJob?.cancel()
		if (newTrack) { shownQuality = -1; wears = null }
		coverJob = scope.launch {
			val cover = app.thelauncher.media.CoverArt.resolve(applicationContext, m)
			val quality = if (cover.bitmap == null) 0 else if (cover.source == "session_small") 1 else 2
			if (quality <= shownQuality) return@launch
			val picture = cover.bitmap
			val own = kotlinx.coroutines.withContext(Dispatchers.Default) { picture?.let { runCatching { SongColors.coverColors(it) }.getOrNull() }.orEmpty() }
			Diagnostics.count(if (own.isNotEmpty()) "music_light_cover" else "music_light_made_up")
			shownQuality = quality
			wears = SongPath.wear(own.ifEmpty { SongColors.seeded(track) })
			// Its light is up already: the new ones take over in the same place.
			if (onSky == track && sky.wear(wears!!)) { Diagnostics.count("music_cover_late"); mixSince = SystemClock.elapsedRealtime() }
		}
	}

	/** The photo sets. Then the sky, still black, is under the words instead of the dark. */
	private suspend fun musicComes() {
		sets()
		up = 0f
		onSky = null
		sky.clear()
		skyX = moveX / density
		skyY = moveY / density
		room(SONG_CORNER)
		music.visibility = View.VISIBLE
		clock.alpha = 0f
		song?.let(::write)
		lift(true)
		words = scope.launch { listOf(caption to 1f, credit to SOFT, clock to CLOCK, date to SOFT).forEach { (view, alpha) -> view.animate().alpha(alpha).setStartDelay(0).setDuration(MUSIC_TEXT_MS).start() } }
		Diagnostics.count("music_screensaver")
	}

	/** The light sets, then the words leave, and the dark is where it was. */
	private suspend fun musicLeaves() {
		words = null
		// Over before it was there: the photo was still setting.
		if (music.visibility != View.VISIBLE) { sets(); return }
		val time = scope.launch {
			if (!calm) delay(SET_MS - MUSIC_TEXT_MS)
			listOf(caption, credit, clock, date).forEach { it.animate().alpha(0f).setStartDelay(0).setDuration(if (calm) CALM_MS else MUSIC_TEXT_MS).start() }
		}
		turn(0f, SET_MS) { true }
		time.join()
		delay(MUSIC_TEXT_MS / 6)
		lift(false)
		music.visibility = View.GONE
		sky.clear()
		onSky = null
		light = false
		sets()
		clock.alpha = CLOCK
	}

	/** Takes the dark away, or lays it over everything, in one step: only while all is black anyway. */
	private fun lift(away: Boolean) {
		dark.animate().cancel()
		if (calm) dark.alpha = if (away) 0f else 1f else dark.translationY = if (away) -dark.height.toFloat() else 0f
		light = away
	}

	private fun remaining(): Long = song?.let { if (it.durationMs > 0) it.durationMs - it.positionNow() else Long.MAX_VALUE } ?: Long.MAX_VALUE

	/** One song after the other: its light rises, goes over the sky and sets. */
	private suspend fun days() {
		var memoryAt = 0L
		while (true) {
			delay(DARK_MS)
			// Somebody is still looking for a song: only the one they stay with rises. Nor one that is as good as over.
			while (SystemClock.elapsedRealtime() - skippedAt < SKIP_MS || remaining() < SET_MS + RISE_MS) delay(STEP_MS)
			withTimeoutOrNull(COVER_MS) { while (wears == null) delay(50) }
			val mine = shownTrack ?: return
			skipped = false
			sky.clear()
			sky.wear(wears ?: SongPath.wear(SongColors.seeded(mine)))
			mixSince = 0
			onSky = mine
			glideSince = 0
			at = live()
			placedAt = SystemClock.elapsedRealtime()
			skyX = moveX / density
			skyY = moveY / density
			if (song?.durationMs == 0L) Diagnostics.count("music_no_length")
			fun stays() = shownTrack == mine && remaining() > SET_MS
			turn(1f, RISE_MS) { stays() }
			while (stays()) {
				step()
				val now = SystemClock.elapsedRealtime()
				if (now - shiftedAt > MOVE_MS) words = scope.launch { rename(move = true) }
				if (now > memoryAt) { memoryAt = now + 5 * 60_000; Diagnostics.sample(applicationContext, "music_memory_pss_kb") }
				if (gliding()) frame() else delay(STEP_MS)
			}
			turn(0f, if (skipped) SKIP_MS else SET_MS) { true }
			onSky = null
			// It set before its end. The same one again is a new day too, or somebody went back in it.
			while (shownTrack == mine && remaining() < SET_MS + RISE_MS) delay(STEP_MS)
		}
	}

	private fun live(): Float = song?.let { SongPath.share(it.positionNow(), it.durationMs) } ?: 0.5f

	private fun gliding(): Boolean = glideSince > 0 || mixSince > 0 || skyX != moveX / density || skyY != moveY / density

	/** The light to where the song is now. */
	private fun step() {
		val now = SystemClock.elapsedRealtime()
		val to = live()
		val length = song?.durationMs?.takeIf { it > 0 }
		if (calm) {
			// Once a minute, or at once after a jump.
			if (now - placedAt > 60_000 || length == null || kotlin.math.abs(to - at) * length > 60_000 + JUMP_MS) { at = to; placedAt = now }
		} else {
			if (glideSince == 0L && kotlin.math.abs(to - at) * (length ?: 10_000_000L) > JUMP_MS) { glideFrom = at; glideSince = now; Diagnostics.count("music_jump") }
			if (glideSince > 0) {
				val t = (now - glideSince) / GLIDE_MS.toFloat()
				at = glideFrom + (to - glideFrom) * SongPath.ease(t)
				if (t >= 1f) glideSince = 0
			} else at = to
		}
		if (mixSince > 0) { val t = (now - mixSince) / GLIDE_MS.toFloat(); sky.mix(SongPath.ease(t)); if (t >= 1f) mixSince = 0 }
		skyX = near(skyX, moveX / density)
		skyY = near(skyY, moveY / density)
		sky.move(at, up, skyX, skyY, sinks = !calm)
	}

	/** At most 5 dp a second: nobody sees it go. */
	private fun near(from: Float, to: Float): Float = if (calm) to else from + (to - from).coerceIn(-0.1f, 0.1f)

	/** Rises or sets, picture by picture, as long as [while_] holds. It counts for itself: Android's animators only jump without animations. */
	private suspend fun turn(to: Float, ms: Long, while_: () -> Boolean) {
		val from = up
		val length = if (calm) CALM_MS else ms
		val began = SystemClock.elapsedRealtime()
		var frames = 0
		while (up != to && while_()) {
			frame()
			frames++
			val t = (SystemClock.elapsedRealtime() - began) / length.toFloat()
			up = if (t >= 1f) to else from + (to - from) * SongPath.ease(t)
			step()
		}
		val took = SystemClock.elapsedRealtime() - began
		if (took > 1_000) Diagnostics.gauge("music_turn_fps", frames * 1_000L / took)
	}

	private suspend fun frame() = kotlinx.coroutines.suspendCancellableCoroutine<Unit> { c ->
		val callback = android.view.Choreographer.FrameCallback { if (c.isActive) c.resumeWith(Result.success(Unit)) }
		android.view.Choreographer.getInstance().postFrameCallback(callback)
		c.invokeOnCancellation { android.view.Choreographer.getInstance().removeFrameCallback(callback) }
	}

	/** The song's name leaves and the new one comes. Time and date stay; with [move] they glide to another place. */
	private suspend fun rename(move: Boolean) {
		listOf(caption, credit).forEach { it.animate().alpha(0f).setStartDelay(0).setDuration(MUSIC_TEXT_MS).start() }
		// Skipped again in the meantime: the time and date, too, must be there.
		clock.animate().alpha(CLOCK).setStartDelay(0).setDuration(MUSIC_TEXT_MS).start()
		date.animate().alpha(SOFT).setStartDelay(0).setDuration(MUSIC_TEXT_MS).start()
		delay(MUSIC_TEXT_MS)
		if (move) {
			moveX = (-10..10).random() * density
			moveY = (-10..10).random() * density
			shiftedAt = SystemClock.elapsedRealtime()
			left.translationX = moveX
			left.translationY = moveY
			right.animate().translationX(moveX).translationY(moveY).setInterpolator(AccelerateDecelerateInterpolator()).setDuration(CLOCK_GLIDE_MS).start()
		}
		song?.let(::write)
		listOf(caption to 1f, credit to SOFT).forEach { (view, alpha) -> view.animate().alpha(alpha).setStartDelay(0).setDuration(MUSIC_TEXT_MS).start() }
	}

	/** Kept free for the time and date. */
	private fun room(corner: Float) = listOf(caption, credit).forEach { view ->
		val wanted = ((MARGIN + corner) * density).toInt()
		(view.layoutParams as FrameLayout.LayoutParams).let { if (it.rightMargin != wanted) { it.rightMargin = wanted; view.layoutParams = it } }
	}

	private var song: NowPlaying.Music? = null

	private fun write(m: NowPlaying.Music) {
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
		fun place(side: Int, wide: Boolean = false) = FrameLayout.LayoutParams(if (wide) MATCH_PARENT else WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or side).apply {
			leftMargin = dp(MARGIN)
			// Long titles wrap to a second line instead of running under the time.
			rightMargin = dp(MARGIN + if (wide) CLOCK_CORNER else 0f)
		}

		val root = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK) }
		photo = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
		root.addView(photo, MATCH_PARENT, MATCH_PARENT)

		// Music: the song's own day, in the colours of its cover (no cover).
		music = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
		sky = SongSky(music)
		root.addView(music, MATCH_PARENT, MATCH_PARENT)

		lines = FrameLayout(ctx)
		caption = TextView(ctx).written(20f, 0f, true, UPPER).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
		credit = TextView(ctx).written(13f, 0f, false, LOWER).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
		clock = TextClock(ctx).apply { format12Hour = "h:mm"; format24Hour = "HH:mm" }.written(30f, CLOCK, true, UPPER)
		// Date drawn by us (TextClock always uses the system's script): Serbian TVs get Latin.
		date = TextView(ctx).written(13f, 0f, false, LOWER).apply { text = dateText() }
		word = ImageView(ctx).apply { setImageResource(R.drawable.setl_wordmark); adjustViewBounds = true; alpha = 0f }
		left = FrameLayout(ctx)
		right = FrameLayout(ctx)
		lines.addView(left, MATCH_PARENT, MATCH_PARENT)
		lines.addView(right, MATCH_PARENT, MATCH_PARENT)
		left.addView(caption, place(Gravity.START, wide = true))
		left.addView(credit, place(Gravity.START, wide = true))
		right.addView(clock, place(Gravity.END))
		right.addView(date, place(Gravity.END))
		left.addView(word, place(Gravity.START).apply { height = dp(WORD_HIGH); width = dp(WORD_HIGH * 159.2f / 73.1f); bottomMargin = dp(540f - UPPER - SINK) })
		root.addView(lines, MATCH_PARENT, MATCH_PARENT)

		val edge = (screen.height() * EDGE).toInt()
		dark = DarkView(ctx, screen.height(), edge)
		root.addView(dark, FrameLayout.LayoutParams(MATCH_PARENT, screen.height() + edge, Gravity.TOP))
		return root
	}

	private companion object {
		const val RISE_MS = 2_800L
		const val SET_MS = 2_000L
		/** Between two photos. */
		const val DARK_MS = 350L
		/** How far the edge of the dark reaches, in screens. */
		const val EDGE = 1.25f
		const val PACE = 0.75f
		const val ZOOM = 1.04f
		/** The words come while the photo still rises, and can be read this long once it's up. */
		const val WORDS_IN_MS = 1_700L
		const val WORDS_MS = 1_200L
		const val READ_MS = 8_000L
		const val LEAVE_MS = 1_500L
		/** So long the first photo may take before the time stands there alone. */
		const val FIRST_MS = 6_000L
		const val MUSIC_TEXT_MS = 600L
		/** A song that was skipped sets quicker, and the next one waits until nobody has skipped for this long. */
		const val SKIP_MS = 700L
		const val GLIDE_MS = 1_500L
		const val CLOCK_GLIDE_MS = 2_000L
		const val CALM_MS = 400L
		/** The light is soft and moves 3 to 4 dp a second: ten steps a second are enough. */
		const val STEP_MS = 100L
		const val MOVE_MS = 10 * 60_000L
		/** A jump inside the song, not the small corrections players send. */
		const val JUMP_MS = 3_000L
		/** So long the cover may take before the light rises in made-up colours. */
		const val COVER_MS = 700L
		const val EXIT_MS = 500L

		// In dp, of a screen 540 high.
		const val MARGIN = 48f
		const val UPPER = 485f
		const val LOWER = 506f
		/** From the upper line down to where the time and setl stand alone. */
		const val SINK = 24f
		const val WORD_HIGH = 21f
		/** Room kept free for the time and date. */
		const val CLOCK_CORNER = 200f
		const val SONG_CORNER = 189f
		const val CLOCK = 0.9f
		const val SOFT = 0.75f
		const val WORD = 0.72f
	}
}
