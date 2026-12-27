package app.thelauncher.title

import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.thelauncher.designsystem.Glass
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherRadius
import app.thelauncher.designsystem.LauncherSpacing
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.designsystem.frostedSurface
import app.thelauncher.home.requestWithRetry
import kotlinx.coroutines.launch
import nl.ndat.tvlauncher.R

/**
 * One to ten beside the star that opened them, in the same row of buttons. OK saves and closes, Back
 * or walking away leaves it as it was. A rated title also gets a cross that takes the rating back.
 * [save] says whether it worked; [onClose] whether the star should get the focus back.
 */
@Composable
fun RatingRow(current: Int, save: suspend (Int) -> Boolean, onClose: (back: Boolean) -> Unit) {
	val scope = rememberCoroutineScope()
	val start = remember { FocusRequester() }
	var saving by remember { mutableStateOf(false) }
	var failed by remember { mutableStateOf(false) }
	// null: nobody was here yet.
	var inside by remember { mutableStateOf<Boolean?>(null) }
	LaunchedEffect(Unit) { requestWithRetry(start) }
	// From one number to the next nobody has the focus for a moment: only staying away counts as leaving.
	LaunchedEffect(inside, saving) {
		if (inside != false || saving) return@LaunchedEffect
		delay(LEFT_MS)
		onClose(false)
	}
	BackHandler { onClose(true) }
	fun choose(value: Int) {
		if (saving) return
		if (value == current) return onClose(true)
		saving = true
		failed = false
		scope.launch {
			failed = !save(value)
			saving = false
			if (!failed) onClose(true)
		}
	}
	Row(
		Modifier.onFocusChanged { if (it.hasFocus) inside = true else if (inside != null) inside = false },
		horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically,
	) {
		val from = if (current > 0) current else USUAL
		for (i in 1..10) Key("$i", if (i == from) Modifier.focusRequester(start) else Modifier) { choose(i) }
		if (current > 0) Key(null, Modifier) { choose(0) }
		if (failed) BasicText(L10n.tr(R.string.title_rating_failed), style = LauncherType.Label, maxLines = 1, color = { LauncherColors.TextSecondary })
	}
}

/** Where someone who hasn't rated it yet starts: near most answers. */
private const val USUAL = 7

private const val LEFT_MS = 120L

/** [number] null: the cross. */
@Composable
private fun Key(number: String?, modifier: Modifier, onClick: () -> Unit) {
	val source = remember { MutableInteractionSource() }
	val progress by animateFocus(source)
	val rest = Glass.fill
	Box(
		modifier
			.tvClickable(source, onClick = onClick)
			.size(LauncherSpacing.ButtonHeight)
			.frostedSurface(LauncherRadius.Button)
			.drawBehind { drawRoundRect(lerp(rest, LauncherColors.White, progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) },
		contentAlignment = Alignment.Center,
	) {
		if (number != null) BasicText(number, style = LauncherType.Button, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
		else {
			val name = L10n.tr(R.string.title_rating_none)
			Image(LauncherIcons.Close, null, Modifier.size(16.dp).semantics { contentDescription = name }, colorFilter = ColorFilter.tint(lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress)))
		}
	}
}
