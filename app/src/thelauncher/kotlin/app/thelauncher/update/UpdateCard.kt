package app.thelauncher.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.BEHIND
import app.thelauncher.designsystem.component.Panel
import androidx.compose.foundation.background
import app.thelauncher.designsystem.component.PillButton
import nl.ndat.tvlauncher.R

/**
 * Friendly "update ready" card on Home, for TVs where Android asks before every update
 * (Android 11, e.g. the family TV). "Install now" hands over to Android's own prompt; "Later" or
 * Back asks again tomorrow. Never shown on Android 12+, which update silently.
 */
@Composable
fun UpdateCard(version: String, onInstall: () -> Unit, onLater: () -> Unit) {
	val focus = remember { FocusRequester() }
	BackHandler(onBack = onLater)
	LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
	Box(Modifier.fillMaxSize().background(LauncherColors.Black.copy(alpha = BEHIND)).padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
		Panel(Modifier.widthIn(max = 460.dp)) {
			Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
				BasicText(L10n.tr(R.string.update_card_title, version), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
				Spacer(Modifier.height(6.dp))
				BasicText(L10n.tr(R.string.update_card_body), style = LauncherType.Body, color = { LauncherColors.TextSecondary })
				Spacer(Modifier.height(16.dp))
				Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					PillButton(text = L10n.tr(R.string.update_card_install), onClick = onInstall, onImagery = false, modifier = Modifier.focusRequester(focus))
					PillButton(text = L10n.tr(R.string.update_card_later), onClick = onLater, onImagery = false)
				}
			}
		}
	}
}
