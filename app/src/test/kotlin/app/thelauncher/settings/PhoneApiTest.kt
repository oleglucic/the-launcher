package app.thelauncher.settings

import app.thelauncher.config.Secrecy
import app.thelauncher.config.SettingsTable
import app.thelauncher.net.Http
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneApiTest {
	private fun json(text: String) = Http.json.parseToJsonElement(text) as JsonObject

	/** Whatever is stored: a key or an address never goes back to the phone. */
	@Test fun noSecretEverComesOut() {
		val text = PhoneApi.describe { key ->
			when (SettingsTable[key]!!.secrecy) {
				Secrecy.KEY -> "TOPSECRET"
				Secrecy.ADDRESS -> "https://user:TOPSECRET@addon.example/TOPSECRET/manifest.json?k=TOPSECRET"
				Secrecy.NONE -> null
			}
		}.toString()
		assertFalse("TOPSECRET" in text)
		assertTrue("addon.example" in text)
		assertFalse("TOPSECRET" in PhoneApi.describe { """{"TOPSECRET":1}""".takeIf { _ -> SettingsTable[it]!!.secrecy == Secrecy.ADDRESS } }.toString())
	}

	@Test fun everySettingIsDescribedAndTheLaunchersNotesAreNot() {
		val all = PhoneApi.describe { null }
		assertEquals(SettingsTable.ALL.filter { it.forUser }.map { it.key }.toSet(), all.keys)
		assertTrue("first_evening" !in all)
	}

	@Test fun oneChangeIsChecked() {
		val switch = SettingsTable.ALL.first { it.forUser && it.values == listOf("on", "off") }.key
		assertEquals(switch to "off", PhoneApi.checked(switch, " off "))
		assertEquals(switch to null, PhoneApi.checked(switch, ""))
		assertNull(PhoneApi.checked(switch, "maybe"))
		assertNull(PhoneApi.checked("no_such_thing", "on"))
		assertNull(PhoneApi.checked("first_evening", "done"))
		assertNull(PhoneApi.checked(switch, null))
		assertNull("one by one, through source", PhoneApi.checked("stream_addons", "https://x.example/manifest.json"))
	}

	@Test fun whatASourceGives() {
		assertEquals(listOf("films", "subtitles"), PhoneApi.gives(json("""{"resources":["stream",{"name":"subtitles"}],"catalogs":[]}""")))
		assertEquals(listOf("lists"), PhoneApi.gives(json("""{"resources":["catalog"],"catalogs":[{"name":"a"}]}""")))
		assertEquals(emptyList<String>(), PhoneApi.gives(json("""{"resources":["catalog","meta"],"catalogs":[{"name":"a","extra":[{"name":"search","isRequired":true}]}]}""")))
		assertEquals(emptyList<String>(), PhoneApi.gives(json("{}")))
	}

	@Test fun aSourceIsNamedWithoutItsAddress() {
		val id = PhoneApi.idOf("https://a.example/key/manifest.json")
		assertEquals(12, id.length)
		assertEquals(id, PhoneApi.idOf("https://a.example/key/manifest.json"))
		assertFalse(id == PhoneApi.idOf("https://a.example/other/manifest.json"))
	}
}
