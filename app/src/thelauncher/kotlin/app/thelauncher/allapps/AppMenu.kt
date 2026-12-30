package app.thelauncher.allapps

import kotlin.math.roundToInt
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Offset
import app.thelauncher.designsystem.component.glow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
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

/** Room around the menu for its light. */
private val Around = 14.dp

/** Beside a button: to the right of it, or to the left when there's no room. */
private class BesideAnchor(private val pad: Int, private val gap: Int) : PopupPositionProvider {
	var onLeft by mutableStateOf(false)
		private set

	override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
		val wide = popupContentSize.width - 2 * pad
		val high = popupContentSize.height - 2 * pad
		val right = anchorBounds.right + gap
		onLeft = right + wide > windowSize.width
		val x = if (onLeft) anchorBounds.left - gap - wide else right
		val y = anchorBounds.top.coerceAtMost(windowSize.height - high - pad).coerceAtLeast(0)
		return IntOffset(x.coerceAtLeast(0) - pad, y - pad)
	}
}

/** Over the picture itself as it's drawn while focused, with the menu beside it: one window, so one light around both. */
private class OverAnchor(val picture: IntSize, private val pad: Int) : PopupPositionProvider {
	var onLeft by mutableStateOf(false)
		private set
	/** How far the menu begins above the picture, when there's too little room below. */
	var up by mutableIntStateOf(0)
		private set
	var placed by mutableStateOf(false)
		private set
	/** What the menu hangs on. */
	var parent: LayoutCoordinates? = null

	override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
		// The bounds mix the grown picture's corner with its size at rest; its middle never moves.
		val middle = parent?.takeIf { it.isAttached }?.let { it.localToWindow(Offset(it.size.width / 2f, it.size.height / 2f)) }
			?: Offset(anchorBounds.center.x.toFloat(), anchorBounds.center.y.toFloat())
		val left = (middle.x - picture.width / 2f).roundToInt()
		val top = (middle.y - picture.height / 2f).roundToInt()
		val high = popupContentSize.height - 2 * pad
		onLeft = left + popupContentSize.width - pad > windowSize.width
		up = (top + high - (windowSize.height - pad)).coerceIn(0, (high - picture.height).coerceAtLeast(0))
		placed = true
		val x = if (onLeft) left + picture.width + pad - popupContentSize.width else left - pad
		return IntOffset(x, top - up - pad)
	}
}

/**
 * Small menu beside what it belongs to (add to dock, app info, mark as watched…). It opens out of
 * that edge, clipped, so its words stand still, and folds back before anything it did shows.
 * Must be placed inside the anchor's layout (Popup anchors to its parent). Back closes it.
 * [joined]: the size of a picture. The menu is then its extension, over the neighbours, with one
 * light around both; the picture leaves its own out ([launcherFocus]'s `lit`).
 */
@Composable
fun AppMenu(title: String?, entries: List<MenuEntry>, onDismiss: () -> Unit, width: Dp = 190.dp, joined: DpSize? = null, scale: Float = LauncherMotion.FocusScale, corner: Dp = LauncherRadius.Card) {
	val first = remember { FocusRequester() }
	val density = LocalDensity.current
	val pad = with(density) { Around.roundToPx() }
	// As big as it's drawn while focused.
	val picture = joined?.let { it * scale }
	val over = remember { picture?.let { with(density) { OverAnchor(IntSize(it.width.roundToPx(), it.height.roundToPx()), pad) } } }
	val beside = remember { BesideAnchor(pad, with(density) { 8.dp.roundToPx() }) }
	val open = remember { Animatable(0f) }
	/** Set once: it folds back, then this happens. */
	var then by remember { mutableStateOf<(() -> Unit)?>(null) }
	LaunchedEffect(then) {
		val after = then
		if (after == null) open.animateTo(1f, tween(LauncherMotion.MenuIn, easing = LauncherMotion.EaseOut))
		else {
			open.animateTo(0f, tween(LauncherMotion.MenuOut, easing = LauncherMotion.EaseAway))
			after()
		}
	}
	fun leave(after: () -> Unit) { if (then == null) then = after }
	val latest by rememberUpdatedState(onDismiss)
	if (over != null) Layout({}, Modifier.onGloballyPositioned { over.parent = it.parentLayoutCoordinates }) { _, _ -> layout(0, 0) {} }
	Popup(
		popupPositionProvider = over ?: beside,
		onDismissRequest = { leave { latest() } },
		// While it folds back the keys already go to what's behind it.
		properties = PopupProperties(focusable = then == null, dismissOnBackPress = true, dismissOnClickOutside = true, clippingEnabled = false),
	) {
		val onLeft = over?.onLeft ?: beside.onLeft
		val round = LauncherRadius.Panel
		val shape = when {
			over == null -> LauncherShapes.Panel
			onLeft -> RoundedCornerShape(topStart = round, bottomStart = round)
			else -> RoundedCornerShape(topEnd = round, bottomEnd = round)
		}
		val overlap = LauncherRadius.Card
		Row(
			Modifier
				.drawBehind {
					if (over == null || !over.placed) return@drawBehind
					// From the picture's outer edge to where the menu has come: the light widens with it.
					val p = open.value
					val edge = Around.toPx()
					val wide = over.picture.width + (size.width - 2 * edge - over.picture.width) * p
					val left = if (onLeft) size.width - edge - wide else edge
					val top = edge + over.up * (1f - p)
					val bottom = edge + (over.up + over.picture.height) + (size.height - 2 * edge - over.up - over.picture.height) * p
					glow(left, top, left + wide, bottom, corner.toPx(), 0.26f)
					// A menu taller than its picture: the panel goes on around the picture, so both stay one block.
					val pictureTop = edge + over.up
					val pictureLeft = if (onLeft) size.width - edge - over.picture.width else edge
					val bend = CornerRadius(corner.toPx())
					val hole = Path().apply {
						addRoundRect(RoundRect(pictureLeft, pictureTop, pictureLeft + over.picture.width, pictureTop + over.picture.height, bend))
					}
					clipPath(hole, ClipOp.Difference) { drawRoundRect(LauncherColors.Tile, Offset(left, top), Size(wide, bottom - top), bend) }
				}
				.padding(Around),
		) {
			if (picture != null && !onLeft) Spacer(Modifier.width(picture.width - overlap))
			Box(
				Modifier
					.drawWithContent {
						val p = open.value
						if (p <= 0f) return@drawWithContent
						val shown = size.width * p
						clipRect(left = if (onLeft) size.width - shown else 0f, right = if (onLeft) size.width else shown) { this@drawWithContent.drawContent() }
					}
					.width(width)
					.heightIn(min = picture?.height ?: 0.dp)
					.background(LauncherColors.Tile, shape),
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
						MenuRow(entry, if (index == 0) Modifier.focusRequester(first) else Modifier) { leave(entry.onSelect) }
					}
				}
			}
			if (picture != null && onLeft) Spacer(Modifier.width(picture.width - overlap))
		}
	}
	// By name: the actions are new objects each time the screen behind changes, and focus must stay put.
	LaunchedEffect(entries.map { it.label }) { runCatching { first.requestFocus() } }
}

@Composable
private fun MenuRow(entry: MenuEntry, modifier: Modifier, onClick: () -> Unit) {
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
			.tvClickable(interactionSource = interaction, onClick = onClick)
			.padding(horizontal = 12.dp, vertical = 7.dp),
	)
}
