package app.thelauncher.lock

import app.thelauncher.designsystem.component.tvClickable
import app.thelauncher.designsystem.component.animateFocus
import app.thelauncher.designsystem.component.Panel
import app.thelauncher.designsystem.component.LauncherIcons
import app.thelauncher.designsystem.component.BEHIND
import app.thelauncher.designsystem.LauncherShapes
import app.thelauncher.designsystem.LauncherRadius
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Image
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
 * PIN pad: D-pad digits or the remote's number keys; a 4th digit submits. [onPin] returns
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
			.background(LauncherColors.Black.copy(alpha = BEHIND))
			.onPreviewKeyEvent { e ->
				val code = e.nativeKeyEvent.keyCode
				if (e.type == KeyEventType.KeyDown && code in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9) {
					type((code - android.view.KeyEvent.KEYCODE_0).toString()); true
				} else false
			},
		contentAlignment = Alignment.Center,
	) {
		Panel(Modifier.size(240.dp, 330.dp)) {
			Column(Modifier.fillMaxSize().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				BasicText(title, style = LauncherType.SectionTitle, maxLines = 1, color = { LauncherColors.TextPrimary })
				Spacer(Modifier.height(11.dp))
				// Four places that fill.
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					repeat(4) { i ->
						Box(Modifier.size(33.dp).background(LauncherColors.OnPanel, LauncherShapes.Button), contentAlignment = Alignment.Center) {
							if (i < entered.length) Box(Modifier.size(9.dp).background(LauncherColors.White, RoundedCornerShape(2.dp)))
						}
					}
				}
				Box(Modifier.height(28.dp), contentAlignment = Alignment.Center) {
					if (wrong) BasicText(L10n.tr(R.string.pin_wrong), style = LauncherType.Label, color = { LauncherColors.TextSecondary })
				}
				val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(DELETE, "0", ""))
				Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
					rows.forEach { row ->
						Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
							row.forEach { key ->
								if (key.isEmpty()) Spacer(Modifier.size(60.dp, 43.dp))
								else PinKey(key, if (key == "1") Modifier.focusRequester(first) else Modifier) { if (key == DELETE) entered = entered.dropLast(1) else type(key) }
							}
						}
					}
				}
			}
		}
	}
}

private const val DELETE = "<"

@Composable
private fun PinKey(key: String, modifier: Modifier, onClick: () -> Unit) {
	val interaction = remember { MutableInteractionSource() }
	val progress by animateFocus(interaction, label = "pin")
	Box(
		modifier
			.tvClickable(interaction, onClick = onClick)
			.size(60.dp, 43.dp)
			.drawBehind { drawRoundRect(lerp(LauncherColors.OnPanel, LauncherColors.White, progress), cornerRadius = CornerRadius(LauncherRadius.Button.toPx())) },
		contentAlignment = Alignment.Center,
	) {
		if (key == DELETE) Image(LauncherIcons.Back, L10n.tr(R.string.search_delete), Modifier.size(18.dp), colorFilter = ColorFilter.tint(lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress)))
		else BasicText(key, style = LauncherType.SectionTitle, color = { lerp(LauncherColors.TextPrimary, LauncherColors.OnFocus, progress) })
	}
}
