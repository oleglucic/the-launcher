package app.thelauncher.search

import android.content.ActivityNotFoundException
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.diag.Diagnostics
import app.thelauncher.settings.SetupServer
import app.thelauncher.title.TitleActivity
import nl.ndat.tvlauncher.R

/** Search for films and series: letters on the TV, speaking, a real keyboard, or typing on a phone. */
class SearchActivity : ComponentActivity() {
	private var text by mutableStateOf("")
	/** Address of the typing page, for the QR code; null without a network. */
	private var phoneUrl by mutableStateOf<String?>(null)
	private var server: SetupServer? = null
	private var voice by mutableStateOf(false)
	private val listening = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		val words = VoiceInput.words(result.data)
		Diagnostics.count(if (words != null) "search_voice_heard" else "search_voice_nothing")
		words?.let(::type)
	}
	/** Smoothness readings, kept alive with the screen. */
	private var frames: Any? = null

	private var dusk: app.thelauncher.screensaver.Dusk? = null

	override fun onUserInteraction() { super.onUserInteraction(); dusk?.touched() }

	override fun onCreate(savedInstanceState: Bundle?) {
		L10n.init(this)
		super.onCreate(savedInstanceState)
		dusk = app.thelauncher.screensaver.Dusk(this)
		Diagnostics.init(applicationContext)
		if (savedInstanceState == null) Diagnostics.count("search_open")
		text = savedInstanceState?.getString(STATE_TEXT).orEmpty()
		setContent {
			LauncherTheme {
				SearchScreen(text, onSpeak = if (voice) ::speak else null, onClose = { finish() }, onText = { type(it) }, phoneUrl = phoneUrl, onOpen = { startActivity(TitleActivity.intent(this, it)) })
			}
		}
		frames = Diagnostics.watchFrames(window)
	}

	/** Back up, with Home following from below. */
	@Suppress("DEPRECATION")
	override fun finish() {
		if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.home_up, R.anim.search_out)
		super.finish()
		if (android.os.Build.VERSION.SDK_INT < 34) overridePendingTransition(R.anim.home_up, R.anim.search_out)
	}

	private fun speak() {
		Diagnostics.count("search_voice")
		try { listening.launch(VoiceInput.intent()) } catch (e: ActivityNotFoundException) { voice = false }
	}

	private fun type(new: String) { text = new.trimStart().take(60) }

	override fun onStart() {
		super.onStart()
		val made = SetupServer { answer(it) }
		val port = made.start(lifecycleScope) ?: return
		server = made
		phoneUrl = SetupServer.localAddress()?.let { "http://$it:$port/?k=${made.key}" }
	}

	override fun onStop() {
		server?.stop()
		server = null
		phoneUrl = null
		super.onStop()
	}

	override fun onResume() { super.onResume(); Diagnostics.panel = "search"; voice = VoiceInput.on(this) }
	override fun onPause() { Diagnostics.panel = null; super.onPause() }

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putString(STATE_TEXT, text)
	}

	private fun answer(request: SetupServer.Request): SetupServer.Response = when {
		request.path == "/type" && request.method == "POST" -> {
			runOnUiThread { type(request.body.replace('\n', ' ')) }
			SetupServer.Response(200, "text/plain", "ok")
		}
		request.path == "/" -> SetupServer.Response(200, "text/html; charset=utf-8", page())
		else -> SetupServer.Response(404, "text/plain", "")
	}

	private fun page() = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>setl</title>
<style>body{margin:0;background:#000;color:#fff;font:17px system-ui;padding:28px 20px}label{display:block;margin-bottom:12px;font-weight:600}input{width:100%;box-sizing:border-box;padding:14px;font-size:18px;color:#fff;background:#1e1f21;border:0;border-radius:6px}</style></head>
<body><label for="q">${L10n.tr(R.string.search_phone_label)}</label><input id="q" type="search" autocomplete="off" autofocus>
<script>const q=document.getElementById('q');let t;q.oninput=()=>{clearTimeout(t);t=setTimeout(()=>fetch('/type'+location.search,{method:'POST',body:q.value}),150)}</script></body></html>"""

	/** A keyboard, or a phone app that types. */
	override fun dispatchKeyEvent(event: KeyEvent): Boolean {
		if (event.action == KeyEvent.ACTION_DOWN) {
			if (event.keyCode == KeyEvent.KEYCODE_DEL) { type(text.dropLast(1)); return true }
			val c = event.unicodeChar.takeIf { it > 0 }?.toChar()
			if (c != null && (c.isLetterOrDigit() || c == ' ' || c in "'-&:.")) { type(text + c); return true }
		}
		return super.dispatchKeyEvent(event)
	}

	private companion object { const val STATE_TEXT = "text" }
}
