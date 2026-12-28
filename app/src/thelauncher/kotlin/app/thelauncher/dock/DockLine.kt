package app.thelauncher.dock

import android.content.Intent
import androidx.compose.runtime.State
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.diag.Diagnostics

/** The white seat, and how far it reaches past the logo on it. */
private val SeatHeight = 48.dp
private val SeatPad = 14.dp

/** A name or sign is never higher than this. */
private const val TALL = 25f

/** How well the apps are seen at rest, and while someone is on their line. */
private const val REST = 0.6f
private const val ON_LINE = 0.8f

/**
 * The dock, one line from edge to edge: white names without boxes, and only the app with the focus has
 * the white seat and its own colours. The first app stands on the far right, under play, and the next to
 * the left of it, so Down from play goes straight to it. Hold OK to move an app: Left and Right move it
 * the way you see it, OK keeps, Back cancels; the caller owns the order meanwhile.
 */
@Composable
fun DockLine(
	apps: List<DockApp>,
	playStationOn: Boolean,
	movingKey: String?,
	/** The first app, under play. */
	first: FocusRequester,
	/** The app that had the focus last. */
	last: FocusRequester,
	onLongPress: (String) -> Unit,
	onMoveBy: (Int) -> Unit,
	onMoveEnd: (Boolean) -> Unit,
	onUp: () -> Unit,
	onDown: () -> Unit,
	modifier: Modifier = Modifier,
) {
	var here by remember { mutableStateOf(false) }
	val seen = animateFloatAsState(if (here) ON_LINE else REST, tween(LauncherMotion.FocusIn, easing = LauncherMotion.EaseOut), label = "dockSeen")
	// Always names. Only a dock from before the limit is fuller, and then they are smaller.
	val fit = minOf(1f, DockStore.MAX_APPS / apps.size.coerceAtLeast(1).toFloat())
	var lastKey by remember { mutableStateOf<String?>(null) }
	val back = apps.firstOrNull { it.key == lastKey } ?: apps.firstOrNull()
	Row(
		modifier
			.fillMaxWidth()
			.onFocusChanged { here = it.hasFocus }
			.onPreviewKeyEvent { e ->
				if (e.type != KeyEventType.KeyDown || movingKey != null) return@onPreviewKeyEvent false
				when (e.key) {
					Key.DirectionDown -> { onDown(); true }
					Key.DirectionUp -> { onUp(); true }
					else -> false
				}
			}
			.focusGroup(),
		horizontalArrangement = if (apps.size == 1) Arrangement.End else Arrangement.SpaceBetween,
		verticalAlignment = Alignment.CenterVertically,
	) {
		apps.asReversed().forEach { app ->
			key(app.key) {
				DockName(
					app, fit, seen,
					on = app.showsStatusDot && playStationOn,
					moving = movingKey == app.key,
					// Down from play always comes to the one under it, Up from Continue watching to where one was.
					modifier = Modifier
						.then(if (app.key == apps.first().key) Modifier.focusRequester(first) else Modifier)
						.then(if (app.key == back?.key) Modifier.focusRequester(last) else Modifier)
						.onFocusChanged { if (it.isFocused) lastKey = app.key },
					onLongPress = { onLongPress(app.key) },
					// The order runs from right to left.
					onMoveBy = { onMoveBy(-it) },
					onMoveEnd = onMoveEnd,
				)
			}
		}
	}
}

@Composable
private fun DockName(
	app: DockApp,
	fit: Float,
	seen: State<Float>,
	on: Boolean,
	moving: Boolean,
	modifier: Modifier,
	onLongPress: () -> Unit,
	onMoveBy: (Int) -> Unit,
	onMoveEnd: (Boolean) -> Unit,
) {
	val context = LocalContext.current
	val interaction = remember { MutableInteractionSource() }
	val progress by animateFocus(interaction, label = "dockName")
	val entry = app.icon
	Box(
		Modifier
			// The logo stands at the edge; its seat reaches past it.
			.layout { m, c ->
				val placed = m.measure(c)
				val pad = SeatPad.roundToPx()
				layout((placed.width - 2 * pad).coerceAtLeast(0), placed.height) { placed.place(-pad, 0) }
			}
			.then(modifier)
			.height(SeatHeight)
			.onPreviewKeyEvent { e ->
				if (!moving || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
				when (e.key) {
					Key.DirectionLeft -> { onMoveBy(-1); true }
					Key.DirectionRight -> { onMoveBy(1); true }
					Key.DirectionUp, Key.DirectionDown -> true
					Key.Enter, Key.DirectionCenter, Key.NumPadEnter -> { onMoveEnd(true); true }
					Key.Back -> { onMoveEnd(false); true }
					else -> false
				}
			}
			.tvClickable(interaction, onLongClick = onLongPress) {
				if (moving) onMoveEnd(true)
				else {
					Diagnostics.count("dock_open:" + app.label)
					runCatching { context.startActivity(app.launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
				}
			}
			.launcherFocus(interaction, cornerRadius = LauncherRadius.Button, scale = LauncherMotion.DockFocusScale, bright = false)
			.drawWithContent {
				if (progress > 0f) drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx()))
				drawContent()
				// The console is on.
				if (on) drawCircle(LauncherColors.StatusOn, 2.5.dp.toPx(), Offset(size.width - SeatPad.toPx() + 4.dp.toPx(), size.height / 2 - 10.dp.toPx()))
				if (moving) {
					val high = 4.dp.toPx()
					val inset = 5.dp.toPx()
					val middle = size.height / 2
					val ends = size.width - inset
					drawPath(Path().apply { moveTo(inset + high, middle - high); lineTo(inset, middle); lineTo(inset + high, middle + high); close() }, LauncherColors.OnFocus)
					drawPath(Path().apply { moveTo(ends - high, middle - high); lineTo(ends, middle); lineTo(ends - high, middle + high); close() }, LauncherColors.OnFocus)
				}
			}
			.padding(horizontal = SeatPad),
		contentAlignment = Alignment.Center,
	) {
		Box(Modifier.graphicsLayer { alpha = seen.value + (1f - seen.value) * progress }) {
			val written = entry?.wordmark != null
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				if (entry != null) {
					// Signs are drawn 5 % larger than asked for.
					val high = if (written) entry.wordmarkHeight.value else entry.glyphSize.height.value * 1.05f
					AppLogo(app, progress, minOf(if (written || entry.saysName) 1.65f else 1.3f, TALL / high) * fit)
				}
				// No lettering of its own: its name, beside its sign.
				if (!written && entry?.saysName != true) BasicText(
					app.label,
					Modifier.widthIn(max = 130.dp * fit),
					style = if (fit < 1f) LauncherType.CardTitle else LauncherType.SectionTitle,
					color = { lerp(LauncherColors.White, LauncherColors.OnFocus, progress) },
					maxLines = 1,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
	}
}
