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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion

/** Focus animation progress 0→1: ~150 ms ease-out in, ~120 ms out. */
@Composable
fun animateFocus(interactionSource: InteractionSource, label: String = "focus") =
	interactionSource.collectIsFocusedAsState().let { focused ->
		animateFloatAsState(
			targetValue = if (focused.value) 1f else 0f,
			animationSpec = tween(
				durationMillis = if (focused.value) LauncherMotion.FocusIn else LauncherMotion.FocusOut,
				easing = LauncherMotion.EaseOut,
			),
			label = label,
		)
	}

/**
 * Standard focus look: scales up ~8 %, a white ring and a soft blurred glow fade in.
 * Everything is read in the draw/layer phase, so focus changes never recompose the content.
 *
 * @param cornerRadius radius of the item's shape, so the ring follows it.
 * @param ring draw the white ring (off for items that turn white themselves, like buttons).
 */
private val glowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
private var lastBlur = -1f

@Composable
fun Modifier.launcherFocus(
	interactionSource: InteractionSource,
	cornerRadius: Dp,
	scale: Float = LauncherMotion.FocusScale,
	ring: Boolean = true,
	glow: Boolean = true,
): Modifier {
	val progress by animateFocus(interactionSource)
	return this
		.graphicsLayer {
			val s = 1f + (scale - 1f) * progress
			scaleX = s
			scaleY = s
		}
		.drawWithContent {
			val p = progress
			if (p > 0f && glow) {
				// Glow: ONE soft white halo, really blurred (BlurMaskFilter, GPU on Android 9+), so it
				// fades smoothly instead of the banded look of stacked outlines. A dark shadow would be
				// invisible on the black Home.
				val blur = 14.dp.toPx()
				val spread = 2.dp.toPx()
				drawIntoCanvas { canvas ->
					glowPaint.color = android.graphics.Color.argb((p * 0.22f * 255).toInt(), 255, 255, 255)
					if (glowPaint.maskFilter == null || lastBlur != blur) {
						glowPaint.maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
						lastBlur = blur
					}
					val r = cornerRadius.toPx() + spread
					canvas.nativeCanvas.drawRoundRect(-spread, -spread, size.width + spread, size.height + spread, r, r, glowPaint)
				}
			}
			drawContent()
			if (p > 0f && ring) {
				val stroke = 2.dp.toPx()
				drawRoundRect(
					color = LauncherColors.FocusRing.copy(alpha = p),
					topLeft = Offset(-stroke / 2, -stroke / 2),
					size = Size(size.width + stroke, size.height + stroke),
					cornerRadius = CornerRadius(cornerRadius.toPx() + stroke / 2),
					style = Stroke(width = stroke),
				)
			}
		}
}
