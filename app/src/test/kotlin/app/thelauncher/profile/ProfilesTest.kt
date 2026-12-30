package app.thelauncher.profile

import app.thelauncher.config.Sources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesTest {
	private val two = ProfileList().add("0000000a", "Ana")!!

	@Test fun beforeAnyProfileThereIsOneWithTheOldNames() {
		val list = Profiles.read(null)
		assertEquals(listOf(""), list.all.map { it.id })
		assertEquals("simkl", Profiles.nameFor("simkl", list.now))
		assertEquals("simkl@0000000a", Profiles.nameFor("simkl", "0000000a"))
	}

	@Test fun namesAreTidyAndNobodyHasTheSame() {
		assertEquals("Ana Marija", ProfileList().add("0000000a", "  Ana   Marija ")!!.all.last().name)
		assertNull(two.add("0000000b", "ana"))
		assertNull(two.add("0000000b", "  "))
		assertNull(two.add("0000000b", "x".repeat(ProfileList.LONGEST_NAME + 1)))
		assertEquals("ANA", two.rename("0000000a", "ANA")!!.all.last().name)
		assertNull(two.rename("", "Ana"))
		assertNull(two.rename("0000000c", "Eva"))
	}

	@Test fun notMoreThanSix() {
		var list = ProfileList()
		(1 until ProfileList.MAX).forEach { list = list.add("0000000$it", "name $it")!! }
		assertNull(list.add("0000000f", "one more"))
	}

	@Test fun theFirstAndTheOneInUseStay() {
		assertNull(two.remove(""))
		assertNull(two.use("0000000a")!!.remove("0000000a"))
		assertNull(two.use("0000000b"))
	}

	/** Until their things are gone the id is remembered, and it's never given to someone new. */
	@Test fun removedPeopleAreRememberedUntilSwept() {
		val left = two.remove("0000000a")!!
		assertEquals(listOf("0000000a"), left.gone)
		assertNull(left.add("0000000a", "Eva"))
		assertEquals(emptyList<String>(), left.swept("0000000a").gone)
	}

	@Test fun aGuestIsNobodyInTheListAndIsRemovedAfterwards() {
		val guest = two.use(ProfileList.GUEST)!!
		assertTrue(guest.isGuest)
		assertEquals(two.all, guest.all)
		assertTrue(Profiles.read(app.thelauncher.net.Http.json.encodeToString(ProfileList.serializer(), guest)).isGuest)
		val after = guest.use("0000000a")!!
		assertEquals(listOf(ProfileList.GUEST), after.gone)
		// Back as a guest before that was done: the guest in use must not be swept away.
		assertEquals(emptyList<String>(), after.use(ProfileList.GUEST)!!.gone)
	}

	@Test fun sourcesAndSignInsAreThePersons() {
		listOf("torbox_token", "torbox_added", "streams", "badges.json", "watch_history.json").forEach { assertTrue(it, it in Profiles.PERSON_FILES) }
		listOf("config", "simkl", "spotify", "dock", "hidden_apps", "location").forEach { assertTrue(it, it in Profiles.PERSON_PREFS) }
		assertTrue((Profiles.PERSON_PREFS intersect Profiles.TV_PREFS).isEmpty())
		// Never into Android's cloud backup.
		listOf("torbox_token", "streams", "watch_history.json").forEach { assertEquals(it, false, Profiles.PERSON_FILES[it]) }
	}

	@Test fun whatWasReadIsRepaired() {
		assertEquals(ProfileList(), Profiles.read("{not json"))
		assertEquals("", Profiles.read("""{"all":[{"id":""}],"now":"0000000a"}""").now)
		val odd = Profiles.read("""{"all":[{"id":"../../x"},{"id":"0000000a","name":"Ana"}],"now":"0000000a","gone":["../..","0000000a","0000000b"]}""")
		assertEquals(listOf("", "0000000a"), odd.all.map { it.id })
		assertEquals("0000000a", odd.now)
		assertEquals(listOf("0000000b"), odd.gone)
	}

	/** Whatever keeps something must say whose it is: a person's goes through [Profiles], the TV's is in the list. */
	@Test fun everyPreferencesFileHasAnOwner() {
		val found = Sources.all.filterKeys { it != "Profiles.kt" }.flatMap { (file, text) ->
			val prefs = Regex("""const val PREFS = "(\w+)"""").find(text)?.groupValues?.get(1)
			Regex("""getSharedPreferences\(("?\w+"?),""").findAll(text).map { m ->
				val name = m.groupValues[1]
				(if (name.startsWith("\"")) name.trim('"') else prefs.takeIf { name == "PREFS" } ?: name) to file
			}.toList()
		}
		assertTrue("the search finds hardly any", found.size > 10)
		val wrong = found.filter { (name, _) -> name !in Profiles.TV_PREFS && name != "config" }.distinct()
		assertTrue("Not in TV_PREFS, and a person's must ask Profiles: $wrong", wrong.isEmpty())
		val config = found.filter { it.first == "config" }.map { it.second }.toSet()
		// These read only settings of the TV.
		assertEquals(emptySet<String>(), config - setOf("LauncherConfig.kt", "KeyRemap.kt", "KeyRemapService.kt", "SettingsScreen.kt"))
	}

	private val tvFiles = setOf(
		"diagnostics", "diagnostics/pending-crash.txt",
		// Simkl's calendar of all series, the same for everyone; and an old one that is only deleted.
		"simkl_calendar.json", "screensaver_photos_v2.json",
	)

	@Test fun everyFileHasAnOwner() {
		val found = Sources.all.filterKeys { it != "Profiles.kt" }.flatMap { (file, text) ->
			Regex("""File\([\w.]*(?:noBackupFilesDir|filesDir), "([^"]+)"""").findAll(text).map { it.groupValues[1] to file }.toList()
		}
		assertTrue("the search finds hardly any", found.size > 8)
		val wrong = found.filter { (name, _) -> name !in tvFiles && !name.startsWith("diagnostics/") }
		assertTrue("Whose are these? A person's must ask Profiles: $wrong", wrong.isEmpty())
	}
}
