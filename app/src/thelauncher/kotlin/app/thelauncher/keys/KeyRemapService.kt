package app.thelauncher.keys

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import app.thelauncher.icons.IconDatabase
import timber.log.Timber

/**
 * Remote's YouTube button → TizenTube. On this TV the button is a "global key": MediaTek's hotkey
 * dispatcher opens com.google.android.youtube.tv by package name, which does nothing once stock
 * YouTube is disabled. An accessibility service with key filtering sees keys before global-key
 * handling, so it can catch that one key and open TizenTube instead; every other key passes
 * through untouched.
 *
 * Off by default. Enable over adb (see THE-LAUNCHER.md); set the key code with the config
 * receiver (`--es youtube_key <code>`). With no key set it only logs key names ("learn mode")
 * so one press shows which code the button sends.
 */
class KeyRemapService : AccessibilityService() {
	private var youtubeKey = KeyEvent.KEYCODE_UNKNOWN
	/** The key just learned: its release must not open TizenTube. */
	private var swallowUp = KeyEvent.KEYCODE_UNKNOWN

	override fun onServiceConnected() {
		youtubeKey = configuredKey(this)
		Timber.i("Key remap on, YouTube key: %s", KeyEvent.keyCodeToString(youtubeKey))
	}

	override fun onKeyEvent(event: KeyEvent): Boolean {
		// The remote's Settings button opens Google TV's quick-settings sidebar, which belongs to
		// Google's Home. With that Home switched off the button does nothing: open TV Settings.
		if (event.keyCode == KeyEvent.KEYCODE_SETTINGS && googleHomeOff()) {
			if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
				// Our quick settings sidebar (setting, default), else TV Settings.
				val panel = app.thelauncher.config.LauncherConfig(this).settingsButtonPanel
				runCatching {
					startActivity(
						(if (panel) Intent(this, app.thelauncher.settings.QuickPanelActivity::class.java).putExtra(app.thelauncher.settings.QuickPanelActivity.EXTRA_FROM, "button") else Intent(android.provider.Settings.ACTION_SETTINGS))
							.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
					)
				}.onFailure { Timber.w(it, "Can't open Settings") }
			}
			return true
		}
		// The remote's account button: who is watching. From any app.
		if (event.keyCode == KeyEvent.KEYCODE_PROFILE_SWITCH) {
			if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) app.thelauncher.profile.WhoActivity.open(this, "button")
			return true
		}
		// Learning (Launcher settings → Remote): the next unusual key becomes the YouTube key.
		if (KeyRemap.isLearning(this) && KeyRemap.learnable(event.keyCode)) {
			if (event.action == KeyEvent.ACTION_DOWN) {
				Timber.i("Learned YouTube key: %s", KeyEvent.keyCodeToString(event.keyCode))
				KeyRemap.learned(this, event.keyCode)
				youtubeKey = event.keyCode
				swallowUp = event.keyCode
			}
			return true // the press that teaches it doesn't also do something else
		}
		if (event.keyCode == swallowUp) {
			if (event.action == KeyEvent.ACTION_UP) swallowUp = KeyEvent.KEYCODE_UNKNOWN
			return true
		}
		youtubeKey = configuredKey(this) // in-memory prefs read: picks up a new key without a restart
		if (youtubeKey == KeyEvent.KEYCODE_UNKNOWN) {
			if (event.action == KeyEvent.ACTION_DOWN) Timber.i("Key seen: %s (%d)", KeyEvent.keyCodeToString(event.keyCode), event.keyCode)
			return false
		}
		// Camouflage switched off in settings: the button does what the TV makes it do.
		if (getSharedPreferences("config", MODE_PRIVATE).getString("youtube_camouflage", null) == "off") return false
		if (event.keyCode != youtubeKey) return false
		if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) openTizenTube()
		return true // consume down and up, so the system's broken YouTube shortcut never runs
	}

	private fun googleHomeOff(): Boolean = runCatching {
		packageManager.getApplicationEnabledSetting(GOOGLE_TV_HOME) in setOf(
			android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
			android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
		)
	}.getOrDefault(false)

	private fun openTizenTube() {
		val pm = packageManager
		val intent = pm.getLeanbackLaunchIntentForPackage(IconDatabase.TIZENTUBE)
			?: pm.getLaunchIntentForPackage(IconDatabase.TIZENTUBE)
			?: return Timber.w("TizenTube not installed")
		runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
			.onFailure { Timber.w(it, "Can't open TizenTube") }
	}

	override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
	override fun onInterrupt() = Unit

	companion object {
		const val KEY_YOUTUBE = "youtube_key"
		private const val GOOGLE_TV_HOME = "com.google.android.apps.tv.launcherx"

		/** Accepts a number ("172") or a name ("KEYCODE_BUTTON_3" / "BUTTON_3"). */
		fun configuredKey(context: Context): Int {
			val raw = context.getSharedPreferences("config", MODE_PRIVATE).getString(KEY_YOUTUBE, null)?.trim().orEmpty()
			if (raw.isEmpty()) return KeyEvent.KEYCODE_UNKNOWN
			raw.toIntOrNull()?.let { return it }
			val name = if (raw.startsWith("KEYCODE_")) raw else "KEYCODE_$raw"
			return KeyEvent.keyCodeFromString(name)
		}
	}
}
