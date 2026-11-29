package app.thelauncher.designsystem.catalog

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherMotion
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherTheme
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.CarouselDots
import app.thelauncher.designsystem.component.CircleIconButton
import app.thelauncher.designsystem.component.GlassPanel
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.MarqueeText
import app.thelauncher.designsystem.component.PillButton
import app.thelauncher.designsystem.component.ProgressBar
import app.thelauncher.designsystem.component.bottomScrim
import app.thelauncher.designsystem.component.launcherFocus
import kotlinx.coroutines.delay

/**
 * Every token and component on one 960×540 dp screen, laid out like the design references,
 * so the design system can be checked (and measured) on the real TV. Not part of the Home flow.
 */
class DesignCatalogActivity : ComponentActivity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setContent { LauncherTheme { DesignCatalog() } }
	}
}

@Composable
private fun T(text: String, style: TextStyle, color: Color = LauncherColors.TextPrimary, modifier: Modifier = Modifier) =
	BasicText(text = text, style = style, color = { color }, maxLines = 1, modifier = modifier)

@Composable
private fun DesignCatalog() {
	var position by remember { mutableIntStateOf(102) }
	var slide by remember { mutableIntStateOf(0) }
	val firstFocus = remember { FocusRequester() }

	LaunchedEffect(Unit) { firstFocus.requestFocus() }
	LaunchedEffect(Unit) { while (true) { delay(1000); position = (position + 1) % 238 } }
	LaunchedEffect(Unit) { while (true) { delay(LauncherMotion.CarouselInterval / 2); slide = (slide + 1) % 5 } }

	Box(
		Modifier
			.fillMaxSize()
			.background(LauncherColors.Black)
			// Sample "album ambient": glows from behind the art, black before mid-screen.
			.drawBehind {
				drawRect(
					Brush.radialGradient(
						listOf(Color(0xFF6B1E3A).copy(alpha = 0.55f), Color.Transparent),
						center = Offset(size.width * 0.17f, size.height * 0.35f),
						radius = size.width * 0.42f,
					),
				)
			},
	) {
		Column(
			Modifier
				.fillMaxSize()
				.padding(horizontal = LauncherSpacing.SafeHorizontal, vertical = LauncherSpacing.SafeVertical),
		) {
			// Top bar
			Row(verticalAlignment = Alignment.Bottom) {
				T("12:40", LauncherType.Clock)
				Spacer(Modifier.width(10.dp))
				T("Sunday, 29 November", LauncherType.Date, LauncherColors.TextSecondary, Modifier.padding(bottom = 4.dp))
				Spacer(Modifier.weight(1f))
				T("Cloudy", LauncherType.WeatherCondition, LauncherColors.TextSecondary, Modifier.padding(bottom = 4.dp))
				Spacer(Modifier.width(10.dp))
				T("4°", LauncherType.WeatherTemp)
			}

			Spacer(Modifier.height(36.dp))

			// Now playing
			Row(verticalAlignment = Alignment.Top) {
				Box(
					Modifier
						.size(180.dp)
						.background(
							Brush.linearGradient(listOf(Color(0xFFB8327A), Color(0xFFE0521C), Color(0xFF8A2A10))),
							LauncherShapes.Panel,
						),
				)
				Spacer(Modifier.width(LauncherSpacing.XLarge))
				Column(Modifier.weight(1f).padding(top = 12.dp)) {
					T("Playing on Spotify", LauncherType.Subtitle, LauncherColors.TextSecondary)
					MarqueeText(
						"Slow Tides Over the Northern Harbour Lights",
						LauncherType.TrackTitle,
						Modifier.fillMaxWidth(),
					)
					T("Marin Vale, from Coastal Hours", LauncherType.Subtitle, LauncherColors.TextSecondary)
					Spacer(Modifier.height(LauncherSpacing.Medium))
					ProgressBar(position / 238f)
					Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
						T("%d:%02d".format(position / 60, position % 60), LauncherType.Time, LauncherColors.TextSecondary)
						Spacer(Modifier.weight(1f))
						T("3:58", LauncherType.Time, LauncherColors.TextSecondary)
					}
					Spacer(Modifier.height(LauncherSpacing.Small))
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Small)) {
						CircleIconButton(LauncherIcons.SkipPrevious, "Previous", {})
						CircleIconButton(LauncherIcons.Pause, "Pause", {}, large = true)
						CircleIconButton(LauncherIcons.SkipNext, "Next", {})
					}
				}
				Spacer(Modifier.width(LauncherSpacing.XLarge))
				GlassPanel(Modifier.size(width = 200.dp, height = 180.dp)) {
					Column(Modifier.padding(LauncherSpacing.Large)) {
						T("Up next", LauncherType.SectionTitle)
						Spacer(Modifier.height(LauncherSpacing.Small))
						listOf("Lantern Road" to "Marin Vale", "Paper Boats" to "Ilse Moreau", "After the Rain" to "North Harbour").forEach { (title, artist) ->
							Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
								Box(Modifier.size(28.dp).background(Color(0xFF2A4A7A), LauncherShapes.Card))
								Spacer(Modifier.width(LauncherSpacing.Small))
								Column {
									T(title, LauncherType.CardTitle)
									T(artist, LauncherType.CardSubtitle, LauncherColors.TextSecondary)
								}
							}
						}
					}
				}
			}

			Spacer(Modifier.height(LauncherSpacing.Large))

			// Hero buttons + carousel label
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LauncherSpacing.Small)) {
				PillButton("Open in Nuvio", {}, Modifier.focusRequester(firstFocus), icon = LauncherIcons.Play)
				PillButton("More info", {})
				Spacer(Modifier.weight(1f))
				T("Top picks for you", LauncherType.Label, LauncherColors.TextTertiary)
				Spacer(Modifier.width(LauncherSpacing.Medium))
				CarouselDots(count = 5, selected = slide)
			}

			Spacer(Modifier.height(LauncherSpacing.Large))
			T("Continue watching", LauncherType.SectionTitle)
			Spacer(Modifier.height(LauncherSpacing.Small))

			Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				sampleCards.forEach { card -> SampleCard(card) }
			}
		}
	}
}

