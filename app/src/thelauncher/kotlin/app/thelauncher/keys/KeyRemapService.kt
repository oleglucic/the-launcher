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

	override fun onServiceConnected() {
		youtubeKey = configuredKey(this)
		Timber.i("Key remap on, YouTube key: %s", KeyEvent.keyCodeToString(youtubeKey))
	}

	override fun onKeyEvent(event: KeyEvent): Boolean {
		if (youtubeKey == KeyEvent.KEYCODE_UNKNOWN) {
			youtubeKey = configuredKey(this) // picks up a newly set key without restarting the service
			if (youtubeKey == KeyEvent.KEYCODE_UNKNOWN) {
				if (event.action == KeyEvent.ACTION_DOWN) Timber.i("Key seen: %s (%d)", KeyEvent.keyCodeToString(event.keyCode), event.keyCode)
				return false
			}
		}
		if (event.keyCode != youtubeKey) return false
		if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) openTizenTube()
		return true // consume down and up, so the system's broken YouTube shortcut never runs
	}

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
