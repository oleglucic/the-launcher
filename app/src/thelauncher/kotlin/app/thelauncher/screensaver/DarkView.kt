package app.thelauncher.screensaver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import kotlin.random.Random

/**
 * The dark that a photo rises out of and sets into: one screen of black, then an edge that gets lighter
 * until nothing is left. The edge is drawn once into a narrow strip with a little noise (no rings on
 * cheap panels) and repeated sideways, so moving it costs as much as moving a picture.
 */
class DarkView(context: Context, private val solid: Int, private val edge: Int) : View(context) {
	private val black = Paint().apply { color = Color.BLACK }
	private val soft = Paint().apply {
		val pixels = IntArray(STRIP * edge)
		val noise = Random(7)
		for (y in 0 until edge) {
			val x = (y + 0.5f) / edge
			val opacity = (1f - x * x * (3 - 2 * x)) * 255f
			for (i in 0 until STRIP) pixels[y * STRIP + i] = (opacity + noise.nextFloat()).toInt().coerceIn(0, 255) shl 24
		}
		shader = BitmapShader(Bitmap.createBitmap(pixels, STRIP, edge, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.CLAMP)
	}

	override fun onDraw(canvas: Canvas) {
		canvas.drawRect(0f, 0f, width.toFloat(), solid.toFloat(), black)
		canvas.translate(0f, solid.toFloat())
		canvas.drawRect(0f, 0f, width.toFloat(), edge.toFloat(), soft)
	}

	private companion object { const val STRIP = 64 }
}
