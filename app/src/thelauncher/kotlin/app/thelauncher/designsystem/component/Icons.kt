package app.thelauncher.designsystem.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small built-in glyphs (24×24 grid), so we don't pull in the whole material-icons library. */
object LauncherIcons {
	private fun icon(name: String, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
		ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
			.path(fill = SolidColor(Color.White), pathBuilder = block)
			.build()

	/** From SVG path data (Material Design icons, Apache 2.0; see licenses/ICONS.md). */
	private fun svg(name: String, d: String) =
		ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
			.addPath(pathData = androidx.compose.ui.graphics.vector.addPathNodes(d), fill = SolidColor(Color.White))
			.build()

	// Quick settings tiles (Google TV / Apple TV Control Center style: icon + name + state).
	val Wifi: ImageVector = svg("wifi", "M1,9l2,2c4.97,-4.97 13.03,-4.97 18,0l2,-2C16.93,2.93 7.08,2.93 1,9zM9,17l3,3 3,-3c-1.65,-1.66 -4.34,-1.66 -6,0zM5,13l2,2c2.76,-2.76 7.24,-2.76 10,0l2,-2C15.14,9.14 8.87,9.14 5,13z")
	val WifiOff: ImageVector = svg("wifi_off", "M23.64,7c-0.45,-0.34 -4.93,-4 -11.64,-4 -1.5,0 -2.89,0.19 -4.15,0.48L18.18,13.8 23.64,7zM3.41,1.31L2,2.72l2.05,2.05C1.91,5.76 0.59,6.82 0.36,7l11.63,14.49 0.01,0.01 0.01,-0.01 3.9,-4.86 3.32,3.32 1.41,-1.41L3.41,1.31z")
	val Ethernet: ImageVector = svg("ethernet", "M7.77,6.76L6.23,5.48 0.82,12l5.41,6.52 1.54,-1.28L3.42,12l4.35,-5.24zM7,13h2v-2H7v2zM17,11h-2v2h2v-2zM11,13h2v-2h-2v2zM17.77,5.48l-1.54,1.28L20.58,12l-4.35,5.24 1.54,1.28L23.18,12l-5.41,-6.52z")
	val Bluetooth: ImageVector = svg("bluetooth", "M17.71,7.71L12,2h-1v7.59L6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 11,14.41V22h1l5.71,-5.71 -4.3,-4.29 4.3,-4.29zM13,5.83l1.88,1.88L13,9.59V5.83zM14.88,16.29L13,18.17v-3.76l1.88,1.88z")
	val Picture: ImageVector = svg("picture", "M21,3H3c-1.11,0 -2,0.89 -2,2v12c0,1.1 0.89,2 2,2h5v2h8v-2h5c1.1,0 1.99,-0.9 1.99,-2L23,5c0,-1.11 -0.9,-2 -2,-2zM21,17H3V5h18v12z")
	val Sound: ImageVector = svg("sound", "M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z")
	val Input: ImageVector = svg("input", "M18,7V4c0,-1.1 -0.9,-2 -2,-2H8C6.9,2 6,2.9 6,4v3H5v6l3,6v3h8v-3l3,-6V7h-1zM8,4h8v3h-2V5h-1v2h-2V5h-1v2H8V4z")
	val Moon: ImageVector = svg("moon", "M12.34,2.02C6.59,1.82 2,6.42 2,12c0,5.52 4.48,10 10,10c3.71,0 6.93,-2.02 8.66,-5.02C13.15,16.73 8.57,8.55 12.34,2.02z")
	val Accessibility: ImageVector = svg("accessibility", "M12,2c1.1,0 2,0.9 2,2s-0.9,2 -2,2 -2,-0.9 -2,-2 0.9,-2 2,-2zM21,9h-6v13h-2v-6h-2v6H9V9H3V7h18v2z")
	val Home: ImageVector = svg("home", "M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z")

	val Search: ImageVector = svg("search", "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z")
	val Subtitles: ImageVector = svg("subtitles", "M20,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2zM4,12h4v2H4v-2zM14,18H4v-2h10v2zM20,18h-4v-2h4v2zM20,14H10v-2h10v2z")
	val Replay: ImageVector = svg("replay", "M12,5V1L7,6l5,5V7c3.31,0 6,2.69 6,6s-2.69,6 -6,6 -6,-2.69 -6,-6H4c0,4.42 3.58,8 8,8s8,-3.58 8,-8 -3.58,-8 -8,-8z")
	val Add: ImageVector = svg("add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
	val Check: ImageVector = svg("check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z")
	val Backspace: ImageVector = svg("backspace", "M22,3H7c-0.69,0 -1.23,0.35 -1.59,0.88L0,12l5.41,8.11c0.36,0.53 0.9,0.89 1.59,0.89h15c1.1,0 2,-0.9 2,-2V5c0,-1.1 -0.9,-2 -2,-2zM19,15.59L17.59,17 14,13.41 10.41,17 9,15.59 12.59,12 9,8.41 10.41,7 14,10.59 17.59,7 19,8.41 15.41,12 19,15.59z")

	/** Play: a full, slightly rounded triangle, nudged right so it looks optically centred. */
	val Play: ImageVector = icon("play") {
		moveTo(7.2f, 4.6f)
		quadTo(6.5f, 4.2f, 6.5f, 5.1f)
		lineTo(6.5f, 18.9f)
		quadTo(6.5f, 19.8f, 7.2f, 19.4f)
		lineTo(19.2f, 12.6f)
		quadTo(20f, 12f, 19.2f, 11.4f)
		close()
	}

	/** Info: a ring with an "i". */
	val Info: ImageVector = ImageVector.Builder("info", 24.dp, 24.dp, 24f, 24f)
		.path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
			moveTo(22f, 12f); arcTo(10f, 10f, 0f, true, true, 2f, 12f); arcTo(10f, 10f, 0f, true, true, 22f, 12f); close()
			moveTo(20f, 12f); arcTo(8f, 8f, 0f, true, true, 4f, 12f); arcTo(8f, 8f, 0f, true, true, 20f, 12f); close()
		}
		.path(fill = SolidColor(Color.White)) {
			moveTo(13.4f, 7.6f); arcTo(1.4f, 1.4f, 0f, true, true, 10.6f, 7.6f); arcTo(1.4f, 1.4f, 0f, true, true, 13.4f, 7.6f); close()
			moveTo(10.9f, 10.4f); lineTo(13.1f, 10.4f); lineTo(13.1f, 17.4f); lineTo(10.9f, 17.4f); close()
		}
		.build()

	/** Phone: a rounded handset outline (Send to phone). */
	val Phone: ImageVector = ImageVector.Builder("phone", 24.dp, 24.dp, 24f, 24f)
		.path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
			moveTo(8.5f, 2f); lineTo(15.5f, 2f); quadTo(17.5f, 2f, 17.5f, 4f); lineTo(17.5f, 20f); quadTo(17.5f, 22f, 15.5f, 22f)
			lineTo(8.5f, 22f); quadTo(6.5f, 22f, 6.5f, 20f); lineTo(6.5f, 4f); quadTo(6.5f, 2f, 8.5f, 2f); close()
			moveTo(8.5f, 4.5f); lineTo(15.5f, 4.5f); lineTo(15.5f, 18f); lineTo(8.5f, 18f); close()
		}
		.build()

