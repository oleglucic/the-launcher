package app.thelauncher.profile

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import app.thelauncher.home.HomeActivity

/**
 * Holds the next person's name on the screen while the app starts anew. It runs in a process of its own,
 * because a process can't start itself again. Its window is see-through until the name is drawn, so there is
 * no black between: then it ends the old process, Android builds Home anew underneath, and when Home has
 * drawn the same picture this one goes.
 *
 * It must not ask [Profiles] for anything: that belongs to the app's own process.
 */
class ChangeActivity : Activity() {
	private val clock = Handler(Looper.getMainLooper())
	private var begun = false
	private val there = object : BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent) = leave()
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		still()
		ContextCompat.registerReceiver(this, there, IntentFilter(HOME_IS_THERE), ContextCompat.RECEIVER_NOT_EXPORTED)
		val view = NameView(this, intent.getStringExtra(NAME).orEmpty())
		setContentView(view)
		view.viewTreeObserver.registerFrameCommitCallback { clock.postDelayed(::begin, 60) }
		// Whatever happens, nobody is left looking at a name.
		clock.postDelayed(::begin, 1_000)
		clock.postDelayed(::leave, 12_000)
	}

	private fun begin() {
		if (begun || isFinishing) return
		begun = true
		// The names, a film page, the player: nothing of the one before stays open.
		getSystemService(ActivityManager::class.java).appTasks.forEach { task ->
			runCatching {
				val info = task.taskInfo ?: return@runCatching
				val first = (info.baseIntent.component ?: info.baseActivity)?.className
				if (info.taskId != taskId && first != HomeActivity::class.java.name) task.finishAndRemoveTask()
			}
		}
		val old = intent.getIntExtra(PID, 0)
		if (old > 0 && old != Process.myPid()) Process.killProcess(old)
		// Home lies visibly underneath, so Android starts it again by itself. Should it not:
		clock.postDelayed(::fetch, 3_000)
	}

	private fun fetch() {
		if (!isFinishing) startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
	}

	private fun leave() {
		clock.removeCallbacksAndMessages(null)
		finish()
		still()
	}

	@Suppress("DEPRECATION")
	private fun still() = overridePendingTransition(0, 0)

	/** For a moment there is nothing here that a key could do. */
	override fun dispatchKeyEvent(event: KeyEvent): Boolean = true

	override fun onDestroy() {
		clock.removeCallbacksAndMessages(null)
		runCatching { unregisterReceiver(there) }
		super.onDestroy()
		if (isFinishing) Runtime.getRuntime().exit(0)
	}

	companion object {
		const val PID = "pid"
		const val NAME = "name"
		private const val HOME_IS_THERE = "app.thelauncher.profile.HOME_IS_THERE"

		/** Home has drawn the name. */
		fun homeIsThere(context: Context) =
			context.sendBroadcast(Intent(HOME_IS_THERE).setPackage(context.packageName).addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
	}
}
