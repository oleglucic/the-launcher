package app.thelauncher.designsystem.component

import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/** OK-style keys on a TV remote / keyboard / gamepad. */
internal val SelectKeys = setOf(
	KeyEvent.KEYCODE_DPAD_CENTER,
	KeyEvent.KEYCODE_ENTER,
	KeyEvent.KEYCODE_NUMPAD_ENTER,
	KeyEvent.KEYCODE_BUTTON_A,
)

/** How long OK must be held: the system's long-press timeout (400 ms on this TV). */
private val longPressMillis: Long get() = ViewConfiguration.getLongPressTimeout().toLong()

/** True for a fresh OK press (not an auto-repeat of a held key). */
fun KeyEvent.isFreshSelectDown() = keyCode in SelectKeys && action == KeyEvent.ACTION_DOWN && repeatCount == 0 &&
	eventTime - downTime < 100 // same-downTime re-sends of a held key aren't fresh

private class PressState {
	var down = false // we saw this press start
	var downTime = -1L // KeyEvent.downTime of the press we're tracking
	var longFired = false
	var timer: Job? = null
}

/**
 * Click / long-click for TV remotes. Unlike `combinedClickable`:
 * - A long press fires on the system's long-press repeat (FLAG_LONG_PRESS), or by timer after
 *   the long-press timeout if the remote sends no repeats.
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
					Timber.v("select down rep=%d held=%dms", native.repeatCount, native.eventTime - native.downTime)
					// A new press = repeatCount 0 AND a downTime we haven't seen (some remotes and
					// the shell re-send repeatCount 0 while held; downTime stays the same).
					val newPress = native.repeatCount == 0 && native.downTime != state.downTime
					if (newPress) {
						state.down = true
						state.downTime = native.downTime
						state.longFired = false
						state.timer?.cancel()
						if (onLongClick != null) {
							state.timer = scope.launch {
								delay(longPressMillis)
								if (state.down && !state.longFired) {
									state.longFired = true
									onLongClick()
								}
							}
						}
					} else if (state.down && !state.longFired && onLongClick != null &&
						(native.isLongPress || native.eventTime - native.downTime >= longPressMillis)
					) {
						// The system marks the first repeat after the long-press timeout (FLAG_LONG_PRESS).
						state.timer?.cancel()
						state.longFired = true
						onLongClick()
					}
					true
				}
				KeyEvent.ACTION_UP -> {
					Timber.v("select up held=%dms down=%b long=%b", native.eventTime - native.downTime, state.down, state.longFired)
					state.timer?.cancel()
					// Released after the threshold but neither timer nor repeat fired: still a long press.
					if (state.down && !state.longFired && onLongClick != null && native.eventTime - native.downTime >= longPressMillis) {
						state.down = false
						onLongClick()
						return@onPreviewKeyEvent true
					}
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
