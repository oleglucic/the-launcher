package app.thelauncher.sources

import app.thelauncher.diag.Diagnostics
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import timber.log.Timber

/**
 * Streaming apps the hero knows: which packages are the app, which TMDB watch-provider ids
 * (JustWatch data) mean "it's on this service", and the matching list in the public
 * "Streaming Catalogs" Stremio addon (trending per service, no key).
 *
 * Only services whose app is installed on this TV are used: "Popular on Netflix" slides and the
 * "Watch on Netflix" button never point at an app the TV doesn't have.
 */
object StreamingServices {
	data class Service(
		val name: String,
		/** Streaming Catalogs addon catalog id (nfx, hbm, …); null = no public list. */
		val catalog: String?,
		val packages: List<String>,
		val tmdbProviders: Set<Int>,
	)

	/** Public, keyless: trending titles per service (pw.ers.netflix-catalog). */
	const val CATALOGS_ADDON = "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club"

	val ALL = listOf(
		Service("Netflix", "nfx", listOf("com.netflix.ninja", "com.netflix.mediaclient"), setOf(8, 1796)),
		Service("HBO Max", "hbm", listOf("com.wbd.stream", "com.hbo.hbonow"), setOf(384, 1899)),
		Service("Disney+", "dnp", listOf("com.disney.disneyplus"), setOf(337)),
		Service("Prime Video", "amp", listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"), setOf(9, 119)),
		Service("Apple TV", "atp", listOf("com.apple.atve.androidtv.appletv"), setOf(350)),
		Service("Paramount+", null, listOf("com.cbs.ott"), setOf(531)),
		Service("SkyShowtime", null, listOf("com.skyshowtime.skyshowtime.google"), setOf(1773)),
		Service("MUBI", null, listOf("com.mubi"), setOf(11)),
		Service("Crunchyroll", null, listOf("com.crunchyroll.crunchyroid"), setOf(283)),
	)

	/** Installed services with the package that's actually on this TV. */
	fun installed(context: Context): List<Pair<Service, String>> {
		val pm = context.packageManager
		return ALL.mapNotNull { s -> s.packages.firstOrNull { pm.isInstalled(it) }?.let { s to it } }
	}

	/**
	 * Opens [title] in the service's app: its own search when the app accepts a search intent,
	 * else the app's start screen (titles have no public deep links per service).
	 */
	fun open(context: Context, packageName: String, title: String) {
		val search = Intent(Intent.ACTION_SEARCH).setPackage(packageName).putExtra(SearchManager.QUERY, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		val launch = context.packageManager.getLeanbackLaunchIntentForPackage(packageName)
			?: context.packageManager.getLaunchIntentForPackage(packageName)
		val searchable = search.resolveActivity(context.packageManager) != null
		val intent = if (searchable) search else launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		val appName = nameOf(packageName) ?: packageName
		// How "Watch on" landed per app: search (title found by the app) or just the app opened.
		Diagnostics.count("watch_on_open:" + (if (searchable) "search" else "launch") + ":" + appName)
		runCatching { context.startActivity(intent ?: error("No launch intent")) }.recoverCatching {
			Diagnostics.count("watch_on_fallback:$appName")
			context.startActivity(launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: error("No launch intent"))
		}.onFailure { Diagnostics.count("watch_on_fail:$appName"); Timber.w(it, "Couldn't open %s", packageName) }
	}

	fun nameOf(packageName: String?): String? = ALL.firstOrNull { packageName in it.packages }?.name

	/** TV's country for TMDB watch providers (JustWatch data is per country). */
	fun region(): String = java.util.Locale.getDefault().country.takeIf { it.length == 2 } ?: "US"

	/** Installed and not disabled (a debloated TV keeps disabled apps around: family TV's Netflix). */
	private fun PackageManager.isInstalled(pkg: String) = runCatching { getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)
}
