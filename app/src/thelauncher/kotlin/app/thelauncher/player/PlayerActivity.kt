package app.thelauncher.player

import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.thelauncher.config.LauncherConfig
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.component.SelectKeys
import app.thelauncher.diag.Diagnostics
import app.thelauncher.diag.FilmLog
import app.thelauncher.hero.HeroItem
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import app.thelauncher.stream.Files
import app.thelauncher.stream.Lang
import app.thelauncher.stream.Release
import app.thelauncher.stream.Title
import app.thelauncher.stream.TorBox
import app.thelauncher.stream.TorBoxException
import app.thelauncher.title.Episode
import app.thelauncher.title.Segment
import app.thelauncher.title.Segments
import app.thelauncher.title.TitleDetails
import app.thelauncher.title.Advisory
import app.thelauncher.title.Warning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.ndat.tvlauncher.R

/** What the controls show; the activity turns remote keys into changes here. */
class PlayerUi {
	/** How long the film takes to come out of the black, in ms. */
	var fadeMs = Sunrise.FADE_MS
	/** Nothing is painted beside the film. */
	var trueBlack = false
	var visible by mutableStateOf(false)
	/** Film or series name; [subheading] is the episode. */
	var heading by mutableStateOf("")
	var subheading by mutableStateOf("")
	var details by mutableStateOf<TitleDetails?>(null)
	var episode by mutableStateOf<Episode?>(null)
	var hasNext by mutableStateOf(false)
	var warnings by mutableStateOf<List<Warning>>(emptyList())
	/** Once for each film or episode opened. */
	var warningsShown by mutableStateOf(false)
	/** Focus is on the buttons under the timeline (else left/right seek and OK pauses). */
	var onButtons by mutableStateOf(false)
	var menu by mutableStateOf<TrackMenu?>(null)
	/** The language whose subtitle versions are listed (held in the subtitle list). */
	var versions by mutableStateOf<String?>(null)
	/** Where a seek in progress will land; the film carries on from there once the keys rest. */
	var seekTarget by mutableStateOf<Long?>(null)
	/** What the film is showing now can be skipped. */
	var skip by mutableStateOf<Segment?>(null)
	/** The "Skip intro" button is on the picture; after a while it's only in the controls. */
	var skipOffered by mutableStateOf(false)
	/** Card with what comes next. [countdown]: seconds left for an episode; a film waits for OK. */
	var next by mutableStateOf<UpNext?>(null)
	var countdown by mutableIntStateOf(0)
	/** How far TorBox is with getting it ready, 0 to 1. */
	var getting by mutableStateOf<Float?>(null)
	/** An episode, not a film. */
	var series by mutableStateOf(false)
	/** The film's logo in white ([logoOf]: of which title); [noLogo]: there is none, its name stands there. */
	var logo by mutableStateOf<app.thelauncher.images.WhiteLogo?>(null)
	var noLogo by mutableStateOf(false)
	var logoOf: String? = null
	/** Nobody can be asked for the film: there's no internet. */
	var offline by mutableStateOf(false)
	/** The film has stopped by itself, and the screen shows it. */
	var waits by mutableStateOf(false)
	/** Said once in each film: why it stops, and why the picture is simpler. */
	var reasonSaid by mutableStateOf(false)
	var simplerSaid by mutableStateOf(false)
	/** The age rating is on the picture. */
	var ageNote by mutableStateOf(false)
	/** A quiet evening's episode is over. */
	var evening by mutableStateOf<Evening?>(null)
}

/** [name]: what was watched. [more]: another episode is out. */
class Evening(val name: String, val more: Boolean)

/** The next episode, or the next film of the same series. */
class UpNext(val name: String, val episode: Episode? = null, val film: HeroItem? = null)

enum class TrackMenu { Audio, Subtitles }

/** Full-screen player. Not exported; adb tests go through the DUMP-protected PlayerTest alias. */
class PlayerActivity : ComponentActivity() {
	private val main = Handler(Looper.getMainLooper())
	private val ui = PlayerUi()
	private var session by mutableStateOf<PlayerSession?>(null)
	private var subtitles by mutableStateOf<PlayerSubtitles?>(null)
	/** Why nothing plays, in the user's words; null while looking or playing. */
	private var message by mutableStateOf<String?>(null)
	/** Keys whose press we used: their release must not reach the focused button. */
	private val taken = mutableSetOf<Int>()

