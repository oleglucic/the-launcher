package app.thelauncher.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import nl.ndat.tvlauncher.R

/*
 * Instrument Sans (variable, weight 400–700) and Instrument Serif, SIL OFL 1.1, bundled and
 * subset to Latin + Latin Extended (Serbian č ć ž š đ). See licenses/.
 */

private fun sans(weight: Int) = Font(
	resId = R.font.instrument_sans,
	weight = FontWeight(weight),
	variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val InstrumentSans = FontFamily(sans(400), sans(500), sans(600), sans(700))

val InstrumentSerif = FontFamily(
	Font(R.font.instrument_serif, FontWeight.Normal, FontStyle.Normal),
	Font(R.font.instrument_serif_italic, FontWeight.Normal, FontStyle.Italic),
)

private val Tabular = "tnum" // clock and times don't jiggle as digits change

@Immutable
object LauncherType {
	// Top bar
	val Clock = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, fontFeatureSettings = Tabular, letterSpacing = (-0.01).em)
	val Date = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.Normal, fontSize = 14.sp)
	val WeatherTemp = Clock
	val WeatherCondition = Date

	// Titles (serif)
	val ScreenTitle = TextStyle(fontFamily = InstrumentSerif, fontSize = 32.sp, lineHeight = 36.sp) // "All apps"
	val HeroTitle = TextStyle(fontFamily = InstrumentSerif, fontSize = 48.sp, lineHeight = 52.sp) // fallback when no title logo
	val TrackTitle = TextStyle(fontFamily = InstrumentSerif, fontSize = 50.sp, lineHeight = 56.sp) // now playing

	// Body
	val HeroMeta = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.Medium, fontSize = 14.sp, fontFeatureSettings = Tabular)
	val Body = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp)
	val Subtitle = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.Normal, fontSize = 15.sp) // artist, album
	val SectionTitle = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
	val Button = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.Medium, fontSize = 13.sp)
	val CardTitle = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
	val CardSubtitle = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.Normal, fontSize = 11.sp, fontFeatureSettings = Tabular)
	val Label = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.Normal, fontSize = 12.sp)
	val Time = TextStyle(fontFamily = InstrumentSans, fontWeight = FontWeight.Normal, fontSize = 11.sp, fontFeatureSettings = Tabular)
}
