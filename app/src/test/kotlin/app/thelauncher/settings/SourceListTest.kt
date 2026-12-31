package app.thelauncher.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceListTest {
	private val a = "https://a.example/manifest.json"
	private val b = "https://b.example/manifest.json"
	private val c = "https://c.example/manifest.json"
	private val both = Source(a, setOf("films", "lists"))

	private fun stored(vararg pairs: Pair<String, String?>) = SourceList.read(pairs.toMap()::get)
	/** Written down and read again. */
	private fun SourceList.again(before: SourceList = SourceList()) = SourceList.read(changes(before)::get)

	@Test fun oneSourceStandsInTheListOnce() {
		val list = stored("stream_addons" to "$a\n$b", "catalog_url" to a, "catalog_name" to "Popular", "subtitle_addons" to c)
		assertEquals(listOf(a, b, c), list.all.map { it.address })
		assertEquals(setOf("films", "lists"), list.all.first().gives)
		assertEquals(listOf("Popular"), list.all.first().names)
	}

	@Test fun whatIsWrittenIsReadTheSame() {
		val list = SourceList().add(both.copy(names = listOf("New, popular", "Old")))!!.add(Source(b, setOf("lists"), listOf("One")))!!.add(Source(c, setOf("subtitles")))!!
		assertEquals(list, list.again())
	}

	/** Resting: not asked for anything, but nothing about it is forgotten. */
	@Test fun aRestingSourceComesBackAsItWas() {
		val list = SourceList().add(both.copy(names = listOf("New, popular")))!!
		val resting = list.rest(both.id)!!
		assertTrue(resting.films.isEmpty() && resting.lists.isEmpty())
		assertTrue(resting.again().all.single().resting)
		assertEquals(list, resting.again().use(both.id))
	}

	@Test fun onlyWhatChangedIsWritten() {
		val list = SourceList().add(both)!!
		assertEquals(setOf("subtitle_addons"), list.add(Source(c, setOf("subtitles")))!!.changes(list).keys)
		assertTrue(list.changes(list).isEmpty())
		assertEquals(mapOf("stream_addons" to null, "catalog_url" to null, "catalog_name" to null, "extra_addons" to null), list.remove(both.id).changes(list))
	}

	@Test fun addedTwiceIsThereOnce() = assertEquals(1, SourceList().add(both)!!.add(both)!!.all.size)

	@Test fun earlierMovesOnePlaceAndNoFurther() {
		val list = SourceList().add(both)!!.add(Source(b, setOf("films")))!!
		val id = Source(b, setOf("films")).id
		assertEquals(listOf(b, a), list.earlier(id).films)
		assertEquals(listOf(b, a), list.earlier(id).earlier(id).films)
	}

	@Test fun thereIsAnEnd() {
		var list = SourceList()
		repeat(app.thelauncher.config.SettingsTable.MAX_ADDONS) { list = list.add(Source("https://x$it.example/manifest.json", setOf("films")))!! }
		assertNull(list.add(Source(a, setOf("films"))))
	}

	@Test fun namesAsTheyWereWrittenByHandStillWork() {
		assertEquals(listOf("Popular", "New"), SourceList.names("Popular, New"))
		assertEquals(listOf("New, popular"), SourceList.names("New, popular|"))
	}
}
