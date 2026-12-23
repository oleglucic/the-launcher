package app.thelauncher.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.images.Images
import app.thelauncher.stream.BadgePack
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Dimension
import coil.size.Size

private val Plate = RoundedCornerShape(3.dp)
private val Ink = LauncherColors.White.copy(alpha = 0.9f)
private val Word = LauncherType.Label.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Ink)
private val Rating = LauncherType.Time.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 0.02.em, color = Ink)
/** Second half of a name in a light weight, like the companies write it. */
private val SPLIT = mapOf("Dolby Vision" to ("Dolby" to "Vision"), "Atmos" to ("Dolby" to "Atmos"))
private val PLAIN = setOf("4K", "1080p", "720p", "HDR", "TrueHD", "DTS", "5.1", "6.1", "7.1")

/**
 * Picture and sound at a glance: plain white lettering without plates, all of one height. Only the
 * age rating has its usual thin frame. Own lettering: the companies' logos are theirs, so they come
 * only with a pack the user adds (see [BadgePack]).
 */
@Composable
fun MediaBadges(names: List<String>, modifier: Modifier = Modifier) {
	val context = LocalContext.current
	LaunchedEffect(Unit) { BadgePack.load(context) }
	val pictures by BadgePack.pictures.collectAsState()
	/** The pack's pictures that couldn't be loaded: ours instead. */
	var broken by remember(pictures) { mutableStateOf(emptySet<String>()) }
	fun picture(name: String) = pictures[name]?.takeIf { it !in broken }
	Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
		names.forEach { name ->
			val own = picture(name)
			if (own != null) {
				val height = with(LocalDensity.current) { 18.dp.roundToPx() }
				AsyncImage(
					// Only the height is given: every badge has its own width.
					model = remember(own, height) { ImageRequest.Builder(context).data(BadgePack.inside(own)?.let(java.nio.ByteBuffer::wrap) ?: own).memoryCacheKey("badge " + own.hashCode()).size(Size(Dimension.Undefined, Dimension.Pixels(height))).build() },
					imageLoader = Images.loader(context),
					contentDescription = name,
					onError = { broken = broken + own },
					contentScale = ContentScale.Fit,
					modifier = Modifier.height(18.dp).widthIn(max = 96.dp),
				)
			} else if (name in SPLIT) Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
				val (company, kind) = SPLIT.getValue(name)
				BasicText(company, style = Word, maxLines = 1)
				BasicText(kind, style = Word.copy(fontWeight = FontWeight.Normal), maxLines = 1)
			} else if (name in PLAIN) BasicText(name, style = Word, maxLines = 1)
			else BasicText(name, Modifier.border(1.dp, LauncherColors.White.copy(alpha = 0.42f), Plate).padding(horizontal = 5.dp, vertical = 1.dp), style = Rating, maxLines = 1)
		}
	}
}
