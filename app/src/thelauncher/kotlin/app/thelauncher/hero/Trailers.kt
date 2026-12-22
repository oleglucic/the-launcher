package app.thelauncher.hero

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.thelauncher.icons.IconDatabase
import timber.log.Timber

/** Trailers on YouTube: the exact one when its [open] video id is known, else a search for it. */
object Trailers {
	fun nuvioInstalled(context: Context): Boolean =
		runCatching { context.packageManager.getApplicationInfo(IconDatabase.NUVIO, 0).enabled }.getOrDefault(false)

	fun open(context: Context, item: HeroItem, video: String? = null) {
		val query = listOfNotNull(item.title, item.year, "trailer").joinToString(" ")
		val uri = Uri.parse(if (video != null) "https://www.youtube.com/watch?v=" + Uri.encode(video) else "https://www.youtube.com/results?search_query=" + Uri.encode(query))
		val pm = context.packageManager
		// TizenTube first (it's YouTube on these TVs), then the stock app, then anything that opens it.
		val intent = listOf(IconDatabase.TIZENTUBE, IconDatabase.STOCK_YOUTUBE, null)
			.map { pkg -> Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { pkg?.let(::setPackage) } }
			.firstOrNull { it.resolveActivity(pm) != null }
		app.thelauncher.diag.Diagnostics.count("hero_trailer")
		runCatching { context.startActivity(intent ?: return Timber.w("Nothing opens YouTube links")) }
			.onFailure { Timber.w(it, "Can't open the trailer") }
	}
}
