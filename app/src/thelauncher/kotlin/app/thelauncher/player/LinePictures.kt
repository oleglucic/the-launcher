package app.thelauncher.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.RelativeSizeSpan
import android.text.style.TypefaceSpan
import nl.ndat.tvlauncher.R
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Everything a picture of a line depends on. Sizes are of the screen, in pixels. */
internal data class LineLook(
	val lines: List<Spoken>,
	val width: Int,
	val height: Int,
	val scale: Float,
	/** A film in HDR: its white is brighter, so the letters are darker. */
	val hdr: Boolean = false,
	/** Taken by a panel on the right, in dp: the line stands in what is left. */
	val taken: Float = 0f,
	/** Width to height of the film: places the file gives are of the picture, not of the screen. */
	val aspect: Float = 0f,
)

/** One line, drawn once: the letters with the dark right around them, and the soft dark behind, small and stretched. */
internal class LinePicture(val sharp: Bitmap, val x: Float, val y: Float, val soft: Bitmap, val softAt: RectF, val rises: Boolean) {
	fun drop() { sharp.recycle(); soft.recycle() }
}

/**
 * Draws a line of subtitles into pictures, away from the main thread. The wide shadow is what
 * would cost: it is blurred at a quarter of the size, where it's a sixteenth of the work and looks the same.
 */
internal object LinePictures {
	/** On 960 x 540. The size and the height above the edge are what the player always had. */
	private const val SIZE = 28.8f
	private const val BOTTOM = 43.2f
	private const val TOP = 33f
	private const val SIDE = 48f
	private const val LESS = 0.76f
	private const val LINE = 1.24f
	private const val APART = 55f
	private const val APART_SEEN = 20f
	private const val SONG_LINE = 35f
	private const val SONG_GAP = 17f
	private const val SONG_THICK = 2f
	/** Close to the letters, fully dark: how far, and how much lower. The second is what holds on a bright picture. */
	private val NEAR = listOf(1.5f to 0f, 2.25f to 0.75f)
	/** How far it reaches, and how dark it is. */
	private val WIDE = listOf(5f to 1f, 10f to 0.80f, 21f to 0.67f, 40f to 0.50f)
	private const val SMALLER = 0.25f

