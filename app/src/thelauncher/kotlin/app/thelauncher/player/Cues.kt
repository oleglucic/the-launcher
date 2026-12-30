package app.thelauncher.player

import android.graphics.Color
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.annotation.OptIn
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi

/** The finished cue in our own words: what is said, which letters lean, and where the file wants it. null: a picture. */
@OptIn(UnstableApi::class)
internal fun Cue.heard(): Heard? {
	val said = text ?: return null
	val leaning = BooleanArray(said.length)
	var coloured = false
	if (said is Spanned) {
		for (s in said.getSpans(0, said.length, StyleSpan::class.java)) {
			if (s.style and Typeface.ITALIC != 0) leaning.fill(true, said.getSpanStart(s).coerceAtLeast(0), said.getSpanEnd(s).coerceIn(0, said.length))
		}
		coloured = said.getSpans(0, said.length, ForegroundColorSpan::class.java).any { !Places.white(it.foregroundColor) }
	}
	val (top, place) = Places.of(line, lineType == Cue.LINE_TYPE_NUMBER, Places.by(lineAnchor), position, Places.by(positionAnchor))
	return Heard(said.toString(), leaning, top, place, coloured)
}

/** Whether a place in a file means anything: most only say "at the bottom, in the middle" in their own way. */
@OptIn(UnstableApi::class)
internal object Places {
	fun by(anchor: Int): Float = when (anchor) { Cue.ANCHOR_TYPE_MIDDLE -> 0.5f; Cue.ANCHOR_TYPE_END -> 1f; else -> 0f }

	/** Every subtitle maker has a white of their own. */
	fun white(color: Int): Boolean = Color.alpha(color) == 0 || minOf(color shr 16 and 0xFF, color shr 8 and 0xFF, color and 0xFF) >= 0xE0

	/** Whether it's at the top, and a place of its own when it has one. */
	fun of(line: Float, numbered: Boolean, byY: Float, position: Float, byX: Float): Pair<Boolean, Place?> {
		// Counted in rows of a fifteenth; from below when negative.
		val y = when {
			line == Cue.DIMEN_UNSET || numbered && line < 0f -> null
			numbered -> (line / 15f).coerceAtMost(1f)
			else -> line
		}
		val across = position != Cue.DIMEN_UNSET && (byX != 0.5f || kotlin.math.abs(position - 0.5f) > 0.04f)
		val top = y != null && y <= 0.2f
		val between = y != null && !top && y < 0.7f
		return if (across || between) false to Place(if (position == Cue.DIMEN_UNSET) 0.5f else position, y ?: 0.92f, if (position == Cue.DIMEN_UNSET) 0.5f else byX, if (y == null) 1f else byY)
		else top to null
	}
}
