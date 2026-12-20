package app.thelauncher.update

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * When to install a downloaded self-update so nobody sees the launcher restart:
 * - a minute after Home left the screen, if another app is in front (none of our screens:
 *   Launcher settings, All apps live in this process too) and our screensaver isn't showing;
 * - or as soon as the TV's screen turns off (standby), when nothing is visible at all.
 * Android 12+ installs silently; on Android 11 the system's prompt appears in that app instead.
 */
object QuietInstall {
	private const val AFTER_LEAVING_HOME_MS = 60_000L

	private val main = Handler(Looper.getMainLooper())
	private var started = 0 // our activities currently started (visible)
	@Volatile var dreaming = false
	private var installed = false
	private lateinit var updater: Updater

	private val tryNow = Runnable { if (started == 0 && !dreaming) runCatching { updater.installIfReady() } }

	/** Once per process, from Home's onCreate. */
	fun init(context: Context, updater: Updater) {
		if (installed) return
		installed = true
		this.updater = updater
		val app = context.applicationContext as Application
		app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
			override fun onActivityStarted(activity: Activity) { started++; main.removeCallbacks(tryNow) }
			override fun onActivityStopped(activity: Activity) {
				started = (started - 1).coerceAtLeast(0)
				if (started == 0 && !activity.isChangingConfigurations) {
					main.removeCallbacks(tryNow)
					main.postDelayed(tryNow, AFTER_LEAVING_HOME_MS)
				}
			}
			override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
			override fun onActivityResumed(activity: Activity) = Unit
			override fun onActivityPaused(activity: Activity) = Unit
			override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
			override fun onActivityDestroyed(activity: Activity) = Unit
		})
		app.registerReceiver(object : BroadcastReceiver() {
			override fun onReceive(context: Context, intent: Intent) {
				main.removeCallbacks(tryNow)
				runCatching { updater.installIfReady() }
			}
		}, IntentFilter(Intent.ACTION_SCREEN_OFF))
	}
}
