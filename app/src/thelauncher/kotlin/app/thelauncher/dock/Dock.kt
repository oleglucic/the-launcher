package app.thelauncher.dock

import app.thelauncher.diag.Diagnostics
import android.content.ActivityNotFoundException
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.onPreviewKeyEvent
import app.thelauncher.designsystem.component.SelectKeys
import app.thelauncher.designsystem.component.isFreshSelectDown
import app.thelauncher.designsystem.component.tvClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.icons.Glyph
import timber.log.Timber

private val HitSize = 30.dp // ~60 design px
private val GlyphPad = 7.dp // each side: equal visible gaps between logos, whatever their width
private val PillPadding = 14.dp
private val DotSize = 5.dp

/** Fallback pill label: sized/weighted to match the wordmarks' lettering, not body text. */
private val PillLabel = LauncherType.Button.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold)

/** One-shot request to focus a dock item (e.g. after "Move in dock" from All apps). */
data class DockFocusRequest(val key: String, val nonce: Int)

/**
 * Top bar dock: small monochrome glyphs (75 % at rest, no tiles). The focused one morphs into
 * a white pill showing only the app's wordmark in black; neighbours slide aside as it grows.
 *
 * Move mode ([movingKey] set): Left/Right move the item, OK confirms, Back cancels. The caller
 * owns the order while moving and passes the live order in [apps].
 */
@Composable
fun Dock(
	apps: List<DockApp>,
	playStationOn: Boolean,
	modifier: Modifier = Modifier,
	movingKey: String? = null,
	focusRequest: DockFocusRequest? = null,
	onLongPress: (key: String) -> Unit = {},
	onMoveBy: (delta: Int) -> Unit = {},
	onMoveEnd: (commit: Boolean) -> Unit = {},
	glyphColor: Color = LauncherColors.White,
) {
	val tint by animateColorAsState(glyphColor, tween(400), label = "dockTone")
	Row(
		modifier = modifier.focusRestorer().focusGroup(),
		horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		apps.forEach { app ->
			key(app.key) {
				DockItem(
					app = app,
					statusOn = app.showsStatusDot && playStationOn,
					glyphColor = tint,
					moving = app.key == movingKey,
					focusRequest = focusRequest?.takeIf { it.key == app.key },
					onLongPress = { onLongPress(app.key) },
					onMoveBy = onMoveBy,
					onMoveEnd = onMoveEnd,
				)
			}
		}
	}
}

private class MoveConfirm { var armed = false }

