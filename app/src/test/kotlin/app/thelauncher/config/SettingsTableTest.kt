package app.thelauncher.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Our own Kotlin files, for the tests that read what the code uses. */
internal object Sources {
	private val dir: File = generateSequence(File("").absoluteFile) { it.parentFile }
		.flatMap { sequenceOf(File(it, "src/thelauncher/kotlin"), File(it, "app/src/thelauncher/kotlin")) }
		.first { it.isDirectory }

	val all: Map<String, String> by lazy { dir.walk().filter { it.extension == "kt" }.associate { it.name to it.readText() } }
}

class SettingsTableTest {
	/** The ways the code reads and writes a setting by its name. */
	private val uses = listOf(
		Regex("""\b(?:raw|on)\("([a-z0-9_]+)"\)"""),
		Regex("""\bset\("([a-z0-9_]+)","""),
		Regex("""\b(?:Switch|Choice)\("([a-z0-9_]+)","""),
	)
	private val inConfig = Regex("""(?:\btext\(|const val KEY_\w+ = )"([a-z0-9_]+)"""")

	@Test fun everySettingTheCodeUsesIsInTheTable() {
		val used = Sources.all.filterKeys { it != "SettingsTable.kt" }.flatMap { (file, text) ->
			(uses + listOfNotNull(inConfig.takeIf { file == "LauncherConfig.kt" }))
				.flatMap { r -> r.findAll(text).map { it.groupValues[1] to file }.toList() }
		}
		assertTrue("the search for settings finds hardly any", used.map { it.first }.toSet().size > 45)
		val missing = used.filter { SettingsTable[it.first] == null }.distinct()
		assertTrue("Not in SettingsTable: $missing", missing.isEmpty())
	}

	@Test fun nothingInTheTableIsUnused() {
		val text = Sources.all.filterKeys { it != "SettingsTable.kt" }.values.joinToString("\n")
		assertEquals(emptyList<String>(), SettingsTable.ALL.map { it.key }.filter { "\"$it\"" !in text })
	}

	@Test fun everyNameOnce() {
		assertEquals(SettingsTable.ALL.size, SettingsTable.ALL.map { it.key }.toSet().size)
		assertEquals(SettingsTable.ALL.size, SettingsTable.ALL.map { it.adb }.toSet().size)
	}

	/** One that sounds like a key or an address must be marked as one. */
	@Test fun secretsAreMarked() {
		assertEquals(
			setOf("tmdb_key", "simkl_client_id", "translator_key", "unsplash_key", "mdblist_key"),
			SettingsTable.ALL.filter { it.secrecy == Secrecy.KEY }.map { it.key }.toSet(),
		)
		SettingsTable.ALL.filter { it.key.endsWith("_url") || it.key.endsWith("_addons") }.forEach { assertEquals(it.key, Secrecy.ADDRESS, it.secrecy) }
	}

	@Test fun aCopyLeavesOutKeysAndThisTvsOwnThings() {
		val plain = SettingsTable.copied(withKeys = false).map { it.key }
		val all = SettingsTable.copied(withKeys = true).map { it.key }
		assertTrue("tmdb_key" !in plain && "tmdb_key" in all)
		assertTrue("catalog_url" in plain)
		listOf("youtube_key", "move_input", "first_evening", "torbox_cleaned_at", "frame_rate", "true_black").forEach { assertTrue(it, it !in all) }
	}

	/** People on one TV never share their sources or keys. */
	@Test fun everySecretIsThePersonsAndTheTvHasOnlyItsOwnThings() {
		SettingsTable.ALL.filter { it.secret }.forEach { assertEquals(it.key, Owner.PERSON, it.owner) }
		assertEquals(
			setOf("youtube_key", "move_input", "youtube_camouflage", "frame_rate", "true_black", "ps_nudge", "settings_button", "ask_on_wake", "apps_held", "first_evening", "youtube_learn_until"),
			SettingsTable.ALL.filter { it.owner == Owner.TV }.map { it.key }.toSet(),
		)
	}

	private fun clean(key: String, value: String) = SettingsTable[key]!!.clean(value)

	@Test fun onlyWhatASettingCanBe() {
		assertEquals("off", clean("search", " off "))
		assertNull(clean("search", "maybe"))
		assertEquals("sr", clean("audio_language", "sr"))
		assertNull(clean("audio_language", "klingon"))
		assertEquals("60", clean("screensaver_seconds", "60"))
		assertNull(clean("screensaver_seconds", "5"))
		assertEquals("bing,unsplash", clean("screensaver_sources", "bing, unsplash"))
		assertNull(clean("screensaver_sources", "bing,other"))
		// Empty is always allowed: the usual value.
		SettingsTable.ALL.forEach { assertEquals(it.key, "", it.clean("  ")) }
	}

	@Test fun addresses() {
		assertEquals("https://a.example/manifest.json", clean("catalog_url", "stremio://a.example/manifest.json"))
		assertNull(clean("catalog_url", "http://a.example/manifest.json"))
		assertNull(clean("catalog_url", "https://"))
		assertEquals(
			"https://a.example/m.json|Top picks|Trending\nhttps://b.example/m.json",
			clean("extra_addons", " https://a.example/m.json|Top picks|Trending \n\nstremio://b.example/m.json\nhttps://b.example/m.json"),
		)
		assertNull(clean("stream_addons", "https://a.example/m.json\nnonsense"))
		assertEquals(SettingsTable.MAX_ADDONS, clean("stream_addons", (1..9).joinToString("\n") { "https://$it.example/m.json" })!!.lines().size)
		assertNotNull(clean("badges_url", "{\"badges\":[]}"))
	}
}