	private var item: HeroItem? = null
	private var season: Int? = null
	private var episode: Int? = null
	private var following: UpNext? = null
	private var segments: List<Segment> = emptyList()
	/** Skipped by themselves once: whoever goes back wants to see them. */
	private val skipped = mutableSetOf<Segment>()
	private var offerLeft = 0
	/** When the user asked for this film, for "how long until the picture". */
	private var askedAt = 0L
	/** Smoothness readings, kept alive with the screen. */
	private var frames: Any? = null
	private var nextRefused = false
	private var lookedAhead = false
	private var title: Title? = null
	private var reporter: WatchReporter? = null
	/** Subtitles picked by hand stay for the next episode. */
	private var subtitleChoice: String? = null
	private var loading: Job? = null
	/** Sources that still answer while the film already plays. */
	private var listening: Job? = null
	/** Where this title should start, kept while nothing plays yet. */
	private var startAt = 0L
	private var startShare = 0f
	/** TorBox finished what we were waiting for: OK plays it. */
	private var nowReady = false
	private var mediaSession: MediaSession? = null

	private val hide = Runnable {
		// Paused: the controls make way for the pause screen.
		if (session != null && ui.menu == null && ui.seekTarget == null) {
			ui.visible = false
			ui.onButtons = false
		}
	}
	/** Where the film was when seeking began: Back returns there. */
	private var seekFrom = 0L
	private val commitSeek = Runnable { endSeek(ui.seekTarget) }

