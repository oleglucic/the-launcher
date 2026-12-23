package app.thelauncher.allapps

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.tvClickable

data class MenuEntry(val label: String, val onSelect: () -> Unit)

/** Opens to the right of the anchor, or to the left when there's no room. */
private object BesideAnchor : PopupPositionProvider {
	override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
		val gap = 12
		val right = anchorBounds.right + gap
		val x = if (right + popupContentSize.width <= windowSize.width) right else anchorBounds.left - gap - popupContentSize.width
		val y = anchorBounds.top.coerceAtMost(windowSize.height - popupContentSize.height).coerceAtLeast(0)
		return IntOffset(x.coerceAtLeast(0), y)
	}
}

/**
 * Grows out of the anchor's side, as tall as the anchor at least: for posters. [grown]: how much
 * bigger the focused anchor is drawn than it is.
 */
private class JoinedToAnchor(private val grown: Float, private val overlap: Int) : PopupPositionProvider {
	var onLeft by mutableStateOf(false)
		private set

	override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
		val more = (anchorBounds.width * (grown - 1f) / 2).toInt() - overlap
		val right = anchorBounds.right + more
		onLeft = right + popupContentSize.width > windowSize.width
		val x = if (onLeft) anchorBounds.left - more - popupContentSize.width else right
		val y = (anchorBounds.top - anchorBounds.height * (grown - 1f) / 2).toInt()
		return IntOffset(x.coerceAtLeast(0), y.coerceAtMost(windowSize.height - popupContentSize.height).coerceAtLeast(0))
	}
}

/**
 * Small menu next to an app tile (Add to dock, Move in dock, App info, Uninstall…).
 * Must be placed inside the anchor's layout (Popup anchors to its parent). Back closes it.
 * [joined]: the height of a poster, whose extension the menu then is, over the posters next to it.
 */
@Composable
fun AppMenu(title: String?, entries: List<MenuEntry>, onDismiss: () -> Unit, width: Dp = 190.dp, joined: Dp? = null) {
	val first = remember { FocusRequester() }
	val overlap = with(LocalDensity.current) { LauncherRadius.Card.roundToPx() }
	val beside = remember { if (joined != null) JoinedToAnchor(LauncherMotion.FocusScale, overlap) else null }
	// Slides out of the poster.
	val out = remember { Animatable(if (joined != null) 0f else 1f) }
	LaunchedEffect(Unit) { out.animateTo(1f, tween(LauncherMotion.FocusIn, easing = LauncherMotion.EaseOut)) }
	Popup(
		popupPositionProvider = beside ?: BesideAnchor,
		onDismissRequest = onDismiss,
		properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true),
	) {
		val corner = LauncherRadius.Panel
		val shape = when (beside?.onLeft) {
			null -> LauncherShapes.Panel
			true -> RoundedCornerShape(topStart = corner, bottomStart = corner)
			false -> RoundedCornerShape(topEnd = corner, bottomEnd = corner)
		}
		Tile(
			Modifier
				.graphicsLayer { alpha = out.value; translationX = (1f - out.value) * 14.dp.toPx() * if (beside?.onLeft == true) 1f else -1f }
				.width(width)
				.heightIn(min = joined?.times(LauncherMotion.FocusScale) ?: 0.dp),
			shape = shape,
		) {
			Column(Modifier.padding(6.dp)) {
				if (title != null) {
					BasicText(
						title,
						Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
						style = LauncherType.Label,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
						color = { LauncherColors.TextTertiary },
					)
				}
				entries.forEachIndexed { index, entry ->
					MenuRow(entry, if (index == 0) Modifier.focusRequester(first) else Modifier)
				}
			}
		}
	}
	// By name: the actions are new objects each time the screen behind changes, and focus must stay put.
	LaunchedEffect(entries.map { it.label }) { runCatching { first.requestFocus() } }
}

@Composable
private fun MenuRow(entry: MenuEntry, modifier: Modifier) {
	val interaction = remember { MutableInteractionSource() }
	val progress by animateFocus(interaction, label = "menu")
	BasicText(
		text = entry.label,
		style = LauncherType.Button,
		color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) },
		maxLines = 1,
		modifier = modifier
			.fillMaxWidth()
			.height(30.dp)
			.drawBehind {
				if (progress > 0f) drawRoundRect(LauncherColors.White.copy(alpha = progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx()))
			}
			// tvClickable ignores the held OK that opened this menu (it started on the tile).
			.tvClickable(interactionSource = interaction, onClick = entry.onSelect)
			.padding(horizontal = 12.dp, vertical = 7.dp),
	)
}
