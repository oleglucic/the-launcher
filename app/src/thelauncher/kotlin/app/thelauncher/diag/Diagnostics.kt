package app.thelauncher.diag

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import app.thelauncher.net.Http
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * Local diagnostics and telemetry, private by default: nothing leaves the TV unless someone
 * downloads it (phone page → this TV → save a health report, or adb, see THE-LAUNCHER.md).
 *
 * - A rolling log (warnings, errors and the launcher's own info lines), at most ~1 MB, that
 *   survives restarts (logcat doesn't).
 * - Daily summaries kept [KEEP_DAYS] days: counters (feature use, crashes, network failures per
 *   service), timings (start time, every service's answers) and gauges (memory), plus frame smoothness
 *   from JankStats and why the app stopped ([Exits]).
 * - How each film played ([FilmLog]), one line per film, kept as long.
 *
 * Everything is written on one background thread; calls from the UI only enqueue.
 */
object Diagnostics {
	private const val KEEP_DAYS = 30L
	private const val MAX_LOG_BYTES = 512 * 1024L
	private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "launcher-diag").apply { priority = Thread.MIN_PRIORITY } }
	private val stamp = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

	@Volatile private var dir: File? = null
	private val today = mutableMapOf<String, Stat>()
	@Volatile private var day: String = LocalDate.now().toString()
	private var frames = 0L
	private var jankyFrames = 0L
	/** Per screen: [frames, janky] (Home, All apps, weather, settings…). */
	private val screenFrames = HashMap<String, LongArray>()

	/** What Home shows (home, allapps, weather); set by Home's UI. */
	@Volatile var homeScreen: String = "home"
	/** A panel in its own window in front ("settings", "quick"), tracked separately; null = Home. */
	@Volatile var panel: String? = null
	private val screen: String get() = panel ?: homeScreen
	private var lastFlush = 0L

	/** count = events; sum/max for timings and gauges (average = sum / count). */
	@Serializable
	data class Stat(var count: Long = 0, var sum: Long = 0, var max: Long = 0)

	fun init(context: Context) {
		if (dir != null) return
		val d = File(context.filesDir, "diagnostics").apply { mkdirs() }
		dir = d
		io.execute {
			load(day)
			prune()
			// Switched off, or gone, in the middle of a film: what was known by then.
			File(d, FILM_NOW).takeIf { it.exists() }?.let { f -> runCatching { addFilm(f.readText()) }; f.delete() }
		}
		Timber.plant(FileTree())
		count("process_start")
		io.execute { Exits.count(context.applicationContext) }
		context.applicationContext.registerComponentCallbacks(Tight)
	}

	/** Android asking for memory back while we're on the screen; a TV that does this often is short of it. */
	@Suppress("OVERRIDE_DEPRECATION")
	private object Tight : ComponentCallbacks2 {
		// 10 and 15: running low and critical (Android 13 and older say so), 80: next in line to be closed.
		override fun onTrimMemory(level: Int) { if (level == 10 || level == 15 || level == 80) count("memory_tight:$level:$screen") }
		override fun onLowMemory() = count("memory_low:$screen")
		override fun onConfigurationChanged(newConfig: Configuration) = Unit
	}

	// ---- Recording ------------------------------------------------------------------------

	fun count(name: String, by: Long = 1) {
		FilmLog.heard(name)
		record(name) { it.count += by; it.sum += by }
	}

	fun timing(name: String, ms: Long) {
		FilmLog.heard(name, ms)
		record(name) { it.count++; it.sum += ms; it.max = maxOf(it.max, ms) }
	}

	fun gauge(name: String, value: Long) = timing(name, value)

	/** A server that didn't answer. Only public services by name: the address of someone's own addon is theirs. */
	fun netFail(what: String, host: String) = count("net_$what:" + publicHost(host))

	internal fun publicHost(host: String): String = if (PUBLIC.any { host == it || host.endsWith(".$it") }) host else "private"

	private val PUBLIC = listOf(
		"strem.io", "simkl.com", "simkl.in", "themoviedb.org", "tmdb.org", "mdblist.com", "trakt.tv", "torbox.app", "remuxdb.1632022.xyz", "introdb.app", "tiffara.com",
		"metahub.space", "open-meteo.com", "bigdatacloud.net", "ipapi.co", "microsofttranslator.com", "googleapis.com", "deezer.com", "spotify.com",
		"apple.com", "unsplash.com", "wikimedia.org", "bing.com", "npanuhin.me", "reddit.com", "github.com", "github.io", "youtube.com",
	)

	/** Error texts can quote an address, and addresses can carry keys. */
	internal fun withoutAddresses(text: String): String = text.replace(ADDRESS, "<address>")
	private val ADDRESS = Regex("""\S*://\S+|host "[^"]*"|(?<=connect to )\S+""")

	/** Smoothness of a screen; its name is [panel]. Keep the result as long as the screen lives. */
	fun watchFrames(window: android.view.Window): Any? =
		runCatching { androidx.metrics.performance.JankStats.createAndTrack(window) { frame(it) } }.getOrNull()

	/** Write now: a TV is often switched off at the wall. */
	fun save() = io.execute { flush(force = true) }

	/** The same, and wait for it. Not on the main thread. */
	internal fun saveNow() { io.submit(Runnable { flush(force = true) }).get() }

	/** From JankStats, per frame: cheap (no allocation), summarised into the day. */
	fun frame(data: androidx.metrics.performance.FrameData) {
		val isJank = data.isJank
		// Long enough to look stuck (Android's own limit for a "frozen" frame).
		if (data.frameDurationUiNanos > 700_000_000L) timing("frozen_ms:$screen", data.frameDurationUiNanos / 1_000_000)
		synchronized(this) {
			frames++
			if (isJank) jankyFrames++
			val s = screenFrames.getOrPut(screen) { LongArray(2) }
			s[0]++
			if (isJank) s[1]++
		}
	}

	/** Memory sample (PSS, KB) and frame totals; called about hourly while Home is up, and during films. */
	fun sample(context: Context, name: String = "memory_pss_kb") = io.execute {
		runCatching {
			val am = context.getSystemService(ActivityManager::class.java)
			val pss = am.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()?.totalPss?.toLong() ?: return@runCatching
			gauge(name, pss)
		}
		flush(force = true)
	}

	private inline fun record(name: String, crossinline change: (Stat) -> Unit) {
		io.execute {
			rollDayIfNeeded()
			change(today.getOrPut(name) { Stat() })
			flush(force = false)
		}
	}

	// ---- Films ----------------------------------------------------------------------------

	internal fun filmNow(record: () -> String) = io.execute { dir?.let { d -> runCatching { File(d, FILM_NOW).replace(record()) } } }

	internal fun filmDone(record: String) = io.execute {
		runCatching { addFilm(record) }
		dir?.let { File(it, FILM_NOW).delete() }
	}

	private fun addFilm(record: String) {
		val f = dir?.let { File(it, "films-${LocalDate.now()}.jsonl") } ?: return
		if (record.isNotBlank() && f.length() < MAX_LOG_BYTES) f.appendText(record.replace('\n', ' ') + "\n")
	}

	/** Written beside it first: a TV switched off at the wall in this moment keeps the old file. */
	private fun File.replace(text: String) {
		val fresh = File(path + ".new")
		fresh.writeText(text)
		if (!fresh.renameTo(this)) writeText(text)
	}

	// ---- Storage --------------------------------------------------------------------------

	private val serializer = MapSerializer(String.serializer(), Stat.serializer())

	private fun dayFile(d: String) = dir?.let { File(it, "day-$d.json") }

	private fun load(d: String) {
		val f = dayFile(d) ?: return
		runCatching { today.putAll(Http.json.decodeFromString(serializer, f.readText())) }
		// Carry today's frame totals across a restart (flush rewrites them from these counters).
		synchronized(this) {
			frames += today["frames"]?.count ?: 0
			jankyFrames += today["frames_janky"]?.count ?: 0
			today.keys.filter { it.startsWith("frames:") }.forEach { k ->
				val name = k.removePrefix("frames:")
				val s = screenFrames.getOrPut(name) { LongArray(2) }
				s[0] += today[k]?.count ?: 0
				s[1] += today["frames_janky:$name"]?.count ?: 0
			}
		}
	}

	private fun rollDayIfNeeded() {
		val now = LocalDate.now().toString()
		if (now == day) return
		flush(force = true)
		today.clear()
		day = now
		synchronized(this) { frames = 0; jankyFrames = 0; screenFrames.clear() }
		prune()
	}

	/** Written at most every 2 minutes (or on demand), so recording costs nearly nothing. */
	fun flush(force: Boolean) {
		val now = SystemClock.elapsedRealtime()
		if (!force && now - lastFlush < 120_000) return
		lastFlush = now
		val f = dayFile(day) ?: return
		synchronized(this) {
			if (frames > 0) {
				today["frames"] = Stat(count = frames, sum = frames)
				today["frames_janky"] = Stat(count = jankyFrames, sum = jankyFrames)
				screenFrames.forEach { (name, s) ->
					today["frames:$name"] = Stat(count = s[0], sum = s[0])
					today["frames_janky:$name"] = Stat(count = s[1], sum = s[1])
				}
			}
		}
		runCatching { f.replace(Http.json.encodeToString(serializer, today)) }
	}

	/** Called by the crash handler on the crashing thread (the process dies next): count and write now. */
	fun crash(kind: String) = runCatching {
		rollDayIfNeeded()
		today.getOrPut("crash") { Stat() }.apply { count++; sum++ }
		today.getOrPut("crash:$kind") { Stat() }.apply { count++; sum++ }
		flush(force = true)
	}

	private fun prune() {
		val d = dir ?: return
		val oldest = LocalDate.now().minusDays(KEEP_DAYS).toString()
		d.listFiles { f -> DATED.any(f.name::startsWith) && f.name.substringAfter('-').take(10) < oldest }?.forEach { it.delete() }
	}

	internal const val OURS = "app.thelauncher."
	private const val FILM_NOW = "film-now.json"
	private val DATED = listOf("day-", "films-")

	/** Class, method and line in our own code. A released app has short method names; read-reports.py turns them back. */
	internal fun place(stack: Array<StackTraceElement>): String? =
		stack.firstOrNull { it.className.startsWith(OURS) && !it.className.startsWith(OURS + "diag.") }
			?.let { "${it.className.removePrefix(OURS)}.${it.methodName}:${it.lineNumber}" }

	// ---- Log file -------------------------------------------------------------------------

	/** Warnings and errors from everything; info only from the launcher's own code. */
	private class FileTree : Timber.Tree() {
		override fun isLoggable(tag: String?, priority: Int) = priority >= Log.INFO

		override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
			if (priority < Log.WARN && t == null && message.length > 400) return
			val level = when (priority) { Log.ERROR -> "E"; Log.WARN -> "W"; else -> "I" }
			val line = buildString {
				append(LocalDateTime.now().format(stamp)).append(' ').append(level).append(' ')
				append(withoutAddresses(message).take(600))
				t?.let { append(" | ").append(it.javaClass.simpleName).append(": ").append(it.message?.let(::withoutAddresses)?.take(300)) }
				append('\n')
			}
			io.execute { append(line) }
			// Counted for reports by type and place only (the message text stays on the TV).
			if (priority >= Log.WARN) {
				val kind = if (priority >= Log.ERROR) "error:" else "warn:"
				count(kind + (if (t != null) t.javaClass.simpleName + where(t) else "log" + where(Throwable())))
			}
		}

		/** "@hero.HeroRepository.a:120": the first frame in our own code, so a warning says where it came from. */
		private fun where(t: Throwable): String = place(t.stackTrace)?.let { "@$it" } ?: ""

		private fun append(line: String) {
			val d = dir ?: return
			val f = File(d, "log.txt")
			runCatching {
				if (f.length() > MAX_LOG_BYTES) f.renameTo(File(d, "log.1.txt"))
				f.appendText(line)
			}
		}
	}

	/** One film a line; a line that was cut off is left out. */
	internal fun filmsIn(f: File): JsonArray = buildJsonArray {
		runCatching { f.readLines() }.getOrDefault(emptyList()).forEach { line ->
			runCatching { Http.json.parseToJsonElement(line) as JsonObject }.getOrNull()?.let { add(it) }
		}
	}

	// ---- Export ---------------------------------------------------------------------------

	/** Everything as one JSON document: device, daily summaries, the recent log. */
	fun export(context: Context, versionName: String): String = io.submit<String> { exportNow(versionName) }.get()

	private fun exportNow(versionName: String): String {
		flush(force = true)
		val d = dir ?: return "{}"
		val days = d.listFiles { f -> f.name.startsWith("day-") && f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
		val films = d.listFiles { f -> f.name.startsWith("films-") }.orEmpty().sortedBy { it.name }
		val log = (File(d, "log.1.txt").takeIf { it.exists() }?.readLines().orEmpty() + File(d, "log.txt").takeIf { it.exists() }?.readLines().orEmpty())
			.takeLast(1500)
		return buildJsonObject {
			put("app", versionName)
			put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
			put("android", Build.VERSION.SDK_INT)
			put("exported", LocalDateTime.now().toString())
			put("days", buildJsonObject {
				days.forEach { f ->
					put(f.name.removePrefix("day-").removeSuffix(".json"), runCatching { Http.json.parseToJsonElement(f.readText()) }.getOrDefault(JsonPrimitive("unreadable")))
				}
			})
			put("films", buildJsonObject { films.forEach { f -> put(f.name.removePrefix("films-").removeSuffix(".jsonl"), filmsIn(f)) } })
			put("log", buildJsonArray { log.forEach { add(JsonPrimitive(it)) } })
		}.toString()
	}
}