	private class Letters(context: Context) {
		private val res = context.applicationContext.resources
		private fun font(id: Int, weight: Int, slant: Int): Typeface? = runCatching {
			val font = Font.Builder(res, id).apply { if (slant == FontStyle.FONT_SLANT_UPRIGHT) setFontVariationSettings("'wght' $weight") }.setWeight(weight).setSlant(slant).build()
			// Only Latin letters inside: the TV's own font for all others.
			Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build()).setStyle(FontStyle(weight, slant)).setSystemFallback("sans-serif").build()
		}.getOrNull()
		val upright: Typeface = font(R.font.instrument_sans, 500, FontStyle.FONT_SLANT_UPRIGHT) ?: Typeface.DEFAULT
		val leaning: Typeface = font(R.font.instrument_sans_italic, 500, FontStyle.FONT_SLANT_ITALIC) ?: Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
		val sign: Typeface by lazy { font(R.font.instrument_sans, 600, FontStyle.FONT_SLANT_UPRIGHT) ?: Typeface.DEFAULT_BOLD }
	}
	@Volatile private var letters: Letters? = null

	private class Part(val layout: StaticLayout, val x: Float, val y: Float) {
		val left = x + (0 until layout.lineCount).minOf(layout::getLineLeft)
		val right = x + (0 until layout.lineCount).maxOf(layout::getLineRight)
	}

	fun draw(context: Context, look: LineLook): List<LinePicture> {
		val fonts = letters ?: Letters(context).also { letters = it }
		val dp = look.width / 960f
		var floor = look.height - BOTTOM * dp
		var ceiling = TOP * dp
		// A file sometimes has the same line twice, one as the shadow of the other.
		return look.lines.distinctBy { it.words to it.place }.map { s ->
			val less = s.voice == Voice.SOUND || s.voice == Voice.SIGN
			val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
				typeface = if (s.voice == Voice.SIGN) fonts.sign else fonts.upright
				textSize = SIZE * look.scale * dp * if (less) LESS else 1f
				letterSpacing = when (s.voice) { Voice.SIGN -> 0.01f; Voice.SOUND -> 0f; else -> -0.01f }
				color = if (look.hdr || s.voice == Voice.SOUND) Color.rgb(0xCF, 0xCF, 0xCF) else Color.rgb(0xEB, 0xEB, 0xEB)
			}
			val song = s.voice == Voice.SONG
			val sides = if (song) (SONG_LINE + SONG_GAP) * dp else 0f
			val free = (960f - look.taken) * dp
			val middle = free / 2
			val room = free - 2 * SIDE * dp - 2 * sides
			val parts = if (s.place != null) placed(s, paint, fonts, look, dp) else {
				val rows = s.rows.map { text(it, fonts) }
				val widths = rows.map { Layout.getDesiredWidth(it, paint) }
				val fits = widths.all { it <= room }
				if (s.voice == Voice.TWO) {
					// Two people stand apart, as far as the margins let both.
					val can = if (fits) min(APART * dp, (room - widths.max()) / 2) else 0f
					// Too little of that to be seen: the dashes come back, or nobody could tell who says what.
					val seen = can >= APART_SEEN * dp
					val apart = if (seen) can else 0f
					if (!seen) rows.forEach { it.insert(0, "- ") }
					val first = layout(rows[0], paint, room)
					val second = layout(rows[1], paint, room)
					listOf(Part(first, middle - room / 2 - apart, 0f), Part(second, middle - room / 2 + apart, first.height + gap(paint)))
				} else {
					// Too long for the row: broken anew over all of it, not one word left behind. Not where rows may be different people.
					val whole = if (fits || s.voice == Voice.PLAIN || s.voice == Voice.TOP) "\n" else " "
					val all = SpannableStringBuilder()
					rows.forEachIndexed { i, r -> if (i > 0) all.append(whole); all.append(r) }
					listOf(Part(layout(all, paint, room), middle - room / 2, 0f))
				}
			}
			val height = parts.maxOf { it.y + it.layout.height }
			val y = when {
				s.place != null -> 0f
				s.top -> ceiling.also { ceiling += height + gap(paint) }
				else -> (floor - height).also { floor = it - gap(paint) }
			}
			picture(parts, y, dp, if (song) paint else null, rises = if (s.place != null) parts.maxOf { it.y + it.layout.height } > look.height * 0.7f else !s.top)
		}
	}

	private fun text(row: List<Bit>, fonts: Letters) = SpannableStringBuilder().apply {
		for (b in row) {
			val from = length
			append(b.text)
			if (b.leaning) setSpan(TypefaceSpan(fonts.leaning), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
			if (b.small) setSpan(RelativeSizeSpan(LESS), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
		}
	}

	/** Between two rows, on top of what the font itself keeps. */
	private fun gap(paint: TextPaint): Float = paint.fontMetrics.let { max(0f, paint.textSize * LINE - (it.descent - it.ascent)) }

	private fun layout(text: CharSequence, paint: TextPaint, width: Float): StaticLayout =
		StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, ceil(width).toInt()))
			.setAlignment(Layout.Alignment.ALIGN_CENTER)
			.setIncludePad(false)
			.setLineSpacing(gap(paint), 1f)
			.setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
			.build()

	/** Where the file puts it, inside the film's picture and never over the edge. */
	private fun placed(s: Spoken, paint: TextPaint, fonts: Letters, look: LineLook, dp: Float): List<Part> {
		val place = s.place ?: return emptyList()
		val w = look.width.toFloat()
		val h = look.height.toFloat()
		val frameW = if (look.aspect > 0f) min(w, h * look.aspect) else w
		val frameH = if (look.aspect > 0f) min(h, w / look.aspect) else h
		val all = SpannableStringBuilder()
		s.rows.forEachIndexed { i, r -> if (i > 0) all.append("\n"); all.append(text(r, fonts)) }
		val wide = min(w - 2 * SIDE * dp, ceil(Layout.getDesiredWidth(all, paint)) + 1)
		val layout = layout(all, paint, wide)
		val x = (w - frameW) / 2 + place.x * frameW - wide * place.byX
		val y = (h - frameH) / 2 + place.y * frameH - layout.height * place.byY
		return listOf(Part(layout, x.coerceIn(SIDE * dp, max(SIDE * dp, w - SIDE * dp - wide)), y.coerceIn(TOP * dp, max(TOP * dp, h - TOP * dp - layout.height))))
	}

	/** [song]: its paint, when a piece of the line stands on both sides. */
	private fun picture(parts: List<Part>, top: Float, dp: Float, song: TextPaint?, rises: Boolean): LinePicture {
		val pad = 6 * dp
		val sides = if (song != null) (SONG_LINE + SONG_GAP) * dp else 0f
		val textLeft = parts.minOf { it.left }
		val textRight = parts.maxOf { it.right }
		val left = kotlin.math.floor(textLeft - sides - pad)
		val from = kotlin.math.floor(parts.minOf { it.y } - pad)
		val w = max(1, ceil(textRight + sides + pad - left).toInt())
		val h = max(1, ceil(parts.maxOf { it.y + it.layout.height } + pad - from).toInt())
		fun all(c: Canvas) {
			for (p in parts) { c.save(); c.translate(p.x - left, p.y - from); p.layout.draw(c); c.restore() }
			if (song == null) return
			val rows = parts.single().layout
			val middle = (rows.getLineBaseline(0) + rows.getLineBaseline(rows.lineCount - 1)) / 2f - song.textSize * 0.3f - from
			val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = song.color; alpha = 204 }
			val half = SONG_THICK * dp / 2
			val a = textLeft - sides - left
			val b = textRight + SONG_GAP * dp - left
			c.drawRect(a, middle - half, a + SONG_LINE * dp, middle + half, line)
			c.drawRect(b, middle - half, b + SONG_LINE * dp, middle + half, line)
		}
		val at = IntArray(2)
		val sharp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
		Canvas(sharp).let { c ->
			all(c)
			val under = Paint().apply { color = Color.BLACK; xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER) }
			// Taken from the letters before anything dark is under them.
			val near = NEAR.map { (reach, lower) -> Triple(sharp.extractAlpha(blur(reach * dp), at), at[0].toFloat(), at[1] + lower * dp) }
			near.forEach { (dark, x, y) -> c.drawBitmap(dark, x, y, under); dark.recycle() }
		}
		val around = 48 * dp
		val mask = Bitmap.createBitmap(ceil((w + 2 * around) * SMALLER).toInt(), ceil((h + 2 * around) * SMALLER).toInt(), Bitmap.Config.ALPHA_8)
		Canvas(mask).let { c -> c.scale(SMALLER, SMALLER); c.translate(around, around); all(c) }
		val soft = Bitmap.createBitmap(mask.width, mask.height, Bitmap.Config.ALPHA_8)
		Canvas(soft).let { c ->
			for ((reach, dark) in WIDE) {
				val one = mask.extractAlpha(blur(reach * dp * SMALLER), at)
				c.drawBitmap(one, at[0].toFloat(), at[1].toFloat(), Paint().apply { color = Color.BLACK; alpha = (dark * 255).toInt() })
				one.recycle()
			}
		}
		mask.recycle()
		val x = left - around
		val y = top + from - around
		return LinePicture(sharp, left, top + from, soft, RectF(x, y, x + soft.width / SMALLER, y + soft.height / SMALLER), rises)
	}

	/** Reach as in the design: twice what Android's blur calls sigma. */
	private fun blur(reach: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(max(0.1f, (reach / 2 - 0.5f) / 0.57735f), BlurMaskFilter.Blur.NORMAL) }
}
