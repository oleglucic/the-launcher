package app.thelauncher.stream

/** What a release name says about itself. Names are free text: unknown stays unknown, never guessed. */
@kotlinx.serialization.Serializable
data class Release(
	val height: Int?,
	val codec: String?, // hevc, avc, av1
	val hdr: Boolean,
	/** Dolby Vision with no HDR10 layer to fall back to: wrong colours without a Dolby Vision TV. */
	val dolbyVisionOnly: Boolean,
	val dolbyVision: Boolean,
	val atmos: Boolean,
	/** "5.1" or "7.1", when the name says so. */
	val channels: String?,
	val tenBit: Boolean,
	/** Sound the name mentions: aac, ac3, eac3, dts, truehd, opus, flac. */
	val audio: Set<String>,
	val source: Int, // 0 unknown … 5 remux
	val junk: Boolean,
	/** Not the film as released: a scan of a cinema print, open matte, LaserDisc, a fan edit. */
	val unusual: Boolean,
	/** Languages the name gives for the sound; empty when it says nothing (then it's the original). */
	val languages: Set<String>,
	val seeders: Int?,
	val size: Long?,
	/** Read from the file itself, not from a name: what isn't mentioned isn't there. */
	val known: Boolean = false,
	/** Which cut the name says it is: extended, director, final or uncut; null: the usual one, or it doesn't say. */
	val cut: String? = null,
	/** Real length, when someone has read it from the file. */
	val minutes: Int? = null,
	/** Of the group that made it: 1 careful, -1 poor, 0 not known. */
	val repute: Int = 0,
) {
	/**
	 * A longer cut than the one [usual] minutes long. The real length decides when it's known: a "Final Cut"
	 * can be as long as the first one. Without it the name does.
	 */
	fun longer(usual: Int?): Boolean = when {
		minutes != null && usual != null && usual > 0 -> isLonger(minutes, usual)
		else -> cut != null
	}

	/** What to call this cut in a list; null for the usual one. */
	fun cutName(usual: Int?): String? = if (longer(usual)) cut ?: "extended" else cut.takeIf { it == "director" || it == "final" }

	/** The same release described elsewhere: fills in only what this one doesn't say. */
	fun with(other: Release): Release = copy(
		height = height ?: other.height,
		codec = codec ?: other.codec,
		hdr = hdr || other.hdr,
		// One of them names an HDR10 layer: then it's there.
		dolbyVisionOnly = if (dolbyVision && other.dolbyVision) dolbyVisionOnly && other.dolbyVisionOnly else (dolbyVisionOnly || other.dolbyVisionOnly) && !(if (dolbyVision) other.hdr else hdr),
		dolbyVision = dolbyVision || other.dolbyVision,
		atmos = atmos || other.atmos,
		channels = channels ?: other.channels,
		tenBit = tenBit || other.tenBit,
		audio = audio.ifEmpty { other.audio },
		source = if (source == 0) other.source else source,
		junk = junk || other.junk,
		unusual = unusual || other.unusual,
		languages = languages.ifEmpty { other.languages },
		seeders = listOfNotNull(seeders, other.seeders).maxOrNull(),
		size = size ?: other.size,
		cut = cut ?: other.cut,
		minutes = minutes ?: other.minutes,
		repute = if (repute == 0) other.repute else repute,
	)

	companion object {
		/** More than different credits or rounding make. */
		fun isLonger(minutes: Int, usual: Int): Boolean = minutes - usual > maxOf(4, usual * 3 / 100)

		private fun word(p: String) = Regex("(?<![a-z0-9])(?:$p)(?![a-z0-9])", RegexOption.IGNORE_CASE)

		private val UHD = word("2160p|4k|uhd")
		private val P2160 = word("2160p")
		private val QHD = word("1440p")
		private val SMALL = word("(?:2[0-9]{2}|3[0-9]{2})p")
		private val FHD = word("1080[pi]")
		private val HD = word("720p")
		private val SD = word("(?:480|576|540|360)[pi]|sd|dvdrip|dvd")
		private val HEVC = word("x265|h\\.?265|hevc")
		private val AVC = word("x264|h\\.?264|avc")
		private val AV1 = word("av1")
		private val DV = word("dv|dovi|dolby\\W?vision")
		private val HDR = word("hdr|hdr10\\+?|hdr10plus|hlg")
		private val TEN = word("10\\W?bits?|hi10p?")
		private val CAM = word("cam|camrip|hdcam|telesync|hdts|ts|telecine|hdtc|tc|scr|screener|dvdscr|bdscr|workprint|r5")
		private val THREE_D = word("3d|h-?sbs|half-?sbs|h-?ou|half-?ou")
		private val UPSCALE = word("upscaled?|ai\\W?(?:enhanced|upscaled?)|topaz|rife")
		/** Talked over, or not the film at all. */
		private val JOKE = word("rifftrax|riff\\W?trax|bonus(?:\\W?disc)?|featurettes?")
		private val UNUSUAL = word("(?:16|35|70)\\W?mm|open\\W?matte|laser\\W?disc|ld\\W?rip|fan\\W?(?:edit|res|restoration)|grindhouse|hybrid\\W?rip|regraded?|colou?rized")
		private val USUAL_CUT = word("theatrical(?:\\W?(?:cut|edition|version|release))?")
		/** These stand before the year too ("Aliens Directors Cut 1986"), so the whole name is read. */
		private val CUTS = listOf(
			"director" to word("director\\W?s?\\W?(?:cut|edition|version)"),
			"final" to word("final\\W?cut"),
			"extended" to word("(?:extended|ultimate|special|assembly|rogue)\\W?(?:cut|edition|version)s?|redux|extended(?=\\W{1,2}(?:19|20)\\d{2})"),
			"uncut" to word("(?:uncut|unrated)\\W?(?:cut|edition|version)"),
		)
		/** One word alone can be part of a title ("Uncut Gems"): only after the year. */
		private val SHORT_CUTS = listOf("director" to word("dc"), "extended" to word("extended|extendid[ao]|ext|ee|ec"), "uncut" to word("uncut|unrated"))
		private val REMUX = word("(?:bd)?remux")
		private val BLURAY = word("blu\\W?ray|bdrip|brrip")
		private val WEBDL = word("web\\W?dl|web")
		private val WEBRIP = word("web\\W?rip")
		private val HDTV = word("hdtv|pdtv")
		private val ATMOS = word("atmos|ddpa\\d?(?:\\.\\d)?")
		private val CHANNELS = Regex("(?<!\\d)([57])[. ]1(?!\\d)")
		private val AUDIO = listOf(
			"truehd" to word("true\\W?hd"),
			"dts" to word("dts(?:\\W?(?:hd|x|es|ma))*"),
			"eac3" to word("e\\W?ac\\W?3|ddp(?:a)?(?:\\d(?:\\.\\d)?)?|dd\\+(?:\\d(?:\\.\\d)?)?|dolby digital plus"),
			"ac3" to word("ac\\W?3|dd(?:\\d(?:\\.\\d)?)?"),
			"aac" to word("aac(?:\\d(?:\\.\\d)?)?"),
			"opus" to word("opus"),
			"flac" to word("flac(?:\\d(?:\\.\\d)?)?"),
		)
		/** Several languages in one file: the wanted one is probably there. */
		private val MULTI = word("multi|dual(?:\\W?audio)?")
		private val LANGUAGES = listOf(
			"en" to word("eng|english"), "it" to word("ita|italian"), "fr" to word("french|truefrench|vff|vfq|vf2|vfi"), "de" to word("german|ger|deu"),
			"es" to word("spanish|castellano|latino|esp"), "pt" to word("portuguese|dublado|pt-?br"), "ru" to word("russian|rus"), "uk" to word("ukrainian|ukr"),
			"pl" to word("polish|pldub|lektor"), "tr" to word("turkish|tur"), "hi" to word("hindi|hin"), "ta" to word("tamil"), "te" to word("telugu"),
			"cs" to word("czech|cze"), "hu" to word("hungarian|hun"), "ja" to word("japanese|jpn"), "ko" to word("korean|kor"), "zh" to word("chinese|chi|mandarin"),
			"sr" to word("serbian|srp"), "hr" to word("croatian|hrv"),
		)
		private val SEEDERS = Regex("(?:\\x{1F464}|\\x{1F465}|\\x{1F331}|seed(?:er)?s?\\s*:?)\\s*(\\d{1,6})", RegexOption.IGNORE_CASE)
		private val SIZE = Regex("(\\d+(?:[.,]\\d+)?)\\s*(GB|GiB|MB|MiB)(?![a-z])", RegexOption.IGNORE_CASE)

		/**
		 * [name] is the file or release name; [details] is the addon's own text around it, used only
		 * for numbers and quality (never for junk: a film may be called "The Cam").
		 */
		fun parse(name: String, details: String = "", size: Long? = null): Release {
			// A title can contain these words ("TS", "Web"): only what follows the year, episode or quality counts.
			// The ending goes first: ".ts" is a file type, "TS" is a cinema recording.
			val bare = name.replace(Files.VIDEO, "")
			val tagsAt = TAGS.find(bare)?.range?.first
			val tags = bare.substring(tagsAt ?: 0)
			val all = "$tags\n$details"
			val dv = DV in all
			val hdr = HDR in all
			return Release(
				height = heightOf(tags) ?: heightOf(details),
				codec = when { HEVC in all -> "hevc"; AV1 in all -> "av1"; AVC in all -> "avc"; else -> null },
				hdr = hdr || dv,
				dolbyVisionOnly = dv && !hdr,
				dolbyVision = dv,
				atmos = ATMOS in all,
				channels = CHANNELS.find(all)?.let { "${it.groupValues[1]}.1" },
				tenBit = TEN in all || hdr || dv,
				audio = AUDIO.filter { it.second in all }.map { it.first }.toSet(),
				source = when { REMUX in all -> 5; WEBDL in tags && WEBRIP !in tags -> 4; BLURAY in all -> 4; WEBRIP in all -> 3; HDTV in all -> 2; else -> 0 },
				junk = CAM in tags || THREE_D in tags || UPSCALE in tags || JOKE in tags,
				unusual = UNUSUAL in tags,
				languages = if (MULTI in tags) emptySet() else LANGUAGES.filter { it.second in tags }.map { it.first }.toSet(),
				seeders = SEEDERS.find(details)?.groupValues?.get(1)?.toIntOrNull(),
				cut = if (USUAL_CUT in bare) null else (CUTS.firstOrNull { it.second in bare } ?: SHORT_CUTS.firstOrNull { tagsAt != null && it.second in tags })?.first,
				repute = ReleaseGroups.repute(bare),
				size = size ?: SIZE.find(details)?.let { m ->
					val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@let null
					(n * if (m.groupValues[2].startsWith("G", true)) 1_073_741_824.0 else 1_048_576.0).toLong()
				},
			)
		}

		/** "1080p UHD BluRay" is 1080p made from the 4K disc: a number in lines beats the word. */
		private fun heightOf(text: String): Int? = when {
			P2160 in text -> 2160
			QHD in text -> 1440
			FHD in text -> 1080
			HD in text -> 720
			SMALL in text -> 360
			UHD in text -> 2160
			SD in text -> 480
			else -> null
		}

		private val TAGS = Regex("(?<![a-z0-9])(?:s\\d{1,2}(?:e\\d{1,3})?|(?:2160|1080|720|480)[pi])(?![a-z0-9])|(?<=[ ._(\\[])(?:19|20)\\d{2}(?=[ ._)\\]])", RegexOption.IGNORE_CASE)
	}
}

