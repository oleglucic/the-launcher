package app.thelauncher.title

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import nl.ndat.tvlauncher.R
import org.junit.Assert.assertEquals
import org.junit.Test

class AdvisoryTest {
	private fun read(text: String) = Advisory.read(Json.parseToJsonElement(text) as JsonObject)

	@Test fun strongestFirstAndMildLeftOut() {
		val found = read("""{"parentsGuide":[
			{"category":"PROFANITY","severityBreakdowns":[{"severityLevel":"none","voteCount":48},{"severityLevel":"mild","voteCount":292},{"severityLevel":"moderate","voteCount":304}]},
			{"category":"ALCOHOL_DRUGS","severityBreakdowns":[{"severityLevel":"mild","voteCount":411},{"severityLevel":"moderate","voteCount":32}]},
			{"category":"VIOLENCE","severityBreakdowns":[{"severityLevel":"severe","voteCount":500}]},
			{"category":"SOMETHING_NEW","severityBreakdowns":[{"severityLevel":"severe","voteCount":500}]}]}""")
		assertEquals(listOf(Warning(R.string.warning_violence, 3), Warning(R.string.warning_language, 2)), found)
	}

	@Test fun nothingKnown() {
		assertEquals(emptyList<Warning>(), read("{}"))
		assertEquals(emptyList<Warning>(), read("""{"parentsGuide":[{"category":"VIOLENCE","severityBreakdowns":[{"severityLevel":"none","voteCount":5}]}]}"""))
	}
}
