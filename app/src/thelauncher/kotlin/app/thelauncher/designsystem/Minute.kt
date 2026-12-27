package app.thelauncher.designsystem

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The time, renewed at the start of every minute, and only while the screen is in front. */
@Composable
fun rememberMinute(): State<Long> {
	val lifecycle = LocalLifecycleOwner.current.lifecycle
	return produceState(System.currentTimeMillis(), lifecycle) {
		lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
			while (true) {
				value = System.currentTimeMillis()
				delay(60_000 - value % 60_000 + 50)
			}
		}
	}
}

/** "22:41", or "10:41" on a TV set to twelve hours. */
fun clockText(context: Context, at: Long): String =
	DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

/** "ends at 22:41" for something that has [leftMs] to go, to the nearest minute. */
fun endsAt(context: Context, now: Long, leftMs: Long): String =
	L10n.tr(nl.ndat.tvlauncher.R.string.player_ends_at, clockText(context, (now + leftMs + 30_000) / 60_000 * 60_000))
