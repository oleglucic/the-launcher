package app.thelauncher.dock

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.icons.Glyph
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.icons.IconDatabase
import nl.ndat.tvlauncher.R

/** An app's own logo, [rest]ing in white and in its colours (or black) with the focus. [scale]: 1 is a 30 high pill. [sign]: only its sign, also when it has a name to write. */
@Composable
internal fun AppLogo(app: DockApp, progress: Float, scale: Float, rest: Color = Color.White, sign: Boolean = false) {
	val entry = app.icon
	// Focused, the wordmark takes its brand colour (Spotify green, Move red…); YouTube switches
	// to its own two-colour artwork so the play triangle stays visible.
	val brand = entry?.brandColor?.let { Color(it) } ?: Color.Black
	val fg = lerp(rest, brand, progress)
	val tint = ColorFilter.tint(fg)
	val wordmarkSize = Modifier.height((entry?.wordmarkHeight ?: 13.dp) * scale)
	when {
		!sign && entry?.wordmarkOnDark != null && entry.wordmarkOnLight != null -> Box(contentAlignment = Alignment.Center) {
			Image(painterResource(entry.wordmarkOnDark), app.label, wordmarkSize.graphicsLayer { alpha = (1f - progress) * rest.alpha }, contentScale = ContentScale.FillHeight)
			Image(painterResource(entry.wordmarkOnLight), null, wordmarkSize.graphicsLayer { alpha = progress }, contentScale = ContentScale.FillHeight)
		}
		!sign && entry?.wordmark != null && entry.focusWordmark != null -> Image(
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
		!sign && entry?.wordmark != null -> Image(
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

/**
 * Art for items without a TV banner (HDMI inputs, apps without one). Known brands get a brand
 * tile (Move: its red-orange gradient with the white wordmark), others our monochrome glyph.
 */
@Composable
fun BrandOrGlyphTile(key: String, modifier: Modifier = Modifier) {
	val entry = IconDatabase[key]
	if (key == IconDatabase.MOVE_INPUT || key == IconDatabase.MOVE) {
		Box(
			modifier
				.fillMaxSize()
				.background(Brush.linearGradient(listOf(Color(0xFFC4122F), Color(0xFFF26A21))), LauncherShapes.Card),
			contentAlignment = Alignment.Center,
		) {
			Image(
				painterResource(R.drawable.dock_wordmark_move),
				"MOVE",
				Modifier.height(26.dp),
				contentScale = ContentScale.FillHeight,
				colorFilter = ColorFilter.tint(Color.White),
			)
		}
		return
	}
	val tint = ColorFilter.tint(LauncherColors.TextPrimary.copy(alpha = 0.85f))
	Tile(modifier.fillMaxSize()) {
		val center = Modifier.align(Alignment.Center).size(34.dp)
		when (val g = entry?.glyph) {
			is Glyph.Drawable -> Image(painterResource(g.resId), null, center, contentScale = ContentScale.Fit, colorFilter = tint)
			is Glyph.Vector -> Image(g.image, null, center, contentScale = ContentScale.Fit, colorFilter = tint)
			null -> Image(painterResource(R.drawable.ic_hdmi), null, center, contentScale = ContentScale.Fit, colorFilter = tint)
		}
	}
}
