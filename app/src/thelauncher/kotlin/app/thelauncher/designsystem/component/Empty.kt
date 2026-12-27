package app.thelauncher.designsystem.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherType

/** A screen with nothing on it: the sign stands on the horizon, and one sentence says what helps. */
@Composable
fun Empty(sign: ImageVector, title: String, sentence: String, modifier: Modifier = Modifier) {
	Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
		Column(horizontalAlignment = Alignment.CenterHorizontally) {
			Image(sign, null, Modifier.size(72.dp), colorFilter = ColorFilter.tint(LauncherColors.White))
			Box(Modifier.width(285.dp).height(2.dp).background(LauncherColors.White.copy(alpha = 0.8f)))
			BasicText(title, Modifier.padding(top = 20.dp), style = LauncherType.PanelTitle.copy(textAlign = TextAlign.Center), color = { LauncherColors.TextPrimary })
			BasicText(sentence, Modifier.padding(top = 6.dp).width(340.dp), style = LauncherType.Body.copy(textAlign = TextAlign.Center), color = { LauncherColors.White.copy(alpha = 0.6f) })
		}
	}
}
