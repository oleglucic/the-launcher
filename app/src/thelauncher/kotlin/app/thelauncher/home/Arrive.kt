package app.thelauncher.home

import kotlin.math.roundToInt
import kotlin.math.ceil
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.geometry.Size
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.Bitmap
import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as Drawing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherType
import nl.ndat.tvlauncher.R
import java.time.LocalDate

/** Where Home's main button stands: the arriving seat goes there. */
private object SeatSpot { var at: LayoutCoordinates? = null }

internal fun Modifier.seatSpot(): Modifier = onGloballyPositioned { SeatSpot.at = it }

/** The seat with the word in it, 200 wide and 120.08 high. */
private const val WIDE = 200f
private const val HIGH = 120.08f
/** The line the letters stand on, with the little that round ones go below it, and their height. */
private const val GROUND = 96.6f
private const val TALL = 72f
private val word: Path by lazy { PathParser().parsePathString(LETTERS).toPath() }
private var drawn: ImageBitmap? = null

/**
 * The word, white, [wide] pixels for the whole seat. Drawn once by the processor, which smooths edges in
 * 256 steps; the graphics chips of these TVs do it in 4 for a drawing, and big letters looked rough.
 */
internal fun wordPicture(wide: Int): ImageBitmap = drawn?.takeIf { it.width == wide } ?: run {
	val by = wide / WIDE
	val picture = Bitmap.createBitmap(wide, ceil(GROUND * by).toInt(), Bitmap.Config.ARGB_8888)
	Canvas(picture).apply { scale(by, by) }.drawPath(word.asAndroidPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
	picture.asImageBitmap().also { drawn = it }
}

/** Milliseconds: the word rises, white fills the seat, it rests until [REST], then becomes Home's button. */
internal const val ARRIVE_MS = 1_200f
internal const val REST = 860f

/** The name at [t] of the arrival. Everything follows from [t], so it runs backwards as well. */
internal fun DrawScope.arrival(t: Float, width: Dp, alpha: Float = 1f, target: Rect? = null) {
	fun part(from: Float, to: Float) = LauncherMotion.EaseOut.transform(((t - from) / (to - from)).coerceIn(0f, 1f))
	val rise = part(0f, 370f)
	val fill = part(320f, 640f)
	val go = part(REST, ARRIVE_MS)
	// On whole pixels, so no side of it is half a pixel.
	val w = (width.toPx() / 2).roundToInt() * 2f
	val h = (w * HIGH / WIDE / 2).roundToInt() * 2f
	val start = Rect(Offset(((size.width - w) / 2).roundToInt().toFloat(), ((size.height - h) / 2).roundToInt().toFloat()), Size(w, h))
	val seat = if (target != null && go > 0f) lerp(start, target, go) else start
	val white = if (target == null) alpha * (1f - go) else alpha
	val edge = (seat.top + seat.height * (1f - fill)).roundToInt().toFloat()
	if (fill > 0f) clipRect(top = edge) {
		val corner = 11.81f / WIDE * w + (LauncherRadius.Button.toPx() - 11.81f / WIDE * w) * go
		drawRoundRect(LauncherColors.White, seat.topLeft, seat.size, CornerRadius(corner), alpha = white)
	}
	val letters = alpha * (1f - ((t - REST) / 120f).coerceIn(0f, 1f))
	if (letters <= 0f || rise <= 0f) return
	val by = seat.width / WIDE
	val ground = ceil(seat.top + GROUND * by)
	val picture = wordPicture(w.toInt())
	fun write(color: Color, top: Float, bottom: Float) {
		if (bottom <= top) return
		withTransform({
			clipRect(0f, top, size.width, bottom)
			translate(seat.left, seat.top + ((1f - rise) * TALL * by).roundToInt())
			if (go > 0f) scale(seat.width / w, seat.width / w, Offset.Zero)
		}) { drawImage(picture, alpha = letters, colorFilter = ColorFilter.tint(color)) }
	}
	// White above the filling, black where it has passed them.
	write(LauncherColors.White, 0f, minOf(edge, ground))
	write(LauncherColors.Black, maxOf(edge, 0f), ground)
}

/** Over Home while it builds underneath: the name rises, takes its seat, and the seat becomes Home's button. */
@Composable
internal fun Arrival(longest: Boolean, onDone: () -> Unit) {
	val t = remember { Animatable(0f) }
	LaunchedEffect(Unit) {
		repeat(2) { withFrameNanos { } } // Home's first frame is the heavy one
		t.animateTo(ARRIVE_MS, tween(ARRIVE_MS.toInt() * if (longest) 2 else 1, easing = LinearEasing))
		onDone()
	}
	val width = if (longest) 180.dp else 150.dp
	Box(Modifier.fillMaxSize()) {
		Drawing(Modifier.fillMaxSize()) {
			val go = LauncherMotion.EaseOut.transform(((t.value - REST) / (ARRIVE_MS - REST)).coerceIn(0f, 1f))
			drawRect(LauncherColors.Black, alpha = 1f - go)
			arrival(t.value, width, target = SeatSpot.at?.takeIf { it.isAttached }?.boundsInRoot()?.takeIf { it.width > 0f })
		}
		if (longest) BasicText(
			L10n.tr(R.string.arrive_longest_night),
			Modifier.align(Alignment.Center).offset(y = 84.dp).graphicsLayer {
				alpha = ((t.value - 370f) / 270f).coerceIn(0f, 1f) * (1f - ((t.value - REST) / 120f).coerceIn(0f, 1f))
			},
			style = LauncherType.Body.copy(fontSize = 15.sp),
			color = { LauncherColors.TextSecondary },
		)
	}
}

/** "Remove animations" in Android's accessibility settings. */
internal fun animationsOff(context: Context): Boolean =
	Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** True once a year, for the first arrival on the longest night where this TV stands. */
internal fun longestNight(context: Context): Boolean {
	val lat = Repos.weather(context).weather.value?.lat ?: return false
	val today = LocalDate.now()
	if (!isLongestNight(today, lat)) return false
	val prefs = context.getSharedPreferences("arrive", Context.MODE_PRIVATE)
	if (prefs.getInt("longest", 0) == today.year) return false
	prefs.edit().putInt("longest", today.year).apply()
	return true
}

internal fun isLongestNight(day: LocalDate, lat: Double): Boolean = day.dayOfMonth == 21 && day.monthValue == if (lat >= 0) 12 else 6

private const val LETTERS = "M46.26 96.46Q35.24 96.46 28.74 92.03Q22.24 87.6 21.65 79.82H34.84Q35.33 83.17 38.24 84.89Q41.14 86.61 46.26 86.61Q50.89 86.61 53 85.29Q55.12 83.96 55.12 81.5Q55.12 79.63 53.89 78.59Q52.66 77.56 49.41 76.87L41.34 75.2Q32.38 73.33 28.15 69.54Q23.92 65.75 23.92 59.74Q23.92 52.46 29.53 48.38Q35.14 44.29 45.18 44.29Q55.12 44.29 61.02 48.28Q66.93 52.26 67.52 59.35H54.33Q53.94 56.79 51.57 55.46Q49.21 54.13 44.88 54.13Q40.94 54.13 39.03 55.27Q37.11 56.4 37.11 58.46Q37.11 60.24 38.68 61.27Q40.26 62.3 43.9 63.09L52.95 64.96Q60.53 66.54 64.42 70.82Q68.31 75.1 68.31 80.91Q68.31 88.29 62.55 92.37Q56.79 96.46 46.26 96.46Z M97.54 96.46Q89.17 96.46 82.97 93.16Q76.77 89.86 73.38 83.96Q69.98 78.05 69.98 70.37Q69.98 62.6 73.38 56.74Q76.77 50.89 82.87 47.59Q88.98 44.29 97.05 44.29Q104.82 44.29 110.53 47.44Q116.24 50.59 119.39 56.2Q122.54 61.81 122.54 69.39Q122.54 70.96 122.44 72.29Q122.34 73.62 122.15 74.8H78.64V65.06H110.24L107.68 66.83Q107.68 60.73 104.77 57.82Q101.87 54.92 96.85 54.92Q91.04 54.92 87.84 58.86Q84.65 62.8 84.65 70.67Q84.65 78.35 87.84 82.09Q91.04 85.83 97.44 85.83Q100.98 85.83 103.54 84.65Q106.1 83.46 107.38 80.81H121.26Q118.8 88.09 112.84 92.27Q106.89 96.46 97.54 96.46Z M149.41 96.56Q139.76 96.56 135.09 91.88Q130.41 87.2 130.41 77.66V34.06L145.18 28.54V78.15Q145.18 81.5 147.05 83.17Q148.92 84.84 152.85 84.84Q154.33 84.84 155.61 84.55Q156.89 84.25 158.17 83.86V95.08Q156.89 95.77 154.58 96.16Q152.26 96.56 149.41 96.56ZM121.06 56.5V45.28H158.17V56.5Z M163.58 95.47V24.61H178.35V95.47Z"
