package app.thelauncher.home

import android.content.Context
import app.thelauncher.hero.HeroRepository
import app.thelauncher.progress.SimklRepository
import app.thelauncher.weather.WeatherRepository

/**
 * One instance of each data repository per process, shared by Home and Launcher settings, so a
 * change made in settings (or from the phone page) shows on Home immediately.
 */
object Repos {
	@Volatile private var hero: HeroRepository? = null
	@Volatile private var simkl: SimklRepository? = null
	@Volatile private var weather: WeatherRepository? = null
	@Volatile private var spotify: app.thelauncher.media.SpotifyQueue? = null

	fun spotify(context: Context): app.thelauncher.media.SpotifyQueue = spotify ?: synchronized(this) {
		spotify ?: app.thelauncher.media.SpotifyQueue(context.applicationContext).also { spotify = it }
	}

	@Volatile private var torBox: app.thelauncher.stream.TorBox? = null

	fun torBox(context: Context): app.thelauncher.stream.TorBox = torBox ?: synchronized(this) {
		torBox ?: app.thelauncher.stream.TorBox(context.applicationContext).also { torBox = it }
	}

	@Volatile private var streamFinder: app.thelauncher.stream.StreamFinder? = null

	fun streamFinder(context: Context): app.thelauncher.stream.StreamFinder = streamFinder ?: synchronized(this) {
		streamFinder ?: app.thelauncher.stream.StreamFinder(context.applicationContext, torBox(context)).also { streamFinder = it }
	}

	@Volatile private var preparer: app.thelauncher.stream.Preparer? = null

	fun preparer(context: Context): app.thelauncher.stream.Preparer = preparer ?: synchronized(this) {
		preparer ?: app.thelauncher.stream.Preparer(context.applicationContext, torBox(context), streamFinder(context)).also { preparer = it }
	}

	@Volatile private var subtitles: app.thelauncher.stream.SubtitleFinder? = null

	fun subtitles(context: Context): app.thelauncher.stream.SubtitleFinder = subtitles ?: synchronized(this) {
		subtitles ?: app.thelauncher.stream.SubtitleFinder(context.applicationContext).also { subtitles = it }
	}

	@Volatile private var titles: app.thelauncher.title.TitleRepository? = null

	fun titles(context: Context): app.thelauncher.title.TitleRepository = titles ?: synchronized(this) {
		titles ?: app.thelauncher.title.TitleRepository(context.applicationContext).also { titles = it }
	}

	@Volatile private var history: app.thelauncher.player.WatchHistory? = null

	fun history(context: Context): app.thelauncher.player.WatchHistory = history ?: synchronized(this) {
		history ?: app.thelauncher.player.WatchHistory(context.applicationContext).also { history = it }
	}

	@Volatile private var library: app.thelauncher.progress.Library? = null

	fun library(context: Context): app.thelauncher.progress.Library = library ?: synchronized(this) {
		library ?: app.thelauncher.progress.Library(context.applicationContext).also { library = it }
	}

	@Volatile private var outbox: app.thelauncher.progress.ProgressOutbox? = null

	/** Every service that keeps track of what was watched. A new one (Trakt…) is one more line here. */
	fun outbox(context: Context): app.thelauncher.progress.ProgressOutbox = outbox ?: synchronized(this) {
		outbox ?: app.thelauncher.progress.ProgressOutbox(
			context.applicationContext,
			listOf(
				simkl(context).progress,
				app.thelauncher.progress.MdbListProgress(app.thelauncher.config.LauncherConfig(context.applicationContext)),
			),
			// Marked by hand: what comes next in Continue watching is Simkl's to say.
			onMarked = { service -> if (service == "simkl") simkl(context).changedByUs() },
		).also { outbox = it }
	}

	/**
	 * "Sign out and clear": the account, what was watched, and the stream addons, whose addresses can
	 * hold the same account's key.
	 */
	fun clearPlayer(context: Context) {
		preparer(context).clear()
		torBox(context).signOut()
		streamFinder(context).forget()
		history(context).clear()
		outbox(context).clear()
		app.thelauncher.config.LauncherConfig(context.applicationContext).set("stream_addons", "")
	}

	fun hero(context: Context): HeroRepository = hero ?: synchronized(this) {
		hero ?: HeroRepository(context.applicationContext).also { hero = it }
	}

	fun simkl(context: Context): SimklRepository = simkl ?: synchronized(this) {
		simkl ?: SimklRepository(context.applicationContext, hero(context)).also { simkl = it }
	}

	fun weather(context: Context): WeatherRepository = weather ?: synchronized(this) {
		weather ?: WeatherRepository(context.applicationContext).also { weather = it }
	}
}
