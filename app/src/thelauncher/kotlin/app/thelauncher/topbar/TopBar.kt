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
import app.thelauncher.hero.TopBarTones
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
	tones: TopBarTones = TopBarTones.Light,
	dock: @Composable () -> Unit,
) {
	// Adaptive text: dark over bright backdrops, white over dark ones; eased, no scrim.
	val left by animateColorAsState(tones.left, tween(400), label = "toneLeft")
	val right by animateColorAsState(tones.right, tween(400), label = "toneRight")
	Box(modifier.fillMaxWidth()) {
		Row(Modifier.align(Alignment.CenterStart)) { ClockAndDate(left) }
		Box(Modifier.align(Alignment.Center)) { dock() }
		if (weather != null) {
			Row(Modifier.align(Alignment.CenterEnd)) {
				BasicText(weather.condition, Modifier.alignByBaseline(), style = LauncherType.WeatherCondition, color = { right.copy(alpha = 0.72f) })
				Spacer(Modifier.width(10.dp))
				BasicText(weather.temperature, Modifier.alignByBaseline(), style = LauncherType.WeatherTemp, color = { right })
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

	BasicText(time.format(timeFormat), Modifier.alignByBaseline(), style = LauncherType.Clock, color = { color })
	Spacer(Modifier.width(10.dp))
	BasicText(time.format(dateFormat), Modifier.alignByBaseline(), style = LauncherType.Date, color = { color.copy(alpha = 0.72f) })
}
