package app.thelauncher.profile

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import nl.ndat.tvlauncher.R

/**
 * A name alone on its line, while the TV changes to that person. The names, the short moment without the
 * app, and Home draw it one after the other: with the same hand, so nobody sees them change places.
 */
internal class NameOnLine(context: Context) {
	private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = context.resources.getFont(R.font.instrument_sans)
		fontVariationSettings = "'wght' 700"
		letterSpacing = -0.035f
		textAlign = Paint.Align.CENTER
	}
	private val line = Paint()

	/**
	 * All from 0 to 1. [here]: the name is there. [grown]: the line, from its middle. [wide]: the line on its way to
	 * both edges of the screen. [ink]: the line's own light.
	 */
	fun draw(canvas: Canvas, w: Float, h: Float, name: String, here: Float = 1f, grown: Float = 1f, wide: Float = 0f, ink: Float = 1f) {
		val dp = w / 960f
		if (here > 0f) {
			letters.textSize = SIZE * dp
			val room = w - 2 * 48 * dp
			val long = letters.measureText(name)
			if (long > room) letters.textSize *= room / long
			letters.color = Color.argb((here * 255).toInt(), 255, 255, 255)
			val m = letters.fontMetrics
			// In the middle of a box as high as the letters are big.
			val ground = TOP * dp + (SIZE * dp - (m.descent - m.ascent)) / 2 - m.ascent
			canvas.drawText(name, w / 2, ground, letters)
		}
		val half = (LINE + (960f - LINE) * wide) * dp / 2 * grown
		if (half <= 0f || ink <= 0f) return
		line.color = Color.argb((ink * 255).toInt(), 255, 255, 255)
		val y = Math.round(LINE_Y * dp).toFloat()
		canvas.drawRect(w / 2 - half, y, w / 2 + half, y + Math.round(3 * dp), line)
	}

	private companion object {
		const val SIZE = 57f
		const val TOP = 217.5f
		const val LINE = 525f
		const val LINE_Y = 294f
	}
}

/** Only the name and its line, on black. A plain view, so it is there at once. */
internal class NameView(context: Context, private val name: String) : View(context) {
	private val drawing = NameOnLine(context)

	init { contentDescription = name }

	override fun onDraw(canvas: Canvas) {
		canvas.drawColor(Color.BLACK)
		drawing.draw(canvas, width.toFloat(), height.toFloat(), name)
	}
}