/** Finds the right video inside a release. */
object Files {
	internal val VIDEO = Regex("\\.(?:mkv|mp4|m4v|avi|ts|m2ts|webm|mov|wmv)$", RegexOption.IGNORE_CASE)
	private val EXTRA = Regex("(?<![a-z])(?:sample|trailer|featurette|extras?|bonus)(?![a-z])", RegexOption.IGNORE_CASE)

	/** For an episode, null when the release doesn't clearly hold it: never play the wrong one. */
	fun pick(files: List<RemoteFile>, season: Int?, episode: Int?, wanted: String?): RemoteFile? {
		val videos = files.filter { VIDEO.containsMatchIn(it.name) && !EXTRA.containsMatchIn(it.name.substringAfterLast('/')) }
		if (wanted != null) videos.firstOrNull { it.name.substringAfterLast('/').equals(wanted.substringAfterLast('/'), ignoreCase = true) }?.let { return it }
		if (season == null || episode == null) return videos.maxByOrNull { it.size }
		val named = videos.map { it to episodeOf(it.name.substringAfterLast('/')) }
		named.filter { it.second == season to episode }.maxByOrNull { it.first.size }?.let { return it.first }
		return named.singleOrNull()?.takeIf { it.second == null }?.first
	}

	private val EPISODE = Regex("(?<![a-z0-9])s(\\d{1,2})[ ._-]*e(\\d{1,3})(?!\\d)|(?<!\\d)(\\d{1,2})x(\\d{2,3})(?!\\d)", RegexOption.IGNORE_CASE)

	fun episodeOf(name: String): Pair<Int, Int>? = EPISODE.find(name)?.groupValues?.let { g ->
		val s = g[1].ifEmpty { g[3] }.toIntOrNull() ?: return null
		val e = g[2].ifEmpty { g[4] }.toIntOrNull() ?: return null
		s to e
	}
}
