package app.thelauncher.lock

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import app.thelauncher.designsystem.L10n
import app.thelauncher.designsystem.LauncherColors
import app.thelauncher.designsystem.LauncherType
import app.thelauncher.designsystem.component.GlassPanel
import app.thelauncher.designsystem.component.PillButton
import nl.ndat.tvlauncher.R
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Optional 4-digit PIN for Launcher settings (guest / kids / hotel TVs). With a PIN set, Launcher
 * settings asks for it and All apps hides Hide and Uninstall. Only a salted SHA-256 is kept.
 * Forgotten PIN: `adb shell am broadcast -a app.thelauncher.tv.CONFIG -n
 * app.thelauncher.tv/app.thelauncher.config.ConfigReceiver --es pin reset` (adb only).
 */
object PinLock {
	private const val PREFS = "lock"

	fun isSet(context: Context) = prefs(context).getString("hash", null) != null

	fun set(context: Context, pin: String) {
		val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
		prefs(context).edit { putString("salt", salt); putString("hash", hash(salt, pin)) }
		app.thelauncher.diag.Diagnostics.count("pin_set")
	}

	fun clear(context: Context) {
		prefs(context).edit { remove("salt"); remove("hash") }
		app.thelauncher.diag.Diagnostics.count("pin_cleared")
	}

	fun check(context: Context, pin: String): Boolean {
		val p = prefs(context)
		val salt = p.getString("salt", null) ?: return true
		val ok = MessageDigest.isEqual(hash(salt, pin).toByteArray(), (p.getString("hash", null) ?: "").toByteArray())
		app.thelauncher.diag.Diagnostics.count(if (ok) "pin_ok" else "pin_wrong")
		return ok
	}

	private fun hash(salt: String, pin: String) =
		MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray()).joinToString("") { "%02x".format(it) }

	private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Frosted PIN pad: D-pad digits or the remote's number keys; a 4th digit submits. [onPin] returns
 * false for a wrong PIN (the pad clears and says so). Back calls [onCancel].
 */
@Composable
fun PinPad(title: String, onPin: (String) -> Boolean, onCancel: () -> Unit) {
	var entered by remember { mutableStateOf("") }
	var wrong by remember { mutableStateOf(false) }
	val first = remember { FocusRequester() }
	BackHandler(onBack = onCancel)
	LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
	fun type(d: String) {
		if (entered.length >= 4) return
		entered += d
		wrong = false
		if (entered.length == 4) {
			val ok = onPin(entered)
			entered = ""
			wrong = !ok
		}
	}
	Box(
		Modifier
			.fillMaxSize()
			.background(LauncherColors.Black.copy(alpha = 0.6f))
			.onPreviewKeyEvent { e ->
				val code = e.nativeKeyEvent.keyCode
				if (e.type == KeyEventType.KeyDown && code in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9) {
					type((code - android.view.KeyEvent.KEYCODE_0).toString()); true
				} else false
			},
		contentAlignment = Alignment.Center,
	) {
		GlassPanel(strong = true) {
			Column(Modifier.padding(horizontal = 28.dp, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				BasicText(title, style = LauncherType.SectionTitle, color = { LauncherColors.TextPrimary })
				Spacer(Modifier.height(12.dp))
				Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					repeat(4) { i ->
						Box(
							Modifier.size(12.dp).background(
								if (i < entered.length) LauncherColors.White else LauncherColors.White.copy(alpha = 0.25f),
								CircleShape,
							),
						)
					}
				}
				Spacer(Modifier.height(8.dp))
				BasicText(
					if (wrong) L10n.tr(R.string.pin_wrong) else " ",
					style = LauncherType.Label,
					color = { LauncherColors.TextSecondary },
				)
				Spacer(Modifier.height(10.dp))
				val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", ""))
				Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
					rows.forEach { row ->
						Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
							row.forEach { key ->
								when (key) {
									"" -> Spacer(Modifier.width(64.dp))
									else -> PillButton(
										text = key,
										onClick = { if (key == "⌫") entered = entered.dropLast(1) else type(key) },
										modifier = Modifier.width(64.dp).then(if (key == "1") Modifier.focusRequester(first) else Modifier),
									)
								}
							}
						}
					}
				}
			}
		}
	}
}
