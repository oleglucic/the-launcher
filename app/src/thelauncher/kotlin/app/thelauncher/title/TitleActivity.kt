package app.thelauncher.title

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.diag.Diagnostics
import app.thelauncher.hero.HeroItem
import app.thelauncher.hero.NuvioLinks
import app.thelauncher.hero.Trailers
import app.thelauncher.home.Repos
import app.thelauncher.net.Http
import app.thelauncher.player.Playback
import app.thelauncher.progress.Marks
import app.thelauncher.sources.StreamingServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Info page of a film or series. Shows what the caller already knows at once, the rest as it arrives. */
class TitleActivity : ComponentActivity() {
	private var details by mutableStateOf<TitleDetails?>(null)
	/** Bumped when we come back, so Play knows where the film was left. */
	private var visit by mutableIntStateOf(0)
	/** Smoothness readings, kept alive with the screen. */
	private var frames: Any? = null

	private var dusk: app.thelauncher.screensaver.Dusk? = null

	override fun onUserInteraction() { super.onUserInteraction(); dusk?.touched() }

	override fun onCreate(savedInstanceState: Bundle?) {
		L10n.init(this)
		super.onCreate(savedInstanceState)
		dusk = app.thelauncher.screensaver.Dusk(this)
		Diagnostics.init(applicationContext)
		val given = item(intent) ?: return finish()
		Diagnostics.count("title_open")
		load(given)
		val versions = savedInstanceState == null && intent.getBooleanExtra(EXTRA_VERSIONS, false)
		setContent {
			LauncherTheme { TitleScreen(details ?: TitleDetails(given), loaded = details != null, visit = visit, openVersions = versions, actions = actions) }
		}
		frames = Diagnostics.watchFrames(window)
	}

	private fun load(given: HeroItem) {
		// Beside the details, not after them.
		lifecycleScope.launch(Dispatchers.Default) { Playback.headStart(applicationContext, given) }
		lifecycleScope.launch {
			val found = Repos.titles(this@TitleActivity).details(given) ?: return@launch
			details = found
			// Play's answer is looked up while the page is being read.
			Playback.lookAhead(this@TitleActivity, found)
		}
	}

	override fun onResume() {
		super.onResume()
		Diagnostics.panel = "title"
		visit++
		Repos.preparer(this).resume()
		// Opened without internet: try again now.
		if (details == null) item(intent)?.let { if (visit > 1) load(it) }
	}

	override fun onPause() {
		Diagnostics.panel = null
		super.onPause()
	}

	private val actions = object : TitleActions {
		override fun play(item: HeroItem, season: Int?, episode: Int?, fromStart: Boolean, pick: String?, again: Boolean) {
			Diagnostics.count(if (again) "title_play_again" else "title_play")
			start(Playback.intent(this@TitleActivity, item, season, episode, fromStart, pick, again = again))
		}
		override fun nuvio(item: HeroItem, season: Int?, episode: Int?) = start(NuvioLinks.play(item.type, item.id, item.title, season, episode, item.backdropUrl, item.logoUrl))
		override fun service(item: HeroItem) { item.watchOn?.let { StreamingServices.open(this@TitleActivity, it, item.title) } }
		override fun trailer(item: HeroItem, video: String?) = Trailers.open(this@TitleActivity, item, video)
		override fun open(item: HeroItem) = start(intent(this@TitleActivity, item))
		override fun mark(details: TitleDetails, episodes: Set<String>?, watched: Boolean) {
			lifecycleScope.launch {
				// Leaving the page must not leave it half done.
				withContext(NonCancellable) { if (episodes == null) Marks.film(this@TitleActivity, details.item, watched) else Marks.episodes(this@TitleActivity, details, episodes, watched) }
			}
		}
	}

	private fun start(intent: Intent) {
		try { startActivity(intent) } catch (e: Exception) { Timber.w("Can't start: %s", e.javaClass.simpleName) }
	}

	companion object {
		private const val EXTRA_ITEM = "item"
		private const val EXTRA_VERSIONS = "versions"

		/** [versions]: with the list of versions already open. */
		fun intent(context: Context, item: HeroItem, versions: Boolean = false): Intent = Intent(context, TitleActivity::class.java)
			.putExtra(EXTRA_ITEM, Http.json.encodeToString(HeroItem.serializer(), item))
			.putExtra(EXTRA_VERSIONS, versions)

		internal fun item(intent: Intent): HeroItem? = intent.getStringExtra(EXTRA_ITEM)?.let { runCatching { Http.json.decodeFromString(HeroItem.serializer(), it) }.getOrNull() }
	}
}
