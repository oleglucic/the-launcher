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
		SourceList.KEYS.forEach { assertNull("$it goes through source", PhoneApi.checked(it, "https://x.example/manifest.json")) }
	}

	@Test fun whatASourceGives() {
		assertEquals(listOf("films", "subtitles"), PhoneApi.gives(json("""{"resources":["stream",{"name":"subtitles"}],"catalogs":[]}""")))
		assertEquals(listOf("lists"), PhoneApi.gives(json("""{"resources":["catalog"],"catalogs":[{"name":"a"}]}""")))
		assertEquals(emptyList<String>(), PhoneApi.gives(json("""{"resources":["catalog","meta"],"catalogs":[{"name":"a","extra":[{"name":"search","isRequired":true}]}]}""")))
		assertEquals(emptyList<String>(), PhoneApi.gives(json("{}")))
	}

	/** A list that must be searched can't stand on Home, so it isn't offered. */
	@Test fun theListsOfASource() {
		val lists = PhoneApi.lists(json("""{"catalogs":[{"name":"Popular","type":"movie"},{"name":"Find","type":"movie","extraRequired":["search"]}]}"""))
		assertEquals(listOf("Popular" to "movie"), lists)
	}

	/** An address can hold a key: the phone gets a picture only from the places that need none. */
	@Test fun onlyOpenPicturesGoToThePhone() {
		assertEquals("https://image.tmdb.org/t/p/w780/a.jpg", PhoneApi.open("https://image.tmdb.org/t/p/w780/a.jpg"))
		listOf(null, "http://image.tmdb.org/a.jpg", "https://addon.example/KEY/a.jpg", "https://image.tmdb.org.example/a.jpg", "https://image.tmdb.org@addon.example/a.jpg").forEach { assertNull(it, PhoneApi.open(it)) }
	}

	@Test fun aSourceIsNamedWithoutItsAddress() {
		val id = PhoneApi.idOf("https://a.example/key/manifest.json")
		assertEquals(12, id.length)
		assertEquals(id, PhoneApi.idOf("https://a.example/key/manifest.json"))
		assertFalse(id == PhoneApi.idOf("https://a.example/other/manifest.json"))
	}
}
