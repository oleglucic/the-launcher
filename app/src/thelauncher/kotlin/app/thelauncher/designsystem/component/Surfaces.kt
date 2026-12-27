package app.thelauncher.designsystem.component

import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherMotion
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherShapes

/** The one kind of panel: solid, no blur, no border. What stands on it is [LauncherColors.OnPanel]. */
@Composable
fun Panel(modifier: Modifier = Modifier, shape: Shape = LauncherShapes.Panel, content: @Composable BoxScope.() -> Unit) {
	Box(modifier.background(LauncherColors.Tile, shape), content = content)
}

/** How dark it gets behind a panel or a card: 40 % of the screen's light stays. */
const val BEHIND = 0.6f

/**
 * A panel at the right edge: travels 32 dp and fades, in 260 ms and out in 180. It stays composed
 * until it's gone, so closing moves too. Every side panel is this one, so they can't drift apart.
 */
@Composable
fun SlidingPanel(visible: Boolean, width: Dp, modifier: Modifier = Modifier, dim: Float = BEHIND, onGone: () -> Unit = {}, content: @Composable BoxScope.() -> Unit) {
	val shown = remember { Animatable(0f) }
	val present by remember { derivedStateOf { shown.value > 0f } }
	LaunchedEffect(visible) {
		if (visible) shown.animateTo(1f, tween(LauncherMotion.PanelIn, easing = LauncherMotion.EaseOut))
		else if (shown.value > 0f) {
			shown.animateTo(0f, tween(LauncherMotion.PanelOut, easing = LauncherMotion.EaseAway))
			onGone()
		}
	}
	if (!visible && !present) return
	Box(Modifier.fillMaxSize()) {
		if (dim > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value * dim }.background(LauncherColors.Black))
		Panel(
			modifier
				.align(Alignment.CenterEnd)
				.fillMaxHeight()
				.padding(LauncherSpacing.XLarge)
				.width(width)
				.graphicsLayer { translationX = (1f - shown.value) * 32.dp.toPx(); alpha = shown.value },
			content = content,
		)
	}
}

/** Subtle solid tile for plain black areas (e.g. app tiles without a banner). */
@Composable
fun Tile(
	modifier: Modifier = Modifier,
	shape: Shape = LauncherShapes.Card,
	content: @Composable BoxScope.() -> Unit,
) {
	Box(
		modifier = modifier
			.background(LauncherColors.Tile, shape),
		content = content,
	)
}

/** Bottom-up dark scrim so text on artwork stays readable from the couch. */
fun Modifier.bottomScrim(shape: Shape = RectangleShape): Modifier = background(
	brush = Brush.verticalGradient(
		0.35f to LauncherColors.Scrim.copy(alpha = 0f),
		1f to LauncherColors.Scrim,
	),
	shape = shape,
)
