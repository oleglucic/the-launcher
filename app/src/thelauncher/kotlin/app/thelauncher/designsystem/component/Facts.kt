package app.thelauncher.designsystem.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherType
import nl.ndat.tvlauncher.R

/** Between two facts. */
val FactGap = 16.dp
private val Ink = LauncherColors.TextPrimary.copy(alpha = 0.8f)

/** What a title is, in one soft row in which nothing is stronger than the rest: [facts], our star with the rating, then [badges]. */
@Composable
fun FactsRow(facts: List<String>, rating: String?, modifier: Modifier = Modifier, badges: List<InkBadge> = emptyList()) {
	Row(modifier, horizontalArrangement = Arrangement.spacedBy(FactGap)) {
		facts.forEach { BasicText(it, Modifier.alignByBaseline(), style = LauncherType.HeroMeta, maxLines = 1, color = { Ink }) }
		if (rating != null) {
			val spoken = L10n.tr(R.string.rating_spoken, rating)
			Row(
				Modifier.alignByBaseline().clearAndSetSemantics { contentDescription = spoken },
				horizontalArrangement = Arrangement.spacedBy(5.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Image(LauncherIcons.StarFilled, null, Modifier.size(12.dp), colorFilter = ColorFilter.tint(Ink))
				BasicText(rating, style = LauncherType.HeroMeta, maxLines = 1, color = { Ink })
			}
		}
		badges.forEach { badge ->
			val own = badge.picture
			// The letters stand on the line and are as tall as the capitals beside them, whatever empty space the picture has.
			if (own != null) Image(
				own.image, badge.name,
				Modifier.alignBy { (it.measuredHeight * own.base).toInt() }.height(CAPITALS / (own.base - own.top)),
				contentScale = ContentScale.FillHeight,
				alpha = 0.8f,
			) else {
				val words = SPLIT[badge.name]
				if (words == null) BasicText(badge.name, Modifier.alignByBaseline(), style = LauncherType.HeroMeta.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, color = { Ink })
				else Row(Modifier.alignByBaseline(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
					BasicText(words.first, style = LauncherType.HeroMeta.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, color = { Ink })
					BasicText(words.second, style = LauncherType.HeroMeta.copy(fontWeight = FontWeight.Normal), maxLines = 1, color = { Ink })
				}
			}
		}
	}
}

/** Height of a capital in the facts. */
private val CAPITALS = 10.dp
