package app.thelauncher.dock

import app.thelauncher.icons.IconEntry
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.icons.Glyph

/** An app's own logo, [rest]ing in white and in its colours (or black) with the focus. [scale]: 1 is a 30 high pill. */
@Composable
internal fun AppLogo(app: DockApp, progress: Float, scale: Float, rest: Color = Color.White) {
	val entry = app.icon
	// Focused, the wordmark takes its brand colour (Spotify green, Move red…); YouTube switches
	// to its own two-colour artwork so the play triangle stays visible.
	val brand = entry?.brandColor?.let { Color(it) } ?: Color.Black
	val fg = lerp(rest, brand, progress)
	val tint = ColorFilter.tint(fg)
	val wordmarkSize = Modifier.height((entry?.wordmarkHeight ?: 13.dp) * scale)
	when {
		// The name belongs to the two together: a picture that can't be seen has none for a screen reader.
		entry?.wordmarkOnDark != null && entry.wordmarkOnLight != null -> Box(Modifier.semantics { contentDescription = app.label }, contentAlignment = Alignment.Center) {
			Image(painterResource(entry.wordmarkOnDark), null, wordmarkSize.graphicsLayer { alpha = (1f - progress) * rest.alpha }, contentScale = ContentScale.FillHeight)
			Image(painterResource(entry.wordmarkOnLight), null, wordmarkSize.graphicsLayer { alpha = progress }, contentScale = ContentScale.FillHeight)
		}
		entry?.wordmark != null && entry.focusWordmark != null -> Image(
			painterResource(entry.wordmark),
			app.label,
			// White at rest; focused, the brand's silver gradient (drawn through the logo's shape).
			wordmarkSize
				.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
				.drawWithContent {
					drawContent()
					drawRect(
						Brush.verticalGradient(entry.focusWordmark.map { lerp(rest, Color(it), progress) }),
						blendMode = androidx.compose.ui.graphics.BlendMode.SrcIn,
					)
				},
			contentScale = ContentScale.FillHeight,
			colorFilter = ColorFilter.tint(Color.White),
		)
		entry?.wordmark != null -> Image(
			painterResource(entry.wordmark),
			app.label,
			wordmarkSize,
			contentScale = ContentScale.FillHeight,
			colorFilter = tint,
		)
		entry != null -> {
			val g = entry.glyph
			val size = Modifier.size(entry.glyphSize.width * scale * 1.05f, entry.glyphSize.height * scale * 1.05f)
			when (g) {
				is Glyph.Drawable -> Image(painterResource(g.resId), app.label, size, contentScale = ContentScale.Fit, colorFilter = tint)
				is Glyph.Vector -> Image(g.image, app.label, size, contentScale = ContentScale.Fit, colorFilter = tint)
			}
		}
		else -> BasicText(
			app.label,
			Modifier.padding(horizontal = 12.dp),
			style = LauncherType.SectionTitle.copy(fontSize = LauncherType.SectionTitle.fontSize * 1.15f),
			color = { fg },
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

/** An app's sign alone, at most [high] and [wide], beside its name: white, or in its colours with [progress]. */
@Composable
internal fun AppSign(entry: IconEntry, progress: Float, high: Dp, wide: Dp, modifier: Modifier = Modifier) {
	val shape = entry.glyphSize
	val by = minOf(high / shape.height, wide / shape.width)
	val tint = ColorFilter.tint(lerp(Color.White, signColor(entry.signColor ?: entry.brandColor), progress))
	val size = modifier.size(shape.width * by, shape.height * by)
	when (val g = entry.glyph) {
		is Glyph.Drawable -> Image(painterResource(g.resId), null, size, contentScale = ContentScale.Fit, colorFilter = tint)
		is Glyph.Vector -> Image(g.image, null, size, contentScale = ContentScale.Fit, colorFilter = tint)
	}
}

/** A colour that can hardly be seen on white (less than 3 : 1) is drawn black. */
internal fun signColor(brand: Long?): Color = brand?.let { Color(it) }?.takeIf { 1.05f / (it.luminance() + 0.05f) >= 3f } ?: Color.Black
