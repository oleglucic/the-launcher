package app.thelauncher.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/*
 * Design tokens for setl.
 *
 * Sizes come from the 1920×1080 design references (design/), halved: the TV is 1280×720 at
 * density 213, i.e. 960×540 dp, so 1 dp = 2 design px.
 */

/** Pure black base. Everything else is white at an opacity, so blacks stay truly black. */
@Immutable
object LauncherColors {
	val Black = Color(0xFF000000)
	val White = Color(0xFFFFFFFF)

	val TextPrimary = Color(0xFFFFFFFF)
	val TextSecondary = Color(0xB3FFFFFF) // 70 %: date, metadata, artist
	val TextTertiary = Color(0x8CFFFFFF) // 55 %: quiet labels ("Top picks for you", hints)
	val OnFocus = Color(0xFF000000) // text/icons on the white focused element

	/** Subtle solid surface for tiles on plain black (no glass there, per design rules). */
	val Tile = Color(0xFF101112)

	/** Panels are this same solid black, and what stands on them (rows, keys) is one step lighter. */
	val OnPanel = Color(0xFF1E1F21)

	/** Glass: only Home's own buttons, on top of the picture. */
	val GlassFill = Color(0x12FFFFFF)
	val GlassFillStrong = Color(0x1FFFFFFF)

	/** Buttons at rest: a solid translucent fill that reads on any backdrop (no hairline glass). */
	val ButtonRestOnImagery = Color(0x38FFFFFF)
	val ButtonRestOnBlack = Color(0xFF1E1F21)

	val ProgressTrack = Color(0x33FFFFFF)
	val ProgressFill = Color(0xFFFFFFFF)
	val StatusOn = Color(0xFF3DDC84) // PlayStation "on" dot

	/** The sun while it's low; it turns white towards noon. Only the sun, nothing else is golden. */
	val LowSun = Color(0xFFFFC884)

	/** Scrim under text on artwork: strong enough to read from the couch. */
	val Scrim = Color(0xCC000000)
}

/** Subtly rounded rectangles (Netflix-like), never pills. */
@Immutable
object LauncherRadius {
	val Card = 4.dp // continue watching cards, app banners, badges
	val Button = 6.dp // buttons, dock focus pill, menu rows
	val Panel = 8.dp // up next panel, album art, menus
}

@Immutable
object LauncherShapes {
	val Card = RoundedCornerShape(LauncherRadius.Card)
	val Panel = RoundedCornerShape(LauncherRadius.Panel)
	val Button = RoundedCornerShape(LauncherRadius.Button)
}

@Immutable
object LauncherSpacing {
	/** TV safe area: 5 % of 960×540 dp. */
	val SafeHorizontal = 48.dp
	val SafeVertical = 27.dp

	val XSmall = 4.dp
	val Small = 8.dp
	val Medium = 12.dp
	val Large = 16.dp
	val XLarge = 24.dp

	val ButtonHeight = 34.dp
	val RowHeight = 46.dp
	val ProgressHeight = 3.dp
}

/**
 * Motion tokens (brief: "Motion and transitions"). Compose scales all of these by the system
 * animator duration scale, so "Remove animations" in Android settings is respected.
 */
@Immutable
object LauncherMotion {
	const val FocusIn = 220
	const val FocusOut = 180
	const val DockMorph = 300
	const val Crossfade = 1000 // hero backdrops: slow, soft
	const val HeroTextIn = 700
	const val HeroTextOut = 450
	const val PanelInOut = 300 // now playing panel, track art
	const val AmbientColor = 1000 // album palette shift
	const val ScreenSlide = 450 // home ↔ all apps
	const val ReturnFade = 200 // back to home, image fade-in
	const val Stagger = 160 // pause before the next title rises in
	const val AmbientModeDissolve = 1500

	/** Focus scale: content items grow ~8 %, dock pill ~6 %. */
	const val FocusScale = 1.08f
	const val DockFocusScale = 1.06f

	const val PanelIn = 360 // side panels: travel 32 and fade
	const val PanelOut = 240
	const val MenuIn = 280 // a menu opens out of its poster's edge
	const val MenuOut = 180
	const val Fill = 300 // a sign fills from the bottom up

	/** Moves at once and settles slowly. The earlier curve (0.2, 0, 0, 1) was half done after a fifth of the time: it looked like a jump. */
	val EaseOut: Easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

	/** For everything that leaves. */
	val EaseAway: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)
	val EaseInOut: Easing = CubicBezierEasing(0.4f, 0f, 0.3f, 1f)

	/** Marquee for long titles: wait 2 s, glide ~35 dp/s, pause 2 s, at most 3 loops. */
	const val MarqueeDelay = 2000
	const val MarqueeIterations = 3
	val MarqueeVelocity = 35.dp
}
