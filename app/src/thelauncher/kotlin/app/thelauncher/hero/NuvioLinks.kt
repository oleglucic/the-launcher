package app.thelauncher.hero

import android.content.Intent
import android.net.Uri
import java.net.URLEncoder

/**
 * Links into Nuvio (from its source: DeepLinkParser and the Watch Next ProgramBuilder).
 *
 * - [details]: nuvio://meta?type=&id= opens the title's page.
 * - [play]: the same explicit intent Nuvio's own Watch Next uses (launchMode = "stream"):
 *   opens stream selection for a movie or a specific episode. Stremio video ids:
 *   movie = "tt…", episode = "tt…:season:episode".
 */
object NuvioLinks {
	private const val PACKAGE = "com.nuvio.tv"

	fun details(type: String, id: String): Intent =
		Intent(Intent.ACTION_VIEW, Uri.parse("nuvio://meta?type=${nuvioType(type)}&id=${URLEncoder.encode(id, "UTF-8")}"))
			.setPackage(PACKAGE)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

	fun play(
		type: String,
		id: String,
		title: String,
		season: Int? = null,
		episode: Int? = null,
		backdrop: String? = null,
		logo: String? = null,
	): Intent {
		val series = nuvioType(type) == "series"
		val s = if (series) season ?: 1 else null
		val e = if (series) episode ?: 1 else null
		return Intent(Intent.ACTION_VIEW)
			.setClassName(PACKAGE, "$PACKAGE.MainActivity")
			.putExtra("contentId", id)
			.putExtra("contentType", nuvioType(type))
			.putExtra("videoId", if (series) "$id:$s:$e" else id)
			.putExtra("name", title)
			.apply {
				backdrop?.let { putExtra("backdrop", it) }
				logo?.let { putExtra("logo", it) }
				s?.let { putExtra("season", it) }
				e?.let { putExtra("episode", it) }
			}
			.putExtra("launchMode", "stream")
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
	}

	private fun nuvioType(type: String) = if (type == "movie") "movie" else "series"
}
