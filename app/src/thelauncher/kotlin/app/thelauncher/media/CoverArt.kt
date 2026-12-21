package app.thelauncher.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import app.thelauncher.diag.Diagnostics
import app.thelauncher.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import timber.log.Timber
import java.net.URLEncoder

/**
 * The cover for what's playing, for Home's now-playing view and the music screensaver.
 *
 * Spotify's TV app often sends the title first and the picture a moment later, sometimes only a
 * link (art URI), sometimes a tiny thumbnail, sometimes nothing. In order:
 * 1. the session's picture when it's big enough (≥ 160 px);
 * 2. the session's art link (https or content://);
 * 3. Spotify's Web API (when this TV is connected to Spotify): the current track's album image;
 * 4. a public, keyless lookup by artist + title: Deezer, then iTunes (only artist and title are
 *    sent, nothing about the TV or account);
 * 5. the session's small picture, if any.
 * Cached per track (last 30). Reports count where covers came from (cover_src:*).
 */
object CoverArt {
	data class Cover(val bitmap: Bitmap?, val source: String)

	private val cache = LruCache<String, Cover>(30)
	private const val GOOD_PX = 160
	private const val SIZE_PX = 400

	fun key(title: String, artist: String?) = "$title|${artist.orEmpty()}"

	/** Already found for this track (no work), else null. */
	fun cached(title: String, artist: String?): Cover? = cache.get(key(title, artist))

	suspend fun resolve(context: Context, music: NowPlaying.Music): Cover {
		val key = key(music.title, music.artist)
		cache.get(key)?.let { if (it.bitmap != null) return it }
		val session = music.art
		val cover = when {
			session != null && minOf(session.width, session.height) >= GOOD_PX -> Cover(session, "session")
			else -> music.artUri?.let { uri -> load(context, uri)?.let { Cover(it, "session_uri") } }
				?: spotifyApi(context, music.title)?.let { url -> load(context, url)?.let { Cover(it, "spotify_api") } }
				?: lookup(music.title, music.artist)?.let { (url, src) -> load(context, url)?.let { Cover(it, src) } }
				?: Cover(session, if (session != null) "session_small" else "none")
		}
		Diagnostics.count("cover_src:${cover.source}")
		// Don't remember "nothing": the picture may still arrive from the session.
		if (cover.bitmap != null) cache.put(key, cover)
		return cover
	}

	private suspend fun load(context: Context, data: String): Bitmap? = runCatching {
		val request = coil.request.ImageRequest.Builder(context).data(data).size(SIZE_PX).allowHardware(false).build()
		val result = app.thelauncher.images.Images.loader(context).execute(request)
		((result as? coil.request.SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
	}.onFailure { Timber.w(it, "Cover load failed") }.getOrNull()

	private suspend fun spotifyApi(context: Context, title: String): String? = runCatching {
		app.thelauncher.home.Repos.spotify(context.applicationContext).currentArtUrl(title)
	}.getOrNull()

	/** Deezer, then iTunes: public search APIs, no key. Returns (image URL, source). */
	private suspend fun lookup(title: String, artist: String?): Pair<String, String>? = withContext(Dispatchers.IO) {
		val clean = title.replace(Regex("""\s*[(\[].*?(remaster|version|edit|live|mono|stereo|feat\.?).*?[)\]]""", RegexOption.IGNORE_CASE), "").trim()
		runCatching {
			val q = enc(if (artist != null) "artist:\"$artist\" track:\"$clean\"" else clean)
			val root = Http.json.parseToJsonElement(Http.get("https://api.deezer.com/search?q=$q&limit=1", timeoutMs = 8_000)) as? JsonObject
			val album = ((root?.get("data") as? JsonArray)?.firstOrNull() as? JsonObject)?.get("album") as? JsonObject
			album?.str("cover_big")?.let { it to "deezer" }
		}.onFailure { Timber.w(it, "Deezer cover lookup failed") }.getOrNull()
			?: runCatching {
				val term = enc(listOfNotNull(artist, clean).joinToString(" "))
				val root = Http.json.parseToJsonElement(Http.get("https://itunes.apple.com/search?term=$term&entity=song&limit=1", timeoutMs = 8_000)) as? JsonObject
				val hit = (root?.get("results") as? JsonArray)?.firstOrNull() as? JsonObject
				hit?.str("artworkUrl100")?.replace("100x100bb", "600x600bb")?.let { it to "itunes" }
			}.onFailure { Timber.w(it, "iTunes cover lookup failed") }.getOrNull()
	}

	private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
	private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