	private fun endSeek(to: Long?) {
		main.removeCallbacks(commitSeek)
		if (ui.seekTarget != null && to != null) session?.endScrub(to)
		ui.seekTarget = null
		keepVisible()
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		L10n.init(this)
		super.onCreate(savedInstanceState)
		Diagnostics.init(applicationContext)
		// Films need the memory more than Home's pictures do; Home loads them again.
		app.thelauncher.images.Images.trim()
		app.thelauncher.hero.BackdropComposer.clear()
		readIntent(savedInstanceState)
		androidx.core.content.ContextCompat.registerReceiver(
			this, dreams, android.content.IntentFilter(Intent.ACTION_DREAMING_STARTED).apply { addAction(Intent.ACTION_DREAMING_STOPPED) }, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
		)
		onBackPressedDispatcher.addCallback(this) {
			when {
				ui.evening != null -> finish()
				ui.versions != null -> ui.versions = null
				ui.menu != null -> { ui.menu = null; keepVisible() }
				ui.seekTarget != null -> endSeek(seekFrom)
				ui.next != null -> { ui.next = null; nextRefused = true; Diagnostics.count("player_next_refused") }
				ui.visible && session?.paused == false && session?.failed == false -> { ui.visible = false; ui.onButtons = false }
				else -> finish()
			}
		}
		load(
			savedInstanceState?.getLong(EXTRA_POSITION) ?: intent.getLongExtra(EXTRA_POSITION, 0L),
			savedInstanceState?.getFloat(EXTRA_FRACTION) ?: intent.getFloatExtra(EXTRA_FRACTION, 0f),
		)
		lifecycleScope.launch {
			repeatOnLifecycle(Lifecycle.State.STARTED) {
				while (true) { delay(1_000); everySecond() }
			}
		}
		ui.trueBlack = LauncherConfig(this).trueBlack
		if (ui.trueBlack) window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
		setContent {
			val now = session
			// Screen stays on only while something plays or loads; paused, the screensaver may start.
			LaunchedEffect(now, now?.playing, now?.offline, message, ui.offline) {
				val waitsForever = ui.offline || now?.offline == true
				if (message == null && !waitsForever && (now == null || now.playing)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
				else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
				keepVisible()
				tellSystem()
			}
			LaunchedEffect(now, now?.opened) { if (now?.opened == true && askedAt > 0) Diagnostics.timing("player_wait_ms", android.os.SystemClock.elapsedRealtime() - askedAt) }
			LaunchedEffect(now, now?.ended) {
				if (now?.ended != true) return@LaunchedEffect
				FilmLog.note("ended")
				reporter?.ended()
				if (season != null && quietNow()) {
					ui.menu = null
					ui.visible = false
					ui.evening = Evening(ui.episode?.name?.takeIf { it.isNotBlank() } ?: "S$season E$episode", following?.episode != null)
					Diagnostics.count("evening_shown")
					waitForGoodNight()
				} else if (following?.episode != null && !nextRefused && LauncherConfig(this@PlayerActivity).nextEpisode) playNext(asked = false) else finish()
			}
			LaunchedEffect(ui.menu) { if (ui.menu == TrackMenu.Subtitles) now?.let { subtitles?.look(it) } }
			PlayerScreen(now, subtitles, ui, message, buttons)
		}
		frames = Diagnostics.watchFrames(window)
	}

	private val buttons = object : PlayerActions {
		override fun startOver() { session?.seekTo(0); show() }
		override fun next() {
			if (ui.evening != null) Diagnostics.count("evening_one_more")
			playNext()
		}
		override fun goodNight() = this@PlayerActivity.goodNight()
		override fun skip() = this@PlayerActivity.skip()
		override fun keepPlace() { reporter?.promise() }
	}

	/** Late in the evening nothing starts by itself. */
	private fun quietNow(): Boolean {
		val from = LauncherConfig(this).quietFrom ?: return false
		val hour = java.time.LocalTime.now().hour
		return hour < 5 || from % 24 != 0 && hour >= from
	}

	private val sleep = Runnable { goodNight() }

	/** Nobody there for a minute: the same as "good night". */
	private fun waitForGoodNight() {
		main.removeCallbacks(sleep)
		main.postDelayed(sleep, GOOD_NIGHT_MS)
	}

	/** Home, and the screensaver over it. The progress is already kept. */
	private fun goodNight() {
		if (isFinishing) return
		Diagnostics.count("evening_good_night")
		startActivity(Intent(this, app.thelauncher.home.HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
		runCatching { startActivity(Intent().setClassName("com.android.systemui", "com.android.systemui.Somnambulator").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
			.onFailure { Diagnostics.count("evening_no_screensaver") }
		finish()
	}

	private fun readIntent(saved: Bundle?) {
		fun number(key: String) = (saved?.getInt(key, -1) ?: intent.getIntExtra(key, -1)).takeIf { it >= 0 }
		season = number(EXTRA_SEASON)
		episode = number(EXTRA_EPISODE)
		item = (saved?.getString(EXTRA_ITEM) ?: intent.getStringExtra(EXTRA_ITEM))?.let { runCatching { Http.json.decodeFromString(HeroItem.serializer(), it) }.getOrNull() }
			?: intent.getStringExtra(EXTRA_IMDB)?.takeIf { IMDB.matches(it) }?.let { HeroItem(id = it, type = if (season == null) "movie" else "series", title = intent.getStringExtra(EXTRA_TITLE).orEmpty()) }
		ui.heading = item?.title ?: intent.getStringExtra(EXTRA_TITLE).orEmpty()
		ui.details = item?.let { TitleDetails(it) }
		ui.series = season != null || item?.type == "series"
		ui.fadeMs = intent.getIntExtra(EXTRA_FADE, Sunrise.FADE_MS)
	}

	/** The screensaver is over us. What played or was about to waits for someone to be back. */
	private var dreaming = false
	private var heldBack = false
	private val dreams = object : android.content.BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent) {
			dreaming = intent.action == Intent.ACTION_DREAMING_STARTED
			if (dreaming) holdBack() else goOn()
		}
	}

	private fun holdBack() {
		val s = session ?: return
		if (s.player == null || s.paused || s.ended) return
		heldBack = true
		Diagnostics.count("player_held_back")
		s.setPlay(false)
	}

	private fun goOn() {
		val s = session ?: return
		if (!heldBack || dreaming || s.player == null) return
		heldBack = false
		s.setPlay(true)
	}

	/** Finds the streams and starts playing. */
	private fun load(positionMs: Long, fraction: Float) {
		startAt = positionMs
		startShare = fraction
		askedAt = android.os.SystemClock.elapsedRealtime()
		message = null
		ui.getting = null
		nowReady = false
		loading?.cancel()
		listening?.cancel()
		FilmLog.begin(if (intent.hasExtra(EXTRA_URLS) || intent.hasExtra(EXTRA_HASH)) "test" else if (season != null || item?.type == "series") "episode" else "film")
		if (intent.getStringExtra(EXTRA_PICK) != null) FilmLog.fact("picked_by_hand", true)
		if (positionMs > 0 || fraction > 0f) FilmLog.fact("resumed", true)
		loading = lifecycleScope.launch {
			try {
				val streams = testStreams()
				if (streams != null) {
					play(streams, null, positionMs, fraction)
					intent.getStringExtra(EXTRA_BETTER)?.takeIf { it.startsWith("https://") }?.let { url ->
						delay(5_000)
						session?.offer(listOf(Stream(key = "better", release = Release.parse("Test.2020.1080p.DDP5.1.mkv")) { url }), whilePlaying = true)
					}
				} else openOnline(positionMs, fraction)
			} catch (e: CancellationException) {
				throw e
			} catch (e: Exception) {
				// Never the message: it can hold an address.
				Diagnostics.count("player_find_failed:" + ((e as? TorBoxException)?.code ?: e.javaClass.simpleName))
				message = L10n.tr(R.string.player_failed)
			}
		}
	}

	/** Without internet nobody can be asked. The screen says that the film comes when it's back, so it does. */
	private suspend fun openOnline(positionMs: Long, fraction: Float) {
		var looks = 0
		while (true) {
			try {
				open(positionMs, fraction)
				// Only "nobody answered" has to do with the internet.
				if (message != L10n.tr(R.string.player_failed) || Line.online(this)) { ui.offline = false; return }
				message = null
			} catch (e: java.io.IOException) {
				if (Line.online(this)) { ui.offline = false; throw e }
			}
			if (!ui.offline) Diagnostics.count("player_find_offline")
			ui.offline = true
			// Android's check can be wrong: after a while it's tried all the same, less and less often.
			val pause = (++looks * 10).coerceAtMost(60)
			for (s in 1..pause) { delay(1_000); if (Line.online(this)) break }
		}
	}

	private suspend fun open(positionMs: Long, fraction: Float) {
		val given = item ?: run { message = L10n.tr(R.string.player_failed); return }
		if (!Playback.ready(this)) { message = L10n.tr(R.string.player_not_set_up); return }
		// Length, language and what comes next; the film doesn't wait long for them.
		val details = withTimeoutOrNull(5_000) { Repos.titles(this@PlayerActivity).details(given) } ?: TitleDetails(given)
		val item = details.item.also { this.item = it }
		FilmLog.fact("details_ms", android.os.SystemClock.elapsedRealtime() - askedAt)
		ui.details = details
		ui.heading = item.title
		if (!item.id.startsWith("tt")) { message = L10n.tr(R.string.player_failed); return }
		var at = positionMs
		var share = fraction
		if (item.type != "movie" && (season == null || episode == null)) {
			val resume = Playback.resumePoint(this, item.id)
			val which = Playback.episodeToPlay(details, resume, Playback.marks(this, item.id)::episode)
			season = which?.first
			episode = which?.second
			if (resume != null && resume.season == season && resume.episode == episode) { at = resume.positionMs; share = resume.fraction }
		}
		val s = season
		val e = episode
		following = if (s != null && e != null) details.after(s, e)?.let { n -> UpNext(listOfNotNull("S${n.season} E${n.number}", n.name).joinToString(" · "), episode = n) } else null
		ui.hasNext = following != null
		ui.episode = details.episode(s, e)
		ui.subheading = if (s != null && e != null) listOfNotNull("S$s E$e", ui.episode?.name).joinToString(" · ") else ""
		// The pause screen speaks the user's language too.
		if (s != null && e != null) lifecycleScope.launch {
			val titles = Repos.titles(this@PlayerActivity)
			// The film didn't wait for the details; the pause screen can.
			val known = if (details.episodes.isNotEmpty()) details else titles.details(given) ?: details
			val better = titles.season(known, s).firstOrNull { it.number == e } ?: run { Diagnostics.count("pause_episode_unknown"); return@launch }
			val text = titles.told(better)
			if (text == null) Diagnostics.count("pause_episode_no_text")
			if (season != s || episode != e) return@launch
			ui.episode = better.copy(overview = text, english = false)
			ui.subheading = listOfNotNull("S$s E$e", better.name).joinToString(" · ")
		}
		if (LauncherConfig(this).contentWarning) lifecycleScope.launch { ui.warnings = Advisory.of(item.id) } else ui.warningsShown = true
		val title = Title(item.id, s, e, details.minutes, details.original).also { this.title = it }
		if (s == null) lifecycleScope.launch {
			val film = Repos.titles(this@PlayerActivity).nextFilm(details) ?: return@launch
			if (this@PlayerActivity.title !== title) return@launch
			following = UpNext(listOfNotNull(film.title, film.year).joinToString(" · "), film = film)
			ui.hasNext = true
		}
		if (LauncherConfig(this).let { it.skipSegments != "off" || it.nextEpisode }) lifecycleScope.launch {
			val found = Segments.of(title)
			if (this@PlayerActivity.title === title) segments = found
			Diagnostics.count(if (found.isEmpty()) "segments_none" else "segments_known")
		}
		val finder = Repos.streamFinder(this)
		val searchedAt = android.os.SystemClock.elapsedRealtime()
		val found = finder.find(title)
		FilmLog.fact("find_ms", android.os.SystemClock.elapsedRealtime() - searchedAt)
		FilmLog.fact("ready", found.ready.size)
		FilmLog.fact("not_ready", found.unprepared.size)
		FilmLog.fact("sources", found.addonsAnswered)
		FilmLog.fact("all_answered", found.complete)
		Diagnostics.count(when { found.ready.isNotEmpty() -> "streams_ready"; found.addonsAnswered == 0 -> "streams_no_answer"; else -> "streams_none_ready" })
		if (found.ready.isEmpty()) return prepare(item, title, found.unprepared, found.addonsAnswered > 0)
		Repos.preparer(this).remove(title.id)
		// Episode after episode, as long as they have been seen before.
		val again = intent.getBooleanExtra(EXTRA_AGAIN, false) && Playback.marks(this, item.id).let { if (s != null && e != null) it.episode("$s:$e") else it.film }
		reporter = WatchReporter(this, item, s, e, details.tmdb, following?.episode?.let { it.season to it.number }, again)
		val pick = intent.getStringExtra(EXTRA_PICK)
		// How long the version was that was watched last time: another cut would go on in another scene.
		val length = if (at > 60_000 && share > 0.01f) (at / share / 60_000).toInt() else null
		var latest = found
		play(finder.streams(found, title, pick, length), title, at, share) { mbit -> finder.streams(finder.sorted(latest, title, mbit), title, length = length) }
		// Not when it was chosen by hand: then it stays.
		if (pick != null || found.complete) return
		val whilePlaying = LauncherConfig(this).raw("better_stream") != "off"
		listening = lifecycleScope.launch {
			try {
				finder.updates(title).collect { more ->
					latest = more
					if (this@PlayerActivity.title === title) session?.offer(finder.streams(more, title, length = length), whilePlaying)
				}
			} catch (e: CancellationException) { throw e } catch (e: Exception) { Diagnostics.count("streams_listen_failed") }
		}
	}

	private fun play(streams: List<Stream>, title: Title?, positionMs: Long, fraction: Float, resort: ((Double) -> List<Stream>)? = null) {
		if (streams.isEmpty()) { message = L10n.tr(R.string.player_nothing_ready); return }
		val config = LauncherConfig(this)
		val made = PlayerSession(
			applicationContext, streams, positionMs, if (positionMs > 0) 0f else fraction,
			audioLanguages = Lang.audio(config, title?.original), forceFrameRate = config.raw("frame_rate") == "force",
			usualMs = (title?.minutes ?: 0) * 60_000L, resort = resort, onSpeed = { mbit, sure -> Repos.streamFinder(applicationContext).saw(mbit, sure) },
			// Asked for by someone: the loader finishes before the film. What follows by itself doesn't wait.
			riseMs = if (byItself || app.thelauncher.home.animationsOff(this)) 0 else intent.getIntExtra(EXTRA_RISE, Sunrise.WHOLE_MS),
		)
		val texts = PlayerSubtitles(applicationContext, lifecycleScope, title, subtitleChoice)
		made.onTracks = { texts.tracksChanged(made, it) }
		made.onCues = { texts.heard(made, it) }
		// Tests over adb: an .srt, in base64.
		intent.getStringExtra(EXTRA_LINES)?.let { l -> runCatching { texts.test(made, String(android.util.Base64.decode(l, android.util.Base64.DEFAULT))) } }
		subtitles = texts
		session = made
		if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) made.start()
		if (dreaming) holdBack()
	}

	/** Nothing can play at once: TorBox gets the best release ready, and this screen says how far it is. */
	private suspend fun prepare(item: HeroItem, title: Title, unprepared: List<app.thelauncher.stream.Candidate>, answered: Boolean) {
		if (unprepared.none { it.hash != null }) {
			message = L10n.tr(if (answered) R.string.player_nothing_ready else R.string.player_failed)
			return
		}
		val preparer = Repos.preparer(this)
		preparer.prepare(item, title, unprepared)
		preparer.items.collect { list ->
			val mine = list.firstOrNull { it.id == title.id }
			// The seat is full for a moment before it says so.
			if (mine?.ready == true && ui.getting != null) { ui.getting = 1f; delay(500) }
			ui.getting = mine?.takeIf { !it.ready && !it.failed }?.progress
			nowReady = mine?.ready == true
			message = when {
				mine == null || mine.failed -> L10n.tr(R.string.player_nothing_ready)
				mine.ready -> { preparer.told(title.id); L10n.tr(R.string.player_ready_press_ok) }
				else -> L10n.tr(R.string.player_getting_ready)
			}
		}
	}

	/** adb tests only (PlayerTest needs DUMP): plain addresses, or one release by its hash. */
	private fun testStreams(): List<Stream>? {
		intent.getStringArrayExtra(EXTRA_URLS)?.let { urls -> return urls.filter { it.startsWith("https://") }.mapIndexed { i, url -> Stream(key = "test$i", release = Release.parse("Test.2020.720p.AAC2.0.mkv")) { url } } }
		val hash = intent.getStringExtra(EXTRA_HASH) ?: return null
		val torBox = Repos.torBox(this)
		return if (TorBox.HASH.matches(hash)) listOf(Stream { torBox.link(hash, null) { Files.pick(it, null, null, null) } }) else emptyList()
	}

	private var waited = false

	private fun everySecond() {
		val s = session ?: return
		if (ui.seekTarget != null) return // looking around isn't watching
		val position = s.position
		val duration = s.duration
		reporter?.second(s.watching, position, duration)
		val waiting = s.opened && (s.buffering || s.reconnecting)
		if (waiting && !waited) reporter?.keep()
		waited = waiting
		if (duration <= 0) return
		val parts = Segments.plausible(segments, duration)
		offerSkip(s, parts.firstOrNull { it.skippable(position, duration) })
		val next = following ?: return
		if (!s.watching) return
		// From the credits on; without their times, late enough to be surely over.
		val credits = parts.firstOrNull { it.kind == Segment.Kind.Credits && it.last(duration) }
		val cardAt = credits?.startMs ?: (duration - if (next.film != null) FILM_CARD_MS else CARD_MS)
		if (next.episode != null && cardAt - position < 180_000 && !lookedAhead) {
			lookedAhead = true
			title?.let { Repos.streamFinder(this).lookAhead(it.copy(season = next.episode.season, episode = next.episode.number, minutes = next.episode.minutes ?: it.minutes), measure = false) }
		}
		if (position < cardAt) { ui.next = null; return }
		if (nextRefused || !LauncherConfig(this).nextEpisode) return
		if (next.episode != null && quietNow()) { ui.next = null; return }
		if (ui.next == null) {
			ui.next = next
			ui.countdown = COUNTDOWN
			Diagnostics.count("player_next_shown")
		} else if (next.episode != null && --ui.countdown <= 0) playNext(asked = false)
	}

	private fun offerSkip(session: PlayerSession, part: Segment?) {
		val mode = skipMode
		val here = part?.takeIf { mode != "off" && it !in skipped }
		if (here != ui.skip) {
			ui.skip = here
			ui.skipOffered = here != null
			offerLeft = OFFER_S
			here?.let { Diagnostics.count("player_skip_offered:" + it.kind.key) }
		} else if (ui.skipOffered && session.watching && --offerLeft <= 0) ui.skipOffered = false
		// Credits only by hand: some people read them, and what follows may be a surprise.
		if (here != null && mode == "auto" && here.kind != Segment.Kind.Credits && session.watching) { skipped += here; skip() }
	}

	private fun skip() {
		val part = ui.skip ?: return
		Diagnostics.count("player_skip:" + part.kind.key)
		ui.skip = null
		ui.skipOffered = false
		ui.onButtons = false
		ui.visible = false
		session?.skipTo(part.endMs)
	}
	private val skipMode by lazy { LauncherConfig(this).skipSegments }

	/** This episode followed the one before without anybody asking. */
	private var byItself = false

	private fun playNext(asked: Boolean = true) {
		val next = following ?: return
		byItself = !asked
		Diagnostics.count(if (next.film != null) "player_next_film" else "player_next_episode")
		reporter?.stopped()
		reporter = null
		session?.release()
		session = null
		subtitleChoice = subtitles?.choice
		subtitles = null
		title = null
		ui.reasonSaid = false
		ui.simplerSaid = false
		ui.waits = false
		ui.ageNote = false
		ui.offline = false
		ui.series = next.episode != null
		season = next.episode?.season
		episode = next.episode?.number
		next.film?.let { film ->
			intent.removeExtra(EXTRA_AGAIN) // asked for the other film
			item = film
			ui.heading = film.title
			ui.details = TitleDetails(film)
		}
		segments = emptyList()
		skipped.clear()
		ui.skip = null
		ui.skipOffered = false
		following = null
		nextRefused = false
		lookedAhead = false
		intent.removeExtra(EXTRA_PICK) // chosen for the other episode
		main.removeCallbacks(sleep)
		ui.evening = null
		ui.next = null
		ui.versions = null
		ui.menu = null
		main.removeCallbacks(commitSeek)
		ui.seekTarget = null
		ui.visible = false
		ui.onButtons = false
		ui.hasNext = false
		ui.warningsShown = false
		load(0L, 0f)
	}

	/** Android's own idea of what plays: the Assistant, phone remotes and the TV's power handling use it. */
	private fun tellSystem() {
		val s = session
		if (s == null || s.failed) { mediaSession?.release(); mediaSession = null; return }
		val made = mediaSession ?: MediaSession(this, "TheLauncherPlayer").also { m ->
			m.setCallback(object : MediaSession.Callback() {
				override fun onPlay() { session?.setPlay(true) }
				override fun onPause() { session?.setPlay(false) }
				override fun onStop() { finish() }
				override fun onSeekTo(pos: Long) { session?.seekTo(pos) }
				override fun onSkipToNext() { playNext() }
			}, main)
			mediaSession = m
		}
		made.setMetadata(
			MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, listOf(ui.heading, ui.subheading).filter { it.isNotBlank() }.joinToString(" · "))
				.putLong(MediaMetadata.METADATA_KEY_DURATION, s.duration).build(),
		)
		made.setPlaybackState(
			PlaybackState.Builder()
				.setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP or (if (following != null) PlaybackState.ACTION_SKIP_TO_NEXT else 0L))
				.setState(if (s.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, s.position, 1f)
				.build(),
		)
		made.isActive = true
	}

	override fun onStart() {
		super.onStart()
		if (session != null && !FilmLog.going) FilmLog.begin("back")
		session?.start()
		goOn()
	}

	override fun onResume() {
		super.onResume()
		Diagnostics.panel = "player"
		session?.let { it.inFront = true; it.start() }
		goOn()
	}

	override fun onPause() {
		session?.inFront = false
		Diagnostics.panel = null
		super.onPause()
	}

	override fun onStop() {
		if (ui.seekTarget != null) endSeek(ui.seekTarget)
		main.removeCallbacksAndMessages(null)
		reporter?.stopped()
		session?.stop()
		FilmLog.finish(if (isFinishing) "closed" else "away")
		askedAt = 0 // time away isn't waiting
		mediaSession?.release()
		mediaSession = null
		super.onStop()
	}

	override fun onDestroy() {
		runCatching { unregisterReceiver(dreams) }
		session?.release()
		super.onDestroy()
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		// Perhaps not the film this screen was opened with.
		item?.let { outState.putString(EXTRA_ITEM, Http.json.encodeToString(HeroItem.serializer(), it)) }
		outState.putInt(EXTRA_SEASON, season ?: -1)
		outState.putInt(EXTRA_EPISODE, episode ?: -1)
		outState.putLong(EXTRA_POSITION, session?.position ?: startAt)
		outState.putFloat(EXTRA_FRACTION, if (session == null) startShare else 0f)
	}

	private fun keepVisible() {
		main.removeCallbacks(hide)
		main.postDelayed(hide, HIDE_MS)
	}

	private fun show() {
		ui.visible = true
		keepVisible()
	}

	private val seekPreview by lazy { LauncherConfig(this).raw("seek_preview") != "off" }

	private fun seekBy(direction: Int, repeats: Int) {
		val session = session ?: return
		val length = session.duration
		if (length <= 0) return show()
		val step = when {
			repeats > 30 -> 60_000L
			repeats > 10 -> 30_000L
			else -> 10_000L
		}
		if (ui.seekTarget == null) seekFrom = session.position
		val target = ((ui.seekTarget ?: session.position) + direction * step).coerceIn(0L, (length - 5_000).coerceAtLeast(0L))
		ui.seekTarget = target
		if (seekPreview) session.scrubTo(target)
		show()
		main.removeCallbacks(commitSeek)
		main.postDelayed(commitSeek, SEEK_REST_MS)
	}

	override fun dispatchKeyEvent(event: KeyEvent): Boolean {
		if (event.action == KeyEvent.ACTION_UP) return if (taken.remove(event.keyCode)) true else super.dispatchKeyEvent(event)
		if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
		if (ui.evening != null) { waitForGoodNight(); return super.dispatchKeyEvent(event) }
		if (nowReady && message != null && event.keyCode in SelectKeys) {
			taken += event.keyCode
			if (event.repeatCount == 0) load(startAt, startShare)
			return true
		}
		if (session?.let { use(it, event) } == true) {
			taken += event.keyCode
			return true
		}
		if (ui.visible) keepVisible()
		return super.dispatchKeyEvent(event)
	}

	private fun use(session: PlayerSession, event: KeyEvent): Boolean {
		val first = event.repeatCount == 0
		when (event.keyCode) {
			KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> { if (first) session.togglePlay(); show(); return true }
			KeyEvent.KEYCODE_MEDIA_PLAY -> { session.setPlay(true); show(); return true }
			KeyEvent.KEYCODE_MEDIA_PAUSE -> { session.setPlay(false); show(); return true }
			KeyEvent.KEYCODE_MEDIA_STOP -> { finish(); return true }
			KeyEvent.KEYCODE_MEDIA_NEXT -> { if (first) playNext(); return true }
			KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(1, event.repeatCount); return true }
			KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-1, event.repeatCount); return true }
		}
		if (session.failed) {
			if (event.keyCode !in SelectKeys) return false
			if (first) session.retry()
			return true
		}
		// Before the film OK skips the rest of the light. It never stops a film nobody sees yet.
		if (!session.opened && event.keyCode in SelectKeys) {
			if (first) {
				if (session.finishing) Diagnostics.count("player_loader_skipped")
				session.letGo()
				if (session.paused) session.setPlay(true)
			}
			return true
		}
		if (ui.menu != null) return false
		if (ui.next != null && event.keyCode in SelectKeys) {
			if (first) playNext()
			return true
		}
		if (ui.skipOffered && !ui.visible && !session.paused && event.keyCode in SelectKeys) {
			if (first) skip()
			return true
		}
		if (ui.onButtons) {
			if (event.keyCode != KeyEvent.KEYCODE_DPAD_UP) return false
			ui.onButtons = false
			show()
			return true
		}
		when (event.keyCode) {
			KeyEvent.KEYCODE_DPAD_LEFT -> seekBy(-1, event.repeatCount)
			KeyEvent.KEYCODE_DPAD_RIGHT -> seekBy(1, event.repeatCount)
			KeyEvent.KEYCODE_DPAD_UP -> show()
			KeyEvent.KEYCODE_DPAD_DOWN -> { if (ui.visible && first) ui.onButtons = true; show() }
			in SelectKeys -> { if (first) { if (ui.seekTarget != null) endSeek(ui.seekTarget) else session.togglePlay() }; show() }
			else -> return false
		}
		return true
	}

	companion object {
		private const val EXTRA_ITEM = "item"
		private const val EXTRA_URLS = "urls"
		private const val EXTRA_TITLE = "title"
		/** Tests of the change to a better version while playing. */
		private const val EXTRA_BETTER = "better"
		/** Tests: how long the light takes, in ms; 0: nothing waits for it. */
		private const val EXTRA_RISE = "rise"
		/** The same for the fade into the film. */
		private const val EXTRA_FADE = "fade"
		private const val EXTRA_HASH = "hash"
		private const val EXTRA_LINES = "lines"
		private const val EXTRA_IMDB = "imdb"
		private const val EXTRA_SEASON = "season"
		private const val EXTRA_EPISODE = "episode"
		private const val EXTRA_POSITION = "position"
		private const val EXTRA_FRACTION = "fraction"
		private const val EXTRA_PICK = "pick"
		private const val EXTRA_AGAIN = "again"
		private val IMDB = Regex("tt\\d{5,10}")
		private const val HIDE_MS = 4_000L
		private const val SEEK_REST_MS = 700L
		private const val GOOD_NIGHT_MS = 60_000L
		/** The card comes this long before the end and counts down [COUNTDOWN] seconds. */
		private const val CARD_MS = 15_000L
		private const val COUNTDOWN = 10
		/** Surely in the credits of any film. */
		private const val FILM_CARD_MS = 90_000L
		/** Seconds the skip button stays on the picture. */
		private const val OFFER_S = 10

		/** Use [Playback.intent], which knows where to continue. */
		internal fun intent(context: Context, item: HeroItem, season: Int?, episode: Int?, positionMs: Long, fraction: Float, pick: String?, again: Boolean = false): Intent =
			Intent(context, PlayerActivity::class.java)
				.putExtra(EXTRA_ITEM, Http.json.encodeToString(HeroItem.serializer(), item))
				.putExtra(EXTRA_SEASON, season ?: -1)
				.putExtra(EXTRA_EPISODE, episode ?: -1)
				.putExtra(EXTRA_POSITION, positionMs)
				.putExtra(EXTRA_FRACTION, fraction)
				.putExtra(EXTRA_PICK, pick)
				.putExtra(EXTRA_AGAIN, again)
	}
}
