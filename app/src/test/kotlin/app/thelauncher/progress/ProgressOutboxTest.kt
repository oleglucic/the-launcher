package app.thelauncher.progress

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class ProgressOutboxTest {
	@get:Rule val folder = TemporaryFolder()

	private class Service(val reply: ProgressService.Reply) : ProgressService {
		override val id = "simkl"
		override val connected = true
		val heard = CopyOnWriteArrayList<String>()
		override suspend fun send(action: String, watching: Watching, percent: Double): ProgressService.Reply { heard += "$action ${watching.imdb}"; return reply }
		override suspend fun mark(action: String, watching: Watching, episodes: List<String>, at: Long): ProgressService.Reply { heard += "$action ${watching.imdb}"; return reply }
	}

	private fun until(what: () -> Boolean) = runBlocking { withTimeout(5_000) { while (!what()) kotlinx.coroutines.delay(10) } }

	/** Someone's turn ended before their progress was sent: later it goes out through their own service, not the next person's. */
	@Test fun whatOnePersonLeftIsSentWithTheirSignIn() {
		val theirs = File(folder.root, "theirs.json")
		val offline = Service(ProgressService.Reply.Later)
		ProgressOutbox(theirs, listOf(offline)).stopped(Watching("tt1"), 40.0)
		until { offline.heard.isNotEmpty() && ProgressOutbox.waitingIn(theirs) }

		val next = Service(ProgressService.Reply.Done)
		ProgressOutbox(File(folder.root, "next.json"), listOf(next)).flush()
		val own = Service(ProgressService.Reply.Done)
		ProgressOutbox(theirs, listOf(own)).flush()
		until { !ProgressOutbox.waitingIn(theirs) }
		assertEquals(listOf("stop tt1"), own.heard.toList())
		assertTrue(next.heard.isEmpty())
	}

	@Test fun nothingWaitsInAFileThatIsntThere() = assertFalse(ProgressOutbox.waitingIn(File(folder.root, "none.json")))
}
