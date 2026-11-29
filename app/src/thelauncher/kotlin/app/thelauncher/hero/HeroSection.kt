package app.thelauncher.hero

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.CarouselDots
import app.thelauncher.designsystem.component.IconSquareButton
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.images.Images
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay

/** Darkening at the left edge, behind the hero title and the clock. */
const val LEFT_SCRIM = 0.82f

/** Mutable "last time the user pressed a key", read by the carousel; never triggers recomposition. */
class Idle {
	var lastInputAt: Long = 0L
	var lastSlideAt: Long = System.currentTimeMillis()
}

/**
 * Full-bleed backdrop behind the top of Home: the hero's textless backdrop, crossfading
 * (~600 ms) between slides, fading to pure black at the left (behind the text) and bottom.
 */
@Composable
fun HeroBackdrop(item: HeroItem?, modifier: Modifier = Modifier) {
	val context = LocalContext.current
	val url = item?.backdropUrl
	// Top-bar protection, as strong as this image needs (0 on dark images), eased in.
	var protectionTarget by remember { mutableStateOf(0f) }
	LaunchedEffect(url) {
		protectionTarget = if (url == null) 0f else runCatching { BackdropTone.protection(context, url) }.getOrDefault(0f)
	}
	val protection by animateFloatAsState(protectionTarget, tween(LauncherMotion.Crossfade), label = "topProtection")
	Box(modifier) {
		Crossfade(targetState = item?.backdropUrl, animationSpec = tween(LauncherMotion.Crossfade, easing = LauncherMotion.EaseInOut), label = "backdrop") { url ->
			if (url != null) {
				AsyncImage(
					model = ImageRequest.Builder(context).data(url).size(780, 439).build(),
					imageLoader = Images.loader(context),
					contentDescription = null,
					contentScale = ContentScale.Crop,
					modifier = Modifier.fillMaxSize(),
				)
			}
		}
		// Readability scrims: left (behind title/text) and bottom (into the black page).
		Box(
			Modifier.fillMaxSize().background(
				Brush.horizontalGradient(0f to Color.Black.copy(alpha = LEFT_SCRIM), 0.36f to Color.Black.copy(alpha = 0.45f), 0.62f to Color.Transparent),
			),
		)
		// Bottom: into the black page.
		Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black)))
		// Top: targeted protection behind the top bar only, eased (easeOutSine-like) so there's
		// no visible edge; strength from the image, drawn in the draw phase.
		Box(
			Modifier.fillMaxWidth().height(110.dp).drawBehind {
				val a = protection
				if (a > 0f) {
					drawRect(
						Brush.verticalGradient(
							0f to Color.Black.copy(alpha = a),
							0.3f to Color.Black.copy(alpha = a * 0.7f),
							0.55f to Color.Black.copy(alpha = a * 0.38f),
							0.8f to Color.Black.copy(alpha = a * 0.12f),
							1f to Color.Transparent,
						),
					)
				}
			},
		)
	}
}

/**
 * Hero text + buttons for the current Top pick. Left/Right at the ends of the button row step
 * through the carousel; it also auto-advances every ~8 s while Home is idle and resumed.
 */
