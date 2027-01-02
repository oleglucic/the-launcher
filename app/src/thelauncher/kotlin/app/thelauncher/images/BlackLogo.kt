package app.thelauncher.images

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.thelauncher.diag.Diagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Outside the player a film's logo keeps its colours; only a black one turns white, or nobody could read it
 * on a dark picture (see [WhiteRule.blackToWhite]). Looked at once; the answer stays on the TV, also
 * "nothing to do", and that logo is drawn straight from its own file. Only a turned one has a picture of its own.
 */
object BlackLogos {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	/** One at a time: each needs a few megabytes for a moment. */
	private val one = Mutex()
	/** The turned picture, or [AS_IT_IS]. */
	private val answers = ConcurrentHashMap<String, File>()
	@Volatile private var loaded = false
	private val AS_IT_IS = File("")

	/** What to draw for [url]: itself or its turned picture. null: nobody has looked at it yet. Costs nothing. */
	fun known(context: Context, url: String): Any? {
		if (!loaded) {
			val app = context.applicationContext
			scope.launch { one.withLock { load(app) } }
			return null
		}
		return answers[key(url)]?.let { if (it === AS_IT_IS) url else it }
	}

	/** The same, looking at it now if nobody has. Goes on when the caller stops waiting: then it's known the next time. */
	suspend fun of(context: Context, url: String): Any = known(context, url) ?: context.applicationContext.let { app ->
		scope.async { one.withLock { load(app); known(app, url) ?: look(app, url) } }.await()
	}

	private suspend fun look(context: Context, url: String): Any {
		// The file Home or the page shows anyway. Not there: no answer, asked again another time.
		val frame = withTimeoutOrNull(5_000) { WhiteLogos.frame(context, url, download = true) } ?: return url
		val began = SystemClock.elapsedRealtime()
		return try {
			val turned = WhiteRule.blackToWhite(frame.pixels, WhiteLogos.W, WhiteLogos.H)
			val file = turned?.let { keep(folder(context), url, it, frame) } ?: AS_IT_IS
			answers[key(url)] = file
			list(context).appendText(key(url) + (if (turned == null) " 0\n" else " 1\n"))
			Diagnostics.count(if (turned == null) "black_logo:as_it_is" else "black_logo:turned")
			if (turned == null) url else file
		} catch (e: CancellationException) {
			throw e
		} catch (e: Throwable) {
			// Also when there's no memory for it: the logo as it is.
			Diagnostics.count("black_logo_failed:" + e.javaClass.simpleName)
			url
		} finally {
			Diagnostics.timing("black_logo_ms", SystemClock.elapsedRealtime() - began)
		}
	}

	/** The whole logo with its empty edges, so it stands where it stood and is as big as it was. */
	private fun keep(folder: File, url: String, pixels: IntArray, frame: WhiteLogos.Frame): File {
		val picture = Bitmap.createBitmap(pixels, (WhiteLogos.H - frame.h) / 2 * WhiteLogos.W + (WhiteLogos.W - frame.w) / 2, WhiteLogos.W, frame.w, frame.h, Bitmap.Config.ARGB_8888)
		val file = File(folder, key(url) + ".png")
		val half = File(folder, "half")
		half.outputStream().use { check(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
		picture.recycle()
		check(half.renameTo(file))
		return file
	}

	private fun load(context: Context) {
		if (loaded) return
		runCatching {
			val folder = folder(context)
			val there = folder.list().orEmpty().toHashSet()
			val lines = list(context).takeIf { it.exists() }?.readLines().orEmpty()
			for (line in lines.takeLast(KEEP)) {
				val (key, answer) = line.split(' ').takeIf { it.size == 2 } ?: continue
				if (answer == "0") answers[key] = AS_IT_IS else if ("$key.png" in there) answers[key] = File(folder, "$key.png")
			}
			if (lines.size > 2 * KEEP) list(context).writeText(lines.takeLast(KEEP).joinToString("") { "$it\n" })
		}.onFailure { Diagnostics.count("black_logo_failed:" + it.javaClass.simpleName) }
		loaded = true
	}

	private fun folder(context: Context) = File(context.cacheDir, "black-$RULE").apply { mkdirs() }
	private fun list(context: Context) = File(folder(context), "answers.txt")
	private fun key(url: String) = Integer.toHexString(url.hashCode()) + "-" + url.length

	/** Goes up when the rule changes: then all are looked at again. */
	private const val RULE = 1
	private const val KEEP = 2_000
}

/**
 * What to draw for a logo, decided once: it never changes colour while someone looks. null: a moment yet.
 * Nobody waits longer than [patienceMs]; then it's the logo as it is, and the answer is there the next time.
 */
@Composable
internal fun rememberLogo(url: String?, patienceMs: Long): Any? {
	val context = LocalContext.current
	var logo by remember(url) { mutableStateOf(url?.let { BlackLogos.known(context, it) }) }
	LaunchedEffect(url) {
		if (url != null && logo == null) logo = withTimeoutOrNull(patienceMs) { BlackLogos.of(context, url) } ?: url.also { Diagnostics.count("black_logo_late") }
	}
	return logo
}
