package app.thelauncher.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.profile.NameOnLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long a name stands on its line at least. */
private const val STANDS_MS = 2_000L

/** Home doesn't have to be complete: without internet its picture may never come. */
private const val PATIENCE_MS = 5_000L

/** 0: the name hides Home. 1: Home is there. Read only while drawing. */
internal class Rise { val value = Animatable(0f) }

/**
 * Someone else's turn: their name stands on its line, on the very place it stood before the app started
 * again. When Home is [ready] the name fades, the line runs to both edges, and Home rises from it.
 * [since]: when the name appeared; null: the name only stands there, because this process is about to end.
 */
@Composable
internal fun Welcome(name: String, since: Long?, rise: Rise, ready: () -> Boolean, onDrawn: () -> Unit, onDone: () -> Unit) {
	val context = LocalContext.current
	val drawing = remember { NameOnLine(context) }
	val go = remember { Animatable(0f) }
	LaunchedEffect(name, since) {
		if (since == null) return@LaunchedEffect
		repeat(2) { withFrameNanos { } }
		onDrawn()
		withTimeoutOrNull(PATIENCE_MS) { while (!ready()) delay(50) }
		delay((since + STANDS_MS - System.currentTimeMillis()).coerceIn(0L, STANDS_MS))
		if (!animationsOff(context)) {
			launch { go.animateTo(1f, tween(600, easing = LauncherMotion.EaseOut)) }
			delay(420)
			rise.value.animateTo(1f, tween(600, easing = LauncherMotion.EaseOut))
		}
		onDone()
	}
	Canvas(Modifier.fillMaxSize()) {
		val up = rise.value.value
		drawRect(LauncherColors.Black, alpha = 1f - up)
		drawIntoCanvas {
			drawing.draw(it.nativeCanvas, size.width, size.height, name, here = (1f - go.value * 1.2f).coerceAtLeast(0f), wide = go.value, ink = (1f - up * 1.5f).coerceAtLeast(0f))
		}
	}
}
