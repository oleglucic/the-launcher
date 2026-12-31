package app.thelauncher.home

import app.thelauncher.profile.Profiles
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
			Profiles.file(context.applicationContext, app.thelauncher.progress.ProgressOutbox.FILE),
			listOf(
				simkl(context).progress,
				app.thelauncher.progress.MdbListProgress(app.thelauncher.config.LauncherConfig(context.applicationContext)),
			),
			// Marked by hand: what comes next in Continue watching is Simkl's to say.
			onMarked = { service -> if (service == "simkl") simkl(context).changedByUs() },
		).also { outbox = it }
	}

	/** What other people of this TV still had on its way when their turn ended: sent as theirs, with their own sign-ins. */
	private val others = HashMap<String, app.thelauncher.progress.ProgressOutbox>()

	/** Reads files: not on the main thread. Costs nothing with one profile. */
	fun flushOthers(context: Context) {
		val c = context.applicationContext
		val list = Profiles.list(c)
		if (list.gone.isNotEmpty()) Profiles.sweep(c)
		list.all.filter { it.id != list.now }.forEach { person ->
			val file = Profiles.file(c, app.thelauncher.progress.ProgressOutbox.FILE, person.id)
			if (!app.thelauncher.progress.ProgressOutbox.waitingIn(file)) return@forEach
			val config = app.thelauncher.config.LauncherConfig(c, person.id)
			synchronized(others) {
				others.getOrPut(person.id) {
					app.thelauncher.diag.Diagnostics.count("profile_outbox_late")
					app.thelauncher.progress.ProgressOutbox(
						file,
						listOf(app.thelauncher.progress.SimklAccount(Profiles.prefs(c, "simkl", person.id), config).progress, app.thelauncher.progress.MdbListProgress(config)),
					)
				}
			}.flush()
		}
	}

	/** They are being removed: what was still to be sent as theirs isn't any more. */
	fun forgetOther(profile: String) { synchronized(others) { others.remove(profile) }?.clear() }

	/** Until everything of this person is on the storage; nothing new begins that must not be cut off. */
	internal suspend fun settle() {
		history?.settle()
		outbox?.settle()
		preparer?.settle()
		spotify?.close()
	}

	/**
	 * "Sign out and clear", for the person whose turn it is: the account, what was watched, and the stream addons, whose addresses can
	 * hold the same account's key.
	 */
	fun clearPlayer(context: Context) {
		preparer(context).clear()
		torBox(context).signOut()
		streamFinder(context).forget()
		history(context).clear()
		outbox(context).clear()
		val config = app.thelauncher.config.LauncherConfig(context.applicationContext)
		config.set("stream_addons", "")
		// Also those that only rest.
		val sources = app.thelauncher.settings.SourceList.read(config::text)
		config.put(sources.copy(resting = sources.resting.filter { app.thelauncher.settings.SourceList.FILMS !in it.gives }).changes(sources))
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
