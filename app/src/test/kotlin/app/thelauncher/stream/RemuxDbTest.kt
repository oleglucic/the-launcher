package app.thelauncher.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemuxDbTest {
	private val a = "a".repeat(40)
	private val b = "b".repeat(40)

	/** Shaped like the service's answer, with fields we don't read. */
	private val facts = RemuxDb.parse("""[
		{"bitrate":1,"chapters":[{"id":-5,"title":"One"}],"size":9000000000,"duration":9300.5,
		 "sources":[{"filename":"Some/Film.2021.1080p.mkv","kind":"torrent","torrent_info_hash":"${a.uppercase()}"},{"kind":"other"}],
		 "tracks":[
			{"kind":"video","codec":"hevc","width":1920,"height":800,"color_transfer":"smpte2084","dv_profile":8},
			{"kind":"audio","codec":"truehd","profile":"Dolby TrueHD + Dolby Atmos","channels":8,"language":"rus"},
			{"kind":"audio","codec":"eac3","profile":"Dolby Digital Plus + Dolby Atmos","channels":6,"language":"eng"},
			{"kind":"audio","codec":"aac","channels":2,"language":"eng","title":"Director's Commentary"},
			{"kind":"subtitle","codec":"subrip","language":"eng"}]},
		{"size":1000,"sources":[{"filename":"x.mkv","torrent_info_hash":"$b"}],"tracks":[{"kind":"video","codec":"h264","width":1280,"height":720},{"kind":"audio","codec":"aac","channels":2,"language":"eng"}]},
		{"size":2000,"sources":[{"filename":"y.mkv","torrent_info_hash":"$b"}],"tracks":[]}
	]""".byteInputStream())

	@Test fun theFileKnowsBetterThanItsName() {
		val r = facts.of(a, "film.2021.1080P.mkv", null)!!.on(Release.parse("Film.2021.720p.x264.AAC2.0.mkv"), listOf("en"))
		assertEquals(1080, r.height); assertEquals("hevc", r.codec)
		assertTrue(r.hdr); assertTrue(r.dolbyVision); assertFalse(r.dolbyVisionOnly); assertTrue(r.tenBit)
		assertTrue(r.known); assertTrue(r.atmos); assertEquals("5.1", r.channels)
		assertEquals(setOf("eac3"), r.audio) // the Russian track is no use here, nor the commentary
		assertEquals(setOf("ru", "en"), r.languages)
		assertEquals(155, r.minutes)
	}

	@Test fun stereoIsKnownToBeStereo() {
		val r = facts.of(b, "x.mkv", 1000)!!.on(Release.parse("Film.2021.1080p.DDP5.1.mkv"), listOf("en"))
		assertEquals(720, r.height); assertNull(r.channels); assertEquals(setOf("aac"), r.audio); assertFalse(r.atmos)
	}

	@Test fun onlyWhenItsSurelyThatFile() {
		assertNull(facts.of(b, "z.mkv", null)) // two files in it, neither of them this one
		assertNull(facts.of(a, "z.mkv", 4_000_000_000)) // another size: another file
		assertTrue(facts.of(a, "z.mkv", 9_010_000_000) != null)
		assertNull(facts.of("c".repeat(40), "x.mkv", 1000)); assertNull(facts.of(null, "x.mkv", 1000))
	}

	@Test fun nothingKnownIsNoFault() = assertEquals(0, RemuxDb.parse("[]".byteInputStream()).size)
}
