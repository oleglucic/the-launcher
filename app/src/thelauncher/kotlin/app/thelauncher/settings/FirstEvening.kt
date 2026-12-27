package app.thelauncher.settings

import androidx.compose.ui.graphics.drawscope.translate
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.diag.Diagnostics
import app.thelauncher.home.Repos
import app.thelauncher.home.requestWithRetry
import app.thelauncher.home.nameMark
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R
import java.time.LocalTime

/** Asked for on the first evening; Home, which waits underneath, opens All apps when this changes. */
internal val appsAsked = mutableIntStateOf(0)

/**
 * The very first start: three things the app found out by itself, and a seat that is already
 * taken, so one press skips everything. Asks for no account, name or e-mail. Shown once, and again
 * from the end of settings. [apps]: how many it found. [url]: the phone page, while there's a network.
 */
@Composable
internal fun FirstEvening(apps: Int, url: String?, onApps: () -> Unit, onFilms: () -> Unit, onDone: () -> Unit) {
	val seat = remember { FocusRequester() }
	LaunchedEffect(Unit) { Diagnostics.count("first_evening"); requestWithRetry(seat) }
	BackHandler { Diagnostics.count("first_evening_back"); onDone() }
	val repo = Repos.weather(LocalContext.current)
	val weather by repo.weather.collectAsState()
	val scope = rememberCoroutineScope()
	var looking by remember { mutableStateOf(false) }
	val hello = remember {
		when (LocalTime.now().hour) { in 4..11 -> R.string.first_morning; in 12..17 -> R.string.first_day; else -> R.string.first_evening }
	}
	Row(Modifier.fillMaxSize().background(LauncherColors.Black).padding(horizontal = LauncherSpacing.SafeHorizontal, vertical = 44.dp)) {
		Column(Modifier.width(525.dp)) {
			Canvas(Modifier.size(80.dp, 36.dp)) {
				// The letters stand at 21.65 to 178.35 and 24.61 to 96.56 in their own drawing.
				val by = size.width / 156.7f
				scale(by, by, Offset.Zero) { translate(-21.65f, -24.61f) { drawPath(nameMark, LauncherColors.White) } }
			}
			BasicText(L10n.tr(hello), Modifier.padding(top = 52.dp), style = LauncherType.TrackTitle, maxLines = 1, color = { LauncherColors.TextPrimary })
			BasicText(L10n.tr(R.string.first_three_things), Modifier.padding(top = 2.dp, bottom = 30.dp), style = LauncherType.Subtitle, color = { LauncherColors.TextSecondary })
			Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
				Thing(LauncherIcons.AllApps, R.string.first_apps, L10n.tr(R.string.first_apps_found, apps), R.string.first_change) { Diagnostics.count("first_evening_apps"); onApps() }
				val place = weather?.place?.takeIf { it.isNotBlank() }
				val found = when {
					looking -> L10n.tr(R.string.settings_detecting)
					place == null -> L10n.tr(R.string.first_place_unknown)
					weather?.placeSource == "wifi" -> L10n.tr(R.string.first_place_wifi, place)
					else -> L10n.tr(R.string.first_place_found, place)
				}
				Thing(LauncherIcons.ClearDay, R.string.first_place, found, R.string.first_change) {
					if (!looking) scope.launch {
						Diagnostics.count("first_evening_place")
						looking = true
						runCatching { repo.location.clearManual(); repo.location.detectNow(); repo.refreshIfStale(force = true) }
						looking = false
					}
				}
				Thing(LauncherIcons.Film, R.string.first_films, L10n.tr(R.string.first_films_state), R.string.first_later) { Diagnostics.count("first_evening_films"); onFilms() }
			}
			Spacer(Modifier.height(24.dp))
			PillButton(text = L10n.tr(R.string.first_take_seat), onClick = onDone, modifier = Modifier.focusRequester(seat))
		}
		Spacer(Modifier.weight(1f))
		if (url != null) Column(Modifier.padding(top = 200.dp, end = 70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			QrCode(url, Modifier.background(LauncherColors.White, LauncherShapes.Card).padding(12.dp).size(158.dp))
			BasicText(L10n.tr(R.string.first_scan), Modifier.padding(top = 12.dp), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
		}
	}
}

@Composable
private fun Thing(sign: ImageVector, title: Int, state: String, word: Int, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	Row(
		Modifier
			.size(525.dp, 56.dp)
			.drawBehind { drawRoundRect(lerp(LauncherColors.Tile, LauncherColors.White, progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) }
			.tvClickable(source, onClick = onClick)
			.padding(horizontal = 18.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		val ink = lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress)
		val quiet = lerp(LauncherColors.TextSecondary, LauncherColors.OnFocus.copy(alpha = 0.7f), progress)
		Image(sign, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(ink))
		Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
			BasicText(L10n.tr(title), style = LauncherType.SectionTitle.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, color = { ink })
			BasicText(state, style = LauncherType.CardSubtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = { quiet })
		}
		BasicText(L10n.tr(word), style = LauncherType.Button, color = { quiet })
	}
}
