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
	/** The sign itself already says the name (HBO Max, Plex), so nothing is written beside it. */
	val saysName: Boolean = false,
	/** Name in the dock when it differs from the app's own (TizenTube → "YouTube"). */
	val dockLabel: String? = null,
	/** Large dock: the wordmark's colour when focused (white tile). Null → black. */
	val brandColor: Long? = null,
	/** Large dock: multi-colour wordmarks drawn as-is instead of tinted (YouTube's play box). */
	@DrawableRes val wordmarkOnDark: Int? = null,
	@DrawableRes val wordmarkOnLight: Int? = null,
	/** Large dock, focused: the wordmark as a gradient. */
	val focusWordmark: List<Long>? = null,
	/** The sign's colour beside the app's name in All apps, where the dock has none for it. */
	val signColor: Long? = null,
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
		wordmarkOnDark = R.drawable.dock_wordmark_youtube_white, wordmarkOnLight = R.drawable.dock_wordmark_youtube_color, signColor = 0xFFFF0000,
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
		app.thelauncher.apps.AppCatalog.QUICK_KEY to IconEntry(Glyph.Vector(LauncherIcons.Settings), glyphSize = DpSize(17.3.dp, 17.3.dp), dockLabel = "Settings"),
		// Popular TV apps (Simple Icons, CC0): same-area sizing; where there's no wordmark the name stands beside the sign.
		"com.netflix.ninja" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_netflix), R.drawable.dock_wordmark_netflix, wordmarkHeight = 10.dp, glyphSize = DpSize(11.1.dp, 20.2.dp), signColor = 0xFFE50914),
		"com.amazon.amazonvideo.livingroom" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_primevideo), glyphSize = DpSize(27.1.dp, 8.3.dp), saysName = true, signColor = 0xFF0578FF),
		"com.disney.disneyplus" to IconEntry(Glyph.Drawable(R.drawable.dock_wordmark_disneyplus), R.drawable.dock_wordmark_disneyplus, wordmarkHeight = 18.dp, glyphSize = DpSize(24.0.dp, 13.0.dp), dockLabel = "Disney+", signColor = 0xFF113CCF),
		"com.wbd.stream" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_hbomax), glyphSize = DpSize(28.7.dp, 7.8.dp), saysName = true),
		"com.hbo.hbonow" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_hbomax), glyphSize = DpSize(28.7.dp, 7.8.dp), saysName = true),
		"com.apple.atve.androidtv.appletv" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_appletv), glyphSize = DpSize(21.4.dp, 10.5.dp), saysName = true),
		"com.plexapp.android" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_plex), glyphSize = DpSize(22.0.dp, 10.2.dp), saysName = true, signColor = 0xFFC98500),
		"org.jellyfin.androidtv" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_jellyfin), glyphSize = DpSize(15.0.dp, 15.0.dp), signColor = 0xFF00A4DC),
		"tv.emby.embyatv" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_emby), glyphSize = DpSize(15.0.dp, 15.0.dp), signColor = 0xFF52B54B),
		"org.xbmc.kodi" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_kodi), glyphSize = DpSize(15.0.dp, 15.0.dp), signColor = 0xFF17B2E7),
		"org.videolan.vlc" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_vlcmediaplayer), glyphSize = DpSize(14.1.dp, 16.0.dp), signColor = 0xFFE85E00),
		"com.stremio.one" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_stremio), glyphSize = DpSize(15.0.dp, 15.0.dp), signColor = 0xFF7B5BF5),
		"tv.twitch.android.app" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_twitch), glyphSize = DpSize(13.9.dp, 16.2.dp), signColor = 0xFF9146FF),
		"tv.twitch.android.viewer" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_twitch), glyphSize = DpSize(13.9.dp, 16.2.dp), signColor = 0xFF9146FF),
		"com.crunchyroll.crunchyroid" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_crunchyroll), glyphSize = DpSize(15.0.dp, 15.0.dp), signColor = 0xFFF47521),
		"com.cbs.ott" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_paramountplus), R.drawable.dock_wordmark_paramountplus, wordmarkHeight = 15.dp, glyphSize = DpSize(16.8.dp, 13.4.dp), signColor = 0xFF0064FF),
		"com.dazn" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_dazn), glyphSize = DpSize(15.0.dp, 15.0.dp), saysName = true),
		"com.mubi" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_mubi), R.drawable.dock_wordmark_mubi, wordmarkHeight = 12.5.dp, glyphSize = DpSize(15.0.dp, 15.0.dp), signColor = 0xFF001489),
		"com.hulu.livingroomplus" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_hulu), glyphSize = DpSize(26.1.dp, 8.6.dp), saysName = true, signColor = 0xFF1CE783),
		"com.aspiro.tidal" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_tidal), R.drawable.dock_wordmark_tidal, wordmarkHeight = 8.5.dp, glyphSize = DpSize(18.4.dp, 12.2.dp)),
		"deezer.android.tv" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_deezer), R.drawable.dock_wordmark_deezer, wordmarkHeight = 15.dp, glyphSize = DpSize(15.0.dp, 15.0.dp), signColor = 0xFFA238FF),
		"com.soundcloud.android" to IconEntry(Glyph.Drawable(R.drawable.dock_glyph_soundcloud), glyphSize = DpSize(22.4.dp, 10.0.dp), signColor = 0xFFFF5500),
	)

	/** Set from settings (LauncherConfig.tizenTubeAsYouTube): off → TizenTube keeps its own logo. */
	@Volatile var tizenTubeAsYouTube: Boolean = true

	operator fun get(packageName: String): IconEntry? =
		if (packageName == TIZENTUBE && !tizenTubeAsYouTube) null else entries[packageName]
}
