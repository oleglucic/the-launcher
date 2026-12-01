package app.thelauncher.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherShapes

/**
 * Frosted glass panel. Use ONLY on top of imagery (hero, now playing).
 *
 * No live blur: a translucent white tint with a faint top highlight and hairline border.
 * Where real frosting is needed, the screen draws a precomputed, downscaled blurred copy of
 * the image behind the panel (decided per screen after measuring on the TV).
 */
@Composable
fun GlassPanel(
	modifier: Modifier = Modifier,
	shape: Shape = LauncherShapes.Panel,
	strong: Boolean = false,
	corner: androidx.compose.ui.unit.Dp = app.thelauncher.designsystem.LauncherRadius.Panel,
	content: @Composable BoxScope.() -> Unit,
) {
	val adaptive = app.thelauncher.designsystem.Glass.fill
	val fill = if (strong) adaptive else adaptive.copy(alpha = adaptive.alpha * 0.7f)
	Box(
		modifier = modifier
			.then(app.thelauncher.designsystem.frostedModifier(corner))
			.background(
				brush = Brush.verticalGradient(listOf(fill.copy(alpha = fill.alpha * 1.4f), fill)),
				shape = shape,
			),
		content = content,
	)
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
			.background(LauncherColors.Tile, shape)
			.border(1.dp, LauncherColors.TileBorder, shape),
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
