package app.thelauncher.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import app.thelauncher.diag.Diagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shows finished pictures; after that only its opacity and height change. */
internal class LineView(context: Context) : View(context) {
	private var pictures: List<LinePicture> = emptyList()
	/** What the pictures show; null when nothing stands there. */
	var look: LineLook? = null
		private set
	private val dark = Paint(Paint.FILTER_BITMAP_FLAG).apply { color = Color.BLACK }
	/** How far lines at the bottom are pushed up, in pixels. */
	var up = 0f
		set(value) { if (field != value) { field = value; if (pictures.any { it.rises }) invalidate() } }

	/** [came]: when the line should have been there. The fade begins then, not when the picture is ready. */
	fun show(look: LineLook, new: List<LinePicture>, fade: Boolean, came: Long) {
		val old = pictures
		pictures = new
		this.look = look
		invalidate()
		old.forEach(LinePicture::drop)
		animate().cancel()
		val late = SystemClock.uptimeMillis() - came
		if (!fade || late >= COMES_MS) { alpha = 1f; return }
		alpha = EASE.getInterpolation(late / COMES_MS.toFloat())
		animate().alpha(1f).setDuration(COMES_MS - late).setInterpolator(EASE).start()
	}

	/** The same line goes on. */
	fun stay() { animate().cancel(); alpha = 1f }

	fun leave() {
		if (pictures.isEmpty()) return
		animate().cancel()
		animate().alpha(0f).setDuration(GOES_MS).setInterpolator(EASE).withEndAction(::clear).start()
	}

	fun clear() {
		val old = pictures
		pictures = emptyList()
		look = null
		invalidate()
		old.forEach(LinePicture::drop)
	}

	override fun onDraw(canvas: Canvas) {
		for (p in pictures) {
			canvas.save()
			if (p.rises) canvas.translate(0f, -up)
			canvas.drawBitmap(p.soft, null, p.softAt, dark)
			canvas.drawBitmap(p.sharp, p.x, p.y, null)
			canvas.restore()
		}
	}

	/** Its own opacity goes straight to the two pictures: no extra layer as big as the screen. */
	override fun hasOverlappingRendering() = false

	private companion object {
		const val COMES_MS = 240L
		const val GOES_MS = 300L
		val EASE = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
	}
}

/**
 * The line on the screen, the same for subtitles in the file, from the internet and in the settings.
 * [look] without a size; null: nobody speaks. [raise]: pixels, while the controls are up.
 *
 * Diagnostics: subtitle_draw_ms, subtitle_draw_fail.
 */
@Composable
internal fun SubtitleLine(look: LineLook?, modifier: Modifier = Modifier, raise: Float = 0f, onFail: () -> Unit = {}) {
	var view by remember { mutableStateOf<LineView?>(null) }
	var size by remember { mutableStateOf(IntSize.Zero) }
	AndroidView(factory = { LineView(it).also { v -> view = v } }, modifier = modifier.onSizeChanged { size = it }, onRelease = { it.clear() })
	LaunchedEffect(view, raise) {
		val v = view ?: return@LaunchedEffect
		if (v.up != raise) animate(v.up, raise, animationSpec = tween(if (raise > 0f) 220 else 300)) { now, _ -> v.up = now }
	}
	LaunchedEffect(view, size, look) {
		val v = view ?: return@LaunchedEffect
		if (look == null || look.lines.isEmpty()) return@LaunchedEffect v.leave()
		if (size == IntSize.Zero) return@LaunchedEffect
		val now = look.copy(width = size.width, height = size.height)
		val before = v.look
		if (before == now) return@LaunchedEffect v.stay()
		val came = SystemClock.uptimeMillis()
		val pictures = try {
			withContext(Dispatchers.Default) { LinePictures.draw(v.context, now) }
		} catch (e: CancellationException) { throw e } catch (e: Throwable) {
			Diagnostics.count("subtitle_draw_fail")
			v.clear()
			return@LaunchedEffect onFail()
		}
		Diagnostics.timing("subtitle_draw_ms", SystemClock.uptimeMillis() - came)
		// Another size, or somebody joins in: what stands there doesn't blink.
		v.show(now, pictures, fade = before == null || before.lines.none { it in now.lines }, came)
	}
}