@Composable
fun HeroContent(
	items: List<HeroItem>,
	index: Int,
	onIndexChange: (Int) -> Unit,
	catalogLabel: String,
	idle: Idle,
	mainButtonFocus: FocusRequester,
	onPlay: (HeroItem) -> Unit,
	onInfo: (HeroItem) -> Unit,
	onDownFromButtons: () -> Boolean,
	modifier: Modifier = Modifier,
) {
	val item = items.getOrNull(index)
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	// The loop below outlives recompositions: read the *current* index/callback, not the
	// values captured when it started (that bug made it advance once and then stop).
	val currentIndex by rememberUpdatedState(index)
	val currentOnIndexChange by rememberUpdatedState(onIndexChange)

	// Auto-advance every ~8 s while Home is in front and the remote hasn't been touched for ~8 s.
	LaunchedEffect(items.size) {
		if (items.size < 2) return@LaunchedEffect
		lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			while (true) {
				delay(1_000)
				val now = System.currentTimeMillis()
				if (now - idle.lastInputAt >= LauncherMotion.CarouselInterval && now - idle.lastSlideAt >= LauncherMotion.CarouselInterval) {
					idle.lastSlideAt = now
					currentOnIndexChange((currentIndex + 1) % items.size)
				}
			}
		}
	}

	Column(modifier) {
		// Title (logo artwork or serif title), meta and description crossfade + rise, staggered.
		AnimatedContent(
			targetState = item,
			transitionSpec = {
				// Gentle: the old text fades out softly, the new one rises a few dp after a beat.
				(fadeIn(tween(LauncherMotion.HeroTextIn, delayMillis = LauncherMotion.Stagger, easing = LauncherMotion.EaseOut)) +
					slideInVertically(tween(LauncherMotion.HeroTextIn, delayMillis = LauncherMotion.Stagger, easing = LauncherMotion.EaseOut)) { it / 28 }) togetherWith
					fadeOut(tween(LauncherMotion.HeroTextOut, easing = LauncherMotion.EaseInOut))
			},
			label = "heroText",
		) { shown ->
			Column {
				Box(Modifier.height(96.dp).widthIn(max = 460.dp), contentAlignment = Alignment.BottomStart) {
					HeroTitle(shown)
				}
				Spacer(Modifier.height(14.dp))
				val meta = listOfNotNull(
					shown?.year,
					shown?.genres?.takeIf { it.isNotEmpty() }?.joinToString(", "),
					shown?.runtime,
					shown?.rating?.let { if (shown.ratingSource == "tmdb") "TMDB $it" else "IMDb $it" },
				)
				Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
					meta.forEach { BasicText(it, style = LauncherType.HeroMeta, color = { LauncherColors.TextPrimary.copy(alpha = 0.85f) }) }
				}
				Spacer(Modifier.height(8.dp))
				BasicText(
					shown?.description.orEmpty(),
					Modifier.width(470.dp).heightIn(min = 40.dp),
					style = LauncherType.Body,
					color = { LauncherColors.TextSecondary },
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
			}
		}
		Spacer(Modifier.height(16.dp))
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Medium)) {
			fun Modifier.carouselKeys(isFirst: Boolean, isLast: Boolean) = onPreviewKeyEvent { e ->
				if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
				when {
					e.key == Key.DirectionLeft && isFirst && items.size > 1 -> { onIndexChange((index - 1 + items.size) % items.size); true }
					e.key == Key.DirectionRight && isLast && items.size > 1 -> { onIndexChange((index + 1) % items.size); true }
					e.key == Key.DirectionDown -> onDownFromButtons()
					else -> false
				}
			}
			PillButton(
				text = "Play in Nuvio",
				onClick = { item?.let(onPlay) },
				icon = LauncherIcons.Play,
				modifier = Modifier.focusRequester(mainButtonFocus).carouselKeys(isFirst = true, isLast = false),
			)
			IconSquareButton(
				icon = LauncherIcons.Info,
				contentDescription = "More info in Nuvio",
				onClick = { item?.let(onInfo) },
				modifier = Modifier.carouselKeys(isFirst = false, isLast = true),
			)
			Spacer(Modifier.weight(1f))
			if (items.size > 1) {
				// The catalog the current title comes from (mixed catalogs: changes per slide).
				(item?.catalog ?: catalogLabel.takeIf { it.isNotBlank() })?.let {
					BasicText(it, style = LauncherType.Label, color = { LauncherColors.TextTertiary })
				}
				Spacer(Modifier.width(LauncherSpacing.Medium))
				CarouselDots(count = items.size, selected = index)
			}
		}
	}
}

@Composable
private fun HeroTitle(item: HeroItem?) {
	val context = LocalContext.current
	if (item == null) return
	var logoFailed by remember(item.logoUrl) { mutableStateOf(false) }
	if (item.logoUrl != null && !logoFailed) {
		AsyncImage(
			model = ImageRequest.Builder(context).data(item.logoUrl).size(500, 200).build(),
			imageLoader = Images.loader(context),
			contentDescription = item.title,
			contentScale = ContentScale.Fit,
			alignment = Alignment.BottomStart,
			onError = { logoFailed = true },
			modifier = Modifier.fillMaxWidth().height(90.dp),
		)
	} else {
		BasicText(item.title, style = LauncherType.HeroTitle, color = { LauncherColors.TextPrimary }, maxLines = 2, overflow = TextOverflow.Ellipsis)
	}
}

/** Keeps a stable carousel index across item list refreshes. */
@Composable
fun rememberHeroIndex(items: List<HeroItem>) = remember { mutableIntStateOf(0) }.also { state ->
	if (state.intValue >= items.size) state.intValue = 0
}
