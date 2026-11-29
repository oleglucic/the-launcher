package app.thelauncher.topbar

import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import app.thelauncher.designsystem.LauncherColors
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.weather.Weather
import nl.ndat.tvlauncher.util.composable.SystemBroadcastReceiver
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Clock + date (left), dock (centre), weather mirroring the clock (right): condition word in
 * the date's style, temperature in the clock's size and weight, baseline-aligned. No pills.
 */
@Composable
fun TopBar(
	weather: Weather?,
	modifier: Modifier = Modifier,
	dock: @Composable () -> Unit,
) {
	// One colour everywhere (white). Legibility on bright art comes from the hero's targeted
	// top protection gradient, plus a faint shadow as a fallback.
	val right = LauncherColors.TextPrimary
	Box(modifier.fillMaxWidth()) {
		Row(Modifier.align(Alignment.CenterStart)) { ClockAndDate(LauncherColors.TextPrimary) }
		Box(Modifier.align(Alignment.Center)) { dock() }
		if (weather != null) {
			Row(Modifier.align(Alignment.CenterEnd)) {
				BasicText(weather.condition, Modifier.alignByBaseline(), style = LauncherType.WeatherCondition.withShadow(), color = { right.copy(alpha = 0.78f) })
				Spacer(Modifier.width(10.dp))
				BasicText(weather.temperature, Modifier.alignByBaseline(), style = LauncherType.WeatherTemp.withShadow(), color = { right })
			}
		}
	}
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.ClockAndDate(color: Color) {
	val context = LocalContext.current
	val timeFormat = remember(context) {
		DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm")
	}
	val dateFormat = remember { DateTimeFormatter.ofPattern("EEEE, d MMMM") }

	fun now() = LocalDateTime.now()
	var time by remember { mutableStateOf(now()) }

	// Event-driven: the system sends TIME_TICK once a minute.
	SystemBroadcastReceiver(
		remember {
			IntentFilter().apply {
				addAction(Intent.ACTION_TIME_TICK)
				addAction(Intent.ACTION_TIME_CHANGED)
				addAction(Intent.ACTION_TIMEZONE_CHANGED)
				addAction(Intent.ACTION_DATE_CHANGED)
			}
		},
	) { _, _ -> time = now() }

	BasicText(time.format(timeFormat), Modifier.alignByBaseline(), style = LauncherType.Clock.withShadow(), color = { color })
	Spacer(Modifier.width(10.dp))
	BasicText(time.format(dateFormat), Modifier.alignByBaseline(), style = LauncherType.Date.withShadow(), color = { color.copy(alpha = 0.78f) })
}

/** Faint, wide shadow: invisible on dark art, keeps edges legible on bright spots. */
private fun TextStyle.withShadow() = copy(shadow = Shadow(color = Color.Black.copy(alpha = 0.35f), offset = Offset(0f, 1f), blurRadius = 8f))
