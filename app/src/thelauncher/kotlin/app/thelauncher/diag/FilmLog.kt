package app.thelauncher.diag

import app.thelauncher.net.Http
import kotlinx.serialization.Serializable

/** How one film or episode played, from asking for it to leaving it. Never which one. */
@Serializable
internal class FilmRecord(
	/** Hour of the day: evenings are when the internet is busy. */
	val hour: Int,
	/** film, episode, test, or back (the same one, after time away). */
	val kind: String,
	var end: String = "",
	/** From asking to leaving, in seconds. */
	var seconds: Long = 0,
	val facts: MutableMap<String, String> = mutableMapOf(),
	/** Every stream that was tried, in order. */
	val legs: MutableList<Leg> = mutableListOf(),
	/** "12s switch:stalled": what happened when. */
	val events: MutableList<String> = mutableListOf(),
	/** Events left out of the middle. */
	var more: Int = 0,
)

/** One stream's part of a film. What is 0 or null isn't written. */
@Serializable
internal data class Leg(
	/** Place in the list, and how long the list was. */
	val n: Int,
	val of: Int,
	val end: String,
	/** What its name promised. */
	val promised: String? = null,
	/** What the file really is. */
	val picture: String? = null,
	val sound: String? = null,
	/** How the sound goes to the TV. */
	val out: String? = null,
	val decoder: String? = null,
	val linkMs: Long = 0,
	val firstPictureMs: Long = 0,
	val playedS: Long = 0,
	/** Where it stopped, in percent of the length. */
	val far: Int = 0,
	val stalls: Int = 0,
	val stallMs: Long = 0,
	val worstStallMs: Long = 0,
	/** Least film in store while it played, in ms. */
	val leastStoreMs: Long? = null,
	val dropped: Long = 0,
	/** How far ahead of its moment a picture was ready, on average: near 0 the TV can't keep up. */
	val aheadMs: Long? = null,
	/** Times the TV ran out of sound. */
	val soundDry: Long = 0,
	/** Times the film's clock jumped against real time, and by how much altogether: sound and picture may have parted. */
	val clockJumps: Int = 0,
	val clockOffMs: Long = 0,
	/** Longest time the app itself was held up. */
	val heldUpMs: Long = 0,
	val fileMbit: Float = 0f,
	val netMbit: Float = 0f,
	val freeMemoryMb: Long = 0,
	/** Android's heat level, 0 (fine) to 6. */
	val heat: Int = 0,
	val screenHz: Float = 0f,
)

/**
 * Keeps the [FilmRecord] of the film on the screen. Everything the player, the stream search and the
 * subtitles count in [Diagnostics] lands on its timeline by itself, so something new is in here as
 * soon as it is counted. Written to disk every minute: a TV is often switched off at the wall.
 */
internal object FilmLog {
	private const val FIRST_EVENTS = 60
	private const val LAST_EVENTS = 30
	private val PARTS = listOf("player_", "stream_", "streams_", "torbox_", "subtitle_", "sound_", "segments_", "prepare_", "memory_", "frozen_ms", "net_fail", "net_late", "net_http", "warn:", "error:")
	/** Counted all the time, or already in the [Leg]. */
	private val LEFT_OUT = listOf("player_dropped_frames", "player_memory_pss_kb", "player_minutes", "player_line_kbit", "player_shows:", "player_decoder:", "memory_pss_kb", "subtitle_kind:", "subtitle_draw_ms")

	@Volatile private var now: FilmRecord? = null
	private var since = 0L

	val going: Boolean get() = now != null

	@Synchronized
	fun begin(kind: String, hour: Int = java.time.LocalTime.now().hour) {
		finish("next")
		since = clock()
		now = FilmRecord(hour, kind)
	}

	/** From [Diagnostics]: a count (no [value]) or a measurement. */
	fun heard(name: String, value: Long? = null) {
		if (now == null || PARTS.none(name::startsWith) || LEFT_OUT.any(name::startsWith)) return
		note(name.removePrefix("player_") + (value?.let { " $it" } ?: ""))
	}

	@Synchronized
	fun note(what: String) {
		val r = now ?: return
		// The beginning and the end say the most.
		if (r.events.size >= FIRST_EVENTS + LAST_EVENTS) {
			r.events.removeAt(FIRST_EVENTS)
			r.more++
		}
		r.events += "${(clock() - since) / 1000}s ${what.take(80)}"
	}

	@Synchronized
	fun fact(name: String, value: Any) { now?.facts?.set(name, value.toString().take(40)) }

	@Synchronized
	fun leg(leg: Leg) { now?.legs?.add(leg) }

	/** As it would look if the TV were switched off right now. */
	@Synchronized
	fun keep(leg: Leg?) {
		val r = now ?: return
		// Copied here, written out on the other thread.
		val copy = FilmRecord(r.hour, r.kind, "cut_off", (clock() - since) / 1000, r.facts.toMutableMap(), (r.legs + listOfNotNull(leg)).toMutableList(), r.events.toMutableList(), r.more)
		Diagnostics.filmNow { text(copy) }
	}

	@Synchronized
	fun finish(how: String) {
		val r = now ?: return
		now = null
		r.end = how
		r.seconds = (clock() - since) / 1000
		Diagnostics.filmDone(text(r))
	}

	internal fun text(r: FilmRecord): String = Http.json.encodeToString(FilmRecord.serializer(), r)

	/** For tests. */
	@Synchronized
	internal fun look(): FilmRecord? = now

	private fun clock() = System.nanoTime() / 1_000_000
}
