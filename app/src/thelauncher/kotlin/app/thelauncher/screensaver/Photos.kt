package app.thelauncher.screensaver

import android.content.Context
import android.text.Html
import app.thelauncher.config.LauncherConfig
import app.thelauncher.net.Http
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.io.File
import java.net.URLEncoder
import java.time.LocalDate

/** One screensaver photo: a ~1920 px landscape image, where it is, and who took it. */
@Serializable
data class Photo(
	val url: String,
	val caption: String,
	val credit: String? = null,
	val source: String,
	/** Unsplash only: their guidelines ask apps to ping this when a photo is shown. */
	val trackUrl: String? = null,
)

/**
 * Photo sources for the screensaver, each a toggle on the phone page. All free; only Unsplash needs
 * the user's own key. Lists are cached on disk and refreshed at most every 12 hours, and only
 * while the screensaver runs, so a disabled screensaver fetches nothing.
 */
class PhotoRepository(private val context: Context) {
	private val file = File(context.filesDir, "screensaver_photos_v2.json")
	private val serializer = ListSerializer(Photo.serializer())

	suspend fun cached(): List<Photo> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
		runCatching { Http.json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())
	}

	suspend fun refreshIfStale(): List<Photo>? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { refreshIfStaleImpl() }

	private suspend fun refreshIfStaleImpl(): List<Photo>? {
		val config = LauncherConfig(context)
		// Stale after 12 h, or when the chosen sources changed since the last attempt. A source that
		// failed (Reddit 403, an outage) waits for the next 12 h like the rest, instead of forcing a
		// full refetch on every screensaver start.
		val wanted = config.screensaverSources.filter { it != UNSPLASH || config.unsplashKey != null }.sorted().joinToString(",")
		val attempts = context.getSharedPreferences("screensaver_photos", Context.MODE_PRIVATE)
		val stale = !file.exists() || System.currentTimeMillis() - attempts.getLong("attempt_at", 0L) > TTL_MS ||
			attempts.getString("attempt_sources", null) != wanted
		if (stale) attempts.edit().putLong("attempt_at", System.currentTimeMillis()).putString("attempt_sources", wanted).apply()
		if (!stale) return null
		val photos = fetchAll(config)
		if (photos.isNotEmpty()) file.writeText(Http.json.encodeToString(serializer, photos))
		return photos
	}

	private suspend fun fetchAll(config: LauncherConfig): List<Photo> = coroutineScope {
		val jobs = config.screensaverSources.map { source ->
			async {
				runCatching {
					when (source) {
						BING -> bing()
						REDDIT -> reddit("EarthPorn") + reddit("CityPorn")
						WIKIMEDIA -> wikimedia()
						UNSPLASH -> config.unsplashKey?.let { unsplash(it) }.orEmpty()
						else -> emptyList()
					}
				}.onFailure { Timber.w(it, "Screensaver photos from %s failed", source) }.getOrDefault(emptyList())
			}
		}
		// Interleave the sources so one never dominates a run of slides.
		val lists = jobs.map { it.await().shuffled() }
		buildList { for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) lists.forEach { l -> l.getOrNull(i)?.let(::add) } }
	}

	/**
	 * Bing's photos of the day: the last 16 days from Bing, plus two random past years from the
	 * community Bing Wallpaper Archive (bing.npanuhin.me, ~365 photos per year since 2010), so the
	 * pool is ~750 photos and changes every refresh.
	 */
	private suspend fun bing(): List<Photo> = (bingRecent() + runCatching { bingArchive() }.onFailure { Timber.w(it, "Bing archive failed") }.getOrDefault(emptyList()))
		.distinctBy { it.url }

	private suspend fun bingArchive(): List<Photo> = coroutineScope {
		val years = (2016..LocalDate.now().year).shuffled().take(2)
		years.map { year ->
			async {
				runCatching {
					(Http.json.parseToJsonElement(Http.get("https://bing.npanuhin.me/US/en.$year.json", timeoutMs = 15_000)) as? JsonArray).orEmpty().mapNotNull { e ->
						val o = e.jsonObject
						val uhd = o.str("bing_url") ?: return@mapNotNull null
						Photo(
							url = uhd.replace("_UHD.jpg", "_1920x1080.jpg"),
							caption = o.str("title") ?: return@mapNotNull null,
							credit = bingCredit(o.str("copyright")),
							source = BING,
						)
					}
				}.getOrDefault(emptyList())
			}
		}.flatMap { it.await() }
	}

	private suspend fun bingRecent(): List<Photo> = listOf(0, 8).flatMap { idx ->
		val root = Http.json.parseToJsonElement(Http.get("https://www.bing.com/HPImageArchive.aspx?format=js&idx=$idx&n=8&mkt=en-US")).jsonObject
		root["images"]?.jsonArray.orEmpty().mapNotNull { e ->
			val o = e.jsonObject
			val base = o.str("urlbase") ?: return@mapNotNull null
			val copyright = o.str("copyright").orEmpty()
			val place = copyright.substringBefore(" (©").trim().ifEmpty { o.str("title").orEmpty() }
			val credit = bingCredit(copyright.substringAfter("(", "").substringBeforeLast(")"))
			Photo("https://www.bing.com${base}_1920x1080.jpg", place, credit, BING)
		}
	}.distinctBy { it.url }

	/** Reddit's top landscape posts of the week, as Projectivy users like; previews sized ~1920 px. */
	private suspend fun reddit(sub: String): List<Photo> {
		val root = Http.json.parseToJsonElement(
			Http.get("https://www.reddit.com/r/$sub/top.json?t=week&limit=40&raw_json=1", headers = mapOf("User-Agent" to "android:app.thelauncher.tv:v1 (screensaver)")),
		).jsonObject
		return root["data"]?.jsonObject?.get("children")?.jsonArray.orEmpty().mapNotNull { child ->
			val d = child.jsonObject["data"]?.jsonObject ?: return@mapNotNull null
			if (d.str("post_hint") != "image" || d["over_18"]?.jsonPrimitive?.contentOrNull == "true") return@mapNotNull null
			val source = d["preview"]?.jsonObject?.get("images")?.jsonArray?.firstOrNull()?.jsonObject ?: return@mapNotNull null
			val full = source["source"]?.jsonObject ?: return@mapNotNull null
			val w = full.int("width") ?: 0
			val h = full.int("height") ?: 0
			if (w < 1600 || w < h * 1.3) return@mapNotNull null // landscape, big enough for the TV
			val sized = source["resolutions"]?.jsonArray?.map { it.jsonObject }?.lastOrNull { (it.int("width") ?: 0) in 1080..2200 }
			val url = (sized ?: full).str("url") ?: return@mapNotNull null
			Photo(url, cleanRedditTitle(d.str("title").orEmpty()), d.str("author")?.let { "u/$it on r/$sub" }, REDDIT)
		}
	}

	/** "Lofoten, Norway [OC] [4000x3000]" → "Lofoten, Norway". */
	private fun cleanRedditTitle(title: String) = title
		.replace(Regex("""\[[^\]]*]|\([^)]*\d{3,}\s*[x×]\s*\d{3,}[^)]*\)|\bOC\b"""), "")
		.replace(Regex("\\s{2,}"), " ")
		.trim(' ', '-', '|', ',', '.')

	/**
	 * Wikimedia Commons picture of the day, last 14 days, landscape only. One request at a time
	 * (14 at once got "too many requests"); on a 429 it stops and keeps the Wikimedia photos from
	 * the last refresh, so the pool never shrinks.
	 */
	private suspend fun wikimedia(): List<Photo> {
		val today = LocalDate.now()
		val fresh = mutableListOf<Photo>()
		for (back in 0L until 14L) {
			if (back > 0) kotlinx.coroutines.delay(400)
			val result = runCatching { wikimediaDay(today.minusDays(back)) }
			result.getOrNull()?.let(fresh::add)
			if (result.exceptionOrNull()?.message == "HTTP 429") {
				Timber.i("Wikimedia asked to slow down; keeping the last set")
				break
			}
		}
		val previous = cached().filter { it.source == WIKIMEDIA && it.url !in fresh.map { p -> p.url } }
		return (fresh + previous).take(14)
	}

	private suspend fun wikimediaDay(d: LocalDate): Photo? {
		val url = "https://api.wikimedia.org/feed/v1/wikipedia/en/featured/%d/%02d/%02d".format(d.year, d.monthValue, d.dayOfMonth)
		val image = Http.json.parseToJsonElement(Http.get(url)).jsonObject["image"]?.jsonObject ?: return null
		val original = image["image"]?.jsonObject ?: return null
		val w = original.int("width") ?: 0
		val h = original.int("height") ?: 0
		if (w < h * 1.3) return null
		val name = (image.str("title") ?: return null).removePrefix("File:")
		return Photo(
			url = "https://commons.wikimedia.org/wiki/Special:FilePath/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20") + "?width=1920",
			caption = plain(image["description"]?.jsonObject?.str("text")).take(120).ifEmpty { name.substringBeforeLast('.') },
			credit = plain(image["artist"]?.jsonObject?.str("text")).takeIf { it.isNotEmpty() }?.let { "$it, Wikimedia Commons" },
			source = WIKIMEDIA,
		)
	}

	/** Unsplash with the user's own key: landscape nature and city photos. */
	private suspend fun unsplash(key: String): List<Photo> {
		val text = Http.get(
			"https://api.unsplash.com/photos/random?count=30&orientation=landscape&query=landscape",
			headers = mapOf("Authorization" to "Client-ID $key", "Accept-Version" to "v1"),
		)
		return (Http.json.parseToJsonElement(text) as? JsonArray).orEmpty().mapNotNull { e ->
			val o = e.jsonObject
			val raw = o["urls"]?.jsonObject?.str("raw") ?: return@mapNotNull null
			// Prefer the place, then Unsplash's own generated description; the author's text only when
			// it's a clean description (no links, handles, "support me on PayPal"…).
			val place = o["location"]?.jsonObject?.str("name")
			val caption = place
				?: o.str("alt_description")?.replaceFirstChar { it.uppercase() }
				?: o.str("description")?.takeIf { isCleanCaption(it) }
				?: ""
			val author = o["user"]?.jsonObject?.str("name")
			Photo(
				url = "$raw&w=1920&q=80&fm=jpg&fit=max",
				caption = caption.take(120),
				credit = author?.let { "Photo by $it on Unsplash" },
				source = UNSPLASH,
				trackUrl = o["links"]?.jsonObject?.str("download_location"),
			)
		}
	}

	/** Unsplash asks apps to count a "download" when a photo is shown. Fire and forget. */
	suspend fun track(photo: Photo) {
		val url = photo.trackUrl ?: return
		val key = LauncherConfig(context).unsplashKey ?: return
		runCatching { Http.get(url, headers = mapOf("Authorization" to "Client-ID $key")) }
	}

	/** "© Tom Mackie/plainpicture" → "Tom Mackie · plainpicture" (photographer, then agency). */
	private fun bingCredit(raw: String?): String? {
		val s = raw?.replace("©", "")?.trim()?.trim(',', ' ')?.takeIf { it.isNotEmpty() } ?: return null
		val parts = s.split('/').map { it.trim() }.filter { it.isNotEmpty() }
		return when (parts.size) {
			0 -> null
			1 -> parts[0]
			else -> "${parts.dropLast(1).joinToString(" / ")} · ${parts.last()}"
		}
	}

	private val junk = Regex(
		"""https?://|www\.|@\w|\.com|paypal|patreon|ko-?fi|buy ?me|donat|support (me|my)|follow (me|my)|instagram|insta|tiktok|youtube|subscribe|my (shop|store|website|portfolio)|check out|link in|dm me|e-?mail|contact|available for|hire|thank you|thanks for""",
		RegexOption.IGNORE_CASE,
	)

	/** A user-written Unsplash description that reads like a caption (short, no promotion). */
	private fun isCleanCaption(text: String) = text.length in 3..120 && !junk.containsMatchIn(text) && text.count { it == '#' } == 0

	private fun JsonObject.str(name: String) = this[name]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
	private fun JsonObject.int(name: String) = this[name]?.jsonPrimitive?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }
	private fun plain(html: String?) = html?.let { Html.fromHtml(it, Html.FROM_HTML_MODE_COMPACT).toString().replace(Regex("\\s+"), " ").trim() }.orEmpty()
	private fun File.readTextOrEmpty() = runCatching { readText() }.getOrDefault("")

	companion object {
		const val BING = "bing"
		const val REDDIT = "reddit"
		const val WIKIMEDIA = "wikimedia"
		const val UNSPLASH = "unsplash"
		val ALL = listOf(BING, REDDIT, WIKIMEDIA, UNSPLASH)
		private const val TTL_MS = 12 * 60 * 60 * 1000L
	}
}