@Composable
private fun DockItem(
	app: DockApp,
	statusOn: Boolean,
	glyphColor: Color,
	moving: Boolean,
	focusRequest: DockFocusRequest?,
	onLongPress: () -> Unit,
	onMoveBy: (Int) -> Unit,
	onMoveEnd: (Boolean) -> Unit,
) {
	val context = LocalContext.current
	val interaction = remember { MutableInteractionSource() }
	val focused by interaction.collectIsFocusedAsState()
	val focusRequester = remember { FocusRequester() }
	LaunchedEffect(focusRequest?.nonce) { if (focusRequest != null) runCatching { focusRequester.requestFocus() } }

	// Colour/opacity: ~220 ms ease. Width: gentle spring, no bounce.
	val progress by animateFocus(interaction, label = "dock")
	val widthProgress by animateFloatAsState(
		targetValue = if (focused) 1f else 0f,
		animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
		label = "dockWidth",
	)
	val arrows by animateFloatAsState(if (moving) 1f else 0f, tween(LauncherMotion.FocusIn), label = "moveArrows")
	val moveConfirm = remember { MoveConfirm() }
	val glyphBounds = remember { IntArray(2) } // set in layout, read when drawing the status dot
	LaunchedEffect(moving) { moveConfirm.armed = false }

	Layout(
		modifier = Modifier
			.semantics { contentDescription = app.label }
			.height(HitSize)
			.graphicsLayer {
				val s = 1f + (LauncherMotion.DockFocusScale - 1f) * progress
				scaleX = s
				scaleY = s
			}
			.drawBehind {
				if (progress > 0f) {
					drawRoundRect(
						color = LauncherColors.White.copy(alpha = progress),
						cornerRadius = CornerRadius(LauncherRadius.Button.toPx()),
					)
				}
			}
			.drawWithContent {
				drawContent()
				if (statusOn) {
					val r = DotSize.toPx() / 2
					val p = widthProgress
					// Rest: top-right of the glyph. Focused: inside the pill, after the wordmark.
					val rest = Offset(size.width / 2 + glyphBounds[0] / 2f, size.height / 2 - glyphBounds[1] / 2f + r)
					val pill = Offset(size.width - PillPadding.toPx() / 2 - r / 2, size.height / 2)
					drawCircle(LauncherColors.StatusOn, radius = r, center = rest + (pill - rest) * p)
				}
			}
			.drawWithContent {
				drawContent()
				// Move mode: small ‹ › arrows inside the pill's ends.
				val a = arrows
				if (a > 0f) {
					val h = 3.5.dp.toPx()
					val inset = 5.dp.toPx()
					val cy = size.height / 2
					val color = LauncherColors.OnFocus.copy(alpha = a)
					drawPath(Path().apply { moveTo(inset + h, cy - h); lineTo(inset, cy); lineTo(inset + h, cy + h); close() }, color)
					val r = size.width - inset
					drawPath(Path().apply { moveTo(r - h, cy - h); lineTo(r, cy); lineTo(r - h, cy + h); close() }, color)
				}
			}
			.clipToBounds()
			.focusRequester(focusRequester)
			.onPreviewKeyEvent { event ->
				val n = event.nativeKeyEvent
				if (!moving) {
					// Menu key = long press. Everything else goes to tvClickable / focus.
					if (n.keyCode == AndroidKeyEvent.KEYCODE_MENU && n.action == AndroidKeyEvent.ACTION_DOWN && n.repeatCount == 0) {
						onLongPress(); true
					} else {
						false
					}
				} else {
					val down = n.action == AndroidKeyEvent.ACTION_DOWN
					when (n.keyCode) {
						AndroidKeyEvent.KEYCODE_DPAD_LEFT -> { if (down) onMoveBy(-1); true }
						AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) onMoveBy(1); true }
						AndroidKeyEvent.KEYCODE_BACK -> { if (down && n.repeatCount == 0) onMoveEnd(false); true }
						in SelectKeys -> {
							// Confirm only on a NEW press: the held OK that started move mode keeps
							// sending repeats and a release, which must not confirm.
							if (n.isFreshSelectDown()) moveConfirm.armed = true
							if (n.action == AndroidKeyEvent.ACTION_UP && moveConfirm.armed) {
								moveConfirm.armed = false
								onMoveEnd(true)
							}
							true
						}
						else -> true // stay put while moving
					}
				}
			}
			.tvClickable(interactionSource = interaction, onLongClick = onLongPress) {
				try {
					Diagnostics.count("dock_open:" + app.label)
					context.startActivity(app.launchIntent)
				} catch (e: ActivityNotFoundException) {
					Timber.w(e, "Can't open %s", app.key)
				} catch (e: SecurityException) {
					Timber.w(e, "Can't open %s", app.key)
				}
			},
		content = {
			// 0: glyph (fades out)
			DockGlyph(app, glyphColor, Modifier.graphicsLayer { alpha = 0.75f * (1f - progress) })
			// 1: wordmark (fades in)
			DockWordmark(app, Modifier.graphicsLayer { alpha = progress })
		},
	) { measurables, constraints ->
		val loose = Constraints(maxHeight = constraints.maxHeight)
		val glyph = measurables[0].measure(loose)
		val wordmark = measurables[1].measure(loose)
		val restWidth = glyph.width + 2 * GlyphPad.roundToPx()
		val pillWidth = wordmark.width + 2 * PillPadding.roundToPx()
		val width = lerp(restWidth.toFloat(), maxOf(restWidth, pillWidth).toFloat(), widthProgress).toInt()
		val height = HitSize.roundToPx()
		glyphBounds[0] = glyph.width
		glyphBounds[1] = glyph.height
		layout(width, height) {
			glyph.place((width - glyph.width) / 2, (height - glyph.height) / 2)
			wordmark.place((width - wordmark.width) / 2, (height - wordmark.height) / 2)
		}
	}
}

@Composable
private fun DockGlyph(app: DockApp, color: Color, modifier: Modifier) {
	val tint = ColorFilter.tint(color)
	val size = app.icon?.glyphSize ?: DpSize(16.dp, 16.dp)
	when (val glyph = app.icon?.glyph) {
		is Glyph.Drawable -> Image(painterResource(glyph.resId), null, modifier.size(size), contentScale = ContentScale.Fit, colorFilter = tint)
		is Glyph.Vector -> Image(glyph.image, null, modifier.size(size), contentScale = ContentScale.Fit, colorFilter = tint)
		null -> BasicText(app.label.take(1), modifier, style = PillLabel, color = { LauncherColors.White })
	}
}

@Composable
private fun DockWordmark(app: DockApp, modifier: Modifier) {
	val wordmark = app.icon?.wordmark
	if (wordmark != null) {
		// Vector wordmarks carry their own black/white; PNG masks (Nuvio) are tinted black.
		Image(
			painter = painterResource(wordmark),
			contentDescription = null,
			modifier = modifier.height(app.icon?.wordmarkHeight ?: 13.dp),
			colorFilter = if (app.icon?.wordmarkIsMask == true) ColorFilter.tint(LauncherColors.OnFocus) else null,
		)
	} else {
		BasicText(app.label, modifier, style = PillLabel, color = { LauncherColors.OnFocus }, maxLines = 1)
	}
}
