package app.thelauncher.dock

import app.thelauncher.diag.Diagnostics
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.apps.Banners
import app.thelauncher.apps.LauncherItem
import app.thelauncher.designsystem.Glass
import app.thelauncher.designsystem.frostedSurface
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.icons.Glyph
import app.thelauncher.designsystem.component.Tile
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.launcherFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.icons.IconDatabase
import nl.ndat.tvlauncher.R

// Same width and gap as the Continue watching cards, so apps and cards line up in columns; shorter,
// since a wordmark needs less height than artwork.
private val BigTileWidth = 161.dp
private val BigTileHeight = 66.dp

/** Wordmarks are sized for the 30 dp top-bar pill; tiles show them this much bigger. */
private const val WordmarkScale = 1.9f

/**
 * Large dock for shared/family TVs (dock position "below the hero"): a row of the apps' own
 * colourful TV banners with names underneath, easy to recognise from the sofa. Same apps, order,
 * long-press move mode (Left/Right, OK keeps, Back cancels) as the top-bar dock.
 */
@Composable
fun BigDock(
	apps: List<DockApp>,
	items: List<LauncherItem>,
	movingKey: String?,
	focusRequest: DockFocusRequest?,
	onLongPress: (String) -> Unit,
	onMoveBy: (Int) -> Unit,
	onMoveEnd: (Boolean) -> Unit,
	modifier: Modifier = Modifier,
	/** Down from the apps when nothing is below them: opens All apps. Returns true if handled. */
	onDown: () -> Boolean = { false },
) {
	val byKey = remember(items) { items.associateBy { it.key } }
	Row(
		modifier.onPreviewKeyEvent { e ->
			e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && movingKey == null && onDown()
		},
		horizontalArrangement = Arrangement.spacedBy(14.dp),
	) {
		apps.forEachIndexed { index, app ->
			val requester = remember(app.key) { FocusRequester() }
			LaunchedEffect(focusRequest) { if (focusRequest?.key == app.key) runCatching { requester.requestFocus() } }
			BigDockTile(
				app = app,
				item = byKey[app.key],
				moving = movingKey == app.key,
				modifier = (if (index == 0) Modifier else Modifier).focusRequester(requester),
				onLongPress = { onLongPress(app.key) },
				onMoveBy = onMoveBy,
				onMoveEnd = onMoveEnd,
			)
		}
	}
}

@Composable
private fun BigDockTile(
	app: DockApp,
	item: LauncherItem?,
	moving: Boolean,
	modifier: Modifier,
	onLongPress: () -> Unit,
	onMoveBy: (Int) -> Unit,
	onMoveEnd: (Boolean) -> Unit,
) {
	val context = LocalContext.current
	val interaction = remember { MutableInteractionSource() }
	val progress by animateFocus(interaction, label = "bigDock")
	val entry = app.icon
	val glassFill = Glass.fill
	val glassBorder = Glass.border
	// Launcher-made tiles from the brand wordmarks (not the apps' own banners): one size, one look.
	// Rest: dark tile, white wordmark. Focused: white tile, black wordmark (same as the top-bar pill).
	Box(
		modifier
			.size(BigTileWidth, BigTileHeight)
			.launcherFocus(interaction, cornerRadius = LauncherRadius.Card, bright = false)
			.frostedSurface(LauncherRadius.Card)
			.drawBehind {
				// Rest: frosted glass over the hero (translucent white + hairline). Focused: white.
				val radius = androidx.compose.ui.geometry.CornerRadius(LauncherRadius.Card.toPx())
				val brandTile = entry?.focusTile
				if (brandTile != null) {
					drawRoundRect(glassFill.copy(alpha = glassFill.alpha * (1f - progress)), cornerRadius = radius)
					drawRoundRect(
						Brush.linearGradient(brandTile.map { Color(it).copy(alpha = progress) }),
						cornerRadius = radius,
					)
				} else {
					drawRoundRect(lerp(glassFill, Color.White, progress), cornerRadius = radius)
				}
				// No outline: a faint light at the top edge reads as lit glass (fades out on focus).
				if (progress < 1f) drawRoundRect(
					Brush.verticalGradient(
						0f to Color.White.copy(alpha = 0.10f * (1f - progress)),
						0.35f to Color.Transparent,
					),
					cornerRadius = radius,
				)
			}
			.onPreviewKeyEvent { e ->
				if (!moving || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
				when (e.key) {
					Key.DirectionLeft -> { onMoveBy(-1); true }
					Key.DirectionRight -> { onMoveBy(1); true }
					Key.Enter, Key.DirectionCenter, Key.NumPadEnter -> { onMoveEnd(true); true }
					Key.Back -> { onMoveEnd(false); true }
					else -> false
				}
			}
			.tvClickable(interaction, onLongClick = onLongPress) {
				if (moving) onMoveEnd(true)
				else {
					Diagnostics.count("dock_open:" + app.label)
					runCatching { context.startActivity(app.launchIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
				}
			},
		contentAlignment = Alignment.Center,
	) {
		// Focused, the wordmark takes its brand colour (Spotify green, Move red…); YouTube switches
		// to its own two-colour artwork so the play triangle stays visible.
		val brand = entry?.brandColor?.let { Color(it) } ?: Color.Black
		val fg = lerp(Color.White, brand, progress)
		val tint = ColorFilter.tint(fg)
		val wordmarkSize = Modifier.height((entry?.wordmarkHeight ?: 13.dp) * WordmarkScale)
		when {
			entry?.wordmarkOnDark != null && entry.wordmarkOnLight != null -> Box(contentAlignment = Alignment.Center) {
				Image(painterResource(entry.wordmarkOnDark), app.label, wordmarkSize.graphicsLayer { alpha = 1f - progress }, contentScale = ContentScale.FillHeight)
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
							Brush.verticalGradient(entry.focusWordmark.map { lerp(Color.White, Color(it), progress) }),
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
				val size = Modifier.size(entry.glyphSize.width * 2f, entry.glyphSize.height * 2f)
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
		if (moving) BasicText("‹   ›", Modifier.align(Alignment.Center), style = LauncherType.ScreenTitle, color = { fg.copy(alpha = 0.6f) })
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
