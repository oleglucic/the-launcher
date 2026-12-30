package app.thelauncher.screensaver

import android.graphics.Color
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A page of ours goes dark before the screensaver comes, as Home does, and the first photo is opened
 * meanwhile. Made in onCreate; the page tells it of every key with [touched]. Costs one look a second
 * while the page is in front, and nothing is drawn until it gets dark.
 */
class Dusk(private val page: ComponentActivity) : DefaultLifecycleObserver {
	private var lastKey = 0L
	private var watch: Job? = null
	private var dark: View? = null

	init { page.lifecycle.addObserver(this) }

	fun touched() {
		lastKey = System.currentTimeMillis()
		brighten()
	}

	override fun onResume(owner: LifecycleOwner) {
		touched()
		val timeout = runCatching { Settings.System.getInt(page.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) }.getOrDefault(0).toLong()
		if (timeout < 30_000L) return
		watch = page.lifecycleScope.launch {
			while (isActive) {
				delay(1_000)
				val idle = System.currentTimeMillis() - lastKey
				when {
					// Something keeps the screen on.
					idle > timeout + 10_000L -> touched()
					idle >= timeout - DARKENS_MS && dark == null -> darken()
				}
			}
		}
	}

	/** The screensaver stands over the page now, or another page does: bright again underneath. */
	override fun onPause(owner: LifecycleOwner) { watch?.cancel() }

	override fun onStop(owner: LifecycleOwner) = brighten(ms = 0)

	private fun darken() {
		NextPhoto.homeDims(page)
		val view = View(page).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
		page.addContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
		dark = view
		view.animate().alpha(1f).setDuration(DARKENS_MS - 1_500).setInterpolator(AccelerateDecelerateInterpolator()).start()
	}

	private fun brighten(ms: Long = 300) {
		val view = dark ?: return
		dark = null
		NextPhoto.homeIsBack()
		view.animate().cancel()
		if (ms == 0L) (view.parent as? ViewGroup)?.removeView(view)
		else view.animate().alpha(0f).setDuration(ms).withEndAction { (view.parent as? ViewGroup)?.removeView(view) }.start()
	}

	private companion object { const val DARKENS_MS = 8_000L }
}
