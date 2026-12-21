package app.thelauncher.hero

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.thelauncher.icons.IconDatabase
import timber.log.Timber

/** Hero without Nuvio: "Trailer" searches YouTube for the title's trailer. */
object Trailers {
	fun nuvioInstalled(context: Context): Boolean =
		runCatching { context.packageManager.getApplicationInfo(IconDatabase.NUVIO, 0).enabled }.getOrDefault(false)

	fun open(context: Context, item: HeroItem) {
		val query = listOfNotNull(item.title, item.year, "trailer").joinToString(" ")
		val uri = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query))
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
