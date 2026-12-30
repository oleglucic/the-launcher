package app.thelauncher.topbar

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.offset
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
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
import app.thelauncher.designsystem.component.tvClickable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.focus.focusRequester
import nl.ndat.tvlauncher.util.composable.SystemBroadcastReceiver
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Clock + date (left), weather mirroring the clock (right): condition word in
 * the date's style, temperature in the clock's size and weight, baseline-aligned. No pills.
 */
@Composable
fun TopBar(
	modifier: Modifier,
	weather: Weather?,
	weatherFocus: androidx.compose.ui.focus.FocusRequester? = null,
	onWeatherClick: (() -> Unit)? = null,
) {
	// One colour everywhere (white). Legibility on bright art comes from the hero's targeted
	// top protection gradient, plus a faint shadow as a fallback.
	val right = LauncherColors.TextPrimary
	Box(modifier.fillMaxWidth()) {
		Row(Modifier.align(Alignment.CenterStart)) { ClockAndDate(LauncherColors.TextPrimary) }
		// The degrees end at the margin; the seat reaches 10 past it.
		Row(Modifier.align(Alignment.CenterEnd).offset(x = 10.dp), verticalAlignment = Alignment.CenterVertically) {
		if (weather != null) {
			// Selectable: opens the weather panel. Focused = white fill, black text (like the dock).
			val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
			val focused by interaction.collectIsFocusedAsState()
			val context = LocalContext.current
			val minute by app.thelauncher.designsystem.rememberMinute()
			val line = remember(weather, minute) { app.thelauncher.weather.WeatherRepository.line(weather, minute) { app.thelauncher.designsystem.clockText(context, it) } }
			val lit by app.thelauncher.designsystem.component.animateFocus(interaction)
			val fg by animateColorAsState(if (focused) LauncherColors.OnFocus else right, tween(app.thelauncher.designsystem.LauncherMotion.FocusIn), label = "weatherFg")
			Row(
				Modifier
					.then(if (weatherFocus != null) Modifier.focusRequester(weatherFocus) else Modifier)
					.drawBehind { drawRoundRect(LauncherColors.White.copy(alpha = lit), cornerRadius = androidx.compose.ui.geometry.CornerRadius(app.thelauncher.designsystem.LauncherRadius.Button.toPx())) }
					.then(if (onWeatherClick != null) Modifier.tvClickable(interaction, onClick = onWeatherClick) else Modifier)
					.padding(horizontal = 10.dp, vertical = 4.dp),
			) {
				BasicText(line, Modifier.alignByBaseline(), style = LauncherType.WeatherCondition.let { if (focused) it else it.withShadow() }, color = { fg.copy(alpha = if (focused) 0.8f else 0.78f) })
				Spacer(Modifier.width(10.dp))
				BasicText(weather.temperature, Modifier.alignByBaseline(), style = LauncherType.WeatherTemp.let { if (focused) it else it.withShadow() }, color = { fg })
			}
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
	val dateFormat = remember { DateTimeFormatter.ofPattern(if (app.thelauncher.designsystem.L10n.serbian) "EEEE, d. MMMM" else "EEEE, d MMMM", app.thelauncher.designsystem.L10n.dateLocale) }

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
	BasicText(time.format(dateFormat).lowercase(app.thelauncher.designsystem.L10n.dateLocale), Modifier.alignByBaseline(), style = LauncherType.Date.withShadow(), color = { color.copy(alpha = 0.78f) })
}

/** Faint, wide shadow: invisible on dark art, keeps edges legible on bright spots. */
private fun TextStyle.withShadow() = copy(shadow = Shadow(color = Color.Black.copy(alpha = 0.35f), offset = Offset(0f, 1f), blurRadius = 8f))
