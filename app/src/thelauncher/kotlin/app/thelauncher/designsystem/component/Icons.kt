package app.thelauncher.designsystem.component

import androidx.compose.ui.graphics.Color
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
}
