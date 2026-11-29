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

	val Play: ImageVector = icon("play") {
		moveTo(8f, 5f); lineTo(19f, 12f); lineTo(8f, 19f); close()
	}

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

	/** Live TV: a screen with two antenna strokes and a "live" dot. */
	val LiveTv: ImageVector = ImageVector.Builder("live_tv", 24.dp, 24.dp, 24f, 24f)
		.path(
			stroke = SolidColor(Color.White),
			strokeLineWidth = 1.8f,
			strokeLineCap = StrokeCap.Round,
			strokeLineJoin = StrokeJoin.Round,
		) {
			// screen
			moveTo(5f, 7.5f); lineTo(19f, 7.5f)
			arcTo(2f, 2f, 0f, false, true, 21f, 9.5f); lineTo(21f, 18f)
			arcTo(2f, 2f, 0f, false, true, 19f, 20f); lineTo(5f, 20f)
			arcTo(2f, 2f, 0f, false, true, 3f, 18f); lineTo(3f, 9.5f)
			arcTo(2f, 2f, 0f, false, true, 5f, 7.5f); close()
			// antenna
			moveTo(8.5f, 3f); lineTo(12f, 7f); lineTo(15.5f, 3f)
		}
		.path(fill = SolidColor(Color.White)) {
			moveTo(12f, 12f); arcTo(1.8f, 1.8f, 0f, true, true, 12f, 15.6f); arcTo(1.8f, 1.8f, 0f, true, true, 12f, 12f); close()
		}
		.build()

	/** Settings: a solid gear with a hole. */
	val Settings: ImageVector = ImageVector.Builder("settings", 24.dp, 24.dp, 24f, 24f)
		.path(fill = SolidColor(Color.White), pathFillType = PathFillType.EvenOdd) {
			val teeth = 8
			val outer = 10.5f
			val inner = 8f
			val cx = 12f
			val cy = 12f
			for (i in 0 until teeth * 4) {
				// tooth profile: out, out, in, in (each a quarter of a tooth period)
				val r = if (i % 4 < 2) outer else inner
				val a = Math.toRadians(i * 360.0 / (teeth * 4) - 360.0 / (teeth * 8))
				val x = cx + r * kotlin.math.cos(a).toFloat()
				val y = cy + r * kotlin.math.sin(a).toFloat()
				if (i == 0) moveTo(x, y) else lineTo(x, y)
			}
			close()
			moveTo(15f, 12f); arcTo(3f, 3f, 0f, true, true, 9f, 12f); arcTo(3f, 3f, 0f, true, true, 15f, 12f); close()
		}
		.build()
}
