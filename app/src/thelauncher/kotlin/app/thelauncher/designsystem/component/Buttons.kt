package app.thelauncher.designsystem.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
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
 * animated in the draw phase.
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
			.launcherFocus(interactionSource, cornerRadius = LauncherRadius.Button, scale = LauncherMotion.DockFocusScale, ring = false)
			.height(LauncherSpacing.ButtonHeight)
			.then(if (onImagery) Modifier.frostedSurface(LauncherRadius.Button) else Modifier)
			.drawBehind {
				drawRoundRect(color = lerp(restFill, LauncherColors.White, progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx()))
			}
			.tvClickable(interactionSource, onLongClick = onLongClick, onClick = onClick)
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

/** Square icon-only button (e.g. Info), same height, corners and states as [PillButton]. */
@Composable
fun IconSquareButton(
	icon: ImageVector,
	contentDescription: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	onImagery: Boolean = true,
	interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
	val progress by animateFocus(interactionSource)
	val restFill = if (onImagery) app.thelauncher.designsystem.Glass.fill else LauncherColors.ButtonRestOnBlack
	Box(
		modifier = modifier
			.launcherFocus(interactionSource, cornerRadius = LauncherRadius.Button, scale = LauncherMotion.DockFocusScale, ring = false)
			.size(LauncherSpacing.ButtonHeight)
			.then(if (onImagery) Modifier.frostedSurface(LauncherRadius.Button) else Modifier)
			.drawBehind {
				drawRoundRect(color = lerp(restFill, LauncherColors.White, progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx()))
			}
			.tvClickable(interactionSource, onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		Image(
			imageVector = icon,
			contentDescription = contentDescription,
			modifier = Modifier.size(18.dp),
			colorFilter = ColorFilter.tint(lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress)),
		)
	}
}

private val ButtonLabel = LauncherType.Button.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)

/** Round icon button (player controls). [large] is the main play/pause control. */
@Composable
fun CircleIconButton(
	icon: ImageVector,
	contentDescription: String,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	large: Boolean = false,
	interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
	val progress by animateFocus(interactionSource)
	val size: Dp = if (large) LauncherSpacing.IconButtonSizeLarge else LauncherSpacing.IconButtonSize
	// The large control rests white (it's the main action); small ones rest as glass.
	val restFill: Color = if (large) LauncherColors.White else LauncherColors.GlassFillStrong
	val restIcon: Color = if (large) LauncherColors.OnFocus else LauncherColors.TextPrimary

	Box(
		modifier = modifier
			.launcherFocus(interactionSource, cornerRadius = size / 2, ring = large)
			.size(size)
			.drawBehind {
				drawCircle(color = lerp(restFill, LauncherColors.White, progress))
				drawCircle(color = lerp(LauncherColors.GlassBorder, LauncherColors.White, progress), style = Stroke(1.dp.toPx()))
			}
			.clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
		contentAlignment = Alignment.Center,
	) {
		Image(
			imageVector = icon,
			contentDescription = contentDescription,
			modifier = Modifier.size(size * 0.42f),
			colorFilter = ColorFilter.tint(lerp(restIcon, LauncherColors.OnFocus, progress)),
		)
	}
}
