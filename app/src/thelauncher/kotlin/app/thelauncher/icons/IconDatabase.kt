package app.thelauncher.icons

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.component.LauncherIcons
import nl.ndat.tvlauncher.R

/**
 * Themed logos: one entry per app, package name → monochrome glyph (+ optional wordmark for
 * the dock's focus pill). Glyphs are drawn white/tinted, never in the brand's colours.
 * Sources and licenses: licenses/ICONS.md. Rebuild assets: scripts/icons/build_icons.py.
 *
 * To add an app: drop its assets in, add a line here.
 */
sealed interface Glyph {
	data class Drawable(@DrawableRes val resId: Int) : Glyph
	data class Vector(val image: ImageVector) : Glyph
}

data class IconEntry(
	val glyph: Glyph,
	/** Shown untinted (black on the white pill). Null → app name in the launcher font. */
	@DrawableRes val wordmark: Int? = null,
	/** true for PNG alpha masks (Nuvio): tinted black on the pill instead of drawn as-is. */
	val wordmarkIsMask: Boolean = false,
	/**
	 * Harmonised resting size (scripts/icons/dock_metrics.py method, measured on the TV): every
	 * logo gets the same bounding *area* (w = B·√ratio, h = B/√ratio), then dense/solid logos are
	 * nudged smaller and open/outline ones bigger (k = (mean density / density)^0.35, capped),
	 * circles +4 %. [wordmarkHeight] gives every wordmark the same cap height (~7.5 dp).
	 */
	val glyphSize: DpSize = DpSize(16.dp, 16.dp),
	val wordmarkHeight: Dp = 13.dp,
	/** Name in the dock when it differs from the app's own (TizenTube → "YouTube"). */
	val dockLabel: String? = null,
	/** Large dock: the wordmark's colour when focused (white tile). Null → black. */
	val brandColor: Long? = null,
	/** Large dock: multi-colour wordmarks drawn as-is instead of tinted (YouTube's play box). */
	@DrawableRes val wordmarkOnDark: Int? = null,
	@DrawableRes val wordmarkOnLight: Int? = null,
	/**
	 * Large dock, focused: the brand's own tile instead of white (Nuvio: silver logo on midnight
	 * navy, like its banner). [focusTile] is the background gradient, [focusWordmark] the logo's.
	 */
	val focusTile: List<Long>? = null,
	val focusWordmark: List<Long>? = null,
)

object IconDatabase {
	const val NUVIO = "com.nuvio.tv"
	const val SPOTIFY = "com.spotify.tv.android"
	const val TIZENTUBE = "io.gh.reisxd.tizentube.cobalt"
	const val STOCK_YOUTUBE = "com.google.android.youtube.tv"
	const val MOVE = "com.mtssi.supernovabih"
	const val SETTINGS = "com.android.tv.settings"

	/** Pseudo package for the PlayStation HDMI input tile. */
	const val PLAYSTATION_INPUT = "input:playstation"

	/** Pseudo package for an HDMI input with a Move set-top box on it (family TV: HDMI 1). */
	const val MOVE_INPUT = "input:move"

	private val youtube = IconEntry(
		Glyph.Drawable(R.drawable.dock_glyph_youtube), R.drawable.dock_wordmark_youtube,
		glyphSize = DpSize(16.0.dp, 11.3.dp), wordmarkHeight = 9.5.dp, dockLabel = "YouTube",
		wordmarkOnDark = R.drawable.dock_wordmark_youtube_white, wordmarkOnLight = R.drawable.dock_wordmark_youtube_color,
	)

	private val entries: Map<String, IconEntry> = mapOf(
		NUVIO to IconEntry(
			Glyph.Drawable(R.drawable.dock_glyph_nuvio), R.drawable.dock_wordmark_nuvio, wordmarkIsMask = true,
			glyphSize = DpSize(14.8.dp, 16.4.dp), wordmarkHeight = 15.dp, brandColor = 0xFF1B2140,
			// Nuvio's official logo (NuvioMedia/NuvioTV, GPL-3.0): white at rest; focused, the colour
			// mark with the text in midnight navy so it reads on the white tile.
			wordmarkOnDark = R.drawable.dock_wordmark_nuvio_white, wordmarkOnLight = R.drawable.dock_wordmark_nuvio_color,
		),
		SPOTIFY to IconEntry(
			Glyph.Drawable(R.drawable.dock_glyph_spotify), R.drawable.dock_wordmark_spotify,
			glyphSize = DpSize(15.6.dp, 15.6.dp), wordmarkHeight = 14.5.dp, brandColor = 0xFF1DB954,
		),
		TIZENTUBE to youtube,
		STOCK_YOUTUBE to youtube,
		MOVE to IconEntry(
			Glyph.Drawable(R.drawable.dock_glyph_move), R.drawable.dock_wordmark_move, wordmarkIsMask = true,
			glyphSize = DpSize(16.6.dp, 16.7.dp), wordmarkHeight = 8.5.dp, dockLabel = "Move", brandColor = 0xFFE4242B, // all-caps wordmark: cap height = its height
		),
		MOVE_INPUT to IconEntry(
			Glyph.Drawable(R.drawable.dock_glyph_move), R.drawable.dock_wordmark_move, wordmarkIsMask = true,
			glyphSize = DpSize(16.6.dp, 16.7.dp), wordmarkHeight = 8.5.dp, dockLabel = "Move", brandColor = 0xFFE4242B, // all-caps wordmark: cap height = its height
		),
		PLAYSTATION_INPUT to IconEntry(
			Glyph.Drawable(R.drawable.dock_glyph_playstation), R.drawable.dock_wordmark_playstation,
			glyphSize = DpSize(19.0.dp, 14.7.dp), wordmarkHeight = 13.dp, dockLabel = "PlayStation", brandColor = 0xFF0070D1,
		),
		app.thelauncher.apps.AppCatalog.SETTINGS_KEY to IconEntry(Glyph.Vector(LauncherIcons.Settings), glyphSize = DpSize(17.3.dp, 17.3.dp), dockLabel = "Launcher"),
		SETTINGS to IconEntry(Glyph.Vector(LauncherIcons.Settings), glyphSize = DpSize(17.3.dp, 17.3.dp), dockLabel = "Settings"),
	)

	/** Set from settings (LauncherConfig.tizenTubeAsYouTube): off → TizenTube keeps its own logo. */
	@Volatile var tizenTubeAsYouTube: Boolean = true

	operator fun get(packageName: String): IconEntry? =
		if (packageName == TIZENTUBE && !tizenTubeAsYouTube) null else entries[packageName]
}
