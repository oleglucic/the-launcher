package app.thelauncher.tvinput

import android.content.Context
import android.content.Intent
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.getSystemService
import androidx.tvprovider.media.tv.TvContractCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import timber.log.Timber

/**
 * The PlayStation on HDMI. On this TV the console announces itself over HDMI-CEC
 * ("PlayStation 4" on HDMI 1), which creates its own TV input. We switch to that input and
 * watch its state: CONNECTED = console on, CONNECTED_STANDBY = console in rest mode.
 * Event-driven (TvInputCallback), nothing polls.
 */
class PlayStationInput(private val context: Context) {
	private val tvInputManager: TvInputManager? = context.getSystemService()

	/** The CEC input named like the console, else the hardware port it sits on (HDMI 1). */
	fun find(): TvInputInfo? {
		val inputs = tvInputManager?.tvInputList.orEmpty()
		fun label(info: TvInputInfo) = runCatching {
			(info.loadCustomLabel(context) ?: info.loadLabel(context)).toString()
		}.getOrDefault("")

		return inputs.firstOrNull { label(it).contains("PlayStation", ignoreCase = true) }
			?: inputs.firstOrNull { it.type == TvInputInfo.TYPE_HDMI && label(it).replace(" ", "").contains("HDMI1", ignoreCase = true) }
	}

	fun switchIntent(info: TvInputInfo): Intent =
		Intent(Intent.ACTION_VIEW, TvContractCompat.buildChannelUriForPassthroughInput(info.id))
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

	/** true while the console is on. Emits the current state first. */
	fun isOn(): Flow<Boolean> = callbackFlow {
		val manager = tvInputManager
		val input = find()
		if (manager == null || input == null) {
			trySend(false)
			awaitClose { }
			return@callbackFlow
		}
		val id = input.id
		trySend(manager.getInputState(id) == TvInputManager.INPUT_STATE_CONNECTED)

		val callback = object : TvInputManager.TvInputCallback() {
			override fun onInputStateChanged(inputId: String, state: Int) {
				if (inputId == id) trySend(state == TvInputManager.INPUT_STATE_CONNECTED)
			}
		}
		manager.registerCallback(callback, Handler(Looper.getMainLooper()))
		Timber.d("Watching PlayStation input %s", id)
		awaitClose { manager.unregisterCallback(callback) }
	}.distinctUntilChanged()
}
