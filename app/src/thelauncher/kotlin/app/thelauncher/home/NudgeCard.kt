package app.thelauncher.home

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
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.BEHIND
import app.thelauncher.designsystem.component.Panel
import androidx.compose.foundation.background
import app.thelauncher.designsystem.component.PillButton

/**
 * Small card at the top of Home for a one-off, event-driven offer (e.g. "PlayStation is
 * on"). Takes focus while shown; Back or [secondary] dismisses.
 */
@Composable
fun NudgeCard(title: String, body: String?, primary: String, onPrimary: () -> Unit, secondary: String, onDismiss: () -> Unit) {
	androidx.compose.runtime.DisposableEffect(Unit) { nudgeCards++; onDispose { nudgeCards-- } }
	val focus = remember { FocusRequester() }
	BackHandler(onBack = onDismiss)
	LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
	Box(Modifier.fillMaxSize().background(LauncherColors.Black.copy(alpha = BEHIND)).padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
		Panel(Modifier.widthIn(max = 460.dp)) {
			Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
				BasicText(title, style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
				if (body != null) {
					Spacer(Modifier.height(6.dp))
					BasicText(body, style = LauncherType.Body, color = { LauncherColors.TextSecondary })
				}
				Spacer(Modifier.height(16.dp))
				Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					PillButton(text = primary, onClick = onPrimary, onImagery = false, modifier = Modifier.focusRequester(focus))
					PillButton(text = secondary, onClick = onDismiss, onImagery = false)
				}
			}
		}
	}
}

/** Questions on screen: Home must not take the focus from them. Main thread. */
internal var nudgeCards = 0
	private set
