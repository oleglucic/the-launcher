package app.thelauncher.stream

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/**
 * Reads the answer of a Torznab service (the common format of release search services, Prowlarr
 * and Jackett): names, sizes and release ids, no links to play.
 */
object Torznab {
	/** Told apart by the address: a Stremio addon's always ends in manifest.json. */
	fun isAddress(url: String): Boolean = !url.contains("/manifest.json") && url.substringBefore('?').trimEnd('/').endsWith("/api")

	fun address(url: String, title: Title): String {
		val query = if (title.season != null) "t=tvsearch&imdbid=${title.imdb}&season=${title.season}&ep=${title.episode}" else "t=movie&imdbid=${title.imdb}"
		return with(url, query)
	}

	/** What the service says about itself. */
	fun capabilities(url: String): String = with(url, "t=caps")

	private val SERVER = Regex("<server\\b[^>]*?\\btitle=\"([^\"]{1,80})\"")
	fun serverName(xml: String): String? = SERVER.find(xml)?.groupValues?.get(1)?.trim()?.ifEmpty { null }

	/** Keeps the user's own parameters (the key). */
	private fun with(url: String, query: String): String {
		val base = url.substringBefore('?').trimEnd('/')
		val own = url.substringAfter('?', "").split('&').filter { it.isNotEmpty() && it.substringBefore('=') !in listOf("t", "imdbid", "season", "ep", "q") }
		return "$base?" + (own + query).joinToString("&")
	}

	/** Only what says it is [imdb]: some services answer an unknown id with anything they have. */
	fun read(xml: String, imdb: String): List<Candidate> {
		val out = ArrayList<Candidate>()
		SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(xml)), object : DefaultHandler() {
			private var item: HashMap<String, String>? = null
			private val text = StringBuilder()

			// Nothing outside the answer itself is ever read.
			override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

			override fun startElement(uri: String?, local: String?, full: String?, a: Attributes) {
				val name = full.orEmpty().ifEmpty { local.orEmpty() } // which one is filled differs between readers
				text.setLength(0)
				if (name == "item") item = HashMap()
				if (name.substringAfter(':') == "attr") a.getValue("name")?.let { key -> item?.putIfAbsent("@" + key.lowercase(), a.getValue("value").orEmpty()) }
			}

			override fun characters(ch: CharArray, start: Int, length: Int) { text.append(ch, start, length) }

			override fun endElement(uri: String?, local: String?, full: String?) {
				val name = full.orEmpty().ifEmpty { local.orEmpty() }
				val now = item ?: return
				if (name == "item") { candidate(now, imdb)?.let(out::add); item = null } else if (name == "title" || name == "size") now[name] = text.toString().trim()
			}
		})
		return out
	}

	private val MAGNET = Regex("btih:([0-9a-fA-F]{40})")

	private fun candidate(item: Map<String, String>, imdb: String): Candidate? {
		val same = (item["@imdb"] ?: item["@imdbid"])?.removePrefix("tt")?.toLongOrNull() == imdb.removePrefix("tt").toLongOrNull()
		if (!same) return null
		val hash = item["@infohash"]?.takeIf { TorBox.HASH.matches(it) } ?: item["@magneturl"]?.let { MAGNET.find(it) }?.groupValues?.get(1) ?: return null
		val name = item["title"]?.takeIf { it.isNotBlank() } ?: return null
		val size = (item["size"] ?: item["@size"])?.toLongOrNull()?.takeIf { it > 0 }
		return Candidate(hash.lowercase(), null, name, null, Release.parse(name, item["@seeders"]?.let { "seeders: $it" }.orEmpty(), size))
	}
}
