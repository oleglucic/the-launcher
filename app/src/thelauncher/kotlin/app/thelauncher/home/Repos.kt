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
