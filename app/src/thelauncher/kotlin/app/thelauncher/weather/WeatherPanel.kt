package app.thelauncher.weather

import androidx.compose.foundation.background
import androidx.compose.ui.draw.shadow
import app.thelauncher.designsystem.frostedPanel
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Weather side panel (Google TV quick-panel pattern): opened by selecting the weather in the top
 * bar, closed with Back or OK. Now, the next hours and five days, sunrise and sunset, and where
 * the forecast is for (with how that place was found, so a wrong guess is obvious).
 */
@Composable
fun WeatherPanel(weather: Weather, onClose: () -> Unit, modifier: Modifier = Modifier, frost: androidx.compose.ui.graphics.ImageBitmap? = null) {
	val context = LocalContext.current
	val focus = remember { FocusRequester() }
	LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
	val zone = ZoneId.systemDefault()
	val is24 = android.text.format.DateFormat.is24HourFormat(context)
	val hourFormat = remember(is24) { DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h a") }
	val clockFormat = remember(is24) { DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a") }
	val dayFormat = remember { DateTimeFormatter.ofPattern("EEEE", app.thelauncher.designsystem.L10n.dateLocale) }
	fun Long.at(f: DateTimeFormatter) = Instant.ofEpochMilli(this).atZone(zone).format(f)

	Box(
		modifier
			.fillMaxHeight()
			.width(420.dp)
			.padding(vertical = 24.dp)
			.padding(end = 24.dp)
			// Floats on a soft shadow (no outline); real frosted glass when there's an image behind.
			.shadow(32.dp, LauncherShapes.Panel, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
			.frostedPanel(frost, Color(0x99141517), Color(0xEB141517), app.thelauncher.designsystem.LauncherRadius.Panel)
			.focusRequester(focus)
			.focusable()
			.onPreviewKeyEvent { e ->
				if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
				when (e.key) {
					Key.Enter, Key.DirectionCenter, Key.NumPadEnter -> { onClose(); true }
					Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight -> true // stay in the panel
					else -> false
				}
			},
	) {
		Column(Modifier.padding(horizontal = 28.dp, vertical = 24.dp)) {
			BasicText(weather.place.ifEmpty { app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.settings_weather) }, style = LauncherType.ScreenTitle, color = { LauncherColors.TextPrimary }, maxLines = 1, overflow = TextOverflow.Ellipsis)
			BasicText(sourceLabel(weather.placeSource), style = LauncherType.Label, color = { LauncherColors.TextTertiary })
			Spacer(Modifier.height(14.dp))

			Row(verticalAlignment = Alignment.Bottom) {
				BasicText(weather.temperature, style = LauncherType.Clock.copy(fontSize = 48.sp), color = { LauncherColors.TextPrimary })
				Spacer(Modifier.width(14.dp))
				Column(Modifier.padding(bottom = 8.dp)) {
					BasicText(WeatherRepository.display(weather.condition), style = LauncherType.Subtitle, color = { LauncherColors.TextPrimary })
					val today = weather.days.firstOrNull()
					val extra = listOfNotNull(
						today?.let { app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_h_l, it.high, it.low) },
						weather.feelsLike?.let { app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_feels_like, it) },
					).joinToString("  ·  ")
					if (extra.isNotEmpty()) BasicText(extra, style = LauncherType.Label, color = { LauncherColors.TextSecondary })
				}
			}
			if (weather.sunrise != null && weather.sunset != null) {
				Spacer(Modifier.height(10.dp))
				BasicText(
					app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_sunrise) + " ${weather.sunrise.at(clockFormat)}   ·   " + app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_sunset) + " ${weather.sunset.at(clockFormat)}",
					style = LauncherType.Label,
					color = { LauncherColors.TextSecondary },
				)
			}

			if (weather.hours.isNotEmpty()) {
				Spacer(Modifier.height(18.dp))
				SectionLabel(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_next_hours))
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
					weather.hours.take(6).forEachIndexed { i, h ->
						Column(horizontalAlignment = Alignment.CenterHorizontally) {
							BasicText(if (i == 0) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_now) else h.time.at(hourFormat), style = LauncherType.Time, color = { LauncherColors.TextTertiary })
							Spacer(Modifier.height(4.dp))
							BasicText(h.temperature, style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
							Spacer(Modifier.height(2.dp))
							BasicText(short(WeatherRepository.display(h.condition)), style = LauncherType.Time, color = { LauncherColors.TextSecondary })
						}
					}
				}
			}

			if (weather.days.size > 1) {
				Spacer(Modifier.height(18.dp))
				SectionLabel(app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_next_days))
				weather.days.drop(1).take(5).forEach { d ->
					Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
						BasicText(d.date.at(dayFormat), Modifier.width(110.dp), style = LauncherType.Body, color = { LauncherColors.TextPrimary })
						BasicText(WeatherRepository.display(d.condition), Modifier.weight(1f), style = LauncherType.Body, color = { LauncherColors.TextSecondary }, maxLines = 1, overflow = TextOverflow.Ellipsis)
						BasicText(d.high, Modifier.width(44.dp), style = LauncherType.Body, color = { LauncherColors.TextPrimary })
						BasicText(d.low, Modifier.width(36.dp), style = LauncherType.Body, color = { LauncherColors.TextTertiary })
					}
				}
			}

			Spacer(Modifier.weight(1f))
			Spacer(Modifier.height(10.dp))
			BasicText(
				app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_wrong_place_pick_yours_on),
				style = LauncherType.Label,
				color = { LauncherColors.TextTertiary },
			)
		}
	}
}

@Composable
private fun SectionLabel(text: String) {
	BasicText(text, style = LauncherType.Label, color = { LauncherColors.TextTertiary })
	Spacer(Modifier.height(10.dp))
}

private fun sourceLabel(source: String) = when (source) {
	"wifi" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_located_by_wi_fi)
	"ip" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_located_by_internet_address_approximate)
	"manual" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_set_by_you)
	else -> ""
}

/** Hour cells are narrow: one word. */
private fun short(condition: String) = when (condition) {
	"Mostly clear" -> "Clear"
	"Partly cloudy" -> "Clouds"
	"Snow showers" -> "Snow"
	"Thunderstorm" -> "Storm"
	"Pretežno vedro" -> "Vedro"
	"Delimično oblačno" -> "Oblaci"
	"Snežni pljuskovi" -> "Sneg"
	else -> condition
}
