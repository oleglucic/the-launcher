package app.thelauncher.designsystem.component

import android.view.KeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** OK-style keys on a TV remote / keyboard / gamepad. */
internal val SelectKeys = setOf(
	KeyEvent.KEYCODE_DPAD_CENTER,
	KeyEvent.KEYCODE_ENTER,
	KeyEvent.KEYCODE_NUMPAD_ENTER,
	KeyEvent.KEYCODE_BUTTON_A,
)

/** How long OK must be held for a long press. */
const val LongPressMillis = 550L

/** True for a fresh OK press (not an auto-repeat of a held key). */
fun KeyEvent.isFreshSelectDown() = keyCode in SelectKeys && action == KeyEvent.ACTION_DOWN && repeatCount == 0

private class PressState {
	var down = false // we saw this press start
	var longFired = false
	var timer: Job? = null
}

/**
 * Click / long-click for TV remotes. Unlike `combinedClickable`:
 * - A long press fires after [LongPressMillis] by timer, whether or not the remote sends
 *   key repeats while OK is held.
 * - After a long press, the rest of that press (repeats, release) is swallowed, so it can't
 *   also click, or confirm whatever the long press just opened.
 * - A press that started elsewhere (focus arrived mid-press, e.g. a menu that just opened
 *   under the held key) is ignored entirely.
 */
fun Modifier.tvClickable(
	interactionSource: MutableInteractionSource,
	onLongClick: (() -> Unit)? = null,
	onClick: () -> Unit,
): Modifier = composed {
	val state = remember { PressState() }
	val scope = rememberCoroutineScope()
	this
		.onPreviewKeyEvent { event ->
			val native = event.nativeKeyEvent
			if (native.keyCode !in SelectKeys) return@onPreviewKeyEvent false
			when (native.action) {
				KeyEvent.ACTION_DOWN -> {
					if (native.repeatCount == 0) {
						state.down = true
						state.longFired = false
						state.timer?.cancel()
						if (onLongClick != null) {
							state.timer = scope.launch {
								delay(LongPressMillis)
								if (state.down && !state.longFired) {
									state.longFired = true
									onLongClick()
								}
							}
						}
					}
					true
				}
				KeyEvent.ACTION_UP -> {
					state.timer?.cancel()
					val click = state.down && !state.longFired
					state.down = false
					state.longFired = false
					if (click) onClick()
					true
				}
				else -> true
			}
		}
		.focusable(interactionSource = interactionSource)
}
