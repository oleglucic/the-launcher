package app.thelauncher.designsystem.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small built-in glyphs (24×24 grid), so we don't pull in the whole material-icons library. */
object LauncherIcons {
	private fun icon(name: String, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
		ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
			.path(fill = SolidColor(Color.White), pathBuilder = block)
			.build()

	/**
	 * Our own line style: 1.9 wide, round ends and corners, the same weight as Instrument Sans next
	 * to it. [filled] parts get the same line around them, so their corners are just as round.
	 */
	private fun line(name: String, d: String, filled: String? = null): ImageVector {
		val white = SolidColor(Color.White)
		return ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
			listOfNotNull(d to null, filled?.let { it to white }).forEach { (path, fill) ->
				addPath(
					pathData = addPathNodes(path), fill = fill, stroke = white,
					strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
				)
			}
		}.build()
	}

	private const val WAVES = "M2.5,9.6 A13.6,13.6 0 0 1 21.5,9.6 M5.8,13.1 A8.9,8.9 0 0 1 18.2,13.1 M9,16.5 A4.3,4.3 0 0 1 15,16.5 M12,19.8 L12.01,19.8"
	val Wifi: ImageVector = line("wifi", WAVES)
	val WifiOff: ImageVector = line("wifi_off", "$WAVES M4,3.5 L20,20.5")
	val Ethernet: ImageVector = line("ethernet", "M7.5,7 L2.8,12 L7.5,17 M16.5,7 L21.2,12 L16.5,17 M8.7,12 L8.71,12 M12,12 L12.01,12 M15.3,12 L15.31,12")
	val Bluetooth: ImageVector = line("bluetooth", "M6.8,7.5 L17,16.4 L12,21 L12,3 L17,7.6 L6.8,16.5")
	val Picture: ImageVector = line("picture", "M5.3,4.5 L18.7,4.5 A2.3,2.3 0 0 1 21,6.8 L21,14.2 A2.3,2.3 0 0 1 18.7,16.5 L5.3,16.5 A2.3,2.3 0 0 1 3,14.2 L3,6.8 A2.3,2.3 0 0 1 5.3,4.5 Z M8.5,20 L15.5,20")
	val Sound: ImageVector = line("sound", "M15.2,9.2 A4,4 0 0 1 15.2,14.8 M17.9,6.4 A7.9,7.9 0 0 1 17.9,17.6", filled = "M3.8,9.8 L6.8,9.8 L11,6.2 L11,17.8 L6.8,14.2 L3.8,14.2 Z")
	val Input: ImageVector = line("input", "M8,9 L8,4 L16,4 L16,9 M5.5,9 L18.5,9 L18.5,13.4 L15.5,17.2 L15.5,20.5 L8.5,20.5 L8.5,17.2 L5.5,13.4 Z")
	val Moon: ImageVector = line("moon", "M20.2,14.3 A8.6,8.6 0 1 1 9.7,3.8 A6.8,6.8 0 0 0 20.2,14.3 Z")
	val Accessibility: ImageVector = line("accessibility", "M4.5,9 L12,10.4 L19.5,9 M12,10.4 L12,14.2 M8.8,20.6 L12,14.2 L15.2,20.6", filled = "M12.7,4.6 A0.7,0.7 0 1 1 11.3,4.6 A0.7,0.7 0 1 1 12.7,4.6 Z")
	val Home: ImageVector = line("home", "M4,10.8 L12,4 L20,10.8 L20,18.6 A1.9,1.9 0 0 1 18.1,20.5 L14.8,20.5 L14.8,14.6 L9.2,14.6 L9.2,20.5 L5.9,20.5 A1.9,1.9 0 0 1 4,18.6 Z")
	val Subtitles: ImageVector = line("subtitles", "M5.6,5 L18.4,5 A2.6,2.6 0 0 1 21,7.6 L21,16.4 A2.6,2.6 0 0 1 18.4,19 L5.6,19 A2.6,2.6 0 0 1 3,16.4 L3,7.6 A2.6,2.6 0 0 1 5.6,5 Z M7,11.2 L9,11.2 M12.4,11.2 L17,11.2 M7,15 L13,15 M16.4,15 L17,15")
	private const val EYE = "M2.8,12 C5.2,7.6 8.4,5.8 12,5.8 C15.6,5.8 18.8,7.6 21.2,12 C18.8,16.4 15.6,18.2 12,18.2 C8.4,18.2 5.2,16.4 2.8,12 Z "
	private const val STAR = "M12,3.8 L14.41,9.28 L20.37,9.88 L15.9,13.87 L17.17,19.72 L12,16.7 L6.83,19.72 L8.1,13.87 L3.63,9.88 L9.59,9.28 Z"
	/** Not watched yet / watched. */
	val Eye: ImageVector = line("eye", EYE + "M12,9 A3,3 0 1 1 12,15 A3,3 0 1 1 12,9 Z")
	val EyeFilled: ImageVector = line("eye_filled", EYE, filled = EYE + "M12,8.4 A3.6,3.6 0 1 0 12,15.6 A3.6,3.6 0 1 0 12,8.4 Z")
	val Star: ImageVector = line("star", STAR)
	val StarFilled: ImageVector = line("star_filled", STAR, filled = STAR)
	val Mic: ImageVector = line("mic", "M12,3.2 A2.9,2.9 0 0 1 14.9,6.1 L14.9,11 A2.9,2.9 0 0 1 9.1,11 L9.1,6.1 A2.9,2.9 0 0 1 12,3.2 Z M5.8,11 A6.2,6.2 0 0 0 18.2,11 M12,17.2 L12,20.8 M8.8,20.8 L15.2,20.8")
	val Replay: ImageVector = line("replay", "M4.4,4.6 L4.4,9 L8.8,9 M4.9,9 A7.9,7.9 0 1 1 4.2,13.4")
	val Add: ImageVector = line("add", "M12,5.2 L12,18.8 M5.2,12 L18.8,12")
	val Check: ImageVector = line("check", "M5,12.6 L9.8,17.4 L19.2,7")
	val SkipNext: ImageVector = line("skip_next", "M18,6.5 L18,17.5", filled = "M6.2,6.8 L13.8,12 L6.2,17.2 Z")
	val Forward: ImageVector = line("forward", "M5.5,6.5 L11,12 L5.5,17.5 M13,6.5 L18.5,12 L13,17.5")
	val SkipPrevious: ImageVector = line("skip_previous", "M6,6.5 L6,17.5", filled = "M17.8,6.8 L10.2,12 L17.8,17.2 Z")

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
