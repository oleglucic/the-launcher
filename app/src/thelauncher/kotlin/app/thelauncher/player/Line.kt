package app.thelauncher.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.util.concurrent.atomic.AtomicLong

/**
 * How fast the film really arrives. Media3's own meter only counts when a download ends, and a film
 * is one long download. Time in which the player has enough and asks for nothing doesn't count.
 */
@OptIn(UnstableApi::class)
internal class LineMeter : TransferListener {
	private val arrived = AtomicLong()
	private val parts = ArrayDeque<LongArray>()
	private var bytes = 0L
	private var ms = 0L
	private var wasLoading = false
	private var silentMs = 0L

	/** The player wants more and for some seconds nothing at all has come: that's no slow line, something is gone. */
	val silent: Boolean get() = silentMs >= SILENT_MS

	/** Mbit/s over the last half minute of loading; null until there is enough to judge by. */
	val mbit: Double? get() = if (ms >= ENOUGH_MS) bytes * 8 / 1_000.0 / ms else null
	/** The same, when it was watched long enough to be remembered. */
	val sure: Double? get() = mbit?.takeIf { ms >= SURE_MS }
	/** The best moment since the last [fresh]. */
	var best = 0.0
		private set

	fun add(n: Long) { arrived.addAndGet(n) }

	/** About once a second. [loading]: the player wants more than it has. */
	fun second(passed: Long, loading: Boolean) {
		val n = arrived.getAndSet(0)
		if (passed <= 0) return
		best = maxOf(best, n * 8 / 1_000.0 / passed)
		// Seconds in which it began or stopped loading would make the line look slower than it is.
		val whole = loading && wasLoading
		wasLoading = loading
		val nothing = n * 8 / 1_000.0 / passed < SlowLine.DEAD
		silentMs = if (whole && nothing) silentMs + passed else 0
		if (!whole) return
		if (silent) {
			// It says nothing about how fast the line is when it's there.
			while (parts.isNotEmpty() && parts.last().let { it[0] * 8 / 1_000.0 / it[1] < SlowLine.DEAD }) parts.removeLast().let { bytes -= it[0]; ms -= it[1] }
			return
		}
		parts.addLast(longArrayOf(n, passed))
		bytes += n
		ms += passed
		while (parts.size > 1 && ms - parts.first()[1] >= WINDOW_MS) parts.removeFirst().let { bytes -= it[0]; ms -= it[1] }
	}

	/** Another file, perhaps from another server. */
	fun fresh() {
		arrived.set(0)
		parts.clear()
		bytes = 0
		ms = 0
		wasLoading = false
		silentMs = 0
		best = 0.0
	}

	override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
	override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
	override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) { if (isNetwork) add(bytesTransferred.toLong()) }
	override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

	private companion object {
		const val ENOUGH_MS = 5_000L
		const val SURE_MS = 10_000L
		const val WINDOW_MS = 30_000L
		const val SILENT_MS = 4_000L
	}
}

internal object Line {
	/** Nothing arrives although Android says the internet is there: ask it to look again. It does so at once, by itself only after minutes. */
	fun doubt(context: android.content.Context) {
		val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
		runCatching { cm.activeNetwork?.let { cm.reportNetworkConnectivity(it, false) } }
	}

	/** Android has checked that the internet answers. */
	fun online(context: android.content.Context): Boolean {
		val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
		return cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
	}
}

/** What to do when a film stops because it doesn't arrive fast enough. All speeds in Mbit/s. */
internal object SlowLine {
	/** Less than this is nothing at all: then it's the version's server, not the line. */
	const val DEAD = 0.05
	/** A film needs more in its busy scenes than on average. */
	private const val FITS = 0.8
	/** Starting again costs time: only for a version that is clearly lighter. */
	private const val LIGHTER = 0.8
	private const val MUCH_LIGHTER = 0.6

	/** The line is what holds the film up. */
	fun tooSlow(need: Double?, line: Double?): Boolean = need != null && line != null && line < need * 1.2

	/**
	 * Which of [others] (what each needs, best first; null: not known) to change to from a version that
	 * needs [now]; null: stay, and load further ahead. Every change is to something lighter, so it ends by itself.
	 */
	fun pick(now: Double, others: List<Double?>, line: Double): Int? {
		others.indexOfFirst { it != null && it <= line * FITS && it <= now * LIGHTER }.takeIf { it >= 0 }?.let { return it }
		val least = others.withIndex().filter { it.value != null }.minByOrNull { it.value!! } ?: return null
		return least.index.takeIf { least.value!! <= now * MUCH_LIGHTER }
	}

	/** How much film to have before it goes on, in ms, after [stalls] stops; 0: the usual. */
	fun patience(stalls: Int): Long = when { stalls <= 0 -> 0L; stalls == 1 -> 15_000L; else -> 30_000L }
}
