package app.thelauncher.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.dock.DockApp
import app.thelauncher.topbar.TopBar
import app.thelauncher.weather.Weather

/**
 * Home. Milestone 4: top bar + dock. The hero (Top picks carousel, now playing) arrives in
 * milestone 5; until then a stand-in hero button holds the "main button" focus position, so
 * Up → dock and Down → back work as they will.
 */
@Composable
fun HomeScreen(
	apps: List<DockApp>,
	playStationOn: Boolean,
	weather: Weather?,
	heroFocus: FocusRequester,
	focusRequestKey: Int,
	onOpenNuvio: () -> Unit,
) {
	LaunchedEffect(focusRequestKey) { runCatching { heroFocus.requestFocus() } }

	Box(
		Modifier
			.fillMaxSize()
			.background(LauncherColors.Black)
			.padding(horizontal = LauncherSpacing.SafeHorizontal, vertical = LauncherSpacing.SafeVertical),
	) {
		Column {
			TopBar(apps = apps, playStationOn = playStationOn, weather = weather)
			Spacer(Modifier.height(150.dp))
			BasicText("Top picks arrive in the next milestone.", style = LauncherType.Body, color = { LauncherColors.TextTertiary })
			Spacer(Modifier.height(LauncherSpacing.Medium))
			PillButton(
				text = "Open in Nuvio",
				onClick = onOpenNuvio,
				icon = LauncherIcons.Play,
				onImagery = false,
				modifier = Modifier.focusRequester(heroFocus),
			)
		}
	}
}
