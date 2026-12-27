package app.thelauncher.title

import app.thelauncher.stream.Candidate
import app.thelauncher.stream.Release
import app.thelauncher.stream.TvAbilities
import org.junit.Assert.assertEquals
import org.junit.Test

class VersionsTest {
	private val tv = TvAbilities(mapOf("hevc" to 2160, "avc" to 1080), hevcTenBit = true, hdr = true, dolbyVision = false, audio = setOf("aac", "ac3", "eac3"), atmos = setOf("eac3"))

	private fun version(id: String, audio: String, size: Long, channels: String? = null, minutes: Int? = null, atmos: Boolean = false) = Candidate(
		hash = id, url = null, name = id, fileName = null,
		release = Release(
			height = 1080, codec = "hevc", hdr = false, dolbyVisionOnly = false, dolbyVision = false, atmos = atmos, channels = channels, tenBit = false,
			audio = setOf(audio), source = 3, junk = false, unusual = false, languages = emptySet(), seeders = null, size = size, minutes = minutes,
		),
	)

	private fun said(vararg versions: Candidate) = reasons(versions.toList(), 120, tv).map { (reason, c) -> reason to c.key }

	@Test fun `one version needs one reason`() = assertEquals(listOf(Reason.RECOMMENDED to "a"), said(version("a", "aac", 5)))

	@Test fun `nothing ready gives nothing`() = assertEquals(emptyList<Any>(), said())

	@Test fun `each reason is true of its version`() = assertEquals(
		listOf(Reason.RECOMMENDED to "a", Reason.SOUND to "b", Reason.LONGER to "c", Reason.LARGEST to "d"),
		said(version("a", "aac", 5), version("b", "eac3", 6, "5.1"), version("c", "aac", 7, minutes = 180), version("d", "aac", 40)),
	)

	@Test fun `the same file never comes twice`() = assertEquals(
		listOf(Reason.RECOMMENDED to "a", Reason.SOUND to "b"),
		said(version("a", "aac", 5), version("b", "eac3", 40, "5.1", atmos = true)),
	)

	@Test fun `sound this TV can't play is not the best sound`() = assertEquals(
		listOf(Reason.RECOMMENDED to "a"),
		said(version("a", "ac3", 9, "5.1"), version("b", "truehd", 8, "7.1")),
	)
}