	val Pause: ImageVector = icon("pause") {
		moveTo(6.5f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6.5f, 19f); close()
		moveTo(14f, 5f); lineTo(17.5f, 5f); lineTo(17.5f, 19f); lineTo(14f, 19f); close()
	}

	val SkipNext: ImageVector = icon("skip_next") {
		moveTo(6f, 6f); lineTo(14.5f, 12f); lineTo(6f, 18f); close()
		moveTo(16f, 6f); lineTo(18f, 6f); lineTo(18f, 18f); lineTo(16f, 18f); close()
	}

	val SkipPrevious: ImageVector = icon("skip_previous") {
		moveTo(18f, 6f); lineTo(9.5f, 12f); lineTo(18f, 18f); close()
		moveTo(6f, 6f); lineTo(8f, 6f); lineTo(8f, 18f); lineTo(6f, 18f); close()
	}

	/** Live TV: a bold-framed screen, antenna and a "live" dot. Weight matched to the brand glyphs. */
	val LiveTv: ImageVector = ImageVector.Builder("live_tv", 24.dp, 24.dp, 24f, 24f)
		.path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
			roundRect(2f, 7f, 22f, 21f, 3f) // outer frame
			roundRect(4.6f, 9.6f, 19.4f, 18.4f, 1.2f) // inner (hole)
			// live dot
			moveTo(14.2f, 14f); arcTo(2.2f, 2.2f, 0f, true, true, 9.8f, 14f); arcTo(2.2f, 2.2f, 0f, true, true, 14.2f, 14f); close()
		}
		.path(
			stroke = SolidColor(Color.White),
			strokeLineWidth = 2.2f,
			strokeLineCap = StrokeCap.Round,
			strokeLineJoin = StrokeJoin.Round,
		) {
			moveTo(8f, 2.5f); lineTo(12f, 6.5f); lineTo(16f, 2.5f)
		}
		.build()

	/** Settings: a solid gear with trapezoid teeth and a round hole. */
	val Settings: ImageVector = ImageVector.Builder("settings", 24.dp, 24.dp, 24f, 24f)
		.path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
			val teeth = 8
			val outer = 11f
			val inner = 8.6f
			val topHalf = 7.0 // degrees: half-width of a tooth's top
			val baseHalf = 13.0 // degrees: half-width of a tooth's base
			fun pt(r: Float, deg: Double) = Pair(
				12f + r * kotlin.math.cos(Math.toRadians(deg)).toFloat(),
				12f + r * kotlin.math.sin(Math.toRadians(deg)).toFloat(),
			)
			for (t in 0 until teeth) {
				val c = t * 360.0 / teeth - 90.0
				val points = listOf(pt(inner, c - baseHalf), pt(outer, c - topHalf), pt(outer, c + topHalf), pt(inner, c + baseHalf))
				points.forEachIndexed { i, (x, y) -> if (t == 0 && i == 0) moveTo(x, y) else lineTo(x, y) }
			}
			close()
			moveTo(15.6f, 12f); arcTo(3.6f, 3.6f, 0f, true, true, 8.4f, 12f); arcTo(3.6f, 3.6f, 0f, true, true, 15.6f, 12f); close()
		}
		.build()

	private fun androidx.compose.ui.graphics.vector.PathBuilder.roundRect(l: Float, t: Float, r: Float, b: Float, rad: Float) {
		moveTo(l + rad, t); lineTo(r - rad, t); arcTo(rad, rad, 0f, false, true, r, t + rad)
		lineTo(r, b - rad); arcTo(rad, rad, 0f, false, true, r - rad, b)
		lineTo(l + rad, b); arcTo(rad, rad, 0f, false, true, l, b - rad)
		lineTo(l, t + rad); arcTo(rad, rad, 0f, false, true, l + rad, t); close()
	}
}
