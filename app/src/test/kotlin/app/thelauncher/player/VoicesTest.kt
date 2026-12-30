package app.thelauncher.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicesTest {
	/** As the subtitle reader hands it over: <i> is a way to write, {\an8} is the top. */
	private fun heard(raw: String): Heard {
		val top = raw.startsWith("{\\an8}")
		val text = StringBuilder()
		val lean = ArrayList<Boolean>()
		var on = false
		var rest = raw.removePrefix("{\\an8}")
		while (rest.isNotEmpty()) when {
			rest.startsWith("<i>") -> { on = true; rest = rest.drop(3) }
			rest.startsWith("</i>") -> { on = false; rest = rest.drop(4) }
			else -> { text.append(rest[0]); lean += on; rest = rest.drop(1) }
		}
		return Heard(text.toString(), lean.toBooleanArray(), top)
	}
	private fun read(raw: String, forced: Boolean = false) = Voices.read(heard(raw), forced)!!
	private fun check(raw: String, voice: Voice, words: String = raw) {
		val it = read(raw)
		assertEquals(raw, voice, it.voice)
		assertEquals(words, it.words)
	}

	@Test fun `the fourteen lines of the test file`() {
		val file = javaClass.getResource("/subtitles-test.srt")!!.readText().replace("\r", "").trim()
		val lines = file.split("\n\n").map { it.split("\n").drop(2).joinToString("\n") }
		assertEquals(14, lines.size)
		val voices = lines.map { read(it).voice }
		assertEquals(
			listOf(Voice.SAY, Voice.SAY, Voice.TWO, Voice.TWO, Voice.SAY, Voice.SOUND, Voice.PART, Voice.PART, Voice.AWAY, Voice.SONG, Voice.TOP, Voice.SAY, Voice.SAY, Voice.SAY),
			voices,
		)
		assertEquals("Did you lock the door?\nTwice.", read(lines[2]).words)
		assertEquals("Did you lock the door?\nTwice, and I asked the neighbour.", read(lines[3]).words)
		assertEquals("Come inside.", read(lines[4]).words)
		assertEquals("rain against the window", read(lines[5]).words)
		assertEquals(listOf(Bit("sighs", small = true), Bit(" I know.")), read(lines[6]).rows.single())
		assertEquals(listOf(Bit("MARK:", small = true), Bit(" Is the kettle on?")), read(lines[7]).rows.single())
		assertEquals(listOf(Bit("Is someone down there?", leaning = true)), read(lines[8]).rows.single())
		assertEquals("and the lights go home before we do", read(lines[9]).words)
		assertTrue(read(lines[10]).top)
		assertEquals("Room 12 (the one by the stairs) is free.", read(lines[13]).words)
	}

	@Test fun `a sign stands at the top of a forced track`() {
		assertEquals(Voice.SIGN, read("{\\an8}last train 23:40", forced = true).voice)
		assertEquals(Voice.SAY, read("last train 23:40", forced = true).voice)
	}

	@Test fun `only a dash that starts what is said goes`() {
		check("-5 degrees outside.", Voice.SAY)
		check("--and then he left.", Voice.SAY)
		check("\u2014 Yes.", Voice.SAY, "Yes.")
		check("Well-known people.", Voice.SAY)
		check("- Yes. - No.", Voice.PLAIN)
		check("- Yes.\nI think so.", Voice.SAY, "Yes.\nI think so.")
	}

	@Test fun `sounds in brackets`() {
		check("(door closes)", Voice.SOUND, "door closes")
		check("[rain against\nthe window]", Voice.SOUND, "rain against\nthe window")
		check("[door]\n[steps]", Voice.SOUND, "door\nsteps")
		check("<i>[door]</i>", Voice.SOUND, "door")
		check("I know. [sighs]", Voice.PART, "I know. sighs")
		check("(sighs) I know.", Voice.SAY)
		check("[laughs] No. [coughs]", Voice.PLAIN)
		check("(one) and (two)", Voice.SAY)
	}

	@Test fun `who speaks`() {
		check("[Mark] Come in.", Voice.PART, "Mark Come in.")
		check("МАРКО: Уђи.", Voice.PART)
		check("At 10:30 we leave.", Voice.SAY)
		check("WARNING: DO NOT ENTER", Voice.SAY)
		check("Note: this is late.", Voice.SAY)
		check("MARK: Hi.\nANNA: Hello.", Voice.PLAIN)
	}

	@Test fun songs() {
		check("\u266A la la", Voice.SONG, "la la")
		check("\u266A one\ntwo \u266A", Voice.SONG, "one\ntwo")
		check("# Happy birthday #", Voice.SONG, "Happy birthday")
		check("#1 in the world", Voice.SAY)
		check("\u266A\u266A", Voice.PLAIN)
		check("[\u266A upbeat music \u266A]", Voice.PLAIN)
		check("\u266A one \u266A two \u266A", Voice.PLAIN)
		check("- \u266A la la \u266A\n- Stop it.", Voice.PLAIN)
		assertTrue(read("\u266A la \u266A").rows.single().single().leaning)
	}

	@Test fun `two kinds in one line stay as the file has them`() {
		check("- <i>Hello?</i>\n- Who is it?", Voice.PLAIN, "- Hello?\n- Who is it?")
		check("- [sighs] No.\n- Yes.", Voice.PLAIN)
		check("<i>MARK: Hello?</i>", Voice.PLAIN, "MARK: Hello?")
		check("one\ntwo\nthree", Voice.PLAIN)
	}

	@Test fun `one word that leans`() {
		assertEquals(listOf(Bit("I saw "), Bit("Titanic", leaning = true), Bit(".")), read("I saw <i>Titanic</i>.").rows.single())
	}

	@Test fun `colours and places of its own`() {
		assertEquals("- a\n- b", Voices.read(Heard("- a\n- b", coloured = true))!!.words)
		val place = Place(0.1f, 0.5f, 0f, 0.5f)
		assertEquals(place, Voices.read(Heard("[a]", place = place))!!.place)
	}

	@Test fun `the calm look changes nothing`() {
		val it = Voices.calm(heard("- <i>Hello?</i>\n- [sighs] \u266A"))!!
		assertEquals("- Hello?\n- [sighs] \u266A", it.words)
		assertTrue(it.rows[0].any { b -> b.leaning })
	}

	@Test fun `a file that leans all the time means nothing by it`() {
		val habit = Habit()
		repeat(5) { habit.add(heard("<i>all of it</i>")) }
		assertFalse(habit.leaningMeansNothing)
		repeat(5) { habit.add(heard("<i>all of it</i>")) }
		repeat(3) { habit.add(heard("not this")) }
		assertTrue(habit.leaningMeansNothing)
		assertFalse(habit.bracketsMeanNothing)
		assertEquals(Voice.SAY, Voices.read(heard("<i>all of it</i>"), leaningMeansNothing = true)!!.voice)
		assertEquals("[a]", Voices.read(heard("[a]"), bracketsMeanNothing = true)!!.words)
	}

	@Test fun `nothing to show`() {
		assertNull(Voices.read(Heard(" \n ")))
	}
}
