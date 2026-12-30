package app.thelauncher.profile

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.thelauncher.home.HomeActivity

/** What Home has to know about whose turn it is. Only in memory. */
internal object Turn {
	/** Home has been there in this process. Its services may have started it long before. */
	var begun = false

	/** The TV has woken and nobody has said who is there. Until then Home shows nothing. */
	var asking by mutableStateOf(false)

	/** Who comes next, as they are called. This process is about to end and does nothing more for the one before. */
	@Volatile var leaving: String? = null
		set(value) { field = value; shown = value }

	var shown by mutableStateOf<String?>(null)
		private set
}

/** Our pages that are open, so none of them is still there for the next person. Main thread. */
internal object Screens {
	private val open = LinkedHashSet<Activity>()
	private var watching = false

	fun watch(app: Application) {
		if (watching) return
		watching = true
		app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
			override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) { open += activity }
			override fun onActivityStarted(activity: Activity) { open += activity }
			override fun onActivityDestroyed(activity: Activity) { open -= activity }
			override fun onActivityResumed(activity: Activity) = Unit
			override fun onActivityPaused(activity: Activity) = Unit
			override fun onActivityStopped(activity: Activity) = Unit
			override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
		})
	}

	/** All but Home and the names. A film writes down where it stopped. */
	fun finishAll() = open.filter { it !is HomeActivity && it !is WhoActivity }.forEach { it.finish() }
}
