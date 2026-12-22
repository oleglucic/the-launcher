package app.thelauncher.title

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.home.requestWithRetry
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R

/**
 * Ten stars above the button that opened them. Left and right choose (left of nothing is ten), OK
 * saves, Back leaves it as it was. [save] says whether it worked.
 */
@Composable
fun RatingStars(current: Int, save: suspend (Int) -> Boolean, onClose: () -> Unit) {
	val scope = rememberCoroutineScope()
	val focus = remember { FocusRequester() }
	val source = remember { MutableInteractionSource() }
	var value by remember { mutableIntStateOf(current) }
	var saving by remember { mutableStateOf(false) }
	var failed by remember { mutableStateOf(false) }
	val up = with(LocalDensity.current) { (LauncherSpacing.ButtonHeight + 10.dp).roundToPx() }
	Popup(Alignment.BottomStart, IntOffset(0, -up), onDismissRequest = onClose, properties = PopupProperties(focusable = true)) {
		LaunchedEffect(Unit) { requestWithRetry(focus) }
		Column(
			Modifier
				.background(LauncherColors.Tile, LauncherShapes.Panel)
				.focusRequester(focus)
				.onPreviewKeyEvent { e ->
					val step = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> return@onPreviewKeyEvent false }
					if (e.type == KeyEventType.KeyDown && !saving) {
						failed = false
						value = if (value == 0 && step < 0 && e.nativeKeyEvent.repeatCount == 0) 10 else (value + step).coerceIn(0, 10)
					}
					true
				}
				.tvClickable(source, onClick = {
					when {
						saving -> Unit
						value == current -> onClose()
						else -> {
							saving = true
							scope.launch {
								failed = !save(value)
								saving = false
								if (!failed) onClose()
							}
						}
					}
				})
				.padding(horizontal = 18.dp, vertical = 14.dp)
				.width(268.dp),
		) {
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
				BasicText(L10n.tr(R.string.title_your_rating), style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
				BasicText(if (value == 0) L10n.tr(R.string.title_rating_none) else "$value / 10", style = LauncherType.Label, color = { LauncherColors.TextSecondary })
			}
			Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
				for (i in 1..10) {
					val on = i <= value
					Image(
						rememberVectorPainter(if (on) LauncherIcons.StarFilled else LauncherIcons.Star), contentDescription = null, modifier = Modifier.size(22.dp),
						colorFilter = ColorFilter.tint(LauncherColors.White.copy(alpha = if (!on) 0.35f else if (saving) 0.6f else 1f)),
					)
				}
			}
			BasicText(L10n.tr(if (failed) R.string.title_rating_failed else R.string.title_rating_hint), style = LauncherType.Label, maxLines = 1, color = { LauncherColors.TextTertiary })
		}
	}
}
