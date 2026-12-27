package app.thelauncher.weather

import androidx.compose.ui.graphics.drawscope.clipRect
import app.thelauncher.designsystem.component.Sunlight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
fun WeatherPanel(weather: Weather, onClose: () -> Unit, modifier: Modifier = Modifier) {
	val context = LocalContext.current
	val focus = remember { FocusRequester() }
	LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
	val zone = ZoneId.systemDefault()
	val is24 = android.text.format.DateFormat.is24HourFormat(context)
	val hourFormat = remember(is24) { DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h a") }
	val clockFormat = remember(is24) { DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a") }
	val dayFormat = remember { DateTimeFormatter.ofPattern("EEEE", app.thelauncher.designsystem.L10n.dateLocale) }
	fun Long.at(f: DateTimeFormatter) = Instant.ofEpochMilli(this).atZone(zone).format(f)

	// After sunset and before sunrise an hour shows its night sign.
	fun night(at: Long): Boolean {
		if (weather.sunrise == null || weather.sunset == null) return false
		fun minutes(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).let { it.hour * 60 + it.minute }
		return minutes(at).let { it < minutes(weather.sunrise) || it >= minutes(weather.sunset) }
	}

	Box(
		modifier
			.fillMaxSize()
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
					BasicText(WeatherRepository.word(weather.code, weather.condition), style = LauncherType.Subtitle, color = { LauncherColors.TextPrimary })
					val today = weather.days.firstOrNull()
					val extra = listOfNotNull(
						today?.let { app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_h_l, it.high, it.low) },
						weather.feelsLike?.let { app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_feels_like, it) },
					).joinToString("  ·  ")
					if (extra.isNotEmpty()) BasicText(extra, style = LauncherType.Label, color = { LauncherColors.TextSecondary })
				}
			}
			if (weather.sunrise != null && weather.sunset != null) {
				Spacer(Modifier.height(16.dp))
				val rise = weather.sunrise.at(clockFormat)
				val set = weather.sunset.at(clockFormat)
				Sun(
					remember { (System.currentTimeMillis() - weather.sunrise).toFloat() / (weather.sunset - weather.sunrise).coerceAtLeast(1) },
					Modifier.clearAndSetSemantics { contentDescription = app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_sunrise) + " $rise, " + app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_sunset) + " $set" },
				)
				Row(Modifier.width(312.dp).padding(top = 6.dp).clearAndSetSemantics { }, horizontalArrangement = Arrangement.SpaceBetween) {
					BasicText(rise, style = LauncherType.Time, color = { LauncherColors.TextTertiary })
					BasicText(set, style = LauncherType.Time, color = { LauncherColors.TextTertiary })
				}
			}

			if (weather.hours.isNotEmpty()) {
				Spacer(Modifier.height(18.dp))
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
					weather.hours.take(6).forEachIndexed { i, h ->
						Column(horizontalAlignment = Alignment.CenterHorizontally) {
							BasicText(if (i == 0) app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_now) else h.time.at(hourFormat), style = LauncherType.Time, color = { LauncherColors.TextTertiary })
							Spacer(Modifier.height(4.dp))
							BasicText(h.temperature, style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
							Spacer(Modifier.height(2.dp))
							if (h.code >= 0) Image(WeatherRepository.sign(h.code, night(h.time)), WeatherRepository.word(h.code, h.condition), Modifier.size(20.dp), colorFilter = ColorFilter.tint(LauncherColors.TextPrimary))
							else BasicText(h.condition, style = LauncherType.Time, maxLines = 1, color = { LauncherColors.TextSecondary })
						}
					}
				}
			}

			if (weather.days.size > 1) {
				Spacer(Modifier.height(18.dp))
				weather.days.drop(1).take(5).forEach { d ->
					Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
						BasicText(d.date.at(dayFormat).lowercase(app.thelauncher.designsystem.L10n.dateLocale), Modifier.width(110.dp), style = LauncherType.Body, color = { LauncherColors.TextPrimary })
						if (d.code >= 0) Image(WeatherRepository.sign(d.code, night = false), null, Modifier.padding(end = 10.dp).size(18.dp), colorFilter = ColorFilter.tint(LauncherColors.TextPrimary))
						BasicText(WeatherRepository.word(d.code, d.condition), Modifier.weight(1f), style = LauncherType.Body, color = { LauncherColors.TextSecondary }, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

/**
 * The day as the path of the sun over a horizon: behind it a line, ahead of it dots, the sun where
 * it stands now ([p] of the way from sunrise to sunset). At night only the horizon and the dots.
 */
@Composable
private fun Sun(p: Float, modifier: Modifier) {
	val light = remember { Sunlight.ofPanel() }
	Canvas(modifier.size(312.dp, 48.dp)) {
		val ground = size.height - 1.dp.toPx()
		val left = 6.dp.toPx()
		val wide = 300.dp.toPx()
		fun at(u: Float) = Offset(left + wide * u, ground - 33.dp.toPx() * kotlin.math.sin(Math.PI.toFloat() * u))
		val up = p in 0f..1f
		val h = kotlin.math.sin(Math.PI.toFloat() * p.coerceIn(0f, 1f))
		if (up) for (i in 0 until 64) drawLine(LauncherColors.White, at(p * i / 64), at(p * (i + 1) / 64), 2.dp.toPx(), alpha = 0.55f)
		var u = if (up) p + 12f / 300f else 0f
		while (u <= 1f) {
			drawCircle(LauncherColors.White, 1.25.dp.toPx(), at(u), alpha = 0.45f)
			if (up) drawCircle(Sunlight.colorAt(h), 1.25.dp.toPx(), at(u), alpha = Sunlight.onDot((u - p) * 300f, 60f))
			u += 10f / 300f
		}
		drawLine(LauncherColors.White, Offset(0f, ground), Offset(size.width, ground), 2.dp.toPx(), alpha = 0.8f)
		// The ground hides the lower half of a sun that stands on it.
		if (up) clipRect(-100.dp.toPx(), -100.dp.toPx(), size.width + 100.dp.toPx(), ground - 1.dp.toPx()) { light.draw(this, at(p), h) }
	}
}

private fun sourceLabel(source: String) = when (source) {
	"wifi" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_located_by_wi_fi)
	"ip" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_located_by_internet_address_approximate)
	"manual" -> app.thelauncher.designsystem.L10n.tr(nl.ndat.tvlauncher.R.string.weather_set_by_you)
	else -> ""
}

