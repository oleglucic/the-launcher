package app.thelauncher.stream

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Finds how far a subtitle is off by laying its line starts over those of a subtitle known to be in
 * time (any language: people talk at the same moments). The idea of alass and ffsubsync, without
 * needing the film's sound.
 */
object SubtitleSync {
	/** Shown at `start * ratio + offsetMs`. */
	data class Fit(val ratio: Double, val offsetMs: Long, val share: Double)

	private const val FILM = 24_000.0 / 1001
	/** Made for a PAL or cinema copy: the whole subtitle runs faster or slower. */
	private val SPEEDS = listOf(1.0, 25 / FILM, FILM / 25)
	private val ALL_SPEEDS = SPEEDS + listOf(24 / FILM, FILM / 24, 25.0 / 24, 24.0 / 25)

	private const val REACH_MS = 90_000L
	private const val STEP_MS = 100L
	private const val NEAR_MS = 200L
	const val ENOUGH = 15

	/**
	 * Line starts in ms, sorted. [wholeFilm]: the reference covers all of it, so small speed
	 * differences can be told apart. null: no clear answer, better leave it alone.
	 */
	fun fit(lines: LongArray, reference: LongArray, wholeFilm: Boolean): Fit? {
		if (lines.size < ENOUGH || reference.size < ENOUGH) return null
		var best: Fit? = null
		for (ratio in if (wholeFilm) ALL_SPEEDS else SPEEDS) {
			val fit = tryRatio(lines, reference, ratio) ?: continue
			// The film's own speed unless another is clearly better.
			if (best == null || fit.share > best.share * 1.1) best = fit
		}
		return best
	}

	private fun tryRatio(lines: LongArray, reference: LongArray, ratio: Double): Fit? {
		val scaled = LongArray(lines.size) { (lines[it] * ratio).toLong() }
		val votes = IntArray((2 * REACH_MS / STEP_MS).toInt() + 1)
		eachPair(scaled, reference) { votes[((it + REACH_MS) / STEP_MS).toInt()]++ }
		fun around(i: Int) = votes[i] + votes.getOrElse(i - 1) { 0 } + votes.getOrElse(i + 1) { 0 }
		val peak = votes.indices.maxBy(::around)
		val share = around(peak).toDouble() / reference.size
		// The fewer lines, the easier a wrong place looks right by chance.
		if (share < maxOf(0.35, 0.1 + 2.2 / sqrt(reference.size.toDouble()))) return null
		val second = votes.indices.filter { abs(it - peak) > 5 }.maxOf(::around)
		if (around(peak) < second * 1.3) return null
		val centre = peak * STEP_MS - REACH_MS + STEP_MS / 2
		val close = ArrayList<Long>()
		eachPair(scaled, reference) { if (abs(it - centre) <= NEAR_MS) close += it }
		close.sort()
		return Fit(ratio, close[close.size / 2], share)
	}

	private inline fun eachPair(lines: LongArray, reference: LongArray, use: (Long) -> Unit) {
		var from = 0
		for (r in reference) {
			while (from < lines.size && lines[from] < r - REACH_MS) from++
			var i = from
			while (i < lines.size && lines[i] <= r + REACH_MS) { use(r - lines[i]); i++ }
		}
	}
}
