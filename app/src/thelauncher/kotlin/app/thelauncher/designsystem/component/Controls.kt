package app.thelauncher.designsystem.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherSpacing

/**
 * Progress bar. Moves smoothly between position updates (linear over [updateIntervalMs])
 * instead of jumping; drawn entirely in the draw phase.
 */
@Composable
fun ProgressBar(
	fraction: Float,
	modifier: Modifier = Modifier,
	updateIntervalMs: Int = 1000,
) {
	val animated by animateFloatAsState(
		targetValue = fraction.coerceIn(0f, 1f),
		animationSpec = tween(updateIntervalMs, easing = LinearEasing),
		label = "progress",
	)
	Box(
		modifier = modifier
			.fillMaxWidth()
			.height(LauncherSpacing.ProgressHeight)
			.drawBehind {
				val r = CornerRadius(size.height / 2)
				drawRoundRect(LauncherColors.ProgressTrack, cornerRadius = r)
				drawRoundRect(LauncherColors.ProgressFill, size = Size(size.width * animated, size.height), cornerRadius = r)
			},
	)
}

/**
 * Carousel position dots; the active one stretches. Width animates in the layout phase. With
 * [progress], the active dot fills left to right as its slide's time runs (read in the draw
 * phase only, so it never recomposes).
 */
@Composable
fun CarouselDots(count: Int, selected: Int, modifier: Modifier = Modifier, progress: (() -> Float)? = null) {
	Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
		repeat(count) { index ->
			val active = index == selected
			val width = animateDpAsState(if (active) (if (progress != null) 24.dp else 18.dp) else 6.dp, tween(LauncherMotion.HeroTextIn, easing = LauncherMotion.EaseInOut), label = "dot")
			val alpha = animateFloatAsState(if (active) 1f else 0.35f, tween(LauncherMotion.HeroTextIn), label = "dotAlpha")
			Box(
				Modifier
					.layout { measurable, _ ->
						val w = width.value.roundToPx()
						val h = 3.dp.roundToPx()
						val placeable = measurable.measure(Constraints.fixed(w, h))
						layout(w, h) { placeable.place(0, 0) }
					}
					.clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
					.drawBehind { drawRect(Color.White.copy(alpha = if (active && progress != null) 0.35f else alpha.value)) },
			) {
				// The fill is drawn once and only scaled in its graphics layer as progress moves:
				// a smooth glide that costs no redraw (see HeroSection's slideProgress).
				if (active && progress != null) {
					Box(
						Modifier
							.fillMaxSize()
							.graphicsLayer {
								scaleX = progress().coerceIn(0f, 1f)
								transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
							}
							.drawBehind { drawRect(Color.White) },
					)
				}
			}
		}
	}
}

/**
 * Single-line text that glides when it's wider than its space (brief: wait ~2 s, ~35 dp/s,
 * pause, repeat a few times) with soft fade masks on both edges. Short text never moves.
 * Set [active] = false while idle, in ambient mode, or off screen.
 */
@Composable
fun MarqueeText(
	text: String,
	style: TextStyle,
	modifier: Modifier = Modifier,
	color: Color = LauncherColors.TextPrimary,
	active: Boolean = true,
) {
	// Latched: once the text overflowed at its real width, the marquee re-measures it unbounded.
	var overflows by remember(text) { mutableStateOf(false) }

	Box(modifier = modifier) {
		BasicText(
			text = text,
			style = style,
			color = { color },
			maxLines = 1,
			softWrap = false,
			overflow = if (active) TextOverflow.Clip else TextOverflow.Ellipsis,
			onTextLayout = { if (it.didOverflowWidth) overflows = true },
			modifier = if (overflows && active) {
				Modifier
					.edgeFade()
					.basicMarquee(
						iterations = LauncherMotion.MarqueeIterations,
						initialDelayMillis = LauncherMotion.MarqueeDelay,
						repeatDelayMillis = LauncherMotion.MarqueeDelay,
						spacing = MarqueeSpacing.fractionOfContainer(1f / 4f),
						velocity = LauncherMotion.MarqueeVelocity,
					)
			} else {
				Modifier
			},
		)
	}
}

/** Fades the left and right 16 dp of the content to transparent. */
private fun Modifier.edgeFade(): Modifier = this
	.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
	.drawWithContent {
		drawContent()
		val fade = 16.dp.toPx().coerceAtMost(size.width / 4)
		drawRect(
			brush = Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = fade),
			size = Size(fade, size.height),
			blendMode = BlendMode.DstIn,
		)
		drawRect(
			brush = Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - fade, endX = size.width),
			topLeft = Offset(size.width - fade, 0f),
			size = Size(fade, size.height),
			blendMode = BlendMode.DstIn,
		)
	}
