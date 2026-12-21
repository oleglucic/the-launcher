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
