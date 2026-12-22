package app.thelauncher.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherType

private val Plate = RoundedCornerShape(3.dp)
private val Ink = LauncherColors.White.copy(alpha = 0.82f)
private val Mark = LauncherType.Time.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 0.02.em)
private val Word = LauncherType.Time.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp, letterSpacing = 0.12.em)

/**
 * Picture and sound at a glance, each kind with its own look: the picture size as a light plate,
 * Dolby and other formats as spaced lettering, channels and the age rating in a thin frame. Own
 * lettering: the companies' logos are theirs.
 */
@Composable
fun MediaBadges(names: List<String>, modifier: Modifier = Modifier) {
	// "Dolby" is said once, also when both picture and sound are.
	val dolby = names.filter { it == "Dolby Vision" || it == "Atmos" }
	Row(modifier, horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
		names.forEach { name ->
			when (name) {
				"4K", "1080p", "720p" -> BasicText(name, Modifier.background(Ink, Plate).padding(horizontal = 5.dp, vertical = 1.dp), style = Mark.copy(color = LauncherColors.Black), maxLines = 1)
				"Dolby Vision", "Atmos" -> if (name == dolby.first()) Dolby(dolby.map { it.removePrefix("Dolby ").uppercase() })
				"HDR", "DTS", "TrueHD" -> Lettering(name.uppercase(), Word)
				else -> BasicText(name, Modifier.border(1.dp, LauncherColors.White.copy(alpha = 0.42f), Plate).padding(horizontal = 5.dp, vertical = 1.dp), style = Mark.copy(color = Ink), maxLines = 1)
			}
		}
	}
}

@Composable
private fun Dolby(kinds: List<String>) = Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
	Lettering("DOLBY", Word.copy(fontWeight = FontWeight.Normal))
	kinds.forEachIndexed { i, kind ->
		if (i > 0) Box(Modifier.width(1.dp).height(9.dp).background(LauncherColors.White.copy(alpha = 0.35f)))
		Lettering(kind, Word.copy(fontWeight = FontWeight.Bold))
	}
}

@Composable
private fun Lettering(text: String, style: TextStyle, color: Color = Ink) = BasicText(text, style = style.copy(color = color), maxLines = 1)
