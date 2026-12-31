package app.thelauncher.settings

import app.thelauncher.config.SettingsTable
import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PhonePageTest {
	private val page = listOf("src/thelauncher/assets/phone.html", "app/src/thelauncher/assets/phone.html").map(::File).first { it.exists() }.readText()
	private val serbian = (Http.json.parseToJsonElement(page.substringAfter("id=\"sr\">").substringBefore("</script>")) as JsonObject).mapValues { (it.value as JsonPrimitive).content }
	private val script = page.substringAfterLast("<script>")
	private val said = Regex("""(?<![\w.])t\("((?:[^"\\]|\\.)*)"""").findAll(script).map { it.groupValues[1] }.toSet()

	@Test fun everySentenceIsThereInSerbian() {
		assertTrue("the search finds hardly any", said.size > 200)
		assertEquals(emptySet<String>(), said - serbian.keys)
		assertEquals("no longer said", emptySet<String>(), serbian.keys - said)
	}

	/** A name or a number that is said in English is said in Serbian too. */
	@Test fun nothingIsLeftOutOfASentence() {
		fun places(text: String) = Regex("""\{\d}""").findAll(text).map { it.value }.toSet()
		// "Everything {0} had is deleted": in Serbian the name would need a gender.
		val without = setOf("everything {0} had on this TV is deleted.")
		assertEquals(emptyList<String>(), serbian.filter { (en, sr) -> en !in without && places(en) != places(sr) }.keys.toList())
		assertEquals(emptyList<String>(), serbian.values.filter { ".," in it || it.isBlank() })
	}

	/** Every switch and choice on the page is a setting the TV takes. */
	@Test fun everyRowIsASettingOfTheTv() {
		val keys = Regex("""\b(?:sw|ch)\("(\w+)"""").findAll(script).map { it.groupValues[1] }.toSet() + Regex("""key:"(\w+)"""").findAll(script).map { it.groupValues[1] }
		assertTrue("the search finds hardly any", keys.size > 30)
		assertEquals(emptyList<String>(), keys.filter { SettingsTable[it]?.forUser != true || it in SourceList.KEYS })
	}

	/** Our folders are named one by one in the build: without this line the app has no page. */
	@Test fun thePageIsPutIntoTheApp() {
		val build = listOf("thelauncher.gradle", "app/thelauncher.gradle").map(::File).first { it.exists() }.readText()
		assertTrue("""assets.srcDir("src/thelauncher/assets")""" in build)
	}

	/** The page's address holds its key: nothing may be loaded from elsewhere with it. */
	@Test fun nothingComesFromOutside() {
		assertTrue("""<meta name="referrer" content="no-referrer">""" in page)
		assertEquals(emptyList<String>(), Regex("""<(?:script|link|iframe)[^>]*(?:src|href)=""").findAll(page).map { it.value }.toList())
	}
}
