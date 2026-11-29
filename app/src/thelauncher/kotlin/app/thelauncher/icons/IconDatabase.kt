package app.thelauncher.icons

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.vector.ImageVector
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

	private val youtube = IconEntry(Glyph.Drawable(R.drawable.dock_glyph_youtube), R.drawable.dock_wordmark_youtube)

	private val entries: Map<String, IconEntry> = mapOf(
		NUVIO to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_nuvio), R.drawable.dock_wordmark_nuvio, wordmarkIsMask = true),
		SPOTIFY to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_spotify), R.drawable.dock_wordmark_spotify),
		TIZENTUBE to youtube,
		STOCK_YOUTUBE to youtube,
		MOVE to IconEntry(Glyph.Vector(LauncherIcons.LiveTv)),
		PLAYSTATION_INPUT to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_playstation), R.drawable.dock_wordmark_playstation),
		SETTINGS to IconEntry(Glyph.Vector(LauncherIcons.Settings)),
	)

	operator fun get(packageName: String): IconEntry? = entries[packageName]
}
