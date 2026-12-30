package app.thelauncher.apps

import android.content.Intent

/**
 * Apps that aren't there, to try All apps with more of them than a TV has. Only over adb
 * (`--ei test_apps 30`), only in memory: they are gone when the app starts again.
 */
internal object TestApps {
	@Volatile var list: List<LauncherItem> = emptyList()
		private set

	fun set(count: Int) {
		// A long name, two apps with the same name, numbers that sort wrongly as letters.
		val names = listOf("Fotografije i video zapisi sa telefona", "Radio", "Radio", "Čitač", "Šah") + (1..200).map { "Aplikacija $it" }
		list = names.take(count.coerceIn(0, 100)).mapIndexed { i, name -> LauncherItem("test.app$i", name, Intent("app.thelauncher.NOTHING"), packageName = "test.app$i") }
	}
}
