package app.thelauncher.keys

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.edit
import timber.log.Timber

/**
 * Switches [KeyRemapService] on/off by itself and learns the remote's YouTube button.
 *
 * Writing the accessibility setting needs WRITE_SECURE_SETTINGS, granted once over adb:
 *   adb shell pm grant app.thelauncher.tv android.permission.WRITE_SECURE_SETTINGS
 * Without it, settings opens the system's accessibility screen so it can be switched on by hand.
 */
object KeyRemap {
	private const val SERVICE = "app.thelauncher.tv/app.thelauncher.keys.KeyRemapService"
	private const val KEY_LEARN_UNTIL = "youtube_learn_until"
	private const val LEARN_MS = 30_000L

	fun isOn(context: Context): Boolean =
		Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
			.orEmpty().split(':').any { it.equals(SERVICE, ignoreCase = true) || it.endsWith("KeyRemapService") }

	fun canSwitch(context: Context): Boolean =
		context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

	/** true when the service is now in the wanted state. */
	fun setOn(context: Context, on: Boolean): Boolean {
		if (isOn(context) == on) return true
		if (!canSwitch(context)) return false
		return runCatching {
			val resolver = context.contentResolver
			val others = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
				.orEmpty().split(':').filter { it.isNotBlank() && !it.endsWith("KeyRemapService") }
			val list = if (on) others + SERVICE else others
			Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
			if (on) Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
			Timber.i("Key remap switched %s", if (on) "on" else "off")
			true
		}.onFailure { Timber.w(it, "Can't switch key remap") }.getOrDefault(false)
	}

	/** Home calls this on resume: camouflage on + TizenTube installed → remap on. */
	fun ensure(context: Context, wanted: Boolean) {
		if (wanted && !canSwitch(context)) return
		setOn(context, wanted)
	}

	fun openSystemSettings(context: Context) {
		runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
	}

	// ---- Learning: the next "unusual" key the remote sends becomes the YouTube key.

	fun startLearning(context: Context) = prefs(context).edit { putLong(KEY_LEARN_UNTIL, System.currentTimeMillis() + LEARN_MS) }
	fun stopLearning(context: Context) = prefs(context).edit { remove(KEY_LEARN_UNTIL) }
	fun isLearning(context: Context): Boolean = prefs(context).getLong(KEY_LEARN_UNTIL, 0L) > System.currentTimeMillis()

	/** Navigation and system keys are never taken as the YouTube button. */
	fun learnable(keyCode: Int): Boolean = keyCode !in setOf(
		KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
		KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK,
		KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP,
		KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
		KeyEvent.KEYCODE_UNKNOWN,
	)

	fun learned(context: Context, keyCode: Int) = prefs(context).edit {
		putString(KeyRemapService.KEY_YOUTUBE, keyCode.toString())
		remove(KEY_LEARN_UNTIL)
	}

	/** "YOUTUBE" / "BUTTON_3"-style name of the configured key, or null. */
	fun keyName(context: Context): String? =
		KeyRemapService.configuredKey(context).takeIf { it != KeyEvent.KEYCODE_UNKNOWN }
			?.let { KeyEvent.keyCodeToString(it).removePrefix("KEYCODE_") }

	private fun prefs(context: Context) = context.getSharedPreferences("config", Context.MODE_PRIVATE)
}