private data class SampleCardData(val title: String, val subtitle: String, val progress: Float?, val colors: List<Color>)

private val sampleCards = listOf(
	SampleCardData("Harbor Lights", "Next up: S2 E5", null, listOf(Color(0xFF6A1F2B), Color(0xFF1A1016))),
	SampleCardData("Signal", "48 min left", 0.62f, listOf(Color(0xFF3A1460), Color(0xFF0D0A1C))),
	SampleCardData("The Orchard", "S1 E8, 21 min left", 0.55f, listOf(Color(0xFF5E8A3A), Color(0xFF14200F))),
	SampleCardData("Dust and Iron", "Next up: S4 E1", null, listOf(Color(0xFFD9893E), Color(0xFF2A1408))),
	SampleCardData("Night Shift", "1 h 12 min left", 0.3f, listOf(Color(0xFF1A2A4A), Color(0xFF070B14))),
)

@Composable
private fun SampleCard(card: SampleCardData) {
	val interaction = remember { MutableInteractionSource() }
	Box(
		Modifier
			.launcherFocus(interaction, cornerRadius = app.thelauncher.designsystem.LauncherRadius.Card)
			.size(width = 161.dp, height = 90.dp)
			.background(Brush.verticalGradient(card.colors), LauncherShapes.Card)
			.clickable(interactionSource = interaction, indication = null) {},
	) {
		Box(Modifier.fillMaxSize().bottomScrim(LauncherShapes.Card))
		Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 8.dp)) {
			T(card.title, LauncherType.CardTitle)
			T(card.subtitle, LauncherType.CardSubtitle, LauncherColors.TextSecondary)
			if (card.progress != null) {
				Spacer(Modifier.height(5.dp))
				ProgressBar(card.progress)
			}
		}
	}
}
