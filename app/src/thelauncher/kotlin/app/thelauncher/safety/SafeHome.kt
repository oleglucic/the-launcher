package app.thelauncher.safety

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Safe-mode Home: plain Android views only (no Compose, no network, none of our repositories),
 * so whatever crashed the normal Home can't crash this. Lists every launchable app.
 */
object SafeHome {
	fun show(activity: Activity, onRetry: () -> Unit) {
		val ctx = activity
		fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
		fun text(value: String, sp: Float, color: Int) = TextView(ctx).apply {
			text = value
			setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
			setTextColor(color)
			setPadding(0, 0, 0, dp(12))
		}
		fun button(label: String, onClick: () -> Unit) = TextView(ctx).apply {
			text = label
			setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
			setPadding(dp(20), dp(12), dp(20), dp(12))
			isFocusable = true
			isClickable = true
			background = StateListDrawable().apply {
				addState(intArrayOf(android.R.attr.state_focused), rounded(Color.WHITE, dp(6)))
				addState(intArrayOf(), rounded(0x26FFFFFF, dp(6)))
			}
			setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(Color.BLACK, Color.WHITE)))
			setOnClickListener { onClick() }
			layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) }
		}
		fun start(intent: Intent) = runCatching { activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

		val column = LinearLayout(ctx).apply {
			orientation = LinearLayout.VERTICAL
			setPadding(dp(64), dp(40), dp(64), dp(40))
		}
		column.addView(text(app.thelauncher.designsystem.L10n.tr("The Launcher is in safe mode", "The Launcher je u bezbednom režimu"), 28f, Color.WHITE))
		column.addView(text(
			app.thelauncher.designsystem.L10n.tr("Home stopped unexpectedly more than once, so it's showing this simple list instead. Updates still install. Pick an app, or try the normal Home again.", "Početni ekran se neočekivano zaustavio više puta, pa je prikazana ova jednostavna lista. Ažuriranja se i dalje instaliraju. Izaberi aplikaciju ili ponovo probaj običan početni ekran."),
			16f, 0xB3FFFFFF.toInt(),
		))
		CrashGuard.lastError(ctx)?.lineSequence()?.firstOrNull()?.let { column.addView(text(app.thelauncher.designsystem.L10n.tr("Last error: $it", "Poslednja greška: $it"), 12f, 0x80FFFFFF.toInt())) }

		val retry = button(app.thelauncher.designsystem.L10n.tr("Try normal Home again", "Probaj običan početni ekran"), onRetry)
		column.addView(retry)
		column.addView(button(app.thelauncher.designsystem.L10n.tr("Android settings", "Android podešavanja")) { start(Intent(Settings.ACTION_SETTINGS)) })
		column.addView(text(app.thelauncher.designsystem.L10n.tr("Apps", "Aplikacije"), 20f, Color.WHITE).apply { setPadding(0, dp(24), 0, dp(12)) })

		val pm = ctx.packageManager
		val launchable = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).flatMap { category ->
			runCatching { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0) }.getOrDefault(emptyList())
		}
			.filter { it.activityInfo.packageName != ctx.packageName }
			.distinctBy { it.activityInfo.packageName }
			.map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
			.sortedBy { it.first.lowercase() }
		for ((label, pkg) in launchable) {
			column.addView(button(label) {
				(pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg))?.let(::start)
			})
		}

		activity.setContentView(ScrollView(ctx).apply {
			setBackgroundColor(Color.BLACK)
			isFillViewport = true
			addView(column, MATCH_PARENT, WRAP_CONTENT)
		})
		retry.requestFocus()
	}

	private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
		setColor(color)
		cornerRadius = radius.toFloat()
	}
}
