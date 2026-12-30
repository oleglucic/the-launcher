package app.thelauncher.designsystem.component

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.frostedSurface

/**
 * Primary action button, TV-streaming style (Netflix / Apple TV / Disney+): a bold solid icon and
 * a semibold label on a solid translucent fill at rest; focused, it turns white with black
 * content and grows slightly, so there is only ever one white element on screen. Colours are
 * animated in the draw phase. On a panel ([onImagery] false) it rests on a solid step.
 */
@Composable
fun PillButton(
	text: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	icon: ImageVector? = null,
	onImagery: Boolean = true,
	interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
	onLongClick: (() -> Unit)? = null,
) {
	val progress by animateFocus(interactionSource)
	val restFill = if (onImagery) app.thelauncher.designsystem.Glass.fill else LauncherColors.ButtonRestOnBlack
	Row(
		modifier = modifier
			.tvClickable(interactionSource, onLongClick = onLongClick, onClick = onClick)
			.launcherFocus(interactionSource, cornerRadius = LauncherRadius.Button, scale = LauncherMotion.DockFocusScale, bright = false)
			.height(LauncherSpacing.ButtonHeight)
			.then(if (onImagery) Modifier.frostedSurface(LauncherRadius.Button) else Modifier)
			.drawBehind {
				drawRoundRect(color = lerp(restFill, LauncherColors.White, progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx()))
			}
			.padding(start = if (icon != null) 14.dp else 20.dp, end = 20.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		if (icon != null) {
			Image(
				imageVector = icon,
				contentDescription = null,
				modifier = Modifier.size(16.dp),
				colorFilter = ColorFilter.tint(lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress)),
			)
		}
		BasicText(
			text = text,
			style = ButtonLabel,
			color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) },
			maxLines = 1,
		)
	}
}

/**
 * Square icon-only button (e.g. Info), same height, corners and states as [PillButton].
 * [bare]: only the sign, smaller and without a box, until it's focused.
 * [named]: its name slides out beside the icon while it's focused, for signs that aren't obvious.
 */
@Composable
fun IconSquareButton(
	icon: ImageVector,
	contentDescription: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	onImagery: Boolean = true,
	named: Boolean = false,
	bare: Boolean = false,
	/** The same sign, full: it fills from the bottom up when [on], and empties again. */
	filled: ImageVector? = null,
	on: Boolean = false,
	interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
	val progress by animateFocus(interactionSource)
	val focused by interactionSource.collectIsFocusedAsState()
	val sign = if (bare) 16.dp else 18.dp
	val restFill = if (bare) LauncherColors.White.copy(alpha = 0f) else if (onImagery) app.thelauncher.designsystem.Glass.fill else LauncherColors.ButtonRestOnBlack
	Row(
		modifier = modifier
			.tvClickable(interactionSource, onClick = onClick)
			.launcherFocus(interactionSource, cornerRadius = LauncherRadius.Button, scale = LauncherMotion.DockFocusScale, bright = false)
			.height(LauncherSpacing.ButtonHeight)
			.then(if (onImagery && !bare) Modifier.frostedSurface(LauncherRadius.Button) else Modifier)
			.drawBehind {
				drawRoundRect(color = lerp(restFill, LauncherColors.White, progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx()))
			}
			// The icon keeps its place while the name comes and goes.
			.padding(horizontal = (LauncherSpacing.ButtonHeight - sign) / 2),
		verticalAlignment = Alignment.CenterVertically,
	) {
		FillingSign(icon, filled, on, sign, contentDescription, lerp(if (bare) LauncherColors.TextPrimary.copy(alpha = 0.85f) else LauncherColors.TextPrimary, LauncherColors.OnFocus, progress))
		if (named) AnimatedVisibility(focused, enter = expandHorizontally(tween(LauncherMotion.FocusIn, easing = LauncherMotion.EaseOut)) + fadeIn(tween(LauncherMotion.FocusIn)), exit = shrinkHorizontally(tween(LauncherMotion.FocusOut, easing = LauncherMotion.EaseOut)) + fadeOut(tween(120))) {
			BasicText(contentDescription, Modifier.padding(start = 8.dp, end = 4.dp), style = ButtonLabel, maxLines = 1, softWrap = false, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
		}
	}
}

/** [icon], with [filled] rising over it from the bottom while [on]. */
@Composable
internal fun FillingSign(icon: ImageVector, filled: ImageVector?, on: Boolean, size: Dp, contentDescription: String?, color: Color) {
	val tint = ColorFilter.tint(color)
	Box(Modifier.size(size)) {
		Image(icon, contentDescription, Modifier.fillMaxSize(), colorFilter = tint)
		if (filled != null) {
			val full = animateFloatAsState(if (on) 1f else 0f, tween(if (on) LauncherMotion.Fill else LauncherMotion.FocusOut, easing = LauncherMotion.EaseOut), label = "fill")
			Image(
				filled, null,
				Modifier.fillMaxSize().drawWithContent {
					if (full.value > 0f) clipRect(top = this.size.height * (1f - full.value)) { this@drawWithContent.drawContent() }
				},
				colorFilter = tint,
			)
		}
	}
}

private val ButtonLabel = LauncherType.Button.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
