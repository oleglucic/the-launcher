package app.thelauncher.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import app.thelauncher.designsystem.L10n
import app.thelauncher.stream.Badges
import app.thelauncher.stream.Lang
import nl.ndat.tvlauncher.R
import java.util.Locale

/** One line in the audio or subtitle list: the language, and only what tells it from the others. */
class TrackChoice(val name: String, val badges: List<String>, val language: String?, val group: Tracks.Group, val index: Int, val playable: Boolean) {
	val selected: Boolean get() = group.isTrackSelected(index)
}

@OptIn(UnstableApi::class)
object TrackNames {
	private val COMMENTARY = Regex("comment(?:ary|s)", RegexOption.IGNORE_CASE)
	private val DESCRIBED = Regex("descri(?:ptive|ption|bed)", RegexOption.IGNORE_CASE)
	private val SDH = Regex("\\b(?:sdh|cc|hearing|hoh)\\b", RegexOption.IGNORE_CASE)
	private val FORCED = Regex("\\bforced\\b", RegexOption.IGNORE_CASE)

	fun forced(f: Format): Boolean = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || f.label?.let(FORCED::containsMatchIn) == true

	/** Which of a language's subtitles to take by itself, lowest first: dialogue, dialogue with sounds, commentary, single lines. */
	fun rank(f: Format): Int = when {
		forced(f) -> FORCED_RANK
		f.roleFlags and C.ROLE_FLAG_COMMENTARY != 0 || COMMENTARY.containsMatchIn(f.label.orEmpty()) -> 2
		f.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0 || SDH.containsMatchIn(f.label.orEmpty()) -> 1
		else -> 0
	}
	const val FORCED_RANK = 3

	fun list(tracks: Tracks, type: Int): List<TrackChoice> {
		val all = tracks.groups.filter { it.type == type }.flatMap { g ->
			(0 until g.length).map { i ->
				val f = g.getTrackFormat(i)
				TrackChoice(name(f, type), if (type == C.TRACK_TYPE_AUDIO) Badges.sound(f) else emptyList(), Lang.of(f.language), g, i, g.isTrackSupported(i))
			}
		}
		// What this TV can't play is only worth a line when the language has nothing else.
		val shown = all.filter { t -> t.playable || all.none { it.playable && it.name == t.name } }
		val seen = HashMap<String, Int>()
		return shown.map { t ->
			val count = seen.merge(t.name + t.badges, 1, Int::plus)!!
			if (count == 1) t else TrackChoice("${t.name} $count", t.badges, t.language, t.group, t.index, t.playable)
		}
	}

	private fun name(f: Format, type: Int): String {
		val language = Lang.name(f.language) ?: L10n.tr(R.string.player_unknown)
		// "Spanish (Mexico)", "Portuguese (Brazil)": really another version.
		val country = f.language?.let { Locale.forLanguageTag(it) }?.takeIf { it.country.length in 2..3 }
			?.getDisplayCountry(if (L10n.serbian) Locale.forLanguageTag("sr-Latn") else Locale.ENGLISH)?.takeIf { it.isNotBlank() }
		val label = f.label.orEmpty()
		val kind = when {
			f.roleFlags and C.ROLE_FLAG_COMMENTARY != 0 || COMMENTARY.containsMatchIn(label) -> L10n.tr(R.string.track_commentary)
			type == C.TRACK_TYPE_AUDIO && (f.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0 || DESCRIBED.containsMatchIn(label)) -> L10n.tr(R.string.track_described)
			type == C.TRACK_TYPE_TEXT && forced(f) -> L10n.tr(R.string.track_forced)
			type == C.TRACK_TYPE_TEXT && (f.roleFlags and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0 || SDH.containsMatchIn(label)) -> "SDH"
			else -> null
		}
		val extra = listOfNotNull(country, kind)
		return if (extra.isEmpty()) language else "$language (${extra.joinToString(", ")})"
	}
}
