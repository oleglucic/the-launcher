package app.thelauncher.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherType

/** Quiet marks for picture and sound ("4K", "Dolby Vision", "Atmos", "5.1") and the age rating. Own lettering: the companies' logos are theirs. */
@Composable
fun MediaBadges(names: List<String>, modifier: Modifier = Modifier) {
	Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
		names.forEach { name ->
			BasicText(
				name,
				Modifier.background(LauncherColors.White.copy(alpha = 0.14f), LauncherShapes.Card).padding(horizontal = 6.dp, vertical = 2.dp),
				style = LauncherType.Time.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = 0.3.sp),
				maxLines = 1,
				color = { LauncherColors.White.copy(alpha = 0.8f) },
			)
		}
	}
}
