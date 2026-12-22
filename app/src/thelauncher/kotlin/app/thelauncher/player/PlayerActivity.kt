package app.thelauncher.player

import android.content.Context
import android.content.Intent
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.thelauncher.designsystem.component.SelectKeys

/** What the controls show; the activity turns remote keys into changes here. */
class PlayerUi {
	var visible by mutableStateOf(true)
	/** Focus is on the buttons under the timeline (else left/right seek and OK pauses). */
	var onButtons by mutableStateOf(false)
	var menu by mutableStateOf<TrackMenu?>(null)
	/** Where a seek in progress will land; the player moves once the keys rest. */
	var seekTarget by mutableStateOf<Long?>(null)
}

enum class TrackMenu { Audio, Subtitles }

/** Full-screen player. Not exported; adb tests go through the DUMP-protected PlayerTest alias. */
class PlayerActivity : ComponentActivity() {
	private val main = Handler(Looper.getMainLooper())
	private val ui = PlayerUi()
	private lateinit var session: PlayerSession
	/** Keys whose press we used: their release must not reach the focused button. */
	private val taken = mutableSetOf<Int>()

	private val hide = Runnable {
		if (session.playing && ui.menu == null && ui.seekTarget == null) {
			ui.visible = false
			ui.onButtons = false
		}
	}
	private val commitSeek = Runnable {
		ui.seekTarget?.let(session::seekTo)
		ui.seekTarget = null
		keepVisible()
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val streams = intent.getStringArrayExtra(EXTRA_URLS).orEmpty().filter { it.startsWith("https://") }.map(::Stream)
		if (streams.isEmpty()) return finish()
		session = PlayerSession(applicationContext, streams, savedInstanceState?.getLong(EXTRA_POSITION) ?: intent.getLongExtra(EXTRA_POSITION, 0L))
		onBackPressedDispatcher.addCallback(this) {
			when {
				ui.menu != null -> { ui.menu = null; keepVisible() }
				ui.visible && session.playing -> { ui.visible = false; ui.onButtons = false }
				else -> finish()
			}
		}
		setContent {
			// Screen stays on only while something plays; paused, the screensaver may start.
			LaunchedEffect(session.playing) {
				if (session.playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
				else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
				keepVisible()
			}
			LaunchedEffect(session.ended) { if (session.ended) finish() }
			PlayerScreen(session, ui, intent.getStringExtra(EXTRA_TITLE).orEmpty())
		}
	}

	override fun onStart() {
		super.onStart()
		if (::session.isInitialized) session.start()
	}

	override fun onStop() {
		main.removeCallbacksAndMessages(null)
		ui.seekTarget = null
		if (::session.isInitialized) session.stop()
		super.onStop()
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		if (::session.isInitialized) outState.putLong(EXTRA_POSITION, session.position)
	}

	private fun keepVisible() {
		main.removeCallbacks(hide)
		main.postDelayed(hide, HIDE_MS)
	}

	private fun show() {
		ui.visible = true
		keepVisible()
	}

	private fun seekBy(direction: Int, repeats: Int) {
		val length = session.duration
		if (length <= 0) return show()
		val step = when {
			repeats > 30 -> 60_000L
			repeats > 10 -> 30_000L
			else -> 10_000L
		}
		ui.seekTarget = ((ui.seekTarget ?: session.position) + direction * step).coerceIn(0L, (length - 5_000).coerceAtLeast(0L))
		show()
		main.removeCallbacks(commitSeek)
		main.postDelayed(commitSeek, SEEK_REST_MS)
	}

	override fun dispatchKeyEvent(event: KeyEvent): Boolean {
		if (!::session.isInitialized) return super.dispatchKeyEvent(event)
		if (event.action == KeyEvent.ACTION_UP) return if (taken.remove(event.keyCode)) true else super.dispatchKeyEvent(event)
		if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
		if (use(event)) {
			taken += event.keyCode
			return true
		}
		if (ui.visible) keepVisible()
		return super.dispatchKeyEvent(event)
	}

	private fun use(event: KeyEvent): Boolean {
		val first = event.repeatCount == 0
		when (event.keyCode) {
			KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> { if (first) session.togglePlay(); show(); return true }
			KeyEvent.KEYCODE_MEDIA_PLAY -> { session.setPlay(true); show(); return true }
			KeyEvent.KEYCODE_MEDIA_PAUSE -> { session.setPlay(false); show(); return true }
			KeyEvent.KEYCODE_MEDIA_STOP -> { finish(); return true }
			KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(1, event.repeatCount); return true }
			KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-1, event.repeatCount); return true }
		}
		if (session.failed || ui.menu != null) return false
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
			in SelectKeys -> { if (first) session.togglePlay(); show() }
			else -> return false
		}
		return true
	}

	companion object {
		private const val EXTRA_URLS = "urls"
		private const val EXTRA_TITLE = "title"
		private const val EXTRA_POSITION = "position"
		private const val HIDE_MS = 4_000L
		private const val SEEK_REST_MS = 450L

		/** [streams] best first; the rest take over when one fails. */
		fun intent(context: Context, title: String, streams: List<Stream>, positionMs: Long = 0L): Intent =
			Intent(context, PlayerActivity::class.java)
				.putExtra(EXTRA_URLS, streams.map { it.url }.toTypedArray())
				.putExtra(EXTRA_TITLE, title)
				.putExtra(EXTRA_POSITION, positionMs)
	}
}
