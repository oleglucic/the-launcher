package app.thelauncher.allapps

import android.view.KeyEvent

/** Names stand in this many columns. */
internal const val COLUMNS = 4

/** Who has the seat when [key] is gone: the next one, or the last. */
internal fun beside(keys: List<String>, key: String): String? = keys.indexOf(key).let { i -> if (i < 0) null else keys.getOrNull(i + 1) ?: keys.getOrNull(i - 1) }

/** Which of [spans] is nearest to [x]: the one it stands over, or else the one whose edge is closest. */
internal fun nearest(x: Float, spans: List<ClosedFloatingPointRange<Float>>): Int? =
	spans.indices.minByOrNull { i -> maxOf(spans[i].start - x, x - spans[i].endInclusive, 0f) }

/** Where an arrow leads from name [i] of [size]; null: nowhere. A shorter last row is reached at its last app. */
internal fun step(i: Int, size: Int, code: Int): Int? = when (code) {
	KeyEvent.KEYCODE_DPAD_LEFT -> (i - 1).takeIf { i % COLUMNS > 0 }
	KeyEvent.KEYCODE_DPAD_RIGHT -> (i + 1).takeIf { it < size && it % COLUMNS > 0 }
	KeyEvent.KEYCODE_DPAD_UP -> (i - COLUMNS).takeIf { it >= 0 }
	KeyEvent.KEYCODE_DPAD_DOWN -> (i + COLUMNS).coerceAtMost(size - 1).takeIf { it / COLUMNS > i / COLUMNS }
	else -> null
}

/** The first row seen, after [now], so that [row] stands whole among the [fit] that do. */
internal fun topRow(now: Int, row: Int, rows: Int, fit: Int): Int = now.coerceIn(maxOf(0, row - fit + 1), row).coerceAtMost(maxOf(0, rows - fit))
