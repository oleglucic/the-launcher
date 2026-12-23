package app.thelauncher.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherMotion

/** Focus animation progress 0→1: ~150 ms ease-out in, ~120 ms out. */
@Composable
fun animateFocus(interactionSource: InteractionSource, label: String = "focus", held: Boolean = false) =
	interactionSource.collectIsFocusedAsState().let { focused ->
		animateFloatAsState(
			targetValue = if (focused.value || held) 1f else 0f,
			animationSpec = tween(
				durationMillis = if (focused.value) LauncherMotion.FocusIn else LauncherMotion.FocusOut,
				easing = LauncherMotion.EaseOut,
			),
			label = label,
		)
	}

/**
 * Standard focus look: scales up ~8 % and a soft white glow fades in. Never an outline.
 * Everything is read in the draw/layer phase, so focus changes never recompose the content.
 *
 * Put it AFTER the clickable: scrolling follows the bounds of what has focus, and inside this layer
 * they change while it grows, so every step along a row made the whole list bob.
 *
 * @param cornerRadius radius of the item's shape, so the glow follows it.
 * @param bright for pictures; items that turn white themselves (buttons) need less.
 * @param held keeps the look while a menu of the item has the focus.
 */
private val glowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
private var lastBlur = -1f

@Composable
fun Modifier.launcherFocus(
	interactionSource: InteractionSource,
	cornerRadius: Dp,
	scale: Float = LauncherMotion.FocusScale,
	bright: Boolean = true,
	held: Boolean = false,
): Modifier {
	val progress by animateFocus(interactionSource, held = held)
	return this
		.graphicsLayer {
			val s = 1f + (scale - 1f) * progress
			scaleX = s
			scaleY = s
		}
		.drawWithContent {
			val p = progress
			if (p > 0f) {
				// Glow: ONE soft white halo, really blurred (BlurMaskFilter, GPU on Android 9+), so it
				// fades smoothly instead of the banded look of stacked outlines. A dark shadow would be
				// invisible on the black Home.
				val blur = (if (bright) 16.dp else 14.dp).toPx()
				val spread = (if (bright) 4.dp else 2.dp).toPx()
				drawIntoCanvas { canvas ->
					glowPaint.color = android.graphics.Color.argb((p * (if (bright) 0.62f else 0.22f) * 255).toInt(), 255, 255, 255)
					if (glowPaint.maskFilter == null || lastBlur != blur) {
						glowPaint.maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
						lastBlur = blur
					}
					val r = cornerRadius.toPx() + spread
					canvas.nativeCanvas.drawRoundRect(-spread, -spread, size.width + spread, size.height + spread, r, r, glowPaint)
				}
			}
			drawContent()
		}
}

/** For the outermost box of a card in a row or grid: above its neighbours while focused, or the next one cuts the glow off. */
@Composable
fun Modifier.aboveOthers(interactionSource: InteractionSource, held: Boolean = false): Modifier {
	val focused by interactionSource.collectIsFocusedAsState()
	return zIndex(if (focused || held) 1f else 0f)
}
